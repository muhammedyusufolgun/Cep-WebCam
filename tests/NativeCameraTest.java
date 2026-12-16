package tr.olgun.cepwebcam;

import java.net.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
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
    static class Resp{
        String status,body;Map<String,String> headers=new HashMap<>();
    }
    static Resp rtsp(Socket sock,BufferedReader in,String method,String uri,String extra,int cseq)throws Exception{
        sock.getOutputStream().write((method+" "+uri+" RTSP/1.0\r\nCSeq: "+cseq+"\r\n"+extra+"\r\n").getBytes(StandardCharsets.US_ASCII));
        Resp r=new Resp();r.status=in.readLine();
        while(true){String l=in.readLine();if(l==null||l.isEmpty())break;int i=l.indexOf(':');r.headers.put(l.substring(0,i).toLowerCase(Locale.US),l.substring(i+1).trim());}
        int n=Integer.parseInt(r.headers.getOrDefault("content-length","0"));char[] body=new char[n];int curr=0;while(curr<n){int v=in.read(body,curr,n-curr);if(v<0)break;curr+=v;}r.body=new String(body,0,curr);return r;
    }
    public static void main(String[] args)throws Exception{
        String pw="9fe81242ac018ded";
        DigestAuth auth=new DigestAuth("cep",pw,true);
        String valid=digest(auth.challenge(),"POST","/onvif/media_service","cep",pw,true);
        check(!auth.verify(valid,"GET","/onvif/media_service"),"method protected");
        check(auth.verify(valid,"POST","/onvif/media_service"),"digest valid");
        check(!auth.verify(valid,"POST","/onvif/media_service"),"nonce count replay rejected");
        check(!auth.verify(digest(auth.challenge(),"POST","/onvif/media_service","cep","wrong",true),"POST","/onvif/media_service"),"bad password");
        String discovery=NativeCameraServer.discoveryMessage(NativeCameraServer.D05,"ProbeMatches","urn:uuid:request","123","http://192.168.1.2:8080/onvif/device_service",1,2);
        Document d=OnvifSoap.parse(discovery.getBytes(StandardCharsets.UTF_8));check(discovery.contains("NetworkVideoTransmitter")&&discovery.contains("urn:uuid:request")&&OnvifSoap.first(d.getDocumentElement(),"ProbeMatch")!=null,"WS-Discovery reply");
        try{OnvifSoap.parse("<!DOCTYPE x [<!ENTITY d SYSTEM 'http://example.com'>]><x>&d;</x>".getBytes(StandardCharsets.UTF_8));throw new AssertionError("external entity");}catch(IOException expected){}
        BufferedImage image=new BufferedImage(640,480,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<480;y++)for(int x=0;x<640;x++)image.setRGB(x,y,(x*19+y*123)&0xffffff);
        ByteArrayOutputStream jpeg=new ByteArrayOutputStream();check(ImageIO.write(image,"jpeg",jpeg),"JVM JPEG");
        byte[] data=jpeg.toByteArray();RtpJpeg frame=RtpJpeg.parse(data);check(frame.width==640&&frame.height==480,"JPEG dimensions");
        List<byte[]> packets=new ArrayList<>();int seq=frame.send(100,9000,123,(p,n)->packets.add(Arrays.copyOf(p,n)));
        check(packets.size()>1&&seq==(100+packets.size())&&packets.get(0)[17]==(byte)255&&RtpJpeg.u16(packets.get(0),22)==128,"quant tables / RTP packetization");
        check((packets.get(packets.size()-1)[1]&128)!=0&&packets.stream().allMatch(p->p.length<=1200),"last marker / MTU");
        AtomicBoolean permit=new AtomicBoolean(false);String[] saved={null};
        NativeCameraServer s=new NativeCameraServer(LocalNetwork.loopbackForTest(),UUID.randomUUID().toString(),"MYO-test",pw,new NativeCameraServer.Trust(){public String known(){return saved[0];}public void save(String p){saved[0]=p;}},r->r.finish(permit.get()),0,0,false);
        try{
            s.publish(data,640,480);
            String path="/onvif/media_service",body=soap(OnvifSoap.MEDIA,"GetProfiles","");
            check(http(s,"/onvif/device_service",null,soap(OnvifSoap.DEVICE,"GetDeviceInformation",""),200).contains("<tds:Manufacturer>MYO</tds:Manufacturer>"),"device info MYO");
            String wsd="<s:Envelope xmlns:s=\""+OnvifSoap.SOAP+"\" xmlns:a=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\"><s:Header><a:Action>"+OnvifSoap.TRANSFER_OLD+"/Get</a:Action><a:MessageID>urn:uuid:test</a:MessageID></s:Header><s:Body/></s:Envelope>";
            String meta=http(s,"/onvif/device_service",null,wsd,200);
            check(meta.contains("MYO (Cep-WebCam)")&&meta.contains("urn:uuid:test")&&!meta.contains(pw),"WSD device metadata");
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
                    r=rtsp(sock,in,"PLAY",uri,"Session: "+sess+"\r\n",5);check(r.status.contains("200"),"RTP play");
                    rtp.setSoTimeout(3000);DatagramPacket pkt=new DatagramPacket(new byte[1500],1500);rtp.receive(pkt);check((pkt.getData()[1]&127)==26,"actual JPEG RTP on UDP");
                    r=rtsp(sock,in,"TEARDOWN",uri,"Session: "+sess+"\r\n",6);check(r.status.contains("200"),"teardown");
                }
            }
        }finally{s.close();}
        System.out.println("PASS: Digest password and replay, WSD XML, safe SOAP, approved ONVIF profiles, RTP/JPEG fragmentation, RTSP auth and live unicast UDP, rejected third-party destination");
    }
}
