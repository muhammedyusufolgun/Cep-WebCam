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

