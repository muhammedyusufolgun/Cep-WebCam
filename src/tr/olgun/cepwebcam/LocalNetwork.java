package tr.olgun.cepwebcam;

import java.net.*;
import java.util.Objects;
import java.util.List;

/** An IPv4 address/prefix on the selected local Wi-Fi or phone hotspot.
 * No public, cellular, VPN, multicast or wildcard binding is permitted.
 */
final class LocalNetwork {
    final InetAddress address;
    final int prefix;
    final String interfaceName;
    final boolean hotspot;
    final long networkId;
    final boolean localTest;
    LocalNetwork(InetAddress address,int prefix,String interfaceName,boolean hotspot) {
        this(address,prefix,interfaceName,hotspot,0);
    }
    LocalNetwork(InetAddress address,int prefix,String interfaceName,boolean hotspot,long networkId) {
        this(address,prefix,interfaceName,hotspot,networkId,false);
    }
    private LocalNetwork(InetAddress address,int prefix,String interfaceName,boolean hotspot,long networkId,boolean localTest){
        if((!isPrivate(address)&&!(localTest&&address.isLoopbackAddress()))||prefix<8||prefix>30||interfaceName==null||interfaceName.isEmpty())
            throw new IllegalArgumentException("A private IPv4 Wi-Fi subnet is required");
        this.address=address;this.prefix=prefix;this.interfaceName=interfaceName;this.hotspot=hotspot;this.networkId=networkId;this.localTest=localTest;
    }
    // Test-only endpoint cannot bind or send to any non-loopback address.
    static LocalNetwork loopbackForTest(){return new LocalNetwork(InetAddress.getLoopbackAddress(),8,"lo",false,0,true);}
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
        if(!isPrivate(peer))return false;
        long mask=(0xffffffffL<<(32-prefix))&0xffffffffL;
        long net=numeric(address)&mask,p=numeric(peer);
        return (p&mask)==net&&p!=net&&p!=(net|(~mask&0xffffffffL));
    }
    // Never fall back to hotspot or another transport without a deliberate mode change.
    static LocalNetwork select(List<LocalNetwork> wifi,List<LocalNetwork> hotspot,boolean hotspotSelected,LocalNetwork existing){
        List<LocalNetwork> candidates=hotspotSelected?hotspot:wifi;
        if(existing!=null&&candidates.contains(existing))return existing;
        return candidates.isEmpty()?null:candidates.get(0);
    }
    String label(){return hotspot?"Mobil erişim noktası":"Ev Wi-Fi";}
    @Override public boolean equals(Object other){
        if(!(other instanceof LocalNetwork))return false;
        LocalNetwork n=(LocalNetwork)other;
        return address.equals(n.address)&&prefix==n.prefix&&interfaceName.equals(n.interfaceName)&&hotspot==n.hotspot&&networkId==n.networkId&&localTest==n.localTest;
    }
    @Override public int hashCode(){return Objects.hash(address,prefix,interfaceName,hotspot,networkId,localTest);}
}
