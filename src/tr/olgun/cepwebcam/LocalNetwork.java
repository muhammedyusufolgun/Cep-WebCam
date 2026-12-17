package tr.olgun.cepwebcam;

import java.net.*;
import java.io.IOException;
import java.util.Objects;

/** A private IPv4 endpoint on one confirmed local interface. */
final class LocalNetwork {
    final InetAddress address;
    final int prefix;
    final String interfaceName;
    final boolean localTest,wifi;
    final long networkHandle;
    interface DatagramBinder {void bind(DatagramSocket socket)throws IOException;}
    private final DatagramBinder binder;
    private LocalNetwork(InetAddress address,int prefix,String interfaceName,boolean localTest,boolean systemVerified,boolean wifi,long networkHandle,DatagramBinder binder){
        if((!isPrivate(address)&&!(localTest&&address.isLoopbackAddress()))||prefix<8||prefix>30||
                (!localTest&&!(wifi?wifiInterface(interfaceName):systemVerified?UsbPolicy.validReportedInterface(interfaceName):UsbPolicy.interfaceName(interfaceName)))||
                (wifi&&(networkHandle==0||binder==null)))
            throw new IllegalArgumentException("Confirmed private local IPv4 subnet required");
        this.address=address;this.prefix=prefix;this.interfaceName=interfaceName;this.localTest=localTest;this.wifi=wifi;this.networkHandle=networkHandle;this.binder=binder;
    }
    static LocalNetwork usb(InetAddress address,int prefix,String name){return new LocalNetwork(address,prefix,name,false,false,false,0,null);}
    static LocalNetwork reportedUsb(InetAddress address,int prefix,String name){return new LocalNetwork(address,prefix,name,false,true,false,0,null);}
    static LocalNetwork loopbackForTest(){return new LocalNetwork(InetAddress.getLoopbackAddress(),8,"lo",true,false,false,0,null);}
    // Android's public TRANSPORT_WIFI and LinkProperties prove this is a Wi-Fi
    // network; the name check rejects virtual, cellular, and tether interfaces.
    static boolean wifiInterface(String name){
        return name!=null&&name.toLowerCase(java.util.Locale.US).matches("(wlan|wifi|wl)[A-Za-z0-9_.-]{1,26}");
    }
    static LocalNetwork wifi(InetAddress address,int prefix,String name,long handle,DatagramBinder binder){
        return new LocalNetwork(address,prefix,name,false,true,true,handle,binder);
    }
    void bindDatagram(DatagramSocket socket)throws IOException{if(binder!=null)binder.bind(socket);}
    DatagramSocket datagram(int port)throws IOException{
        DatagramSocket socket=new DatagramSocket(null);
        try{bindDatagram(socket);socket.bind(new InetSocketAddress(address,port));return socket;}
        catch(IOException|RuntimeException e){socket.close();throw e;}
    }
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
    String label(){return wifi?"Wi-Fi yerel ağı":"USB kablolu ağ";}
    @Override public boolean equals(Object other){
        if(!(other instanceof LocalNetwork))return false;
        LocalNetwork n=(LocalNetwork)other;
        return address.equals(n.address)&&prefix==n.prefix&&interfaceName.equals(n.interfaceName)&&localTest==n.localTest&&wifi==n.wifi&&networkHandle==n.networkHandle;
    }
    @Override public int hashCode(){return Objects.hash(address,prefix,interfaceName,localTest,wifi,networkHandle);}
}

