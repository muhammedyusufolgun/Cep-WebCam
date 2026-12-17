package tr.olgun.cepwebcam;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CoreTest {
 static void check(boolean state,String msg){if(!state)throw new AssertionError(msg);}
 static InetAddress ip(String value)throws Exception{return InetAddress.getByName(value);}
 static byte[] referenceRotation(byte[] in,int w,int h,int rotation,boolean mirror){
   byte[] out=new byte[in.length];
   for(int channels:new int[]{1,2}){
     int W=channels==1?w:w/2,H=channels==1?h:h/2,base=channels==1?0:w*h;
     int ow=(rotation==90||rotation==270)?H:W;
     for(int y=0;y<H;y++)for(int x=0;x<W;x++){
       int dx,dy;
       switch(rotation){case 90:dx=H-1-y;dy=x;break;case 180:dx=W-1-x;dy=H-1-y;break;case 270:dx=y;dy=W-1-x;break;default:dx=x;dy=y;}
       if(mirror)dx=ow-1-dx;
       for(int c=0;c<channels;c++)out[base+(dy*ow+dx)*channels+c]=in[base+(y*W+x)*channels+c];
     }
   }
   return out;
 }
 static void liveVideoPolicy()throws Exception{
   byte[] raw=new byte[1280*720*3/2];new java.util.Random(17).nextBytes(raw);
   for(int rot:new int[]{0,90,180,270})for(boolean mirror:new boolean[]{false,true})
     check(Arrays.equals(Nv21.transform(raw,1280,720,rot,mirror,null),referenceRotation(raw,1280,720,rot,mirror)),"HD NV21 rotation "+rot+"/"+mirror);
   LiveVideo.Latest<Integer> q=new LiveVideo.Latest<>();
   check(q.offer(1)==null&&q.offer(2)==1&&q.offer(3)==2&&q.take()==3&&q.poll()==null,"latest-only bounded mailbox");
   check(q.offer(7)==null&&q.close()==7&&q.take()==null&&q.offer(9)==9,"shutdown discards old frames");
   LiveVideo.FrameClock clock=new LiveVideo.FrameClock();int accepted=0;
   long t=10_000_000_000L;
   for(int i=0;i<30;i++)if(clock.accept(t+i*33_333_333L,30))accepted++;
   check(accepted==30,"no accidental 15 FPS cap on 30 FPS sensor");
   LiveVideo.AdaptiveJpeg policy=new LiveVideo.AdaptiveJpeg();
   for(int i=0;i<30;i++)policy.observe(200000,80_000_000L);
   check(policy.quality()==LiveVideo.MIN_QUALITY&&policy.fps()==LiveVideo.MIN_FPS,"congestion reduces JPEG size and rate, not resolution");
   for(int i=0;i<120;i++)policy.observe(12000,1000000L);
   check(policy.fps()==LiveVideo.MAX_FPS&&policy.quality()>LiveVideo.MIN_QUALITY,"automatic FPS and quality recovery");
   System.out.println("PASS: newest-frame mailbox, responsive 30 FPS clock, adaptive JPEG budget and bit-exact HD rotation/mirror.");
 }
 public static void main(String[] args)throws Exception{
   liveVideoPolicy();
   byte[] src={0,1,2,3,4,5,6,7, 10,11,12,13};
   check(Arrays.equals(Nv21.transform(src,4,2,90,false,null),new byte[]{4,0,5,1,6,2,7,3,10,11,12,13}),"90");
   check(Arrays.equals(Nv21.transform(src,4,2,180,false,null),new byte[]{7,6,5,4,3,2,1,0,12,13,10,11}),"180");
   check(Arrays.equals(Nv21.transform(src,4,2,270,false,null),new byte[]{3,7,2,6,1,5,0,4,12,13,10,11}),"270");
   check(Arrays.equals(Nv21.transform(src,4,2,0,true,null),new byte[]{3,2,1,0,7,6,5,4,12,13,10,11}),"mirror");
   check(CredentialRules.validUser("MYO.user")&&!CredentialRules.validUser("bad:user"),"local custom username validation");
   check(CredentialRules.validPassword("MySecret123!")&&!CredentialRules.validPassword("123456789012")&&!CredentialRules.validPassword("short"),"password validation");
   check(Arrays.equals(Nv21.resizeCrop(src,4,2,2,2,null),new byte[]{0,1,4,5,10,11}),"even centered NV21 crop");
   // Pure foreground should be bit-exact; pure background must be fully replaced.
   byte[] maskImage=src.clone();
   BackgroundMask.apply(maskImage,4,2,new float[]{1,1,1,1},2,2,null);
   check(Arrays.equals(maskImage,src),"confident foreground preserves all YUV channels");
   BackgroundMask.apply(maskImage,4,2,new float[]{0,0,0,0},2,2,null);
   check(Arrays.equals(maskImage,new byte[]{16,16,16,16,16,16,16,16,(byte)128,(byte)128,(byte)128,(byte)128}),"background fully black");
   byte[] replacement=new byte[12];Arrays.fill(replacement,(byte)55);maskImage=src.clone();
   BackgroundMask.apply(maskImage,4,2,new float[]{0,0,0,0},2,2,replacement);
   check(Arrays.equals(maskImage,replacement),"custom background exact");
   BackgroundMask.apply(maskImage,4,2,null,2,2,replacement);check(maskImage[0]==16&&maskImage[8]==(byte)128,"failed mask black");
   // Uniform illumination: a low-resolution split mask should create an actual soft edge.
   byte[] flat=new byte[8*4*3/2];Arrays.fill(flat,0,32,(byte)200);Arrays.fill(flat,32,flat.length,(byte)210);
   BackgroundMask.Refiner ref=new BackgroundMask.Refiner(8,4,2,1);
   byte[] softened=flat.clone();
   check(ref.apply(softened,new float[]{1,0},null),"valid edge matte");
   check((softened[0]&255)==200&&(softened[7]&255)==16,"solid person and background unchanged");
   check((softened[3]&255)>16&&(softened[3]&255)<200&&(softened[4]&255)>16&&(softened[4]&255)<200,"gradual interpolated edge");
   check((softened[34]&255)>128&&(softened[34]&255)<210,"edge chroma blended, not gray cutout");
   // A sharp luminance edge is used to align the segmentation transition.
   byte[] edge=flat.clone();for(int y=0;y<4;y++)for(int x=4;x<8;x++)edge[y*8+x]=40;
   ref.clear();ref.apply(edge,new float[]{1,0},null);
   check((ref.alpha[3]&255)>(BackgroundMask.opacity(.625f)*255+10)&&(ref.alpha[4]&255)<(BackgroundMask.opacity(.375f)*255),"joint edge guidance sharpens real boundary");
   // Near-threshold jitter is damped, but a disappearing person is hidden immediately.
   ref.clear();byte[] first=flat.clone();ref.apply(first,new float[]{.60f,.60f},null);
   int a1=ref.alpha[0]&255;byte[] second=flat.clone();ref.apply(second,new float[]{.66f,.66f},null);
   int a2=ref.alpha[0]&255,raw=Math.round(BackgroundMask.opacity(.66f)*255);
   check(a2>a1&&a2<raw,"static temporal matte stabilization");
   byte[] gone=flat.clone();ref.apply(gone,new float[]{0,0},null);
   check((gone[0]&255)==16&&(gone[31]&255)==16&&(gone[32]&255)==128,"no history ghost when foreground disappears");
   byte[] invalid=flat.clone();check(!ref.apply(invalid,new float[]{Float.NaN,1},null)&&invalid[0]==16,"invalid probability fail closed");
   // Image replacement shares the same soft matte and works in portrait geometry.
   BackgroundMask.Refiner portraitRef=new BackgroundMask.Refiner(4,8,1,2);
   byte[] portr=flat.clone(),bg=flat.clone();Arrays.fill(bg,(byte)72);
   check(portraitRef.apply(portr,new float[]{1,0},bg)&&portr[0]==flat[0]&&portr[31]==72,"portrait foreground and background");
   check((portr[12]&255)>72&&(portr[12]&255)<200,"portrait soft edge");
   System.out.println("PASS: soft person matte, real-edge guidance, color-preserving NV21 compositing, bounded temporal stabilization and fail-closed mask validation.");
   java.util.concurrent.atomic.AtomicBoolean wifiBound=new java.util.concurrent.atomic.AtomicBoolean(false);
   LocalNetwork wifi=LocalNetwork.wifi(ip("192.168.1.32"),24,"wlan0",101,socket->wifiBound.set(true));
   check(wifi.allows(ip("192.168.1.22"))&&!wifi.allows(ip("192.168.2.22"))&&!wifi.allows(ip("8.8.8.8"))&&!wifi.allows(ip("192.168.1.255")),"only same private Wi-Fi subnet");
   check(!wifi.equals(LocalNetwork.wifi(ip("192.168.1.32"),24,"wlan0",102,socket->{})),"new Android network handle revokes old session");
   try(java.net.DatagramSocket socket=new java.net.DatagramSocket()){wifi.bindDatagram(socket);check(wifiBound.get(),"Wi-Fi socket routing explicitly bound");}
   for(String name:new String[]{"rmnet0","tun0","usb0","rndis0","eth0","ap0"}){try{LocalNetwork.wifi(ip("192.168.1.32"),24,name,1,socket->{});throw new AssertionError("non Wi-Fi name "+name);}catch(IllegalArgumentException expected){}}
   System.out.println("PASS: confirmed Wi-Fi network handle, same private subnet, explicit UDP route binding and non-Wi-Fi interface rejection.");
   LocalNetwork usb=LocalNetwork.usb(ip("192.168.42.1"),24,"rndis0");
   check(usb.allows(ip("192.168.42.2")),"same USB subnet");
   check(!usb.allows(ip("192.168.43.2")),"different subnet");
   check(!usb.allows(ip("8.8.8.8"))&&!usb.allows(ip("100.64.1.9")),"public/carrier blocked");
   check(!usb.allows(ip("192.168.42.1"))&&!usb.allows(ip("192.168.42.0"))&&!usb.allows(ip("192.168.42.255")),"self/network/broadcast blocked");
   check(!usb.allows(ip("::1"))&&!usb.allows(ip("127.0.0.1")),"non-local blocked");
   byte[] gray=src.clone();BackgroundMask.grayscale(gray,4,2);
   check(Arrays.equals(Arrays.copyOf(gray,8),Arrays.copyOf(src,8)),"grayscale preserves luminance");
   check((gray[8]&255)==128&&(gray[11]&255)==128,"grayscale neutral chroma");
   check(UsbPolicy.systemOwnsCamera(true,true),"release camera to system before USB configuration");
   check(!UsbPolicy.systemOwnsCamera(false,true),"disconnected function does not own camera");
   check(!UsbPolicy.systemOwnsCamera(true,false),"ordinary USB connection permits local preview");
   check(UsbPolicy.nativeCamera(true,true,true),"configured UVC");
   check(!UsbPolicy.nativeCamera(true,false,true)&&!UsbPolicy.nativeCamera(false,true,true),"no false UVC ready");
   check(UsbPolicy.tetherReady(true,true,true,false,false,true),"offline RNDIS");
   check(UsbPolicy.tetherReady(true,true,false,true,false,true),"offline NCM");
   check(!UsbPolicy.tetherReady(true,true,true,false,false,false),"online tether refused");
   check(!UsbPolicy.tetherReady(false,true,true,false,false,true),"disconnect refused");
   check(!UsbPolicy.tetherReady(true,false,true,false,false,true),"unconfigured refused");
   check(!UsbPolicy.tetherReady(true,true,false,false,false,true),"charging/file transfer refused");
   check(!UsbPolicy.tetherReady(true,true,true,false,true,true),"UVC cannot activate IP fallback");
   check(UsbPolicy.interfaceName("rndis0")&&UsbPolicy.interfaceName("ncm0")&&UsbPolicy.interfaceName("usb0"),"known USB interface names");
   for(String name:new String[]{"wlan0","ap0","rmnet0","eth0","tun0","usb","usbfoo","loopback"}){
       try{LocalNetwork.usb(ip("192.168.42.1"),24,name);throw new AssertionError("non-USB interface allowed: "+name);}
       catch(IllegalArgumentException expected){}
   }
   check(!usb.equals(LocalNetwork.usb(ip("192.168.42.1"),24,"ncm0")),"USB function change stops session");
   try{LocalNetwork.usb(ip("100.64.0.4"),24,"rndis0");throw new AssertionError("carrier bind permitted");}
   catch(IllegalArgumentException expected){}
   java.util.Set<String> reported=java.util.Collections.singleton("vendor_usb_gadget");
   check(UsbPolicy.eligibleInterface("vendor_usb_gadget",true,true,reported,true,true,false,false,false,false,true),"Android 16/17 verified USB type works without old RNDIS flags");
   check(UsbPolicy.eligibleInterface("vendor_usb_gadget",true,true,reported,false,false,false,false,false,false,true),"modern system verification when stickies incomplete");
   check(!UsbPolicy.eligibleInterface("vendor_usb_gadget",true,true,reported,true,false,true,true,false,false,true),"explicit physical disconnect wins");
   check(!UsbPolicy.eligibleInterface("vendor_usb_gadget",true,true,reported,true,true,false,false,false,false,false),"no online fallback");
   check(!UsbPolicy.eligibleInterface("wlan0",true,true,java.util.Collections.singleton("wlan0"),true,true,true,true,false,false,true),"wireless rejected even if reported");
   check(!UsbPolicy.eligibleInterface("vendor_usb_gadget",false,false,reported,true,true,true,true,false,false,true),"OEM name never accepted from guessing");
   check(UsbPolicy.eligibleInterface("rndis0",true,false,java.util.Collections.emptySet(),true,true,true,true,false,false,true),"safe legacy fallback while public callback unavailable");
   check(!UsbPolicy.eligibleInterface("rndis0",true,true,java.util.Collections.emptySet(),true,true,true,true,false,false,true),"explicit modern negative beats legacy");
   check(LocalNetwork.reportedUsb(ip("192.168.42.1"),24,"vendor_usb_gadget").allows(ip("192.168.42.2")),"verified OEM USB subnet");
   System.out.println("PASS: Android 16/17 USB interface confirmation, fail-closed fallback, explicit disconnect and offline protection.");
   System.out.println("PASS: USB UVC status, offline RNDIS/NCM policy, no Wi-Fi fallback, disconnect and interface change, private subnet and image transforms.");
 }
}

