package tr.olgun.cepwebcam;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.*;
import org.w3c.dom.*;

/** Local-only ONVIF discovery/control and authenticated RTSP/RTP-JPEG camera.
 * Discovery advertises metadata only; video always uses a unicast, approved peer.
 */
final class NativeCameraServer implements Closeable {
    static final int HTTP_PORT=8080,RTSP_PORT=8554,DISCOVERY_PORT=3702;
    
    static final byte[] CRLF={13,10};
    static final String D05="http://schemas.xmlsoap.org/ws/2005/04/discovery", D09="http://docs.oasis-open.org/ws-dd/ns/discovery/2009/01";
    static final int MAX_BODY=65536;
    interface Trust { String known(); void save(String peer); default void clear(){} default String profiles(){return null;} default void profiles(String state){} default long discoveryInstance(){return 0;} }
    interface Prompt { void request(PairRequest request); }
    interface CableCheck { boolean valid(); }
    final CableCheck cableCheck;
    private boolean cableRevoked;
    private long lastCableCheck=Long.MIN_VALUE;
    // Fail closed: a lost cable/radio policy cannot recover an old authenticated session.
    synchronized boolean cableAllowed(){
        if(cableRevoked)return false;
        long now=System.nanoTime();
        if(lastCableCheck!=Long.MIN_VALUE&&now-lastCableCheck<200_000_000L)return true;
        lastCableCheck=now;
        try{if(!cableCheck.valid())cableRevoked=true;}catch(Exception e){cableRevoked=true;}
        return !cableRevoked;
    }
    private final java.util.concurrent.atomic.AtomicBoolean announced=new java.util.concurrent.atomic.AtomicBoolean();
    boolean discoverable(){return announced.get()&&!closed;}
    // Announce metadata once parameters are set, independent of sensor/encoder startup.
    void startAdvertisement(){
        if(closed||!announced.compareAndSet(false,true))return;
        thread("onvif-hello",()->{
            int attempts=0;
            while(!closed&&cableAllowed()){
                if(attempts<3||approvedPeer==null){announce("Hello");attempts++;}
                try{Thread.sleep(attempts<3?400:4000);}catch(InterruptedException ignored){return;}
            }
        });
    }
    final LocalNetwork net;
    final String id,username,password;
    final Trust trust;
    final Prompt prompt;
    final OnvifSoap soap;
    final ArrayDeque<String> trace=new ArrayDeque<>();
    void note(String event){synchronized(trace){
        if(trace.size()>=64)trace.removeFirst();
        long t=(System.nanoTime()-traceStart)/1_000_000L;
        trace.addLast(String.format(Locale.US,"%d.%03d  %s",t/1000,t%1000,event));
    }}
    final long traceStart=System.nanoTime();
    String diagnostics(){synchronized(trace){
        return "Yerel kamera v3.9  •  "+videoStatus()+"\n"+String.join("\n",trace);
    }}
    volatile byte[] snapshot;
    volatile long snapshotTime;
    final DigestAuth httpAuth,rtspAuth;
    final WsUsernameToken wsAuth;
    private long pairUntil;
    private boolean automaticPair;
    volatile String detail="Windows kamera araması bekleniyor";
    volatile String authenticationStatus="Henüz hesap doğrulanmadı";
    volatile String lastPairingFailure="";
    volatile String lastControlStatus="Henüz SOAP isteği yok";
    final AtomicInteger wsdDescriptions=new AtomicInteger(), authenticatedControls=new AtomicInteger();
    void authFailure(String reason){authenticationStatus=reason;lastPairingFailure=reason;}
    void authSuccess(){authenticationStatus="Hesap doğrulandı";}
    String pairingStatus(){return detail+"\n"+authenticationStatus+(lastPairingFailure.isEmpty()?"":"\nSon eşleşme hatası: "+lastPairingFailure);}
    final ServerSocket http,rtsp;
    volatile MulticastSocket discovery;
    volatile MulticastSocket discoveryReply;
    final AtomicInteger probeRequests=new AtomicInteger(), probeReplies=new AtomicInteger(), onvifRequests=new AtomicInteger(), rtspRequests=new AtomicInteger(), checkRequests=new AtomicInteger();
    String discoveryStatus(){
        if(onvifRequests.get()>0)return "Windows ONVIF bağlantısı alındı";
        if(probeReplies.get()>0)return "Kamera aramasına yanıt gönderildi";
        if(probeRequests.get()>0)return "Keşif isteği alındı · eşleşen istek bekleniyor";
        if(discovery==null)return "UDP keşfi yeniden deneniyor";
        return checkRequests.get()>0?"Yerel erişim testi başarılı · Windows araması bekleniyor":"Windows kamera araması bekleniyor";
    }
    String checkUrl(){return "http://"+net.address.getHostAddress()+":"+http.getLocalPort()+"/local-check";}
    InetAddress group;
    final Set<Socket> sockets=Collections.synchronizedSet(new HashSet<>());
    final ThreadPoolExecutor pool=new ThreadPoolExecutor(0,24,20,TimeUnit.SECONDS,new SynchronousQueue<>());
    volatile boolean closed;
    volatile InetAddress approvedPeer;
    PairRequest pending;
    private static final class Failures {int count;long last;}
    private final LinkedHashMap<InetAddress,Failures> authFailures=new LinkedHashMap<>();
    final AtomicInteger viewers=new AtomicInteger();
    final Object frameLock=new Object();
    RtpJpeg frame;
    long frameCapturedAt;
    RtpAvc.Config avcConfig;
    static final class AvcSlot {final long number;final RtpAvc frame;AvcSlot(long n,RtpAvc f){number=n;frame=f;}}
    final ArrayDeque<AvcSlot> avcQueue=new ArrayDeque<>();
    long avcNumber;
    volatile boolean hadAvcFrame;
    boolean avcRequested;
    volatile long lastNetworkFrame,networkFrames,networkPackets;
    final Set<RtpSession> activeRtp=new CopyOnWriteArraySet<>();
    long recentSendNanos(){
        long now=System.nanoTime(),longest=0;
        for(RtpSession session:activeRtp){
            if(session.dead||session.avc)continue;
            long start=session.sendingSince;
            if(start!=0)longest=Math.max(longest,now-start);
            if(now-session.lastCompleted<1_500_000_000L)longest=Math.max(longest,session.sentDuration);
        }
        return longest;
    }
    final AtomicInteger receiverReports=new AtomicInteger();
    volatile String streamDetail="Görüntü bağlantısı bekleniyor";
    final java.util.concurrent.atomic.AtomicBoolean keyRequested=new java.util.concurrent.atomic.AtomicBoolean();
    boolean takeKeyRequest(){return keyRequested.getAndSet(false);}
    void setCodec(long epoch,boolean avc){
        boolean changed;
        synchronized(frameLock){
            if(epoch!=captureEpoch||closed)return;
            changed=avcRequested!=avc;avcRequested=avc;
            if(changed){soap.avc=false;avcConfig=null;avcQueue.clear();hadAvcFrame=false;frameLock.notifyAll();}
        }
        if(changed){streamDetail=avc?"H.264 hazırlanıyor · MJPEG etkin":"MJPEG yayın etkin";note(streamDetail);}
    }
    private void closeStreams(){synchronized(rtspSockets){for(Socket s:rtspSockets)try{s.close();}catch(IOException ignored){}}}
    void publishAvcConfig(RtpAvc.Config config,long epoch){
        synchronized(frameLock){if(closed||epoch!=captureEpoch||!avcRequested)return;avcConfig=config;frameLock.notifyAll();}
    }
    void publishAvc(RtpAvc next,long epoch){
        synchronized(frameLock){
            if(closed||epoch!=captureEpoch||!avcRequested||avcConfig==null)return;
            // Never tell Windows H264 is available until a decodable IDR exists.
            if(!hadAvcFrame&&!next.key){keyRequested.set(true);return;}
            avcQueue.addLast(new AvcSlot(++avcNumber,next));while(avcQueue.size()>48)avcQueue.removeFirst();
            if(!hadAvcFrame){note("H264 ilk kodlanmış kare hazır");streamDetail="H.264 + MJPEG yayın etkin";}
            hadAvcFrame=true;soap.avc=true;frameLock.notifyAll();
        }
    }
    RtpAvc.Config awaitAvcConfig()throws InterruptedException{
        synchronized(frameLock){long until=System.nanoTime()+4_000_000_000L;
            while(!closed&&soap.avc&&(avcConfig==null||!hadAvcFrame)&&System.nanoTime()<until)frameLock.wait(100);
            return soap.avc&&hadAvcFrame?avcConfig:null;
        }
    }
    String videoStatus(){return (soap.avc?"H.264 + MJPEG":"MJPEG")+" · "+streamDetail+" · "+networkFrames+" kare / "+networkPackets+" paket · "+receiverReports.get()+" RTCP alıcı raporu";}

