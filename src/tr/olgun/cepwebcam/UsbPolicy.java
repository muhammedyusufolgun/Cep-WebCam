package tr.olgun.cepwebcam;

import java.util.Locale;
import java.util.Set;

/** USB gadget status must be confirmed by Android, never inferred from charging or Wi-Fi. */
final class UsbPolicy {
    static final String ACTION="android.hardware.usb.action.USB_STATE";
    // Yield even while the selected system webcam function is negotiating USB.
    static boolean systemOwnsCamera(boolean connected,boolean uvc){return connected&&uvc;}
    static boolean nativeCamera(boolean connected,boolean configured,boolean uvc){
        return connected&&configured&&uvc;
    }
    static boolean tetherReady(boolean connected,boolean configured,boolean rndis,boolean ncm,boolean uvc,boolean offline){
        return connected&&configured&&(rndis||ncm)&&!uvc&&offline;
    }
    /** Official system-reported USB type is authoritative, even on OEM-specific names.
     * Explicit physical disconnect, UVC and online mode always override it. */
    static boolean eligibleInterface(String name,boolean modernRegistered,boolean reportKnown,Set<String> confirmed,
            boolean connectedKnown,boolean connected,boolean configured,boolean rndis,boolean ncm,boolean uvc,boolean offline){
        if(!offline||uvc||(connectedKnown&&!connected))return false;
        if(modernRegistered&&reportKnown)return confirmed!=null&&confirmed.size()==1&&confirmed.contains(name)&&validReportedInterface(name);
        return tetherReady(connected,configured,rndis,ncm,uvc,offline)&&interfaceName(name);
    }
    static boolean validReportedInterface(String name){
        if(name==null||!name.matches("[A-Za-z0-9_.-]{1,32}"))return false;
        String n=name.toLowerCase(Locale.US);
        return !n.matches("(lo|wlan.*|swlan.*|ap[0-9].*|rmnet.*|ccmni.*|tun.*|tap.*|ppp.*|bt.*|p2p.*|vti.*|wg.*)");
    }
    static boolean interfaceName(String name){
        return name!=null&&name.toLowerCase(Locale.US).matches("(rndis|usb|ncm)[0-9]+");
    }
}

