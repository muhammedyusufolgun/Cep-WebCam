package tr.olgun.cepwebcam;
import java.net.*;
import java.io.*;
import java.util.Arrays;
public final class CoreTest {
 static void check(boolean state,String msg){if(!state)throw new AssertionError(msg);}
 static HttpURLConnection connect(String url)throws Exception{
   HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
   c.setInstanceFollowRedirects(false);c.setConnectTimeout(2000);c.setReadTimeout(2000);return c;
 }
 static String get(String url,int expected)throws Exception{
   HttpURLConnection c=connect(url);check(c.getResponseCode()==expected,"HTTP "+expected+": "+url);
   try(InputStream in=expected>=400?c.getErrorStream():c.getInputStream()){return new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}finally{c.disconnect();}
 }
 public static void main(String[] args)throws Exception{
   byte[] src={0,1,2,3,4,5,6,7, 10,11,12,13};
   check(Arrays.equals(Nv21.transform(src,4,2,90,false,null),new byte[]{4,0,5,1,6,2,7,3,10,11,12,13}),"90");
   check(Arrays.equals(Nv21.transform(src,4,2,180,false,null),new byte[]{7,6,5,4,3,2,1,0,12,13,10,11}),"180");
   check(Arrays.equals(Nv21.transform(src,4,2,270,false,null),new byte[]{3,7,2,6,1,5,0,4,12,13,10,11}),"270");
   check(Arrays.equals(Nv21.transform(src,4,2,0,true,null),new byte[]{3,2,1,0,7,6,5,4,12,13,10,11}),"mirror");
   StreamServer s=new StreamServer(InetAddress.getLoopbackAddress());
   try {
     check(get(s.baseUrl(),200).contains("Bağlantı kodu"),"login rendered");
     check(get(s.baseUrl()+"stream.mjpg",404).contains("kontrol"),"anonymous stream rejected");
     String wrong=s.code().equals("00000000")?"11111111":"00000000";
     check(get(s.baseUrl()+"connect?code="+wrong,401).contains("yanlış"),"wrong code rejected");
     HttpURLConnection c=connect(s.baseUrl()+"connect?code="+s.code());
     check(c.getResponseCode()==303,"correct code redirect");check(s.url().endsWith(c.getHeaderField("Location")),"correct session key");c.disconnect();
     check(get(s.url(),200).contains("stream.mjpg"),"viewer");
     check(!get(s.url()+"?clean=1",200).contains("Tam ekran"),"clean view");
     byte[] fake={(byte)255,(byte)216,1,2,3,(byte)255,(byte)217};s.publish(fake);
     c=connect(s.url()+"snapshot.jpg");check(c.getResponseCode()==200,"snapshot status");check(Arrays.equals(c.getInputStream().readAllBytes(),fake),"snapshot");c.disconnect();
     c=connect(s.url()+"stream.mjpg");check(c.getResponseCode()==200,"stream status");byte[] header=c.getInputStream().readNBytes(63);check(new String(header).contains("Content-Type: image/jpeg"),"MJPEG headers");c.disconnect();
     for(int i=0;i<9;i++)get(s.baseUrl()+"connect?code="+wrong,401);
     get(s.baseUrl()+"connect?code="+wrong,429);
     get(s.baseUrl()+"connect?code="+s.code(),429);
   } finally{s.close();}
   System.out.println("PASS: YUV rotation/mirror, HTTP login, invalid code, MJPEG, snapshot, clean viewer, rate limit, shutdown.");
 }
}
