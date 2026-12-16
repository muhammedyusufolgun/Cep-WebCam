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
    interface Trust { String known(); void save(String peer); default void clear(){} default String profiles(){return null;} default void profiles(String state){} }
    interface Prompt { void request(PairRequest request); }
    final LocalNetwork net;
    final String id,username,password;
    final Trust trust;
    final Prompt prompt;
    final OnvifSoap soap;
    final DigestAuth httpAuth,rtspAuth;
    final WsUsernameToken wsAuth;
    private long pairUntil;
    volatile String detail="Windows kamera araması bekleniyor";
    final ServerSocket http,rtsp;
    MulticastSocket discovery;
    DatagramSocket discoveryReply;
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
    RtpAvc.Config avcConfig;
    static final class AvcSlot {final long number;final RtpAvc frame;AvcSlot(long n,RtpAvc f){number=n;frame=f;}}
    final ArrayDeque<AvcSlot> avcQueue=new ArrayDeque<>();
    long avcNumber;
    volatile boolean hadAvcFrame;
    volatile long lastNetworkFrame,networkFrames,networkPackets;
    volatile String streamDetail="Görüntü bağlantısı bekleniyor";
    final java.util.concurrent.atomic.AtomicBoolean keyRequested=new java.util.concurrent.atomic.AtomicBoolean();
    boolean takeKeyRequest(){return keyRequested.getAndSet(false);}
    void setCodec(long epoch,boolean avc){
        boolean changed;
        synchronized(frameLock){
            if(epoch!=captureEpoch||closed)return;
            changed=soap.avc!=avc;soap.avc=avc;
            if(changed){avcConfig=null;avcQueue.clear();hadAvcFrame=false;frame=null;generation++;frameLock.notifyAll();}
        }
        if(changed){streamDetail=avc?"H.264 hazırlanıyor":"MJPEG yedek yayın etkin";closeStreams();}
    }
    private void closeStreams(){synchronized(rtspSockets){for(Socket s:rtspSockets)try{s.close();}catch(IOException ignored){}}}
    void publishAvcConfig(RtpAvc.Config config,long epoch){
        synchronized(frameLock){if(closed||epoch!=captureEpoch||!soap.avc)return;avcConfig=config;frameLock.notifyAll();}
    }
    void publishAvc(RtpAvc next,long epoch){
        synchronized(frameLock){
            if(closed||epoch!=captureEpoch||!soap.avc||avcConfig==null)return;
            avcQueue.addLast(new AvcSlot(++avcNumber,next));while(avcQueue.size()>48)avcQueue.removeFirst();
            hadAvcFrame=true;frameLock.notifyAll();
        }
    }
    RtpAvc.Config awaitAvcConfig()throws InterruptedException{
        synchronized(frameLock){long until=System.nanoTime()+4_000_000_000L;
            while(!closed&&soap.avc&&(avcConfig==null||!hadAvcFrame)&&System.nanoTime()<until)frameLock.wait(100);
            return soap.avc&&hadAvcFrame?avcConfig:null;
        }
    }
    String videoStatus(){return (soap.avc?"H.264":"MJPEG")+" · "+streamDetail+" · "+networkFrames+" kare / "+networkPackets+" paket";}

    long generation;
    volatile long captureEpoch;
    final Set<Socket> rtspSockets=Collections.synchronizedSet(new HashSet<>());
    final long instance=System.currentTimeMillis()/1000;
    final AtomicInteger messageNumber=new AtomicInteger();
    NativeCameraServer(LocalNetwork net,String id,String username,String password,Trust trust,Prompt prompt) throws IOException{
        this(net,id,username,password,trust,prompt,HTTP_PORT,RTSP_PORT,true);
    }
    // Discovery disabled and ephemeral ports are used by the local protocol unit test.
    NativeCameraServer(LocalNetwork net,String id,String username,String password,Trust trust,Prompt prompt,int hp,int rp,boolean discover)throws IOException{
        if(net.localTest&&(discover||!net.address.isLoopbackAddress()))throw new IOException("Test mode must be loopback only");
        this.net=net;this.id=id;this.username=username;this.password=password;this.trust=trust;this.prompt=prompt;
        httpAuth=new DigestAuth(username,password,true);rtspAuth=new DigestAuth(username,password,true);wsAuth=new WsUsernameToken(username,password);
        String peer=trust.known();
        try{if(peer!=null&&peer.matches("[0-9.]{7,15}")){
            String[] parts=peer.split("\\.");if(parts.length==4){byte[] raw=new byte[4];boolean valid=true;for(int i=0;i<4;i++){int v=Integer.parseInt(parts[i]);if(v<0||v>255)valid=false;raw[i]=(byte)v;}InetAddress a=InetAddress.getByAddress(raw);if(valid&&net.allows(a))approvedPeer=a;}
        }}catch(Exception ignored){}
        ServerSocket h=new ServerSocket(),r=new ServerSocket();
        try{
            h.setReuseAddress(true);r.setReuseAddress(true);
            h.bind(new InetSocketAddress(net.address,hp),8);r.bind(new InetSocketAddress(net.address,rp),8);
            soap=new OnvifSoap(net.address.getHostAddress(),h.getLocalPort(),r.getLocalPort(),id,net.interfaceName,net.prefix,username,new OnvifSoap.ProfileStore(){public String load(){return trust.profiles();}public void save(String state){trust.profiles(state);}});
            http=h;rtsp=r;
            if(discover)setupDiscovery();
        }catch(IOException|RuntimeException e){try{h.close();}catch(Exception ignored){}try{r.close();}catch(Exception ignored){}if(discovery!=null)discovery.close();if(discoveryReply!=null)discoveryReply.close();throw e;}
        thread("onvif-http",()->accept(http,false));thread("onvif-rtsp",()->accept(rtsp,true));
        if(discovery!=null)thread("onvif-discovery",this::discover);
    }
    private void thread(String name,Runnable r){Thread t=new Thread(r,name);t.setDaemon(true);t.start();}
    String baseUrl(){return soap.device;}
    String approvedAddress(){InetAddress p=approvedPeer;return p==null?null:p.getHostAddress();}
    int count(){return viewers.get();}
    void setCaptureEpoch(long epoch,int w,int h){
        boolean geometryChanged;
        synchronized(frameLock){
            captureEpoch=epoch;frame=null;avcConfig=null;avcQueue.clear();hadAvcFrame=false;generation++;keyRequested.set(true);
            geometryChanged=soap.width!=w||soap.height!=h;soap.width=w;soap.height=h;frameLock.notifyAll();
        }
        if(geometryChanged)closeStreams();
    }
    void publish(byte[] data,int w,int h){publish(data,w,h,captureEpoch);}
    void publish(byte[] data,int w,int h,long epoch){
        try{
            RtpJpeg next=RtpJpeg.parse(data);
            synchronized(frameLock){if(closed||epoch!=captureEpoch||soap.avc)return;soap.width=next.width;soap.height=next.height;frame=next;generation++;frameLock.notifyAll();}
        }catch(IOException e){if(epoch==captureEpoch&&!soap.avc)streamDetail="JPEG kare RTP biçimine uygun değil";}
    }
    private void setupDiscovery() throws IOException{
        NetworkInterface nif=NetworkInterface.getByName(net.interfaceName);
        if(nif==null||!nif.isUp())throw new IOException("Selected Wi-Fi interface unavailable");
        group=InetAddress.getByAddress(new byte[]{(byte)239,(byte)255,(byte)255,(byte)250});
        discovery=new MulticastSocket(null);
        discovery.setReuseAddress(true);discovery.bind(new InetSocketAddress(DISCOVERY_PORT));
        discovery.setNetworkInterface(nif);discovery.setTimeToLive(1);
        discovery.joinGroup(new InetSocketAddress(group,DISCOVERY_PORT),nif);
        // Unicast replies always use the selected local IP.
        discoveryReply=new DatagramSocket(new InetSocketAddress(net.address,0));
    }
    static String discoveryMessage(String version,String kind,String relates,String id,String device,long instance,int number){
        String addr=D09.equals(version)?"http://www.w3.org/2005/08/addressing":"http://schemas.xmlsoap.org/ws/2004/08/addressing";
        String to=D09.equals(version)?addr+"/anonymous":addr+"/role/anonymous";
        boolean probe="ProbeMatches".equals(kind),resolve="ResolveMatches".equals(kind);
        String body="<a:EndpointReference><a:Address>urn:uuid:"+OnvifSoap.esc(id)+"</a:Address></a:EndpointReference>";
        if(!"Bye".equals(kind))body+="<d:Types>dn:NetworkVideoTransmitter tds:Device</d:Types><d:Scopes>"+OnvifSoap.SCOPES+"</d:Scopes><d:XAddrs>"+OnvifSoap.esc(device)+"</d:XAddrs><d:MetadataVersion>4</d:MetadataVersion>";
        if(probe)body="<d:ProbeMatch>"+body+"</d:ProbeMatch>";else if(resolve)body="<d:ResolveMatch>"+body+"</d:ResolveMatch>";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><s:Envelope xmlns:s=\""+OnvifSoap.SOAP+"\" xmlns:a=\""+addr+"\" xmlns:d=\""+version+"\" xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\" xmlns:tds=\""+OnvifSoap.DEVICE+"\"><s:Header><a:Action s:mustUnderstand=\"1\">"+version+"/"+kind+"</a:Action><a:MessageID>urn:uuid:"+UUID.randomUUID()+"</a:MessageID>"+(relates==null?"":"<a:RelatesTo>"+OnvifSoap.esc(relates)+"</a:RelatesTo>")+"<a:To s:mustUnderstand=\"1\">"+(probe||resolve?to:(D09.equals(version)?"urn:docs-oasis-open-org:ws-dd:ns:discovery:2009:01":"urn:schemas-xmlsoap-org:ws:2005:04:discovery"))+"</a:To><d:AppSequence s:mustUnderstand=\"1\" InstanceId=\""+instance+"\" MessageNumber=\""+number+"\"/></s:Header><s:Body><d:"+kind+">"+body+"</d:"+kind+"></s:Body></s:Envelope>";
    }
    private void announce(String kind){
        if(discovery==null||discovery.isClosed())return;
        try{
            byte[] data=discoveryMessage(D05,kind,null,id,soap.device,instance,messageNumber.incrementAndGet()).getBytes(StandardCharsets.UTF_8);
            discovery.send(new DatagramPacket(data,data.length,group,DISCOVERY_PORT));
        }catch(Exception ignored){}
    }
    private void discover(){
        announce("Hello");byte[] buffer=new byte[16000];
        while(!closed){
            try{
                DatagramPacket p=new DatagramPacket(buffer,buffer.length);discovery.receive(p);
                if(!net.allows(p.getAddress())||p.getAddress().equals(net.address)||p.getLength()==buffer.length)continue;
                Document d=OnvifSoap.parse(Arrays.copyOfRange(p.getData(),p.getOffset(),p.getOffset()+p.getLength()));
                Element root=d.getDocumentElement();
                Element probe=OnvifSoap.first(root,"Probe"),resolve=OnvifSoap.first(root,"Resolve");
                Element op=probe!=null?probe:resolve;if(op==null)continue;
                String version=op.getNamespaceURI();if(!D05.equals(version)&&!D09.equals(version))continue;
                String message=OnvifSoap.value(root,"MessageID");
                if(message.isEmpty()||message.length()>200)continue;
                if(probe!=null){
                    String types=OnvifSoap.value(probe,"Types");
                    if(!types.isEmpty()&&!types.contains("NetworkVideoTransmitter")&&!types.contains(":Device")&&!types.equals("Device"))continue;
                    String scopes=OnvifSoap.value(probe,"Scopes");
                    boolean matched=true;for(String scope:scopes.split("\\s+"))if(!scope.isEmpty()&&!OnvifSoap.SCOPES.contains(scope))matched=false;
                    if(!matched)continue;
                }else if(!("urn:uuid:"+id).equals(OnvifSoap.value(resolve,"Address")))continue;
                byte[] response=discoveryMessage(version,probe!=null?"ProbeMatches":"ResolveMatches",message,id,soap.device,instance,messageNumber.incrementAndGet()).getBytes(StandardCharsets.UTF_8);
                // Reply only to local requesting IP, avoiding reflection to any supplied XML address.
                if(!closed&&net.allows(p.getAddress()))discoveryReply.send(new DatagramPacket(response,response.length,p.getAddress(),p.getPort()));
            }catch(Exception ignored){if(closed)break;}
        }
    }
    private void accept(ServerSocket server,boolean isRtsp){
        while(!closed){
            try{
                Socket s=server.accept();
                if(!net.allows(s.getInetAddress())||closed){s.close();continue;}
                synchronized(sockets){if(closed){s.close();break;}sockets.add(s);}
                try{pool.execute(()->{try(Socket conn=s){conn.setTcpNoDelay(true);if(isRtsp){rtspSockets.add(s);handleRtsp(conn);}else handleHttp(conn);}catch(Exception ignored){}finally{rtspSockets.remove(s);sockets.remove(s);}});}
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
    // The user opens a short window on the phone. No unauthenticated client can claim it.
    synchronized void armPairing(){
        if(closed)return;
        if(pending!=null){pending.finish(false);pending=null;}
        approvedPeer=null;trust.clear();pairUntil=System.nanoTime()+120_000_000_000L;authFailures.clear();
        detail="2 dakika: doğru hesapla Windows eşleştirmesi bekleniyor";
        synchronized(rtspSockets){for(Socket socket:rtspSockets)try{socket.close();}catch(IOException ignored){}}
    }
    synchronized int pairingSeconds(){return pairUntil==0?0:(int)Math.max(0,(pairUntil-System.nanoTime()+999_999_999L)/1_000_000_000L);}
    private boolean pair(InetAddress peer)throws InterruptedException{
        PairRequest request;boolean first=false;
        synchronized(this){
            if(closed||!net.allows(peer))return false;
            if(peer.equals(approvedPeer))return true;
            if(approvedPeer!=null){detail="Başka bilgisayar kayıtlı. Yeni eşleştirme izni açın.";return false;}
            if(pairingSeconds()>0){
                pairUntil=0;approvedPeer=peer;trust.save(peer.getHostAddress());
                detail="Hesap doğrulandı; bilgisayar eşleşti: "+peer.getHostAddress();return true;
            }
            if(pending!=null){if(!pending.peer.equals(peer))return false;request=pending;}
            else{request=new PairRequest(peer);pending=request;first=true;detail="Hesap doğru; telefonda bağlantı onayı bekleniyor";}
        }
        // Concurrent Windows SOAP requests from the same peer share a single decision.
        boolean yes=false;
        try{if(first)prompt.request(request);yes=request.await();}
        finally{
            synchronized(this){if(pending==request){pending=null;if(yes&&!closed){approvedPeer=peer;trust.save(peer.getHostAddress());detail="Bilgisayar onaylandı: "+peer.getHostAddress();}else detail="Telefon onayı verilmedi / süre doldu";}}
        }
        return !closed&&peer.equals(approvedPeer);
    }
    private void handleHttp(Socket socket)throws Exception{
        socket.setSoTimeout(10000);
        BufferedInputStream in=new BufferedInputStream(socket.getInputStream());
        OutputStream out=new BufferedOutputStream(socket.getOutputStream());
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
            detail="HTTP yerel adres denetimi reddedildi";
            httpReply(out,"403 Forbidden","",OnvifSoap.fault("Local requests only"),keep);return;
        }
        String path=req.target.startsWith(localOrigin+"/")?req.target.substring(localOrigin.length()):req.target;
        if(!"POST".equals(req.method)||!("/onvif/device_service".equals(path)||"/onvif/media_service".equals(path))){
            httpReply(out,"404 Not Found","",OnvifSoap.fault("ONVIF endpoint only"),keep);return;
        }
        Element op;Document document;
        try{document=OnvifSoap.parse(req.body);String description=path.endsWith("device_service")?soap.metadata(document):null;if(description!=null){httpReply(out,"200 OK","",description,keep);return;}op=OnvifSoap.operation(document);}
        catch(Exception e){detail="ONVIF SOAP isteği okunamadı";httpReply(out,"400 Bad Request","",OnvifSoap.fault("Invalid SOAP"),keep);return;}
        String name=op.getLocalName(),safeName=name.matches("[A-Za-z0-9]{1,80}")?name:"ONVIF";
        String ns=op.getNamespaceURI();
        if(!((path.endsWith("device_service")&&OnvifSoap.DEVICE.equals(ns))||(path.endsWith("media_service")&&OnvifSoap.MEDIA.equals(ns)))){
            detail="ONVIF yanlış servis";httpReply(out,"400 Bad Request","",OnvifSoap.fault("Wrong service"),keep);return;
        }
        // Read-only discovery metadata may be read without credentials, but media/configuration always require auth.
        boolean metadata=OnvifSoap.DEVICE.equals(ns)&&Arrays.asList("GetSystemDateAndTime","GetDeviceInformation","GetCapabilities","GetServiceCapabilities","GetServices","GetScopes","GetEndpointReference","GetHostname","GetDiscoveryMode").contains(name);
        String authorization=req.h("authorization");
        if(locked(socket.getInetAddress())&&!metadata){detail="Çok fazla hatalı kimlik doğrulama; 30 sn bekleyin";httpReply(out,"429 Too Many Requests","Retry-After: 30\r\n",OnvifSoap.fault("Try again later"),keep);return;}
        boolean digest=false;
        if(authorization!=null){
            digest=httpAuth.verify(authorization,req.method,req.target,localOrigin);
            if(!digest){boolean stale=httpAuth.stale(authorization);if(!stale)failure(socket.getInetAddress());detail=stale?"Windows oturum doğrulaması yenileniyor":"HTTP Digest doğrulanamadı ("+safeName+"). Hesap / Windows önbelleğini kontrol edin.";challenge(out,keep,stale);return;}
        }
        int ws=wsAuth.verify(document);
        if(ws==WsUsernameToken.INVALID){
            failure(socket.getInetAddress());detail="WS-Security doğrulanamadı ("+safeName+"). Hesap veya tarih/saat kontrol edin.";
            httpReply(out,"400 Bad Request","",OnvifSoap.fault("Not authorized","NotAuthorized"),keep);return;
        }
        if(!metadata){
            if(!digest&&ws!=WsUsernameToken.VALID){detail="Windows hesap doğrulaması bekleniyor ("+safeName+")";challenge(out,keep);return;}
            success(socket.getInetAddress());
            if(!pair(socket.getInetAddress())){httpReply(out,"403 Forbidden","",OnvifSoap.fault("Approve the connection on the phone","NotAuthorized"),keep);return;}
        }
        try{
            String response=soap.response(op);
            if(OnvifSoap.MEDIA.equals(ns)&&"SetSynchronizationPoint".equals(name))keyRequested.set(true);
            response=OnvifSoap.addressResponse(document,response,ns+"/"+name+"Response");
            httpReply(out,"200 OK","",response,keep);
            if(!metadata)detail=(digest?"HTTP Digest":"WS-Security")+" başarılı · "+safeName;
        }
        catch(IOException e){detail="ONVIF işlem reddedildi: "+safeName;httpReply(out,"500 Internal Server Error","",OnvifSoap.addressResponse(document,OnvifSoap.fault(e.getMessage(),"ActionNotSupported"),"http://www.w3.org/2005/08/addressing/fault"),keep);}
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
        final boolean tcp,avc;
        int rtpPort,rtcpPort;
        volatile boolean playing,dead;
        volatile Thread sender;
        RtpSession(Socket control,OutputStream out,String transport)throws IOException{
            this.control=control;this.out=out;this.peer=control.getInetAddress();this.avc=soap.avc;
            if(transport==null||!transport.toLowerCase(Locale.US).contains("unicast")||transport.toLowerCase(Locale.US).contains("multicast"))throw new IOException("Unicast required");
            for(String field:transport.split(";"))if(field.trim().toLowerCase(Locale.US).startsWith("destination=")&&!peer.getHostAddress().equals(field.trim().substring("destination=".length())))throw new IOException("Destination must be approved peer");
            tcp=transport.toUpperCase(Locale.US).startsWith("RTP/AVP/TCP");
            if(tcp){
                Matcher m=CHANNELS.matcher(transport);if(!m.find())throw new IOException("TCP channels");channel=Integer.parseInt(m.group(1));rtcpChannel=Integer.parseInt(m.group(2));if(channel>254||rtcpChannel!=channel+1)throw new IOException("TCP channels");
            }else{
                if(!transport.toUpperCase(Locale.US).startsWith("RTP/AVP"))throw new IOException("RTP/AVP required");
                Matcher m=PORTS.matcher(transport);if(!m.find())throw new IOException("UDP ports");
                int client=Integer.parseInt(m.group(1)),client2=m.group(2)==null?client+1:Integer.parseInt(m.group(2));
                if(client<1024||client>65535||client2<1024||client2>65535||client==client2)throw new IOException("UDP ports");
                for(int i=0;i<40;i++){
                    int port=20000+2*new SecureRandom().nextInt(20000);
                    try{rtpSocket=new DatagramSocket(new InetSocketAddress(net.address,port));rtcpSocket=new DatagramSocket(new InetSocketAddress(net.address,port+1));break;}
                    catch(SocketException e){if(rtpSocket!=null)rtpSocket.close();if(rtcpSocket!=null)rtcpSocket.close();rtpSocket=rtcpSocket=null;}
                }
                if(rtpSocket==null||rtcpSocket==null)throw new IOException("UDP pair unavailable");
                rtpPort=client;rtcpPort=client2;
                // Unconnected UDP avoids an ICMP port-unreachable race while Windows opens its receiver. Destination is still the authenticated peer only.
            }
        }
        String transport(){
            if(tcp)return "RTP/AVP/TCP;unicast;interleaved="+channel+"-"+rtcpChannel;
            return "RTP/AVP;unicast;client_port="+rtpPort+"-"+rtcpPort+";source="+net.address.getHostAddress()+";server_port="+rtpSocket.getLocalPort()+"-"+rtcpSocket.getLocalPort()+";ssrc="+String.format(Locale.US,"%08X",ssrc);
        }
        void send(byte[] data,int length,boolean rtcp)throws IOException{
            if(!playing||dead||closed||!peer.equals(approvedPeer))throw new IOException("Revoked");
            if(tcp){synchronized(out){out.write('$');out.write(rtcp?rtcpChannel:channel);out.write(length>>8);out.write(length);out.write(data,0,length);out.flush();}}
            else{DatagramSocket s=rtcp?rtcpSocket:rtpSocket;s.send(new DatagramPacket(data,length,peer,rtcp?rtcpPort:rtpPort));}
        }
        void play(){
            if(dead||playing)return;playing=true;keyRequested.set(avc);
            if(sender!=null)return;
            sender=new Thread(this::stream,"onvif-rtp");sender.setDaemon(true);sender.start();
        }
        void stream(){
            viewers.incrementAndGet();long last=-1,lastEpoch=-1,firstPts=-1,firstNano=0,lastReport=0;int packets=0,octets=0;
            try{
                while(!dead&&!closed&&peer.equals(approvedPeer)){
                    RtpJpeg jpeg=null;RtpAvc unit=null;long epoch;
                    synchronized(frameLock){
                        while(!dead&&!closed){
                            if(soap.avc!=avc){dead=true;break;}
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
                            }else if(frame!=null&&last!=generation){jpeg=frame;last=generation;break;}
                            frameLock.wait(250);
                        }
                        if(dead||closed)break;epoch=lastEpoch;
                    }
                    if(!playing)continue;
                    if(firstNano==0)firstNano=System.nanoTime();
                    final int ts;
                    if(unit!=null){if(firstPts<0)firstPts=unit.ptsUs;ts=tsBase+(int)((unit.ptsUs-firstPts)*90/1000);}
                    else ts=tsBase+(int)((System.nanoTime()-firstNano)*9/100000);
                    final int[] counts={0,0};final long frameEpoch=epoch;
                    RtpJpeg.Sink sink=(packet,length)->{
                        if(frameEpoch!=captureEpoch)throw new FrameReplaced();
                        send(packet,length,false);counts[0]++;counts[1]+=length-12;
                        // Spread a large compressed JPEG burst over the network; AVC normally fits a few packets.
                        if(!avc&&counts[0]%12==0)try{Thread.sleep(1);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("Interrupted");}
                    };
                    try{sequence=unit!=null?unit.send(sequence,ts,ssrc,sink):jpeg.send(sequence,ts,ssrc,sink);}
                    catch(FrameReplaced changed){sequence=(sequence+counts[0])&65535;continue;}
                    packets+=counts[0];octets+=counts[1];networkFrames++;networkPackets+=counts[0];lastNetworkFrame=System.nanoTime();streamDetail="Canlı video UDP/TCP gönderiliyor";
                    long now=System.currentTimeMillis();
                    if(now-lastReport>=3000){lastReport=now;byte[] sr=senderReport(now,ts,ssrc,packets,octets);send(sr,sr.length,true);}
                }
            }catch(Exception e){if(!dead&&!closed)streamDetail="RTP aktarımı kesildi ("+e.getClass().getSimpleName()+")";}finally{viewers.decrementAndGet();close();}
        }
        @Override public void close(){dead=true;playing=false;if(rtpSocket!=null)rtpSocket.close();if(rtcpSocket!=null)rtcpSocket.close();synchronized(frameLock){frameLock.notifyAll();}}
    }
    static byte[] senderReport(long now,int ts,int ssrc,int packets,int octets){
        byte[] cname="MYO-Cep-WebCam".getBytes(StandardCharsets.US_ASCII);int sdesSize=(4+4+2+cname.length+1+3)&~3;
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
        BufferedInputStream in=new BufferedInputStream(socket.getInputStream());OutputStream out=new BufferedOutputStream(socket.getOutputStream());
        DigestAuth auth=rtspAuth;boolean authenticated=false;RtpSession session=null;
        try{
            while(!closed){
                Request req=Request.readRequest(in,true);
                String cseq=req.h("cseq");if(cseq==null||!cseq.matches("[0-9]{1,10}"))throw new IOException("CSeq");
                if(!req.target.equals("*")&&!req.target.equals(soap.rtsp)&&!req.target.equals(soap.rtsp+"/")&&!req.target.equals(soap.rtsp+"/trackID=0")&&!req.target.equals("/live")&&!req.target.equals("/live/")&&!req.target.equals("/live/trackID=0")&&!req.target.equals("/trackID=0")&&!req.target.equals(soap.rtsp.replace("/live","/trackID=0"))){
                    rtspReply(out,"404 Not Found",cseq,"","");continue;
                }
                if(req.method.equals("OPTIONS")){rtspReply(out,"200 OK",cseq,"Public: OPTIONS, DESCRIBE, SETUP, PLAY, PAUSE, TEARDOWN, GET_PARAMETER, SET_PARAMETER\r\n","");continue;}
                if(!authenticated){
                    if(locked(socket.getInetAddress())){rtspReply(out,"403 Forbidden",cseq,"","");continue;}
                    if(!auth.verify(req.h("authorization"),req.method,req.target,"rtsp://"+net.address.getHostAddress()+":"+rtsp.getLocalPort())){
                        boolean stale=auth.stale(req.h("authorization"));if(req.h("authorization")!=null&&!stale){failure(socket.getInetAddress());detail="RTSP Digest doğrulanamadı";streamDetail="RTSP hesap doğrulanamadı";}
                        rtspReply(out,"401 Unauthorized",cseq,"WWW-Authenticate: "+auth.challenge(stale)+"\r\n","");continue;
                    }
                    success(socket.getInetAddress());authenticated=pair(socket.getInetAddress());
                }
                if(!authenticated||!socket.getInetAddress().equals(approvedPeer)){streamDetail="RTSP telefon izni yok";rtspReply(out,"403 Forbidden",cseq,"","");continue;}
                switch(req.method){
                    case "DESCRIBE":
                        boolean avc=soap.avc;RtpAvc.Config conf=avc?awaitAvcConfig():null;
                        if(avc&&(conf==null||!soap.avc)){streamDetail="H.264 ilk kare bekleniyor";rtspReply(out,"503 Service Unavailable",cseq,"Retry-After: 1\r\n","");break;}
                        int pt=avc?96:26;
                        String sdp="v=0\r\no=- "+instance+" 1 IN IP4 "+net.address.getHostAddress()+"\r\ns=MYO-Cep-WebCam\r\nc=IN IP4 "+net.address.getHostAddress()+"\r\nt=0 0\r\na=control:*\r\na=range:npt=0-\r\nm=video 0 RTP/AVP "+pt+"\r\na=rtpmap:"+pt+" "+(avc?"H264":"JPEG")+"/90000\r\n"+(avc?"a=fmtp:96 "+conf.fmtp()+"\r\n":"")+"a=framesize:"+pt+" "+soap.width+"-"+soap.height+"\r\na=framerate:"+soap.fps()+"\r\na=control:trackID=0\r\na=sendonly\r\n";
                        rtspReply(out,"200 OK",cseq,"Content-Type: application/sdp\r\nContent-Base: "+soap.rtsp+"/\r\n",sdp);streamDetail="RTSP DESCRIBE başarılı";break;
                    case "SETUP":
                        if(session!=null){session.close();session=null;}
                        try{IOException unsupported=null;String transport=req.h("transport");if(transport==null)throw new IOException("Transport missing");for(String choice:transport.split(",")){try{session=new RtpSession(socket,out,choice.trim());break;}catch(IOException e){unsupported=e;}}if(session==null)throw unsupported==null?new IOException("Transport unsupported"):unsupported;streamDetail="RTSP SETUP başarılı";rtspReply(out,"200 OK",cseq,"Transport: "+session.transport()+"\r\nSession: "+session.token+";timeout=60\r\n","");}
                        catch(IOException e){streamDetail="RTSP SETUP reddedildi: "+e.getMessage();rtspReply(out,"461 Unsupported Transport",cseq,"","");}break;
                    case "PLAY":
                        if(session==null||!validSession(req,session)){rtspReply(out,"454 Session Not Found",cseq,"","");break;}
                        rtspReply(out,"200 OK",cseq,"Session: "+session.token+"\r\nRange: npt=0.000-\r\nRTP-Info: url="+soap.rtsp+"/trackID=0;seq="+session.sequence+";rtptime="+session.tsBase+"\r\n","");
                        session.play();streamDetail="RTSP PLAY başarılı; video bekleniyor";detail="RTSP/RTP canlı yayın başladı";break;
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
    private boolean validSession(Request req,RtpSession s){String v=req.h("session");return v!=null&&v.split(";",2)[0].trim().equals(s.token);}
    @Override public void close(){
        if(closed)return;closed=true;
        announce("Bye");
        synchronized(this){if(pending!=null)pending.finish(false);approvedPeer=null;pairUntil=0;}
        try{http.close();}catch(Exception ignored){}try{rtsp.close();}catch(Exception ignored){}
        if(discovery!=null)discovery.close();if(discoveryReply!=null)discoveryReply.close();
        synchronized(sockets){for(Socket s:sockets)try{s.close();}catch(Exception ignored){}sockets.clear();}
        synchronized(frameLock){frame=null;avcConfig=null;avcQueue.clear();frameLock.notifyAll();}
        pool.shutdownNow();
    }
}
