package tr.olgun.cepwebcam;

/** Only Android's confirmed USB webcam function can enumerate a native Windows webcam. */
final class UsbPolicy {
    static final String ACTION="android.hardware.usb.action.USB_STATE";
    enum State { UNKNOWN, DETACHED, SETUP_REQUIRED, NEGOTIATING, READY }
    static State classify(boolean reported,boolean connected,boolean configured,boolean webcam){
        if(!reported)return State.UNKNOWN;
        if(!connected)return State.DETACHED;
        if(!webcam)return State.SETUP_REQUIRED;
        return configured?State.READY:State.NEGOTIATING;
    }
    static boolean attached(State s){
        return s==State.SETUP_REQUIRED||s==State.NEGOTIATING||s==State.READY;
    }
    static boolean previewAllowed(State s){return !attached(s);}
    static boolean previewAutoStart(State s){return s==State.DETACHED;}
    /** One automatic handoff per cable insertion; no loops on returning from Settings. */
    static final class SetupGate {
        private boolean offered;
        private long detachedSince=-1;
        void observe(State s,long elapsed){
            if(s==State.DETACHED){
                if(detachedSince<0)detachedSince=elapsed;
                if(stableDetached(elapsed))offered=false;
            }else detachedSince=-1;
        }
        boolean stableDetached(long elapsed){return detachedSince>=0&&elapsed-detachedSince>=1500;}

        boolean shouldOffer(State s,boolean foreground,boolean releasing){
            if(s!=State.SETUP_REQUIRED||!foreground||releasing||offered)return false;
            offered=true;return true;
        }
        void manualOffer(){offered=true;}
    }
}