    long generation;
    volatile long captureEpoch;
    final Set<Socket> rtspSockets=Collections.synchronizedSet(new HashSet<>());
    final long instance;
    static long nextDiscoveryInstance(long previous,long seconds){
        // WS-Discovery InstanceId is an unsigned 32-bit integer. A restarted
        // server must not reuse the old instance, even after a wall clock change.
        long now=Math.max(1,Math.min(0xffffffffL,seconds));
        return Math.max(now,Math.min(0xffffffffL,Math.max(0,previous)+1));
    }
    final AtomicInteger messageNumber=new AtomicInteger();
    NativeCameraServer(LocalNetwork net,String id,String username,String password,Trust trust,Prompt prompt) throws IOException{
        this(net,id,username,password,trust,prompt,HTTP_PORT,RTSP_PORT,true,false);
    }
    NativeCameraServer(LocalNetwork net,String id,String username,String password,Trust trust,Prompt prompt,boolean alias)throws IOException{
        this(net,id,username,password,trust,prompt,HTTP_PORT,RTSP_PORT,true,alias);
    }
    // Discovery disabled and ephemeral ports are used by the local protocol unit test.
    NativeCameraServer(LocalNetwork net,String id,String username,String password,Trust trust,Prompt prompt,int hp,int rp,boolean discover)throws IOException{
        this(net,id,username,password,trust,prompt,hp,rp,discover,false);
    }
    NativeCameraServer(LocalNetwork net,String id,String username,String password,Trust trust,Prompt prompt,int hp,int rp,boolean discover,boolean alias)throws IOException{
        this(net,id,username,password,trust,prompt,hp,rp,discover,alias,()->net.localTest);
    }
    NativeCameraServer(LocalNetwork net,String id,String username,String password,Trust trust,Prompt prompt,boolean alias,CableCheck check)throws IOException{
        this(net,id,username,password,trust,prompt,HTTP_PORT,RTSP_PORT,true,alias,check);
    }
    NativeCameraServer(LocalNetwork net,String id,String username,String password,Trust trust,Prompt prompt,int hp,int rp,boolean discover,boolean alias,CableCheck check)throws IOException{
        this.cableCheck=check;
        if(!cableAllowed())throw new IOException("Local network policy refused");
        if(net.localTest&&!net.address.isLoopbackAddress())throw new IOException("Test mode must be loopback only");
        this.net=net;this.id=id;this.username=username;this.password=password;this.trust=trust;this.prompt=prompt;
        long persisted=trust.discoveryInstance();instance=persisted>0?persisted:nextDiscoveryInstance(0,System.currentTimeMillis()/1000);
        httpAuth=new DigestAuth(username,password,true);rtspAuth=new DigestAuth(username,password,true);wsAuth=new WsUsernameToken(username,password);
        String peer=trust.known();
        try{if(peer!=null&&peer.matches("[0-9.]{7,15}")){
            String[] parts=peer.split("\\.");if(parts.length==4){byte[] raw=new byte[4];boolean valid=true;for(int i=0;i<4;i++){int v=Integer.parseInt(parts[i]);if(v<0||v>255)valid=false;raw[i]=(byte)v;}InetAddress a=InetAddress.getByAddress(raw);if(valid&&net.allows(a))approvedPeer=a;}
        }}catch(Exception ignored){}
        ServerSocket h=new ServerSocket(),r=new ServerSocket();
        try{
            h.setReuseAddress(true);r.setReuseAddress(true);
            h.bind(new InetSocketAddress(net.address,hp),8);r.bind(new InetSocketAddress(net.address,rp),8);
            soap=new OnvifSoap(net.address.getHostAddress(),h.getLocalPort(),r.getLocalPort(),id,net.interfaceName,net.prefix,username,new OnvifSoap.ProfileStore(){public String load(){return trust.profiles();}public void save(String state){trust.profiles(state);}},alias);
            http=h;rtsp=r;note("Yerel HTTP/RTSP sunucusu hazır; "+(alias?"ONVIF tam ad":"tek ad modu"));

        }catch(IOException|RuntimeException e){try{h.close();}catch(Exception ignored){}try{r.close();}catch(Exception ignored){}if(discovery!=null)discovery.close();if(discoveryReply!=null)discoveryReply.close();throw e;}
        thread("onvif-http",()->accept(http,false));thread("onvif-rtsp",()->accept(rtsp,true));
        // A multicast join failure must not shut down the TCP camera service.
        // Retry on the same verified local interface, never on the default network.
        if(discover)thread("onvif-discovery-setup",()->{
            while(!closed&&cableAllowed()){
                if(discovery==null||discovery.isClosed()||discoveryReply==null||discoveryReply.isClosed()){
                    if(discovery!=null)discovery.close();if(discoveryReply!=null)discoveryReply.close();
                    discovery=null;discoveryReply=null;
                    try{setupDiscovery();}catch(IOException|RuntimeException e){note("UDP keşif yeniden denenecek");}
                }
                try{Thread.sleep(1500);}catch(InterruptedException e){return;}
            }
        });
    }
    private void thread(String name,Runnable r){Thread t=new Thread(r,name);t.setDaemon(true);t.start();}
    String baseUrl(){return soap.device;}
    String approvedAddress(){InetAddress p=approvedPeer;return p==null?null:p.getHostAddress();}
    int count(){return viewers.get();}
    void setCaptureEpoch(long epoch,int w,int h){
        boolean geometryChanged;
        synchronized(frameLock){
            captureEpoch=epoch;frame=null;frameCapturedAt=0;snapshot=null;snapshotTime=0;soap.avc=false;avcRequested=false;avcConfig=null;avcQueue.clear();hadAvcFrame=false;generation++;keyRequested.set(true);
            geometryChanged=soap.width!=w||soap.height!=h;soap.width=w;soap.height=h;frameLock.notifyAll();
        }
        if(geometryChanged)closeStreams();
    }
    void publish(byte[] data,int w,int h){publish(data,w,h,captureEpoch);}
    void publish(byte[] data,int w,int h,long epoch){publish(data,w,h,epoch,System.nanoTime());}
    void publish(byte[] data,int w,int h,long epoch,long capturedAt){
        if(closed||epoch!=captureEpoch)return;
        try{
            RtpJpeg next=RtpJpeg.parse(data);
            synchronized(frameLock){if(closed||epoch!=captureEpoch)return;soap.width=next.width;soap.height=next.height;if(frame==null)note("MJPEG ilk kare hazır");frame=next;frameCapturedAt=capturedAt;snapshot=data;snapshotTime=System.nanoTime();generation++;frameLock.notifyAll();}
        }catch(IOException e){if(epoch==captureEpoch){if(!soap.avc)streamDetail="JPEG kare RTP biçimine uygun değil";note("JPEG kare biçimi geçersiz");}}
    }
    private void setupDiscovery() throws IOException{
        NetworkInterface nif=NetworkInterface.getByName(net.interfaceName);
        if(nif==null||!nif.isUp())throw new IOException("Selected local interface unavailable");
        group=InetAddress.getByAddress(new byte[]{(byte)239,(byte)255,(byte)255,(byte)250});
        MulticastSocket listen=new MulticastSocket(null),reply=null;
        try{
            listen.setReuseAddress(true);net.bindDatagram(listen);listen.bind(new InetSocketAddress(DISCOVERY_PORT));
            listen.setNetworkInterface(nif);listen.setTimeToLive(1);
            listen.joinGroup(new InetSocketAddress(group,DISCOVERY_PORT),nif);
            reply=new MulticastSocket(null);reply.setReuseAddress(true);net.bindDatagram(reply);
            try{reply.bind(new InetSocketAddress(net.address,DISCOVERY_PORT));}
            catch(SocketException unavailable){
                reply.close();reply=new MulticastSocket(null);net.bindDatagram(reply);reply.bind(new InetSocketAddress(net.address,0));
            }
            reply.setNetworkInterface(nif);reply.setTimeToLive(1);
            synchronized(this){
                if(closed||!cableAllowed())throw new IOException("Local network revoked");
                if(discoveryReply!=null)discoveryReply.close();
                discoveryReply=reply;discovery=listen;
            }
            final MulticastSocket l=listen,r=reply;
            thread("onvif-discovery",()->discover(l));
            thread("onvif-unicast",()->discover(r));
            if(discoverable())announce("Hello");
        }catch(IOException|RuntimeException failed){
            listen.close();if(reply!=null)reply.close();throw failed;
        }
    }
    static String discoveryMessage(String version,String kind,String relates,String id,String device,long instance,int number){
        return discoveryMessage(version,kind,relates,id,device,instance,number,false);
    }
    static String discoveryMessage(String version,String kind,String relates,String id,String device,long instance,int number,boolean alias){
        String addr=D09.equals(version)?"http://www.w3.org/2005/08/addressing":"http://schemas.xmlsoap.org/ws/2004/08/addressing";
        String to=D09.equals(version)?addr+"/anonymous":addr+"/role/anonymous";
        String dpws=D09.equals(version)?OnvifSoap.DPWS_NEW:OnvifSoap.DPWS_OLD;
        boolean probe="ProbeMatches".equals(kind),resolve="ResolveMatches".equals(kind);
        String body="<a:EndpointReference><a:Address>urn:uuid:"+OnvifSoap.esc(id)+"</a:Address></a:EndpointReference>";
        if(!"Bye".equals(kind))body+="<d:Types>dn:NetworkVideoTransmitter tds:Device dp:Device</d:Types><d:Scopes>"+OnvifSoap.scopes(alias)+"</d:Scopes><d:XAddrs>"+OnvifSoap.esc(device)+"</d:XAddrs><d:MetadataVersion>19</d:MetadataVersion>";
        if(probe)body="<d:ProbeMatch>"+body+"</d:ProbeMatch>";else if(resolve)body="<d:ResolveMatch>"+body+"</d:ResolveMatch>";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><s:Envelope xmlns:s=\""+OnvifSoap.SOAP+"\" xmlns:a=\""+addr+"\" xmlns:d=\""+version+"\" xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\" xmlns:tds=\""+OnvifSoap.DEVICE+"\" xmlns:dp=\""+dpws+"\"><s:Header><a:Action s:mustUnderstand=\"1\">"+version+"/"+kind+"</a:Action><a:MessageID>urn:uuid:"+UUID.randomUUID()+"</a:MessageID>"+(relates==null?"":"<a:RelatesTo>"+OnvifSoap.esc(relates)+"</a:RelatesTo>")+"<a:To s:mustUnderstand=\"1\">"+(probe||resolve?to:(D09.equals(version)?"urn:docs-oasis-open-org:ws-dd:ns:discovery:2009:01":"urn:schemas-xmlsoap-org:ws:2005:04:discovery"))+"</a:To><d:AppSequence s:mustUnderstand=\"1\" InstanceId=\""+instance+"\" MessageNumber=\""+number+"\"/></s:Header><s:Body><d:"+kind+">"+body+"</d:"+kind+"></s:Body></s:Envelope>";
    }
    private final Object discoverySendLock=new Object();
    private void announce(String kind){
        synchronized(discoverySendLock){
        if(discoveryReply==null||discoveryReply.isClosed()||!cableAllowed())return;
        for(String version:new String[]{D05,D09})try{
            byte[] data=discoveryMessage(version,kind,null,id,soap.device,instance,messageNumber.incrementAndGet(),soap.alias).getBytes(StandardCharsets.UTF_8);
            discoveryReply.send(new DatagramPacket(data,data.length,group,DISCOVERY_PORT));
        }catch(Exception ignored){}
        }
    }
    static boolean scopeMatches(String scopes,String requested){
        for(String s:scopes.split(" "))if(s.equals(requested)||s.startsWith(requested.endsWith("/")?requested:requested+"/"))return true;
        return false;
    }
    static String discoveryResponse(byte[] request,String id,String device,long instance,int number,boolean alias)throws Exception{
        Document d=OnvifSoap.parse(request);
        Element op=OnvifSoap.operation(d);
        String kind=op.getLocalName(),version=op.getNamespaceURI();
        if(!D05.equals(version)&&!D09.equals(version))return null;
        String message=OnvifSoap.value(d.getDocumentElement(),"MessageID");
        if(message.isEmpty()||message.length()>200)return null;
        if("Probe".equals(kind)){
            String types=OnvifSoap.value(op,"Types");
            for(String type:types.split("\\s+")){
                if(type.isEmpty())continue;
                String local=type.substring(type.lastIndexOf(':')+1);
                if(!"NetworkVideoTransmitter".equals(local)&&!"Device".equals(local))return null;
            }
            for(String scope:OnvifSoap.value(op,"Scopes").split("\\s+"))if(!scope.isEmpty()&&!scopeMatches(OnvifSoap.scopes(alias),scope))return null;
            return discoveryMessage(version,"ProbeMatches",message,id,device,instance,number,alias);
        }
        if("Resolve".equals(kind)&&("urn:uuid:"+id).equals(OnvifSoap.value(op,"Address")))return discoveryMessage(version,"ResolveMatches",message,id,device,instance,number,alias);
        return null;
    }
    private void discover(DatagramSocket receiver){
        byte[] buffer=new byte[16000];
        while(!closed){
            try{
                DatagramPacket p=new DatagramPacket(buffer,buffer.length);receiver.receive(p);
                if(!cableAllowed()||!discoverable()||!net.allows(p.getAddress())||p.getAddress().equals(net.address)||p.getLength()==buffer.length)continue;
                synchronized(discoverySendLock){
                String result=discoveryResponse(Arrays.copyOfRange(p.getData(),p.getOffset(),p.getOffset()+p.getLength()),id,soap.device,instance,messageNumber.incrementAndGet(),soap.alias);
                if(result==null)continue;
                probeRequests.incrementAndGet();
                byte[] response=result.getBytes(StandardCharsets.UTF_8);
                // Reply only to the local requesting IP, not supplied XML addresses.
                if(!closed&&cableAllowed()&&net.allows(p.getAddress())){
                    MulticastSocket reply=discoveryReply;
                    if(reply==null||reply.isClosed())continue;
                    DatagramPacket answer=new DatagramPacket(response,response.length,p.getAddress(),p.getPort());
                    reply.send(answer);probeReplies.incrementAndGet();note("WS-Discovery yanıtlandı");
                    // SOAP-over-UDP may lose the first datagram. Retransmit the
                    // identical message (same MessageID/AppSequence), not a new identity.
                    Thread.sleep(60);
                    if(!closed&&cableAllowed()&&net.allows(p.getAddress()))reply.send(answer);
                }
                }
            }catch(Exception ignored){if(closed||receiver.isClosed())break;}
        }
    }
    private void accept(ServerSocket server,boolean isRtsp){
        while(!closed){
            try{
                Socket s=server.accept();
                if(!cableAllowed()||!net.allows(s.getInetAddress())||closed){s.close();continue;}
                synchronized(sockets){if(closed){s.close();break;}sockets.add(s);}
                try{pool.execute(()->{try(Socket conn=s){conn.setTcpNoDelay(true);if(isRtsp){rtspRequests.incrementAndGet();rtspSockets.add(s);note("RTSP TCP bağlantısı açıldı");handleRtsp(conn);}else {note("HTTP TCP bağlantısı açıldı");handleHttp(conn);}}catch(EOFException|SocketTimeoutException ignored){}catch(Exception e){if(!closed)note((isRtsp?"RTSP":"HTTP")+" bağlantısı kesildi: "+e.getClass().getSimpleName());}finally{rtspSockets.remove(s);sockets.remove(s);}});}
                catch(RejectedExecutionException e){sockets.remove(s);s.close();}
            }catch(IOException e){if(!closed)close();}
        }
    }
    private static String line(InputStream in,int max)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        for(int i=0;i<max;i++){int c=in.read();if(c<0)throw new EOFException();if(c=='\n')return b.toString("US-ASCII").replace("\r","");b.write(c);}
        throw new IOException("Long request");
    }
    private static byte[] read(InputStream in,int len)throws IOException{
        if(len<0||len>MAX_BODY)throw new IOException("Body length");
        byte[] bytes=new byte[len];int off=0;
        while(off<len){int n=in.read(bytes,off,len-off);if(n<0)throw new EOFException();off+=n;}return bytes;
    }
    static class Request {
        String method,target,version;
        Map<String,String> headers=new HashMap<>();
        byte[] body;
        static Request readRequest(InputStream in,boolean rtsp)throws IOException{return readRequest(in,rtsp,null);}
        static Request readRequest(InputStream in,boolean rtsp,OutputStream interim)throws IOException{
            if(rtsp){
                in.mark(1);int first=in.read();if(first<0)throw new EOFException();
                while(first=='$'){if(in.read()<0)throw new EOFException();int x=in.read(),y=in.read();if(x<0||y<0)throw new EOFException();read(in,(x<<8)|y);in.mark(1);first=in.read();if(first<0)throw new EOFException();}in.reset();
            }
            String[] f=line(in,4096).split(" ");if(f.length!=3)throw new IOException("Request format");
            Request r=new Request();r.method=f[0];r.target=f[1];r.version=f[2];
            if(rtsp?!r.version.equals("RTSP/1.0"):!r.version.equals("HTTP/1.1")&&!r.version.equals("HTTP/1.0"))throw new IOException("Protocol");
            int total=0;while(true){String h=line(in,4096);total+=h.length();if(h.isEmpty())break;if(total>16384)throw new IOException("Headers too long");
                int i=h.indexOf(':');if(i<=0)throw new IOException("Header");String n=h.substring(0,i).trim().toLowerCase(Locale.US);if(r.headers.put(n,h.substring(i+1).trim())!=null&&(n.equals("host")||n.equals("content-length")||n.equals("authorization")||n.equals("transfer-encoding")))throw new IOException("Duplicate header");
            }
            String transfer=r.headers.get("transfer-encoding"),length=r.headers.get("content-length");
            int bytes=length==null?0:Integer.parseInt(length);
            if(bytes<0||bytes>MAX_BODY)throw new IOException("Body length");
            if(transfer!=null&&(rtsp||!transfer.equalsIgnoreCase("chunked")||length!=null))throw new IOException("Unsupported transfer");
            // WinHTTP/HTTP/1.1 may wait for the interim response before sending a SOAP body.
            if(!rtsp&&interim!=null&&"100-continue".equalsIgnoreCase(r.h("expect"))&&(bytes>0||transfer!=null)){ascii(interim,"HTTP/1.1 100 Continue\r\n\r\n");interim.flush();}
            if(transfer!=null){
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                while(true){String l=line(in,128).split(";",2)[0];int n=Integer.parseInt(l.trim(),16);if(n<0||n>MAX_BODY-out.size())throw new IOException("Chunk too large");
                    if(n==0){int trailers=0;while(true){String trailer=line(in,4096);if(trailer.isEmpty())break;if((trailers+=trailer.length())>16384)throw new IOException("Trailers too long");}break;}
                    out.write(read(in,n));if(!line(in,8).isEmpty())throw new IOException("Chunk terminator");}
                r.body=out.toByteArray();
            }else r.body=read(in,bytes);
            return r;
        }
        String h(String name){return headers.get(name);}
        boolean keepAlive(){return "HTTP/1.1".equals(version)?"close".equalsIgnoreCase(h("connection"))==false:"keep-alive".equalsIgnoreCase(h("connection"));}
    }
    private static void ascii(OutputStream out,String str)throws IOException{out.write(str.getBytes(StandardCharsets.US_ASCII));}
    private static void httpReply(OutputStream out,String status,String extra,String body,boolean keep)throws IOException{
        byte[] data=body.getBytes(StandardCharsets.UTF_8);
        ascii(out,"HTTP/1.1 "+status+"\r\nContent-Type: application/soap+xml; charset=utf-8\r\n"+extra+"Content-Length: "+data.length+"\r\nCache-Control: no-store\r\nConnection: "+(keep?"keep-alive":"close")+"\r\n\r\n");out.write(data);out.flush();
    }
    private synchronized boolean locked(InetAddress peer){
        Failures f=authFailures.get(peer);if(f==null)return false;
        if(System.nanoTime()-f.last>30_000_000_000L){authFailures.remove(peer);return false;}return f.count>=15;
    }
    private synchronized void failure(InetAddress peer){
        Failures f=authFailures.get(peer);if(f==null){f=new Failures();authFailures.put(peer,f);}f.count++;f.last=System.nanoTime();
        while(authFailures.size()>128)authFailures.remove(authFailures.keySet().iterator().next());
    }
    private synchronized void success(InetAddress peer){authFailures.remove(peer);}
    // Opening the foreground camera on a verified cable grants one authenticated peer,
    // without requiring another tap on the phone after Windows remembers the password.
    synchronized void armAutomaticPairing(){
        if(closed||approvedPeer!=null)return;
        authenticationStatus="Henüz hesap doğrulanmadı";lastPairingFailure="";automaticPair=true;detail="Doğrulanmış yerel bilgisayar bekleniyor";
    }
    synchronized boolean automaticPairing(){return automaticPair&&!closed&&approvedPeer==null;}
    // The user opens a short window on the phone to replace a paired computer.
    synchronized void armPairing(){
        if(closed)return;
        if(pending!=null){pending.finish(false);pending=null;}
        approvedPeer=null;automaticPair=false;trust.clear();authenticationStatus="Henüz hesap doğrulanmadı";lastPairingFailure="";soap.pruneIncompleteProfiles();pairUntil=System.nanoTime()+120_000_000_000L;authFailures.clear();
        detail="2 dakika: doğru hesapla Windows eşleştirmesi bekleniyor";note("Telefon eşleştirme izni açıldı");
        synchronized(rtspSockets){for(Socket socket:rtspSockets)try{socket.close();}catch(IOException ignored){}}
    }
    synchronized int pairingSeconds(){return pairUntil==0?0:(int)Math.max(0,(pairUntil-System.nanoTime()+999_999_999L)/1_000_000_000L);}
    private boolean pair(InetAddress peer)throws InterruptedException{
        PairRequest request;boolean first=false;
        synchronized(this){
            if(closed||!cableAllowed()||!net.allows(peer))return false;
            if(peer.equals(approvedPeer))return true;
            if(approvedPeer!=null){detail="Başka bilgisayar kayıtlı. Yeni eşleştirme izni açın.";lastPairingFailure=detail;return false;}
            if(automaticPair||pairingSeconds()>0){
                pairUntil=0;automaticPair=false;approvedPeer=peer;trust.save(peer.getHostAddress());
                detail="Hesap doğrulandı; bilgisayar eşleşti: "+peer.getHostAddress();note("Kimlik doğrulandı ve telefon eşleştirme izni kullanıldı");return true;
            }
            if(pending!=null){if(!pending.peer.equals(peer))return false;request=pending;}
            else{request=new PairRequest(peer);pending=request;first=true;detail="Hesap doğru; telefonda bağlantı onayı bekleniyor";}
        }
        // Concurrent Windows SOAP requests from the same peer share a single decision.
        boolean yes=false;
        try{if(first)prompt.request(request);yes=request.await();}
        finally{
            synchronized(this){if(pending==request){pending=null;if(yes&&!closed){approvedPeer=peer;trust.save(peer.getHostAddress());detail="Bilgisayar onaylandı: "+peer.getHostAddress();note("Kimlik doğrulandı ve telefon bağlantıyı onayladı");}else{detail="Telefon onayı verilmedi / süre doldu";lastPairingFailure=detail;}}}
        }
        return !closed&&peer.equals(approvedPeer);
    }
    private OutputStream guarded(OutputStream raw){
        return new FilterOutputStream(raw){
            private void ensure()throws IOException{if(closed||!cableAllowed())throw new IOException("Local network revoked");}
            @Override public void write(int b)throws IOException{ensure();out.write(b);}
            @Override public void write(byte[] b,int offset,int length)throws IOException{ensure();out.write(b,offset,length);}
            @Override public void flush()throws IOException{ensure();out.flush();}
        };
    }
    private void handleHttp(Socket socket)throws Exception{
        socket.setSoTimeout(10000);
        BufferedInputStream in=new BufferedInputStream(socket.getInputStream());
        OutputStream out=new BufferedOutputStream(guarded(socket.getOutputStream()));
        for(int i=0;i<64&&!closed;i++){
            Request req;
            try{req=Request.readRequest(in,false,out);}catch(EOFException end){return;}
            boolean keep=req.keepAlive()&&i<63;
            handleHttpRequest(socket,req,out,keep);
            if(!keep)return;
        }
    }
    private void challenge(OutputStream out,boolean keep)throws IOException{challenge(out,keep,false);}
    private void challenge(OutputStream out,boolean keep,boolean stale)throws IOException{
        httpReply(out,"401 Unauthorized","WWW-Authenticate: "+httpAuth.challenge(stale)+"\r\n","",keep);
    }
    private void handleHttpRequest(Socket socket,Request req,OutputStream out,boolean keep)throws Exception{
        String expected=net.address.getHostAddress()+":"+http.getLocalPort(), origin=req.h("origin");
        String host=req.h("host"),localOrigin="http://"+expected;
        boolean localHost=expected.equals(host)||net.address.getHostAddress().equals(host)||("HTTP/1.0".equals(req.version)&&host==null);
        if(!localHost||(origin!=null&&!origin.equals(localOrigin))||"cross-site".equalsIgnoreCase(req.h("sec-fetch-site"))){
            detail="HTTP yerel adres denetimi reddedildi";note("HTTP 403 yerel adres denetimi");
            httpReply(out,"403 Forbidden","",OnvifSoap.fault("Local requests only"),keep);return;
        }
        String path=req.target.startsWith(localOrigin+"/")?req.target.substring(localOrigin.length()):req.target;
        // No credentials, camera frames, or pairing grant are exposed by this
        // local reachability check. Host/origin and cable/subnet guards precede it.
        if("/local-check".equals(path)&&"GET".equals(req.method)){
            checkRequests.incrementAndGet();
            byte[] message=("Cep-WebCam: Local connection OK\n"
                +"WS-Discovery responses: "+probeReplies.get()+"\n"
                +"WSD metadata responses: "+wsdDescriptions.get()+"\n"
                +"ONVIF requests: "+onvifRequests.get()+"\n"
                +"Authenticated SOAP requests: "+authenticatedControls.get()+"\n"
                +"Account: "+authenticationStatus+"\n"
                +"SOAP: "+lastControlStatus+"\n"
                +"RTSP connections: "+rtspRequests.get()+"\n").getBytes(StandardCharsets.UTF_8);
            ascii(out,"HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: "+message.length+"\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: "+(keep?"keep-alive":"close")+"\r\n\r\n");
            out.write(message);out.flush();return;
        }
        if("/onvif/snapshot".equals(path)&&"GET".equals(req.method)){
            String auth=req.h("authorization");
            if(locked(socket.getInetAddress())){note("Snapshot 429");httpReply(out,"429 Too Many Requests","Retry-After: 30\r\n","",keep);return;}
            if(!httpAuth.verify(auth,req.method,req.target,localOrigin)){
                boolean stale=httpAuth.stale(auth,req.method,req.target,localOrigin);if(auth!=null&&!stale)failure(socket.getInetAddress());note("Snapshot 401");challenge(out,keep,stale);return;
            }
            success(socket.getInetAddress());authSuccess();
            if(!pair(socket.getInetAddress())){note("Snapshot 403");httpReply(out,"403 Forbidden","","",keep);return;}
            byte[] jpg=snapshot;if(jpg==null||System.nanoTime()-snapshotTime>5_000_000_000L){note("Snapshot 503");httpReply(out,"503 Service Unavailable","","",keep);return;}
            ascii(out,"HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: "+jpg.length+"\r\nCache-Control: no-store\r\nConnection: "+(keep?"keep-alive":"close")+"\r\n\r\n");out.write(jpg);out.flush();note("Snapshot 200");return;
        }
        boolean controlPath="/onvif/device_service".equals(path)||"/onvif/media_service".equals(path);
        if(controlPath){onvifRequests.incrementAndGet();lastControlStatus="HTTP isteği alındı";}
        if(controlPath&&("GET".equals(req.method)||"HEAD".equals(req.method))){
            String auth=req.h("authorization");InetAddress peer=socket.getInetAddress();
            if(locked(peer)){note("ONVIF HTTP kontrol 429");httpReply(out,"429 Too Many Requests","Retry-After: 30\r\n","",keep);return;}
            if(!httpAuth.verify(auth,req.method,req.target,localOrigin)){
                boolean stale=httpAuth.stale(auth,req.method,req.target,localOrigin);if(auth!=null&&!stale){failure(peer);authFailure(httpAuth.failureReason(auth,req.method,req.target,localOrigin));}note("ONVIF HTTP kontrol 401");challenge(out,keep,stale);return;
            }
            success(peer);authSuccess();note("ONVIF HTTP kontrol 200 (yalnızca kimlik doğrulama)");
            // No metadata, video, credential or privilege grant on an HTTP probe.
            httpReply(out,"200 OK","","",keep);return;
        }
        if(!"POST".equals(req.method)||!controlPath){
            note("HTTP 404 servis yolu");httpReply(out,"404 Not Found","",OnvifSoap.fault("ONVIF endpoint only"),keep);return;
        }
        if(req.body.length==0){
            InetAddress peer=socket.getInetAddress();String auth=req.h("authorization");
            if(locked(peer)){httpReply(out,"429 Too Many Requests","Retry-After: 30\r\n","",keep);return;}
            if(!httpAuth.verify(auth,req.method,req.target,localOrigin)){
                boolean stale=httpAuth.stale(auth,req.method,req.target,localOrigin);
                if(auth!=null&&!stale){failure(peer);authFailure(httpAuth.failureReason(auth,req.method,req.target,localOrigin));}
                challenge(out,keep,stale);return;
            }
            success(peer);authSuccess();
            // Authentication alone does not authorize any media or configuration operation.
            httpReply(out,"400 Bad Request","",OnvifSoap.fault("SOAP body required"),keep);return;
        }
        Element op;Document document;
        try{document=OnvifSoap.parse(req.body);
            if(path.endsWith("device_service")&&discoverable()&&(OnvifSoap.first(document.getDocumentElement(),"Probe")!=null||OnvifSoap.first(document.getDocumentElement(),"Resolve")!=null)){
                String directed;
                synchronized(discoverySendLock){directed=discoveryResponse(req.body,id,soap.device,instance,messageNumber.incrementAndGet(),soap.alias);}
                if(directed!=null){probeRequests.incrementAndGet();probeReplies.incrementAndGet();httpReply(out,"200 OK","",directed,keep);return;}
            }
            String description=path.endsWith("device_service")?soap.metadata(document):null;if(description!=null){httpReply(out,"200 OK","",description,keep);wsdDescriptions.incrementAndGet();lastControlStatus="WSD cihaz bilgisi 200";note("WSD Get 200");return;}op=OnvifSoap.operation(document);}
        catch(Exception e){lastControlStatus="SOAP biçim hatası 400";detail="ONVIF SOAP isteği okunamadı";note("ONVIF 400 SOAP ayrıştırma");httpReply(out,"400 Bad Request","",OnvifSoap.fault("Invalid SOAP"),keep);return;}
        String name=op.getLocalName(),safeName=name.matches("[A-Za-z0-9]{1,80}")?name:"ONVIF";
        String ns=op.getNamespaceURI();note("ONVIF "+safeName+" isteği");
        if(!((path.endsWith("device_service")&&OnvifSoap.DEVICE.equals(ns))||(path.endsWith("media_service")&&OnvifSoap.MEDIA.equals(ns)))){
            lastControlStatus="SOAP servis hatası 400";detail="ONVIF yanlış servis";note("ONVIF 400 yanlış servis");httpReply(out,"400 Bad Request","",OnvifSoap.fault("Wrong service"),keep);return;
        }
        // Read-only discovery metadata may be read without credentials, but media/configuration always require auth.
        boolean metadata=(OnvifSoap.DEVICE.equals(ns)&&Arrays.asList("GetSystemDateAndTime","GetCapabilities","GetServiceCapabilities","GetServices","GetEndpointReference","GetHostname","GetScopes","GetDiscoveryMode").contains(name))||(OnvifSoap.MEDIA.equals(ns)&&"GetServiceCapabilities".equals(name));
        String authorization=req.h("authorization");
        if(locked(socket.getInetAddress())&&!metadata){detail="Çok fazla hatalı kimlik doğrulama; 30 sn bekleyin";httpReply(out,"429 Too Many Requests","Retry-After: 30\r\n",OnvifSoap.fault("Try again later"),keep);return;}
        boolean digest=false;
        if(authorization!=null){
            digest=httpAuth.verify(authorization,req.method,req.target,localOrigin);
            if(!digest){boolean stale=httpAuth.stale(authorization,req.method,req.target,localOrigin);if(!stale){failure(socket.getInetAddress());authFailure(httpAuth.failureReason(authorization,req.method,req.target,localOrigin));}detail=stale?"Windows oturum doğrulaması yenileniyor":"HTTP Digest doğrulanamadı ("+safeName+"). Hesap / Windows önbelleğini kontrol edin.";lastControlStatus=stale?"Digest oturum yenileme 401":"Digest doğrulaması reddedildi 401";note("ONVIF "+safeName+" 401 Digest");challenge(out,keep,stale);return;}
        }
        int ws=digest?WsUsernameToken.ABSENT:wsAuth.verify(document);
        if(ws==WsUsernameToken.INVALID){
            failure(socket.getInetAddress());authFailure("WS-Security kullanıcı/parola veya saat uyuşmazlığı");detail="WS-Security doğrulanamadı ("+safeName+"). Hesap veya tarih/saat kontrol edin.";
            lastControlStatus="WS-Security doğrulaması reddedildi 400";note("ONVIF "+safeName+" 400 WS-Security");httpReply(out,"400 Bad Request","",OnvifSoap.fault("Not authorized","NotAuthorized"),keep);return;
        }
        if(!metadata){
            if(!digest&&ws!=WsUsernameToken.VALID){detail="Windows hesap doğrulaması bekleniyor ("+safeName+")";lastControlStatus="Hesap doğrulaması istendi 401";note("ONVIF "+safeName+" 401");challenge(out,keep);return;}
            success(socket.getInetAddress());authSuccess();
            if(!pair(socket.getInetAddress())){lastControlStatus="Telefon eşleşme izni reddedildi 403";note("ONVIF "+safeName+" 403");httpReply(out,"403 Forbidden","",OnvifSoap.fault("Approve the connection on the phone","NotAuthorized"),keep);return;}
        }
        try{
            String response=soap.response(op);
            if(OnvifSoap.MEDIA.equals(ns)&&"SetSynchronizationPoint".equals(name))keyRequested.set(true);
            response=OnvifSoap.addressResponse(document,response,ns+"/"+name+"Response");
            httpReply(out,"200 OK","",response,keep);lastControlStatus=metadata?"ONVIF keşif sorgusu 200":"ONVIF yetkili sorgu 200";if(!metadata)authenticatedControls.incrementAndGet();note("ONVIF "+safeName+" 200");
            if(!metadata){detail=(digest?"HTTP Digest":"WS-Security")+" başarılı · "+safeName;authSuccess();}
        }
        catch(IOException e){lastControlStatus="ONVIF işlem desteklenmedi 500";detail="ONVIF işlem reddedildi: "+safeName;lastPairingFailure=detail;note("ONVIF "+safeName+" 500");httpReply(out,"500 Internal Server Error","",OnvifSoap.addressResponse(document,OnvifSoap.fault(e.getMessage(),"ActionNotSupported"),"http://www.w3.org/2005/08/addressing/fault"),keep);}
    }
    static final Pattern PORTS=Pattern.compile("(?:^|;)\\s*client_port=([0-9]{1,5})(?:-([0-9]{1,5}))?(?:;|$)",Pattern.CASE_INSENSITIVE);
    static final Pattern CHANNELS=Pattern.compile("(?:^|;)\\s*interleaved=([0-9]{1,3})-([0-9]{1,3})(?:;|$)",Pattern.CASE_INSENSITIVE);
    static final class FrameReplaced extends IOException {}
    final class RtpSession implements Closeable {
        final Socket control;final OutputStream out;final InetAddress peer;
        final int ssrc=new SecureRandom().nextInt(),tsBase=new SecureRandom().nextInt();
        final String token=UUID.randomUUID().toString().replace("-","");
        int sequence=new SecureRandom().nextInt(65536);
        int channel=0,rtcpChannel=1;
        DatagramSocket rtpSocket,rtcpSocket;
        final boolean tcp,avc; final String uri;
        int rtpPort,rtcpPort;
        volatile boolean playing,dead;
        volatile Thread sender;
        volatile long sendingSince,sentDuration,lastCompleted;
        RtpSession(Socket control,OutputStream out,String transport,String uri,boolean avc)throws IOException{
            this.control=control;this.out=out;this.peer=control.getInetAddress();this.avc=avc;this.uri=uri;
            if(transport==null||!transport.toLowerCase(Locale.US).contains("unicast")||transport.toLowerCase(Locale.US).contains("multicast"))throw new IOException("Unicast required");
            for(String field:transport.split(";"))if(field.trim().toLowerCase(Locale.US).startsWith("destination=")&&!peer.getHostAddress().equals(field.trim().substring("destination=".length())))throw new IOException("Destination must be approved peer");
            tcp=transport.toUpperCase(Locale.US).startsWith("RTP/AVP/TCP");
            if(tcp){
                control.setSendBufferSize(65536);
                Matcher m=CHANNELS.matcher(transport);if(!m.find())throw new IOException("TCP channels");channel=Integer.parseInt(m.group(1));rtcpChannel=Integer.parseInt(m.group(2));if(channel>254||rtcpChannel!=channel+1)throw new IOException("TCP channels");
            }else{
                if(!transport.toUpperCase(Locale.US).startsWith("RTP/AVP"))throw new IOException("RTP/AVP required");
                Matcher m=PORTS.matcher(transport);if(!m.find())throw new IOException("UDP ports");
                int client=Integer.parseInt(m.group(1)),client2=m.group(2)==null?client+1:Integer.parseInt(m.group(2));
                if(client<1024||client>65535||client2<1024||client2>65535||client==client2)throw new IOException("UDP ports");
                for(int i=0;i<40;i++){
                    int port=20000+2*new SecureRandom().nextInt(20000);
                    try{rtpSocket=net.datagram(port);rtcpSocket=net.datagram(port+1);break;}
                    catch(IOException e){if(rtpSocket!=null)rtpSocket.close();if(rtcpSocket!=null)rtcpSocket.close();rtpSocket=rtcpSocket=null;}
                }
                if(rtpSocket==null||rtcpSocket==null)throw new IOException("UDP pair unavailable");
                rtpPort=client;rtcpPort=client2;
                // Unconnected UDP avoids an ICMP port-unreachable race while Windows opens its receiver. Destination is still the authenticated peer only.
            }
        }
        String transport(){
            if(tcp)return "RTP/AVP/TCP;unicast;interleaved="+channel+"-"+rtcpChannel;
            return "RTP/AVP;unicast;client_port="+rtpPort+"-"+rtcpPort+";destination="+peer.getHostAddress()+";source="+net.address.getHostAddress()+";server_port="+rtpSocket.getLocalPort()+"-"+rtcpSocket.getLocalPort()+";ssrc="+String.format(Locale.US,"%08X",ssrc);
        }
        void send(byte[] data,int length,boolean rtcp)throws IOException{
            if(!playing||dead||closed||!cableAllowed()||!peer.equals(approvedPeer))throw new IOException("Revoked");
            if(tcp){synchronized(out){out.write('$');out.write(rtcp?rtcpChannel:channel);out.write(length>>8);out.write(length);out.write(data,0,length);
                // Flush at the RTP marker (end of picture), not every fragment.
                if(rtcp||(data[1]&128)!=0)out.flush();}}
            else{DatagramSocket s=rtcp?rtcpSocket:rtpSocket;s.send(new DatagramPacket(data,length,peer,rtcp?rtcpPort:rtpPort));}
        }
        void play(){
            if(dead||playing)return;playing=true;if(avc)keyRequested.set(true);
            if(sender!=null)return;
            sender=new Thread(this::stream,"onvif-rtp");sender.setDaemon(true);sender.start();
            if(!tcp)thread("onvif-rtcp",this::receiveReports);
        }
        void receiveReports(){
            byte[] bytes=new byte[2048];boolean reported=false;
            try{
                rtcpSocket.setSoTimeout(1000);
                while(!dead&&!closed&&peer.equals(approvedPeer)){
                    DatagramPacket packet=new DatagramPacket(bytes,bytes.length);
                    try{rtcpSocket.receive(packet);}catch(SocketTimeoutException e){continue;}
                    if(!peer.equals(packet.getAddress())||packet.getPort()!=rtcpPort)continue;
                    if(validReceiverReport(bytes,packet.getLength(),ssrc)){
                        receiverReports.incrementAndGet();if(!reported){reported=true;note("RTCP: bilgisayar RTP alıcı raporu gönderdi");}
                    }
                }
            }catch(IOException ignored){}
        }
        void stream(){
            activeRtp.add(this);viewers.incrementAndGet();long last=-1,lastEpoch=-1,firstPts=-1,firstNano=0,lastReport=0;int packets=0,octets=0;
            try{
                while(!dead&&!closed&&peer.equals(approvedPeer)){
                    RtpJpeg jpeg=null;RtpAvc unit=null;long epoch,jpegTime=0;
                    synchronized(frameLock){
                        while(!dead&&!closed){
                            if(avc&&!soap.avc){dead=true;try{control.close();}catch(IOException ignored){}break;}
                            epoch=captureEpoch;
                            if(epoch!=lastEpoch){last=-1;lastEpoch=epoch;}
                            if(!playing){frameLock.wait(250);continue;}
                            if(avc){
                                if(!avcQueue.isEmpty()){
                                    long oldest=avcQueue.peekFirst().number;
                                    if(last<0||last+1<oldest){
                                        // Join at the newest IDR, not an undecodable P-frame.
                                        AvcSlot key=null;for(AvcSlot slot:avcQueue)if(slot.frame.key)key=slot;
                                        if(key!=null){unit=key.frame;last=key.number;break;}
                                        keyRequested.set(true);
                                    }else for(AvcSlot slot:avcQueue)if(slot.number>last){unit=slot.frame;last=slot.number;break;}
                                    if(unit!=null)break;
                                }
                            }else if(frame!=null&&last!=generation){jpeg=frame;jpegTime=frameCapturedAt;last=generation;break;}
                            frameLock.wait(250);
                        }
                        if(dead||closed)break;epoch=lastEpoch;
                    }
                    if(!playing)continue;
                    if(firstNano==0)firstNano=jpeg!=null?jpegTime:System.nanoTime();
                    final int ts;
                    if(unit!=null){if(firstPts<0)firstPts=unit.ptsUs;ts=tsBase+(int)((unit.ptsUs-firstPts)*90/1000);}
                    else ts=tsBase+(int)((jpegTime-firstNano)*9/100000);
                    final int[] counts={0,0};final long frameEpoch=epoch,sendStarted=System.nanoTime();sendingSince=sendStarted;
                    RtpJpeg.Sink sink=(packet,length)->{
                        if(frameEpoch!=captureEpoch)throw new FrameReplaced();
                        send(packet,length,false);counts[0]++;counts[1]+=length-12;
                        // Gentle UDP-only micro-pacing limits bursts without a millisecond sleep per group.
                        if(!tcp&&!avc&&counts[0]%12==0)java.util.concurrent.locks.LockSupport.parkNanos(350_000L);
                    };
                    try{sequence=unit!=null?unit.send(sequence,ts,ssrc,sink):jpeg.send(sequence,ts,ssrc,sink);}
                    catch(FrameReplaced changed){sequence=(sequence+counts[0])&65535;continue;}
                    finally{sendingSince=0;}
                    packets+=counts[0];octets+=counts[1];if(packets==counts[0])note((avc?"H264":"MJPEG")+" ilk RTP karesi gönderildi");networkFrames++;networkPackets+=counts[0];lastCompleted=System.nanoTime();sentDuration=lastCompleted-sendStarted;lastNetworkFrame=lastCompleted;streamDetail="Canlı video UDP/TCP gönderiliyor";
                    long now=System.currentTimeMillis();
                    if(now-lastReport>=3000){lastReport=now;int reportTs=unit!=null?ts:ts+(int)((System.nanoTime()-jpegTime)*9/100000);byte[] sr=senderReport(now,reportTs,ssrc,packets,octets);send(sr,sr.length,true);}
                }
            }catch(Exception e){if(!dead&&!closed){streamDetail="RTP aktarımı kesildi ("+e.getClass().getSimpleName()+")";note(streamDetail);}}finally{sendingSince=0;activeRtp.remove(this);viewers.decrementAndGet();close();}
        }
        @Override public void close(){dead=true;playing=false;if(rtpSocket!=null)rtpSocket.close();if(rtcpSocket!=null)rtcpSocket.close();synchronized(frameLock){frameLock.notifyAll();}}
    }
    static boolean validReceiverReport(byte[] bytes,int length,int expectedSsrc){
        for(int p=0;p+4<=length;){
            int version=(bytes[p]&255)>>>6,count=bytes[p]&31,type=bytes[p+1]&255;
            int n=(RtpJpeg.u16(bytes,p+2)+1)*4;
            if(version!=2||n<4||p+n>length)return false;
            if(type==201&&count>0&&n>=8+count*24){
                for(int i=0;i<count;i++){int pos=p+8+i*24;int src=((bytes[pos]&255)<<24)|((bytes[pos+1]&255)<<16)|((bytes[pos+2]&255)<<8)|(bytes[pos+3]&255);if(src==expectedSsrc)return true;}
            }
            p+=n;
        }
        return false;
    }
    static byte[] senderReport(long now,int ts,int ssrc,int packets,int octets){
        byte[] cname="Cep-WebCam".getBytes(StandardCharsets.US_ASCII);int sdesSize=(4+4+2+cname.length+1+3)&~3;
        byte[] sr=new byte[28+sdesSize];sr[0]=(byte)0x80;sr[1]=(byte)200;RtpJpeg.put16(sr,2,6);RtpJpeg.put32(sr,4,ssrc);
        RtpJpeg.put32(sr,8,(int)(now/1000+2208988800L));RtpJpeg.put32(sr,12,(int)((now%1000)*4294967296L/1000));
        RtpJpeg.put32(sr,16,ts);RtpJpeg.put32(sr,20,packets);RtpJpeg.put32(sr,24,octets);
        int p=28;sr[p]=(byte)0x81;sr[p+1]=(byte)202;RtpJpeg.put16(sr,p+2,sdesSize/4-1);RtpJpeg.put32(sr,p+4,ssrc);sr[p+8]=1;sr[p+9]=(byte)cname.length;System.arraycopy(cname,0,sr,p+10,cname.length);
        return sr;
    }
    private static void rtspReply(OutputStream out,String status,String cseq,String extra,String body)throws IOException{
        byte[] data=body.getBytes(StandardCharsets.UTF_8);
        synchronized(out){ascii(out,"RTSP/1.0 "+status+"\r\nCSeq: "+cseq+"\r\n"+extra+"Content-Length: "+data.length+"\r\n\r\n");out.write(data);out.flush();}
    }
    private void handleRtsp(Socket socket)throws Exception{
        socket.setSoTimeout(65000);
        BufferedInputStream in=new BufferedInputStream(socket.getInputStream());OutputStream out=new BufferedOutputStream(guarded(socket.getOutputStream()));
        DigestAuth auth=rtspAuth;boolean authenticated=false;RtpSession session=null;
        try{
            while(!closed){
                Request req=Request.readRequest(in,true);
                String cseq=req.h("cseq");if(cseq==null||!cseq.matches("[0-9]{1,10}"))throw new IOException("CSeq");
                String method=req.method.matches("[A-Z_]{1,32}")?req.method:"UNKNOWN";
                note("RTSP "+method+" isteği");
                String root=streamRoot(req.target);
                if(root==null&&!req.target.equals("*")){
                    note("RTSP "+method+" 404");rtspReply(out,"404 Not Found",cseq,"","");continue;
                }
                if(root==null)root=soap.rtsp;
                boolean requestedAvc=root.equals(soap.avcUri)||(root.equals(soap.rtsp)&&soap.avc);
                if(req.method.equals("OPTIONS")){note("RTSP OPTIONS 200");rtspReply(out,"200 OK",cseq,"Public: OPTIONS, DESCRIBE, SETUP, PLAY, PAUSE, TEARDOWN, GET_PARAMETER, SET_PARAMETER\r\n","");continue;}
                if(!authenticated){
                    if(locked(socket.getInetAddress())){rtspReply(out,"403 Forbidden",cseq,"","");continue;}
                    if(!auth.verify(req.h("authorization"),req.method,req.target,"rtsp://"+net.address.getHostAddress()+":"+rtsp.getLocalPort())){
                        boolean stale=auth.stale(req.h("authorization"),req.method,req.target,"rtsp://"+net.address.getHostAddress()+":"+rtsp.getLocalPort());if(req.h("authorization")!=null&&!stale){failure(socket.getInetAddress());detail="RTSP Digest doğrulanamadı";streamDetail="RTSP hesap doğrulanamadı";}
                        note("RTSP "+method+" 401");rtspReply(out,"401 Unauthorized",cseq,"WWW-Authenticate: "+auth.challenge(stale)+"\r\n","");continue;
                    }
                    success(socket.getInetAddress());authenticated=pair(socket.getInetAddress());
                }
                if(!authenticated||!socket.getInetAddress().equals(approvedPeer)){streamDetail="RTSP telefon izni yok";note("RTSP "+method+" 403");rtspReply(out,"403 Forbidden",cseq,"","");continue;}
                switch(req.method){
                    case "DESCRIBE":
                        boolean avc=requestedAvc;RtpAvc.Config conf=avc?awaitAvcConfig():null;
                        if(avc&&(conf==null||!soap.avc)){streamDetail="H.264 ilk kare bekleniyor";note("RTSP DESCRIBE 503 H264");rtspReply(out,"503 Service Unavailable",cseq,"Retry-After: 1\r\n","");break;}
                        int pt=avc?96:26;
                        String sdp="v=0\r\no=- "+instance+" 1 IN IP4 "+net.address.getHostAddress()+"\r\ns=Cep-WebCam\r\nc=IN IP4 "+net.address.getHostAddress()+"\r\nt=0 0\r\na=control:*\r\na=range:npt=0-\r\nm=video 0 RTP/AVP "+pt+"\r\na=rtpmap:"+pt+" "+(avc?"H264":"JPEG")+"/90000\r\n"+(avc?"a=fmtp:96 "+conf.fmtp()+"\r\n":"")+"a=framesize:"+pt+" "+soap.width+"-"+soap.height+"\r\na=framerate:"+soap.fps()+"\r\na=control:trackID=0\r\na=sendonly\r\n";
                        rtspReply(out,"200 OK",cseq,"Content-Type: application/sdp\r\nContent-Base: "+root+"/\r\n",sdp);streamDetail="RTSP DESCRIBE başarılı";note("RTSP DESCRIBE 200 "+(avc?"H264":"MJPEG"));break;
                    case "SETUP":
                        if(session!=null){session.close();session=null;}
                        try{IOException unsupported=null;String transport=req.h("transport");if(transport==null)throw new IOException("Transport missing");for(String choice:transport.split(",")){try{session=new RtpSession(socket,out,choice.trim(),root,requestedAvc);break;}catch(IOException e){unsupported=e;}}if(session==null)throw unsupported==null?new IOException("Transport unsupported"):unsupported;streamDetail="RTSP SETUP başarılı";note("RTSP SETUP 200 "+(session.tcp?"TCP":"UDP"));rtspReply(out,"200 OK",cseq,"Transport: "+session.transport()+"\r\nSession: "+session.token+";timeout=60\r\n","");}
                        catch(IOException e){streamDetail="RTSP SETUP reddedildi: "+e.getMessage();note("RTSP SETUP 461");rtspReply(out,"461 Unsupported Transport",cseq,"","");}break;
                    case "PLAY":
                        if(session==null||!validSession(req,session)){note("RTSP PLAY 454 oturum yok");rtspReply(out,"454 Session Not Found",cseq,"","");break;}
                        rtspReply(out,"200 OK",cseq,"Session: "+session.token+"\r\nRange: npt=0.000-\r\nRTP-Info: url="+session.uri+"/trackID=0;seq="+session.sequence+";rtptime="+Integer.toUnsignedString(session.tsBase)+"\r\n","");
                        note("RTSP PLAY 200");session.play();streamDetail="RTSP PLAY başarılı; video bekleniyor";detail="RTSP/RTP canlı yayın başladı";break;
                    case "PAUSE":if(session!=null&&validSession(req,session)){session.playing=false;rtspReply(out,"200 OK",cseq,"Session: "+session.token+"\r\n","");}else rtspReply(out,"454 Session Not Found",cseq,"","");break;
                    case "GET_PARAMETER":case "SET_PARAMETER":
                        if(req.h("session")==null){rtspReply(out,"200 OK",cseq,"","");break;}
                        if(session!=null&&validSession(req,session))rtspReply(out,"200 OK",cseq,"Session: "+session.token+"\r\n","");else rtspReply(out,"454 Session Not Found",cseq,"","");break;
                    case "TEARDOWN":
                        if(session!=null)session.close();rtspReply(out,"200 OK",cseq,"","");return;
                    default:rtspReply(out,"405 Method Not Allowed",cseq,"","");break;
                }
            }
        }finally{if(session!=null)session.close();}
    }
    private String streamRoot(String target){
        // Some clients omit a trailing slash when resolving relative SDP control paths.
        for(String uri:new String[]{soap.rtsp,soap.jpegUri,soap.avcUri}){
            String path=uri.substring(uri.indexOf('/',7));
            if(target.equals(uri)||target.equals(uri+"/")||target.equals(uri+"/trackID=0")||target.equals(path)||target.equals(path+"/")||target.equals(path+"/trackID=0"))return uri;
        }
        if(target.equals("/trackID=0")||target.equals(soap.rtsp.replace("/live","/trackID=0")))return soap.rtsp;
        return null;
    }
    private boolean validSession(Request req,RtpSession s){String v=req.h("session");return v!=null&&v.split(";",2)[0].trim().equals(s.token);}
    @Override public void close(){
        if(closed)return;closed=true;
        if(announced.get())announce("Bye");
        synchronized(this){if(pending!=null)pending.finish(false);approvedPeer=null;automaticPair=false;pairUntil=0;}
        try{http.close();}catch(Exception ignored){}try{rtsp.close();}catch(Exception ignored){}
        if(discovery!=null)discovery.close();if(discoveryReply!=null)discoveryReply.close();
        synchronized(sockets){for(Socket s:sockets)try{s.close();}catch(Exception ignored){}sockets.clear();}
        synchronized(frameLock){frame=null;snapshot=null;avcConfig=null;avcQueue.clear();frameLock.notifyAll();}
        pool.shutdownNow();
    }
}

