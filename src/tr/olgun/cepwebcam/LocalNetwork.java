package tr.olgun.cepwebcam;

import java.net.*;
import java.util.Objects;

/** An IPv4 address on a confirmed USB gadget interface. No Wi-Fi or WAN binding. */
final class LocalNetwork {
    final InetAddress address;
    final int prefix;
    final String interfaceName;
    final boolean localTest;
    private LocalNetwork(InetAddress address,int prefix,String interfaceName,boolean localTest,boolean systemVerified){
        if((!isPrivate(address)&&!(localTest&&address.isLoopbackAddress()))||prefix<8||prefix>30||
                (!localTest&&!(systemVerified?UsbPolicy.validReportedInterface(interfaceName):UsbPolicy.interfaceName(interfaceName))))
            throw new IllegalArgumentException("Private USB gadget IPv4 subnet required");
        this.address=address;this.prefix=prefix;this.interfaceName=interfaceName;this.localTest=localTest;
    }
    static LocalNetwork usb(InetAddress address,int prefix,String name){return new LocalNetwork(address,prefix,name,false,false);}
    static LocalNetwork reportedUsb(InetAddress address,int prefix,String name){return new LocalNetwork(address,prefix,name,false,true);}
    static LocalNetwork loopbackForTest(){return new LocalNetwork(InetAddress.getLoopbackAddress(),8,"lo",true,false);}
    static boolean isPrivate(InetAddress a){
        if(!(a instanceof Inet4Address))return false;
        byte[] b=a.getAddress();int x=b[0]&255,y=b[1]&255;
        return x==10||(x==172&&y>=16&&y<=31)||(x==192&&y==168);
    }
    private static long numeric(InetAddress a){
        byte[] b=a.getAddress();return ((b[0]&255L)<<24)|((b[1]&255L)<<16)|((b[2]&255L)<<8)|(b[3]&255L);
    }
    boolean allows(InetAddress peer){
        if(localTest)return peer.isLoopbackAddress();
        if(!isPrivate(peer)||address.equals(peer))return false;
        long mask=(0xffffffffL<<(32-prefix))&0xffffffffL;
        long net=numeric(address)&mask,p=numeric(peer);
        return (p&mask)==net&&p!=net&&p!=(net|(~mask&0xffffffffL));
    }
    String label(){return "USB kablolu ağ";}
    @Override public boolean equals(Object other){
        if(!(other instanceof LocalNetwork))return false;
        LocalNetwork n=(LocalNetwork)other;
        return address.equals(n.address)&&prefix==n.prefix&&interfaceName.equals(n.interfaceName)&&localTest==n.localTest;
    }
    @Override public int hashCode(){return Objects.hash(address,prefix,interfaceName,localTest);}
}

