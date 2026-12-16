package tr.olgun.cepwebcam;

import java.util.Locale;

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
    static boolean interfaceName(String name){
        return name!=null&&name.toLowerCase(Locale.US).matches("(rndis|usb|ncm)[0-9]+");
    }
}

