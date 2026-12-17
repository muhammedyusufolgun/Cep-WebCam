package tr.olgun.cepwebcam;

import java.net.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import org.w3c.dom.*;

public final class NativeCameraTest {
    static void check(boolean c,String m){if(!c)throw new AssertionError(m);}
    static String digest(String challenge,String method,String uri,String user,String password,boolean qop){
        String nonce=challenge.split("nonce=\"")[1].split("\"")[0];
        String a1=DigestAuth.md5(user+":"+DigestAuth.REALM+":"+password),a2=DigestAuth.md5(method+":"+uri);
        String result=DigestAuth.md5(a1+":"+nonce+(qop?":00000001:abc123:auth:":":")+a2);
        return "Digest username=\""+user+"\", realm=\""+DigestAuth.REALM+"\", nonce=\""+nonce+"\", uri=\""+uri+"\", response=\""+result+"\", algorithm=MD5"+(qop?", qop=auth, nc=00000001, cnonce=\"abc123\"":"");
    }
    static String soap(String ns,String operation,String inner){
        return "<s:Envelope xmlns:s=\""+OnvifSoap.SOAP+"\" xmlns:x=\""+ns+"\"><s:Body><x:"+operation+">"+inner+"</x:"+operation+"></s:Body></s:Envelope>";
    }
    static String http(NativeCameraServer s,String path,String auth,String body,int status)throws Exception{
        URL url=new URL("http://"+s.net.address.getHostAddress()+":"+s.http.getLocalPort()+path);
        HttpURLConnection c=(HttpURLConnection)url.openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(3000);c.setReadTimeout(3000);c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/soap+xml");
        if(auth!=null)c.setRequestProperty("Authorization",auth);
        byte[] b=body.getBytes(StandardCharsets.UTF_8);c.setFixedLengthStreamingMode(b.length);
        try(OutputStream out=c.getOutputStream()){out.write(b);}
        int code=c.getResponseCode();check(code==status,"HTTP "+code+" expected "+status);
        if(code==401){String ch=c.getHeaderField("WWW-Authenticate");c.disconnect();return ch;}
        try(InputStream in=code>=400?c.getErrorStream():c.getInputStream()){return new String(in.readAllBytes(),StandardCharsets.UTF_8);}finally{c.disconnect();}
    }
    static String wsSoap(String ns,String op,String inner,String user,String password,byte[] nonce,String created)throws Exception{
        MessageDigest sha=MessageDigest.getInstance("SHA-1");sha.update(nonce);sha.update(created.getBytes(StandardCharsets.UTF_8));sha.update(password.getBytes(StandardCharsets.UTF_8));
        String p=Base64.getEncoder().encodeToString(sha.digest()),n=Base64.getEncoder().encodeToString(nonce);
        return soap(ns,op,inner).replace("<s:Body>","<s:Header><sec:Security xmlns:sec=\""+WsUsernameToken.WSSE+"\" xmlns:u=\""+WsUsernameToken.WSU+"\"><sec:UsernameToken><sec:Username>"+user+"</sec:Username><sec:Password Type=\""+WsUsernameToken.DIGEST+"\">"+p+"</sec:Password><sec:Nonce EncodingType=\""+WsUsernameToken.BASE64+"\">"+n+"</sec:Nonce><u:Created>"+created+"</u:Created></sec:UsernameToken></sec:Security></s:Header><s:Body>");
    }
    static String call(NativeCameraServer s,String path,String operation,String inner)throws Exception{
        String ns=path.contains("media")?OnvifSoap.MEDIA:OnvifSoap.DEVICE;
        String body=soap(ns,operation,inner),c=http(s,path,null,body,401);
        return http(s,path,digest(c,"POST",path,"MYO-test","9fe81242ac018ded",true),body,200);
    }
    static Resp rawResponse(BufferedReader in)throws Exception{
        Resp r=new Resp();r.status=in.readLine();check(r.status!=null,"HTTP response");
        while(true){String l=in.readLine();if(l==null||l.isEmpty())break;int i=l.indexOf(':');r.headers.put(l.substring(0,i).toLowerCase(Locale.US),l.substring(i+1).trim());}
        int n=Integer.parseInt(r.headers.getOrDefault("content-length","0"));char[] body=new char[n];int c=0;while(c<n){int v=in.read(body,c,n-c);if(v<0)break;c+=v;}r.body=new String(body,0,c);return r;
    }
    static void expectAndKeepAlive(NativeCameraServer s)throws Exception{
        String path="/onvif/media_service",body=soap(OnvifSoap.MEDIA,"GetProfiles","");
        byte[] b=body.getBytes(StandardCharsets.UTF_8);String host=s.net.address.getHostAddress()+":"+s.http.getLocalPort();
        try(Socket socket=new Socket(s.net.address,s.http.getLocalPort())){
            socket.setSoTimeout(3000);OutputStream out=socket.getOutputStream();BufferedReader in=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8));
            String head="POST "+path+" HTTP/1.1\r\nHost: "+host+"\r\nContent-Type: application/soap+xml\r\nContent-Length: "+b.length+"\r\n";
            out.write((head+"Expect: 100-continue\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.flush();
            check(rawResponse(in).status.contains("100 Continue"),"HTTP Expect 100");
            out.write(b);out.flush();Resp denied=rawResponse(in);check(denied.status.contains("401"),"HTTP challenge on persistent socket");
            String auth=digest(denied.headers.get("www-authenticate"),"POST","http://"+host+path,"MYO-test","9fe81242ac018ded",true);
            out.write((head+"Authorization: "+auth+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.write(b);out.flush();
            Resp ok=rawResponse(in);check(ok.status.contains("200")&&ok.body.contains("cep-profile"),"same connection digest, absolute auth URI");
        }
    }
    static class Resp{
        String status,body;Map<String,String> headers=new HashMap<>();
    }
    static Resp rtsp(Socket sock,BufferedReader in,String method,String uri,String extra,int cseq)throws Exception{
        sock.getOutputStream().write((method+" "+uri+" RTSP/1.0\r\nCSeq: "+cseq+"\r\n"+extra+"\r\n").getBytes(StandardCharsets.US_ASCII));
        Resp r=new Resp();r.status=in.readLine();
        while(true){String l=in.readLine();if(l==null||l.isEmpty())break;int i=l.indexOf(':');r.headers.put(l.substring(0,i).toLowerCase(Locale.US),l.substring(i+1).trim());}
        int n=Integer.parseInt(r.headers.getOrDefault("content-length","0"));char[] body=new char[n];int curr=0;while(curr<n){int v=in.read(body,curr,n-curr);if(v<0)break;curr+=v;}r.body=new String(body,0,curr);return r;
    }
    static void discoveryUdpTest()throws Exception{
        // Real UDP sockets on loopback only; no camera frame or external peer.
        NativeCameraServer s=new NativeCameraServer(LocalNetwork.loopbackForTest(),UUID.randomUUID().toString(),"cep","test123456789",new NativeCameraServer.Trust(){public String known(){return null;}public void save(String p){}},r->r.finish(false),0,0,true,false,()->true);
        try(MulticastSocket client=new MulticastSocket(new InetSocketAddress(InetAddress.getByName("127.0.0.2"),0))){
            s.startAdvertisement();
            long until=System.nanoTime()+5_000_000_000L;
            while(s.discoveryReply==null&&System.nanoTime()<until)Thread.sleep(25);
            check(s.discoveryReply!=null,"UDP discovery setup");
            client.setSoTimeout(2500);client.setNetworkInterface(NetworkInterface.getByName("lo"));client.setTimeToLive(1);
            for(String version:new String[]{NativeCameraServer.D05,NativeCameraServer.D09}){
                String probe="<s:Envelope xmlns:s=\""+OnvifSoap.SOAP+"\" xmlns:a=\"http://www.w3.org/2005/08/addressing\" xmlns:d=\""+version+"\"><s:Header><a:MessageID>urn:uuid:loopback-probe</a:MessageID></s:Header><s:Body><d:Probe/></s:Body></s:Envelope>";
                byte[] request=probe.getBytes(StandardCharsets.UTF_8);
                client.send(new DatagramPacket(request,request.length,NativeCameraServer.D05.equals(version)?s.group:s.net.address,NativeCameraServer.D05.equals(version)?NativeCameraServer.DISCOVERY_PORT:s.discoveryReply.getLocalPort()));
                DatagramPacket first=new DatagramPacket(new byte[16000],16000),second=new DatagramPacket(new byte[16000],16000);
                client.receive(first);client.receive(second);
                String one=new String(first.getData(),0,first.getLength(),StandardCharsets.UTF_8),two=new String(second.getData(),0,second.getLength(),StandardCharsets.UTF_8);
                check(first.getAddress().equals(s.net.address)&&one.contains("ProbeMatches")&&one.contains("urn:uuid:loopback-probe")&&one.equals(two),"same-ID UDP discovery reply and retry");
            }
            check(s.probeReplies.get()==2&&s.approvedAddress()==null,"UDP discovery does not authenticate peer");
            System.out.println("PASS: real loopback multicast/unicast UDP discovery for both versions, same-ID retransmission, no pairing grant.");
        }finally{s.close();}
    }
    public static void main(String[] args)throws Exception{
        check(NativeCameraServer.nextDiscoveryInstance(1000,1000)==1001&&NativeCameraServer.nextDiscoveryInstance(1000,900)==1001&&NativeCameraServer.nextDiscoveryInstance(1000,1100)==1100,"persistent monotonic discovery generation");
        discoveryUdpTest();
        String pw="9fe81242ac018ded";
        String now=Instant.now().toString();
        byte[] nonce=new byte[16];Arrays.fill(nonce,(byte)42);
        WsUsernameToken ws=new WsUsernameToken("MYO-test",pw);
        String wsBody=wsSoap(OnvifSoap.MEDIA,"GetProfiles","","MYO-test",pw,nonce,now);
        check(ws.verify(OnvifSoap.parse(wsBody.getBytes(StandardCharsets.UTF_8)))==WsUsernameToken.VALID,"WS UsernameToken password digest");
        check(ws.verify(OnvifSoap.parse(wsBody.getBytes(StandardCharsets.UTF_8)))==WsUsernameToken.INVALID,"WS nonce replay blocked");
        check(ws.verify(OnvifSoap.parse(wsSoap(OnvifSoap.MEDIA,"GetProfiles","","MYO-test","wrong",nonce,now).getBytes(StandardCharsets.UTF_8)))==WsUsernameToken.INVALID,"WS wrong password");
        check(ws.verify(OnvifSoap.parse(wsSoap(OnvifSoap.MEDIA,"GetProfiles","","MYO-test",pw,nonce,Instant.now().minusSeconds(800).toString()).getBytes(StandardCharsets.UTF_8)))==WsUsernameToken.INVALID,"WS expired timestamp");
        check(ws.verify(OnvifSoap.parse(wsBody.replace(WsUsernameToken.DIGEST,WsUsernameToken.DIGEST.replace("PasswordDigest","PasswordText")).getBytes(StandardCharsets.UTF_8)))==WsUsernameToken.INVALID,"WS plaintext password blocked");
        byte[] utf16=soap(OnvifSoap.MEDIA,"GetProfiles","").getBytes(StandardCharsets.UTF_16LE);
        check(OnvifSoap.operation(OnvifSoap.parse(utf16)).getLocalName().equals("GetProfiles"),"UTF16 SOAP");

        DigestAuth auth=new DigestAuth("cep",pw,true);
        String valid=digest(auth.challenge(),"POST","/onvif/media_service","cep",pw,true);
        check(!auth.verify(valid,"GET","/onvif/media_service"),"method protected");
        check(auth.verify(valid,"POST","/onvif/media_service"),"digest valid");
        check(!auth.verify(valid,"POST","/onvif/media_service"),"nonce count replay rejected");
        check(auth.stale(valid,"POST","/onvif/media_service",null),"valid replay challenged with fresh nonce, not accepted");
        check(!auth.verify(digest(auth.challenge(),"POST","/onvif/media_service","cep","wrong",true),"POST","/onvif/media_service"),"bad password");
        String legacy=digest(auth.challenge(),"POST","/onvif/media_service","cep",pw,false);
        check(auth.verify(legacy,"POST","/onvif/media_service"),"legacy digest accepts valid password");
        check(!auth.verify(legacy,"POST","/onvif/media_service"),"legacy replay rejected");
        check(auth.stale(legacy,"POST","/onvif/media_service",null),"valid legacy duplicate requests fresh nonce");
        String absolute=digest(auth.challenge(),"POST","http://192.168.1.2:8080/onvif/media_service","cep",pw,true);
        check(!auth.verify(absolute,"POST","/onvif/media_service","http://192.168.1.3:8080"),"wrong absolute origin rejected");
        check(auth.verify(absolute,"POST","/onvif/media_service","http://192.168.1.2:8080"),"absolute/path equivalent");
        String ch=auth.challenge(),d1=digest(ch,"POST","/onvif/media_service","cep",pw,true),nonce2=ch.split("nonce=\"")[1].split("\"")[0];
        String aa1=DigestAuth.md5("cep:"+DigestAuth.REALM+":"+pw),aa2=DigestAuth.md5("POST:/onvif/media_service");
        String d3=d1.replace("nc=00000001","nc=00000003").replace(DigestAuth.md5(aa1+":"+nonce2+":00000001:abc123:auth:"+aa2),DigestAuth.md5(aa1+":"+nonce2+":00000003:abc123:auth:"+aa2));
        check(auth.verify(d3,"POST","/onvif/media_service")&&auth.verify(d1,"POST","/onvif/media_service")&&!auth.verify(d1,"POST","/onvif/media_service"),"parallel digest counts accepted once out of order");
        DigestAuth restarted=new DigestAuth("cep",pw,true);check(restarted.stale(d1)&&restarted.challenge(true).contains("stale=true"),"refresh old Windows cached nonce");
        String discovery=NativeCameraServer.discoveryMessage(NativeCameraServer.D05,"ProbeMatches","urn:uuid:request","123","http://192.168.1.2:8080/onvif/device_service",1,2);
        Document d=OnvifSoap.parse(discovery.getBytes(StandardCharsets.UTF_8));check(discovery.contains("/name/Cep-WebCam")&&!discovery.contains("MYO-")&&!discovery.contains("Telefon")&&discovery.contains("dp:Device"),"single named ONVIF/DPWS discovery scope");
        String modern=NativeCameraServer.discoveryMessage(NativeCameraServer.D09,"ProbeMatches","id","123","http://192.168.1.2:8080/onvif/device_service",1,2,false);check(OnvifSoap.parse(modern.getBytes(StandardCharsets.UTF_8)).getDocumentElement()!=null&&modern.contains(OnvifSoap.DPWS_NEW),"modern WS-Discovery/DPWS namespace");
        for(String version:new String[]{NativeCameraServer.D05,NativeCameraServer.D09}){
            String probe="<s:Envelope xmlns:s=\""+OnvifSoap.SOAP+"\" xmlns:a=\"http://www.w3.org/2005/08/addressing\" xmlns:d=\""+version+"\"><s:Header><a:MessageID>urn:uuid:windows-probe</a:MessageID></s:Header><s:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter dp:Device</d:Types><d:Scopes>onvif://www.onvif.org/Profile/Streaming</d:Scopes></d:Probe></s:Body></s:Envelope>";
            String response=NativeCameraServer.discoveryResponse(probe.getBytes(StandardCharsets.UTF_8),"sample","http://192.168.42.1:8080/onvif/device_service",1,1,false);
            check(response!=null&&response.contains("urn:uuid:windows-probe")&&response.contains("ProbeMatches")&&response.contains("192.168.42.1:8080"),"Windows probe answered for "+version);
            check(NativeCameraServer.discoveryResponse(probe.replace("Profile/Streaming","Profile/Unsupported").getBytes(StandardCharsets.UTF_8),"sample","http://192.168.42.1:8080/onvif/device_service",1,1,false)==null,"foreign scope refused");
        }
        check(NativeCameraServer.scopeMatches(OnvifSoap.SCOPES,"onvif://www.onvif.org/Profile")&&!NativeCameraServer.scopeMatches(OnvifSoap.SCOPES,"onvif://www.onvif.org/Profile/Stream"),"scope matching respects segment boundaries");
        check(discovery.contains("NetworkVideoTransmitter")&&discovery.contains("urn:uuid:request")&&OnvifSoap.first(d.getDocumentElement(),"ProbeMatch")!=null,"WS-Discovery reply");
        try{OnvifSoap.parse("<!DOCTYPE x [<!ENTITY d SYSTEM 'http://example.com'>]><x>&d;</x>".getBytes(StandardCharsets.UTF_8));throw new AssertionError("external entity");}catch(IOException expected){}
        BufferedImage image=new BufferedImage(640,480,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<480;y++)for(int x=0;x<640;x++)image.setRGB(x,y,(x*19+y*123)&0xffffff);
        ByteArrayOutputStream jpeg=new ByteArrayOutputStream();check(ImageIO.write(image,"jpeg",jpeg),"JVM JPEG");
        byte[] data=jpeg.toByteArray();RtpJpeg frame=RtpJpeg.parse(data);check(frame.width==640&&frame.height==480,"JPEG dimensions");
        List<byte[]> packets=new ArrayList<>();int seq=frame.send(100,9000,123,(p,n)->packets.add(Arrays.copyOf(p,n)));
        check(packets.size()>1&&seq==(100+packets.size())&&packets.get(0)[17]==(byte)255&&RtpJpeg.u16(packets.get(0),22)==128,"quant tables / RTP packetization");
        check((packets.get(packets.size()-1)[1]&128)!=0&&packets.stream().allMatch(p->p.length<=1200),"last marker / MTU");
        AtomicBoolean permit=new AtomicBoolean(false);String[] saved={null},catalog={null};
        NativeCameraServer s=new NativeCameraServer(LocalNetwork.loopbackForTest(),UUID.randomUUID().toString(),"MYO-test",pw,new NativeCameraServer.Trust(){public String known(){return saved[0];}public void save(String p){saved[0]=p;}public void clear(){saved[0]=null;}public String profiles(){return catalog[0];}public void profiles(String c){catalog[0]=c;}},r->r.finish(permit.get()),0,0,false);
        try{
            s.publish(data,640,480);
            String path="/onvif/media_service",body=soap(OnvifSoap.MEDIA,"GetProfiles","");
            String devicePath="/onvif/device_service",deviceInfo=soap(OnvifSoap.DEVICE,"GetDeviceInformation","");
            for(String protectedOp:new String[]{"GetUsers","GetNetworkInterfaces","GetNetworkProtocols"}){
                String protectedBody=soap(OnvifSoap.DEVICE,protectedOp,"");
                String authChallenge=http(s,devicePath,null,protectedBody,401);
                check(authChallenge.startsWith("Digest ")&&authChallenge.contains("qop=\"auth\""),"protected system operation challenges with digest: "+protectedOp);
                check(s.approvedAddress()==null,"unauthenticated discovery cannot pair");
            }
            s.startAdvertisement();check(s.discoverable(),"discovery independent of video encoder");
            String directedProbe="<s:Envelope xmlns:s=\""+OnvifSoap.SOAP+"\" xmlns:a=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\" xmlns:d=\""+NativeCameraServer.D05+"\"><s:Header><a:MessageID>urn:uuid:directed-probe</a:MessageID></s:Header><s:Body><d:Probe/></s:Body></s:Envelope>";
            check(http(s,"/onvif/device_service",null,directedProbe,200).contains("urn:uuid:directed-probe")&&s.approvedAddress()==null,"directed WS discovery no pairing grant");

            HttpURLConnection usbCheck=(HttpURLConnection)new URL(s.checkUrl()).openConnection(Proxy.NO_PROXY);
            usbCheck.setConnectTimeout(3000);usbCheck.setReadTimeout(3000);
            check(usbCheck.getResponseCode()==200,"USB reachability endpoint");
            String usbResult;try(InputStream in=usbCheck.getInputStream()){usbResult=new String(in.readAllBytes(),StandardCharsets.UTF_8);}finally{usbCheck.disconnect();}
            check(usbResult.contains("Local connection OK")&&usbResult.contains("WS-Discovery responses: 1")&&!usbResult.contains(pw)&&usbResult.contains("Authenticated SOAP requests: 0")&&!usbResult.contains("MYO-test")&&s.approvedAddress()==null,"reachability check exposes no credentials, video or pairing");

            String deviceChallenge=http(s,devicePath,null,deviceInfo,401);
            check(deviceChallenge.startsWith("Digest ")&&s.approvedAddress()==null,"GetDeviceInformation requires account per ONVIF READ_SYSTEM");
            check(http(s,devicePath,null,"",401).startsWith("Digest "),"empty HTTP authentication POST receives a Digest challenge");
            String usersOnly=soap(OnvifSoap.DEVICE,"GetUsers","");
            String usersChallengeEarly=http(s,devicePath,null,usersOnly,401);
            check(http(s,devicePath,digest(usersChallengeEarly,"POST",devicePath,"MYO-test",pw,true),usersOnly,403).contains("Approve"),"password alone cannot bypass phone approval");
            check(http(s,devicePath,null,soap(OnvifSoap.DEVICE,"GetSystemDateAndTime",""),200).contains("UTCDateTime"),"public date discovery");
            String mediaCapsResponse=http(s,path,null,soap(OnvifSoap.MEDIA,"GetServiceCapabilities",""),200);
            check(mediaCapsResponse.contains("StreamingCapabilities"),"public media capability discovery");
            String caps=http(s,devicePath,null,soap(OnvifSoap.DEVICE,"GetCapabilities","<x:Category>Media</x:Category>"),200);
            check(caps.contains("<tt:Media>")&&!caps.contains("<tt:Device>"),"media category only");
            HttpURLConnection head=(HttpURLConnection)new URL(s.soap.device).openConnection(Proxy.NO_PROXY);head.setRequestMethod("HEAD");head.setConnectTimeout(3000);head.setReadTimeout(3000);
            check(head.getResponseCode()==401&&head.getHeaderField("WWW-Authenticate").startsWith("Digest "),"HTTP HEAD probe requests credentials");head.disconnect();
            HttpURLConnection get=(HttpURLConnection)new URL(s.soap.device).openConnection(Proxy.NO_PROXY);get.setRequestMethod("GET");get.setConnectTimeout(3000);get.setReadTimeout(3000);
            check(get.getResponseCode()==401,"HTTP GET probe requests credentials");String probeChallenge=get.getHeaderField("WWW-Authenticate");get.disconnect();
            get=(HttpURLConnection)new URL(s.soap.device).openConnection(Proxy.NO_PROXY);get.setRequestProperty("Authorization",digest(probeChallenge,"GET",devicePath,"MYO-test",pw,true));get.setConnectTimeout(3000);get.setReadTimeout(3000);
            check(get.getResponseCode()==200&&s.approvedAddress()==null,"authenticated probe grants no pairing/video permission");get.disconnect();
            String wsd="<s:Envelope xmlns:s=\""+OnvifSoap.SOAP+"\" xmlns:a=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\"><s:Header><a:Action>"+OnvifSoap.TRANSFER_OLD+"/Get</a:Action><a:MessageID>urn:uuid:test</a:MessageID></s:Header><s:Body/></s:Envelope>";
            String meta=http(s,"/onvif/device_service",null,wsd,200);
            check(meta.contains("<dp:FriendlyName xml:lang=\"en-US\">Cep-WebCam</dp:FriendlyName>")&&!meta.contains("MYO-Cep-WebCam")&&meta.contains("<dp:ModelName xml:lang=\"en-US\">Camera</dp:ModelName>")&&meta.contains(">Olgun</dp:Manufacturer>")&&meta.contains("urn:uuid:test")&&meta.contains(s.soap.media)&&meta.contains(s.soap.device)&&!meta.contains(pw),"WSD device metadata");
            // Windows DPWS 1.1: WS-Addressing 2005/08 plus WS-Transfer and
            // WS-MetadataExchange from 2004/09, not WS-MEX 2009/09.
            String modernRequest=wsd.replace("http://schemas.xmlsoap.org/ws/2004/08/addressing","http://www.w3.org/2005/08/addressing");
            String modernMeta=http(s,devicePath,null,modernRequest,200);
            Document modernDoc=OnvifSoap.parse(modernMeta.getBytes(StandardCharsets.UTF_8));
            String dpws=OnvifSoap.DPWS_NEW,mex="http://schemas.xmlsoap.org/ws/2004/09/mex",wsa="http://www.w3.org/2005/08/addressing";
            check(modernDoc.getElementsByTagNameNS(mex,"Metadata").getLength()==1&&modernDoc.getElementsByTagNameNS(mex,"MetadataSection").getLength()==3,"DPWS 1.1 metadata uses 2004 MEX namespace");
            check(modernDoc.getElementsByTagNameNS(wsa,"Action").item(0).getTextContent().equals(OnvifSoap.TRANSFER_OLD+"/GetResponse"),"WS-Transfer response action");
            check(modernDoc.getElementsByTagNameNS(wsa,"RelatesTo").item(0).getTextContent().equals("urn:uuid:test"),"DPWS response correlation");
            check(modernDoc.getElementsByTagNameNS(dpws,"Manufacturer").getLength()>=1&&modernDoc.getElementsByTagNameNS(dpws,"ModelName").getLength()>=1,"mandatory DPWS model fields");
            NodeList displayNames=modernDoc.getElementsByTagNameNS(dpws,"FriendlyName");
            check(displayNames.getLength()==1&&displayNames.item(0).getTextContent().equals("Cep-WebCam"),"single friendly name");
            Element host=(Element)modernDoc.getElementsByTagNameNS(dpws,"Host").item(0);
            check(host.getElementsByTagNameNS(dpws,"ServiceId").getLength()==0&&host.getElementsByTagNameNS(dpws,"Types").item(0).getTextContent().contains("dp:Device"),"DPWS 1.1 host shape");
            check(!modernMeta.contains(pw)&&!modernMeta.contains("MYO-test")&&s.approvedAddress()==null,"metadata gives no authentication or video");
            check(s.wsdDescriptions.get()==2,"metadata response counter");
            String challenge=http(s,path,null,body,401);
            check(http(s,path,digest(challenge,"POST",path,"MYO-test",pw,true),body,403).contains("Approve"),"phone denied");
            permit.set(true);
            // New nonce count / cnonce after rejection; authentication is valid even when first connection is refused.
            String token=digest(challenge,"POST",path,"MYO-test",pw,true);
            String n=challenge.split("nonce=\"")[1].split("\"")[0];
            String a1=DigestAuth.md5("MYO-test:"+DigestAuth.REALM+":"+pw),a2=DigestAuth.md5("POST:"+path);
            token=token.replace("nc=00000001","nc=00000002").replace(DigestAuth.md5(a1+":"+n+":00000001:abc123:auth:"+a2),DigestAuth.md5(a1+":"+n+":00000002:abc123:auth:"+a2));
            String profiles=http(s,path,token,body,200);check(profiles.contains("cep-profile")&&profiles.contains("<tt:Encoding>JPEG</tt:Encoding>")&&profiles.contains("<tt:Width>640</tt:Width>"),"authenticated profile");
            check(saved[0]!=null,"trusted device persists");
            check(call(s,devicePath,"GetDeviceInformation","").contains("<tds:Manufacturer>Olgun</tds:Manufacturer><tds:Model>Kamera</tds:Model>"),"authenticated device info separate manufacturer and model");
            String timestampOnly=deviceInfo.replace("<s:Body>", "<s:Header><sec:Security xmlns:sec=\""+WsUsernameToken.WSSE+"\"><u:Timestamp xmlns:u=\""+WsUsernameToken.WSU+"\"/></sec:Security></s:Header><s:Body>");
            String timestampChallenge=http(s,devicePath,null,deviceInfo,401);
            check(http(s,devicePath,digest(timestampChallenge,"POST",devicePath,"MYO-test",pw,true),timestampOnly,200).contains("GetDeviceInformationResponse"),"valid HTTP Digest independent of WS-Security timestamp");
            check(http(s,devicePath,null,soap(OnvifSoap.DEVICE,"GetScopes",""),200).contains("Profile/Streaming"),"authenticated scopes");
            expectAndKeepAlive(s);
            String snapshotPath="/onvif/snapshot";
            URL snapshotUrl=new URL(s.soap.snapshotUri);
            HttpURLConnection snap=(HttpURLConnection)snapshotUrl.openConnection(Proxy.NO_PROXY);
            snap.setConnectTimeout(3000);snap.setReadTimeout(3000);
            check(snap.getResponseCode()==401,"unauthenticated snapshot blocked");String snapChallenge=snap.getHeaderField("WWW-Authenticate");snap.disconnect();
            snap=(HttpURLConnection)snapshotUrl.openConnection(Proxy.NO_PROXY);snap.setConnectTimeout(3000);snap.setReadTimeout(3000);
            snap.setRequestProperty("Authorization",digest(snapChallenge,"GET",snapshotPath,"MYO-test",pw,true));
            check(snap.getResponseCode()==200&&"image/jpeg".equals(snap.getContentType()),"authenticated local snapshot");
            try(InputStream imageBytes=snap.getInputStream()){check(Arrays.equals(data,imageBytes.readAllBytes()),"snapshot is original filtered JPEG");}snap.disconnect();
            check(s.diagnostics().contains("Snapshot 401")&&s.diagnostics().contains("Snapshot 200")&&!s.diagnostics().contains(pw)&&!s.diagnostics().contains("MYO-test"),"credential-free local diagnostics");

            check(http(s,"/onvif/device_service",null,soap(OnvifSoap.DEVICE,"GetServiceCapabilities",""),200).contains("HttpDigest=\"true\" UsernameToken=\"true\""),"ONVIF correctly advertises both authentication methods");
            String created=call(s,path,"CreateProfile","<x:Name>Windows Camera</x:Name><x:Token>win-profile</x:Token>");
            check(!created.contains("VideoEncoderConfiguration")&&created.contains("win-profile"),"new profile initially empty");
            check(call(s,path,"CreateProfile","<x:Name>Windows Camera</x:Name><x:Token>win-profile</x:Token>").contains("win-profile"),"repeated Windows CreateProfile is idempotent");
            check(catalog[0]==null||!catalog[0].contains("win-profile"),"incomplete profile is not persisted");
            call(s,path,"AddVideoSourceConfiguration","<x:ProfileToken>win-profile</x:ProfileToken><x:ConfigurationToken>source-config</x:ConfigurationToken>");
            call(s,path,"AddVideoEncoderConfiguration","<x:ProfileToken>win-profile</x:ProfileToken><x:ConfigurationToken>encoder-config</x:ConfigurationToken>");
            check(call(s,path,"GetStreamUri","<x:ProfileToken>win-profile</x:ProfileToken>").contains(s.soap.jpegUri),"Windows configured stream URI");
            OnvifSoap restored=new OnvifSoap("127.0.0.1",8080,8554,"id","test",24,"MYO-test",new OnvifSoap.ProfileStore(){public String load(){return catalog[0];}public void save(String state){catalog[0]=state;}});
            check(restored.response(OnvifSoap.operation(OnvifSoap.parse(soap(OnvifSoap.MEDIA,"GetProfile","<x:ProfileToken>win-profile</x:ProfileToken>").getBytes(StandardCharsets.UTF_8)))).contains("VideoEncoderConfiguration"),"profile survives application restart");
            // Explicit two-minute pairing grant. Wrong password cannot consume it; valid WS token pairs instantly.
            s.armPairing();check(saved[0]==null&&s.pairingSeconds()>0,"previous consent revoked, explicit short grant");
            check(http(s,path,digest(http(s,path,null,body,401),"POST",path,"MYO-test","incorrect",true),body,401).contains("Digest"),"wrong password blocked in pairing window");
            check(s.approvedAddress()==null&&s.pairingSeconds()>0,"bad credentials did not claim window");
            byte[] fresh=new byte[16];Arrays.fill(fresh,(byte)73);
            String wsRequest=wsSoap(OnvifSoap.MEDIA,"GetProfiles","","MYO-test",pw,fresh,Instant.now().toString());
            check(http(s,path,null,wsRequest,200).contains("cep-profile")&&s.approvedAddress()!=null&&s.pairingSeconds()==0,"WS token claims explicit pairing window");
            check(http(s,path,null,wsRequest,400).contains("NotAuthorized"),"WS replay blocked at network endpoint");

            s.setCaptureEpoch(10,480,848);
            s.publish(data,640,480,9);check(s.frame==null&&s.soap.width==480,"stale raw frames blocked");
            s.setCaptureEpoch(11,640,480);s.publish(data,640,480,11);check(s.frame!=null,"current capture epoch allowed");
            String usersPath="/onvif/device_service",users=soap(OnvifSoap.DEVICE,"GetUsers","");
            String usersChallenge=http(s,usersPath,null,users,401);
            String usersAuth=digest(usersChallenge,"POST",usersPath,"MYO-test",pw,true);
            // GetUsers shares the HTTP nonce; use a fresh cnonce to avoid replay protection.
            String nn=usersChallenge.split("nonce=\"")[1].split("\"")[0];
            String aa=DigestAuth.md5("MYO-test:"+DigestAuth.REALM+":"+pw),bb=DigestAuth.md5("POST:"+usersPath);
            usersAuth=usersAuth.replace("abc123","abc456").replace(DigestAuth.md5(aa+":"+nn+":00000001:abc123:auth:"+bb),DigestAuth.md5(aa+":"+nn+":00000001:abc456:auth:"+bb));
            check(http(s,usersPath,usersAuth,users,200).contains("<tt:Username>MYO-test</tt:Username>"),"custom ONVIF username");
            try(Socket sock=new Socket(s.net.address,s.rtsp.getLocalPort())){
                sock.setSoTimeout(3000);BufferedReader in=new BufferedReader(new InputStreamReader(sock.getInputStream(),StandardCharsets.US_ASCII));
                String uri=s.soap.rtsp;
                Resp r=rtsp(sock,in,"DESCRIBE",uri,"",1);check(r.status.contains("401"),"RTSP password required");
                String rtspAuth=digest(r.headers.get("www-authenticate"),"DESCRIBE",uri,"MYO-test",pw,false);
                r=rtsp(sock,in,"DESCRIBE",uri,"Authorization: "+rtspAuth+"\r\n",2);check(r.status.contains("200")&&r.body.contains("JPEG/90000"),"RTSP SDP");
                try(DatagramSocket rtp=new DatagramSocket(null);DatagramSocket rtcp=new DatagramSocket(null)){
                    boolean ok=false;
                    for(int p=41000;p<41100;p+=2){
                        try{rtp.bind(new InetSocketAddress(s.net.address,p));rtcp.bind(new InetSocketAddress(s.net.address,p+1));ok=true;break;}catch(Exception e){break;}
                    }
                    check(ok,"test UDP port pair");
                    r=rtsp(sock,in,"SETUP",uri+"/trackID=0","Transport: RTP/AVP;unicast;destination=8.8.8.8;client_port="+rtp.getLocalPort()+"-"+rtcp.getLocalPort()+"\r\n",3);check(r.status.contains("461"),"third-party RTP destination blocked");
                    r=rtsp(sock,in,"SETUP",uri+"/trackID=0","Transport: RTP/AVP;unicast;client_port="+rtp.getLocalPort()+"-"+rtcp.getLocalPort()+"\r\n",4);check(r.status.contains("200"),"RTP UDP setup");
                    String sess=r.headers.get("session").split(";")[0];
                    int receiverPort=Integer.parseInt(r.headers.get("transport").split("server_port=")[1].split(";")[0].split("-")[1]);
                    r=rtsp(sock,in,"PLAY",uri,"Session: "+sess+"\r\n",5);check(r.status.contains("200")&&r.headers.get("rtp-info").matches(".*rtptime=[0-9]+"),"RTP play / unsigned timestamp");
                    rtp.setSoTimeout(3000);DatagramPacket pkt=new DatagramPacket(new byte[1500],1500);rtp.receive(pkt);check((pkt.getData()[1]&127)==26,"actual JPEG RTP on UDP");
                    byte[] rr=new byte[32];rr[0]=(byte)0x81;rr[1]=(byte)201;RtpJpeg.put16(rr,2,7);
                    System.arraycopy(pkt.getData(),8,rr,8,4);
                    rtcp.send(new DatagramPacket(rr,rr.length,s.net.address,receiverPort));
                    long until=System.nanoTime()+2_000_000_000L;while(s.receiverReports.get()==0&&System.nanoTime()<until)Thread.sleep(20);
                    check(s.receiverReports.get()>0,"RTCP report received from authenticated client");
                    r=rtsp(sock,in,"TEARDOWN",uri,"Session: "+sess+"\r\n",6);check(r.status.contains("200"),"teardown");
                }
            }
        }finally{s.close();}
        // Parallel Windows SOAP operations wait on one phone decision instead of returning 403.
        final java.util.concurrent.atomic.AtomicReference<PairRequest> pending=new java.util.concurrent.atomic.AtomicReference<>();
        final CountDownLatch prompted=new CountDownLatch(1);final java.util.concurrent.atomic.AtomicInteger prompts=new java.util.concurrent.atomic.AtomicInteger();
        NativeCameraServer parallel=new NativeCameraServer(LocalNetwork.loopbackForTest(),UUID.randomUUID().toString(),"MYO-test",pw,new NativeCameraServer.Trust(){public String known(){return null;}public void save(String p){}},r->{prompts.incrementAndGet();pending.set(r);prompted.countDown();},0,0,false);
        ExecutorService clients=Executors.newFixedThreadPool(2);
        try{
            String p="/onvif/media_service",request=soap(OnvifSoap.MEDIA,"GetProfiles","");
            String a=digest(http(parallel,p,null,request,401),"POST",p,"MYO-test",pw,true),b=digest(http(parallel,p,null,request,401),"POST",p,"MYO-test",pw,true);
            Future<String> one=clients.submit(()->http(parallel,p,a,request,200));check(prompted.await(2,TimeUnit.SECONDS),"phone prompt");
            Future<String> two=clients.submit(()->http(parallel,p,b,request,200));Thread.sleep(180);pending.get().finish(true);
            check(one.get(3,TimeUnit.SECONDS).contains("cep-profile")&&two.get(3,TimeUnit.SECONDS).contains("cep-profile")&&prompts.get()==1,"parallel requests share one authenticated approval");
        }finally{parallel.close();clients.shutdownNow();}
        NativeCameraServer automatic=new NativeCameraServer(LocalNetwork.loopbackForTest(),UUID.randomUUID().toString(),"MYO-test",pw,new NativeCameraServer.Trust(){public String known(){return null;}public void save(String peer){}},r->{throw new AssertionError("automatic pairing must not require a dialog");},0,0,false);
        try{
            automatic.armAutomaticPairing();automatic.startAdvertisement();
            String q="/onvif/media_service",request=soap(OnvifSoap.MEDIA,"GetProfiles","");
            check(automatic.automaticPairing()&&automatic.discoverable(),"automatic cable pairing and early discovery");
            String challenge=http(automatic,q,null,request,401);
            check(http(automatic,q,digest(challenge,"POST",q,"MYO-test","wrong-password",true),request,401).contains("Digest")&&automatic.approvedAddress()==null,"incorrect account never receives auto approval");
            check(NativeCameraTest.call(automatic,q,"GetProfiles","").contains("cep-profile")&&automatic.approvedAddress()!=null&&!automatic.automaticPairing(),"one correct account receives automatic approval");
        }finally{automatic.close();}
        System.out.println("PASS: immediate discovery, dual WS-Discovery protocol probes and automatic authenticated USB pairing.");
        AtomicBoolean cable=new AtomicBoolean(true);
        NativeCameraServer guarded=new NativeCameraServer(LocalNetwork.loopbackForTest(),UUID.randomUUID().toString(),"MYO-test",pw,new NativeCameraServer.Trust(){public String known(){return null;}public void save(String peer){}},req->req.finish(false),0,0,false,false,cable::get);
        try{
            check(guarded.cableAllowed(),"valid cable permits session");
            cable.set(false);Thread.sleep(250);
            check(!guarded.cableAllowed(),"cable loss revokes server output");
            cable.set(true);Thread.sleep(250);
            check(!guarded.cableAllowed(),"stale authenticated session cannot return");
            try(Socket rejected=new Socket("127.0.0.1",guarded.http.getLocalPort())){
                rejected.setSoTimeout(2000);
                check(rejected.getInputStream().read()==-1,"revoked cable rejects socket");
            }
        }finally{guarded.close();}
        System.out.println("PASS: fail-closed USB guard rejects new sockets and cannot revive a revoked session.");
        System.out.println("PASS: HTTP Digest/qop/legacy/absolute URI, WS-Security nonce and timestamp, keep-alive and Expect 100, parallel/explicit pairing, persistent ONVIF profiles, RTP/JPEG, RTSP auth, local UDP, third-party destinations blocked");
    }
}

