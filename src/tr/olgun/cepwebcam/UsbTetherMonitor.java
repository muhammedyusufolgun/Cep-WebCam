package tr.olgun.cepwebcam;

import android.content.Context;
import android.os.Build;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.Executor;

/**
 * Android 16+ public TetheringManager callback. Reflection is only for SDK-35
 * build compatibility; no hidden/system APIs, privileged calls or setting changes.
 */
final class UsbTetherMonitor implements AutoCloseable {
    static final class State {
        final boolean known;
        final Set<String> usbInterfaces;
        State(boolean known,Set<String> names){this.known=known;usbInterfaces=Collections.unmodifiableSet(new HashSet<>(names));}
    }
    private static final State UNKNOWN=new State(false,Collections.emptySet());
    volatile State state=UNKNOWN;
    volatile boolean registered;
    private volatile Object callback;
    private Object manager;
    private Method unregister;
    boolean start(Context context,Executor executor,Runnable changed){
        if(Build.VERSION.SDK_INT<36)return false;
        if(registered)return true;
        try{
            Class<?> managerType=Class.forName("android.net.TetheringManager");
            Class<?> callbackType=Class.forName("android.net.TetheringManager$TetheringEventCallback");
            Class<?> ifaceType=Class.forName("android.net.TetheringInterface");
            final Method getType=ifaceType.getMethod("getType"),getInterface=ifaceType.getMethod("getInterface");
            final int usbType=managerType.getField("TETHERING_USB").getInt(null);
            int ncm=-1;
            try{ncm=managerType.getField("TETHERING_NCM").getInt(null);}catch(ReflectiveOperationException ignored){}
            final int ncmType=ncm;
            Object service=context.getSystemService(managerType);
            if(service==null)return false;
            Method register=managerType.getMethod("registerTetheringEventCallback",Executor.class,callbackType);
            unregister=managerType.getMethod("unregisterTetheringEventCallback",callbackType);
            manager=service;
            Object listener=Proxy.newProxyInstance(callbackType.getClassLoader(),new Class<?>[]{callbackType},(proxy,method,args)->{
                String name=method.getName();
                if("hashCode".equals(name))return System.identityHashCode(proxy);
                if("equals".equals(name))return args!=null&&args.length==1&&proxy==args[0];
                if("toString".equals(name))return "CepWebCam USB tether callback";
                if(!registered||callback!=proxy)return null;
                if("onTetheredInterfacesChanged".equals(name)){
                    try{
                        Set<String> usb=new HashSet<>();
                        if(args==null||args.length!=1||!(args[0] instanceof Set))throw new IllegalArgumentException("Tether status");
                        for(Object item:(Set<?>)args[0]){
                            if(!ifaceType.isInstance(item))throw new IllegalArgumentException("Tether interface");
                            int type=(Integer)getType.invoke(item);
                            if(type==usbType||(ncmType>=0&&type==ncmType)){
                                String iface=(String)getInterface.invoke(item);
                                if(UsbPolicy.validReportedInterface(iface))usb.add(iface);
                            }
                        }
                        if(registered&&callback==proxy)state=new State(true,usb);
                    }catch(Exception failed){if(registered&&callback==proxy)state=UNKNOWN;}
                    changed.run();
                }
                return null;
            });
            state=UNKNOWN;callback=listener;registered=true;
            register.invoke(service,executor,listener);
            return true;
        }catch(Exception|LinkageError ignored){close();return false;}
    }
    @Override public void close(){
        registered=false;state=UNKNOWN;
        Object old=callback;callback=null;Object service=manager;manager=null;
        if(old!=null&&service!=null&&unregister!=null)try{unregister.invoke(service,old);}catch(Exception ignored){}
        unregister=null;
    }
}
