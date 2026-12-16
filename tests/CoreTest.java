package tr.olgun.cepwebcam;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CoreTest {
 static void check(boolean state,String msg){if(!state)throw new AssertionError(msg);}
 static InetAddress ip(String value)throws Exception{return InetAddress.getByName(value);}
 static HttpURLConnection connect(String url)throws Exception{
   HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection(Proxy.NO_PROXY);
   c.setInstanceFollowRedirects(false);c.setConnectTimeout(2000);c.setReadTimeout(3000);return c;
 }
 static String get(String url,int expected)throws Exception {
   HttpURLConnection c=connect(url);
   try{check(c.getResponseCode()==expected,"GET "+expected+": "+url+" got "+c.getResponseCode());
     try(InputStream in=expected>=400?c.getErrorStream():c.getInputStream()){return new String(in.readAllBytes(),StandardCharsets.UTF_8);}
   }finally{c.disconnect();}
 }
 static HttpURLConnection post(String base,String code)throws Exception{
   HttpURLConnection c=connect(base+"connect");c.setRequestMethod("POST");c.setDoOutput(true);
   c.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
   byte[] body=("code="+code).getBytes(StandardCharsets.US_ASCII);
   c.setFixedLengthStreamingMode(body.length);
   try(OutputStream out=c.getOutputStream()){out.write(body);}
   return c;
 }
 static void codeStatus(StreamServer s,String code,int expected)throws Exception{
   HttpURLConnection c=post(s.baseUrl(),code);
   try{check(c.getResponseCode()==expected,"POST expected "+expected+" got "+c.getResponseCode());}finally{c.disconnect();}
 }
 static int rawStatus(String base,String host,String extra)throws Exception{
   URL u=new URL(base);
   try(Socket sock=new Socket(u.getHost(),u.getPort())){
     sock.setSoTimeout(2000);
     sock.getOutputStream().write(("GET / HTTP/1.1\r\nHost: "+host+"\r\n"+extra+"Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
     BufferedReader in=new BufferedReader(new InputStreamReader(sock.getInputStream(),StandardCharsets.US_ASCII));
     return Integer.parseInt(in.readLine().split(" ")[1]);
   }
 }
 public static void main(String[] args)throws Exception{
   byte[] src={0,1,2,3,4,5,6,7, 10,11,12,13};
   check(Arrays.equals(Nv21.transform(src,4,2,90,false,null),new byte[]{4,0,5,1,6,2,7,3,10,11,12,13}),"90");
   check(Arrays.equals(Nv21.transform(src,4,2,180,false,null),new byte[]{7,6,5,4,3,2,1,0,12,13,10,11}),"180");
   check(Arrays.equals(Nv21.transform(src,4,2,270,false,null),new byte[]{3,7,2,6,1,5,0,4,12,13,10,11}),"270");
   check(Arrays.equals(Nv21.transform(src,4,2,0,true,null),new byte[]{3,2,1,0,7,6,5,4,12,13,10,11}),"mirror");
   LocalNetwork home=new LocalNetwork(ip("192.168.1.20"),24,"wlan0",false);
   check(home.allows(ip("192.168.1.30")),"same subnet");
   check(!home.allows(ip("192.168.2.30")),"different subnet");
   check(!home.allows(ip("8.8.8.8")),"public blocked");
   check(!home.allows(ip("100.64.1.9")),"carrier network blocked");
   check(!home.allows(ip("192.168.1.0"))&&!home.allows(ip("192.168.1.255")),"network/broadcast blocked");
   check(!home.allows(ip("::1"))&&!home.allows(ip("127.0.0.1")),"non-local blocked");
   LocalNetwork hotspot=new LocalNetwork(ip("172.20.10.1"),28,"ap0",true);
   check(hotspot.allows(ip("172.20.10.2"))&&!hotspot.allows(ip("172.20.10.17")),"private hotspot subnet");
   check(LocalNetwork.select(java.util.List.of(home),java.util.List.of(hotspot),false,null)==home,"home Wi-Fi by default");
   check(LocalNetwork.select(java.util.List.of(),java.util.List.of(hotspot),false,null)==null,"no hotspot fallback");
   check(LocalNetwork.select(java.util.List.of(home),java.util.List.of(hotspot),true,null)==hotspot,"explicit hotspot only");
   check(LocalNetwork.select(java.util.List.of(home),java.util.List.of(),true,null)==null,"no Wi-Fi fallback in hotspot mode");
   LocalNetwork switched=new LocalNetwork(ip("192.168.1.20"),24,"wlan0",false,55);
   check(!home.equals(switched),"new Wi-Fi network handle stops existing session even with identical IP");

   try{new LocalNetwork(ip("100.64.0.4"),24,"rmnet0",false);throw new AssertionError("carrier bind permitted");}
   catch(IllegalArgumentException expected){}
   AtomicBoolean permit=new AtomicBoolean(false);
   StreamServer s=new StreamServer(ip("127.0.0.1"),InetAddress::isLoopbackAddress,r->r.finish(permit.get()));
   try {
     check(get(s.baseUrl(),200).contains("Bağlantı kodu"),"login rendered");
     check(get(s.baseUrl()+"stream.mjpg",404).contains("kontrol"),"anonymous stream rejected");
     String host=new URL(s.baseUrl()).getAuthority();
     check(rawStatus(s.baseUrl(),"foreign.example","")==403,"host enforcement");
     check(rawStatus(s.baseUrl(),host,"Origin: https://foreign.example\r\n")==403,"origin enforcement");
     check(rawStatus(s.baseUrl(),host,"Sec-Fetch-Site: cross-site\r\n")==403,"cross-site enforcement");
     check(get(s.url(),403).contains("onaylayın"),"unguessed token alone still blocked");
     String wrong=s.code().equals("00000000")?"11111111":"00000000";
     codeStatus(s,wrong,401);
     codeStatus(s,s.code(),403);
     check(s.approvedAddress()==null,"rejection enforced");
     check(get(s.url()+"stream.mjpg",403).contains("onaylayın"),"stream blocked after denial");
     permit.set(true);
     HttpURLConnection c=post(s.baseUrl(),s.code());
     check(c.getResponseCode()==303,"correct code and approval redirect");check(s.url().endsWith(c.getHeaderField("Location")),"correct session key");c.disconnect();
     check(s.approvedAddress()!=null,"client approval recorded");
     URL streamUrl=new URL(s.url()+"snapshot.jpg");
     try(Socket other=new Socket()){
       other.bind(new InetSocketAddress(ip("127.0.0.2"),0));
       other.connect(new InetSocketAddress(streamUrl.getHost(),streamUrl.getPort()),2000);
       other.setSoTimeout(2000);
       other.getOutputStream().write(("GET "+streamUrl.getPath()+" HTTP/1.1\r\nHost: "+host+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
       BufferedReader in=new BufferedReader(new InputStreamReader(other.getInputStream(),StandardCharsets.US_ASCII));
       check(in.readLine().contains("403"),"A second peer cannot use the approved session token");
     }
     check(get(s.url(),200).contains("stream.mjpg"),"viewer");
     check(!get(s.url()+"?clean=1",200).contains("Tam ekran"),"clean view");
     byte[] fake={(byte)255,(byte)216,1,2,3,(byte)255,(byte)217};s.publish(fake);
     c=connect(s.url()+"snapshot.jpg");check(c.getResponseCode()==200,"snapshot status");check(Arrays.equals(c.getInputStream().readAllBytes(),fake),"snapshot");c.disconnect();
     c=connect(s.url()+"stream.mjpg");check(c.getResponseCode()==200,"stream status");byte[] header=c.getInputStream().readNBytes(63);check(new String(header).contains("Content-Type: image/jpeg"),"MJPEG headers");c.disconnect();
     for(int i=0;i<9;i++)codeStatus(s,wrong,401);
     codeStatus(s,wrong,429);codeStatus(s,s.code(),429);
   } finally{s.close();}
   System.out.println("PASS: home Wi-Fi priority, explicit hotspot, no automatic fallback, private LAN/hotspot subnet, public/CGNAT/broadcast denial, Host/Origin, pairing denial/approval, session pinning, POST code, YUV rotation/mirror, MJPEG, snapshot, rate limit, shutdown.");
 }
}
