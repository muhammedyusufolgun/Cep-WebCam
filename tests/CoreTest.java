package tr.olgun.cepwebcam;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CoreTest {
 static void check(boolean state,String msg){if(!state)throw new AssertionError(msg);}
 static InetAddress ip(String value)throws Exception{return InetAddress.getByName(value);}
 public static void main(String[] args)throws Exception{
   byte[] src={0,1,2,3,4,5,6,7, 10,11,12,13};
   check(Arrays.equals(Nv21.transform(src,4,2,90,false,null),new byte[]{4,0,5,1,6,2,7,3,10,11,12,13}),"90");
   check(Arrays.equals(Nv21.transform(src,4,2,180,false,null),new byte[]{7,6,5,4,3,2,1,0,12,13,10,11}),"180");
   check(Arrays.equals(Nv21.transform(src,4,2,270,false,null),new byte[]{3,7,2,6,1,5,0,4,12,13,10,11}),"270");
   check(Arrays.equals(Nv21.transform(src,4,2,0,true,null),new byte[]{3,2,1,0,7,6,5,4,12,13,10,11}),"mirror");
   check(CredentialRules.validUser("MYO.user")&&!CredentialRules.validUser("bad:user"),"local custom username validation");
   check(CredentialRules.validPassword("MySecret123!")&&!CredentialRules.validPassword("123456789012")&&!CredentialRules.validPassword("short"),"password validation");
   check(Arrays.equals(Nv21.resizeCrop(src,4,2,2,2,null),new byte[]{0,1,4,5,10,11}),"even centered NV21 crop");
   byte[] maskImage=src.clone();
   BackgroundMask.apply(maskImage,4,2,new float[]{1,0,1,0},2,2,null);
   check(Arrays.equals(maskImage,new byte[]{0,1,16,16,4,5,16,16,10,11,(byte)128,(byte)128}),"person only masked Y and UV");
   byte[] replacement=new byte[12];Arrays.fill(replacement,(byte)55);maskImage=src.clone();
   BackgroundMask.apply(maskImage,4,2,new float[]{1,0,1,0},2,2,replacement);
   check(maskImage[0]==0&&maskImage[2]==55&&maskImage[10]==55,"custom background");
   BackgroundMask.apply(maskImage,4,2,null,2,2,replacement);check(maskImage[0]==16&&maskImage[8]==(byte)128,"failed mask black");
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
   System.out.println("PASS: home Wi-Fi priority, explicit hotspot, no automatic fallback, network identity, private subnet, public/CGNAT/broadcast denial, YUV rotation/mirror.");
 }
}
