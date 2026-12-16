package tr.olgun.cepwebcam;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.hardware.camera2.*;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.*;

final class CaptureEngine {
    interface Listener {
        void ready(int width,int height);
        void frame(byte[] jpg,int width,int height);
        void error(String message);
        void effectWarning();
        void codec(boolean avc);
        void avcConfig(RtpAvc.Config config);
        void avcFrame(RtpAvc frame);
        boolean keyFrameRequested();
    }
    final CameraManager manager;
    final boolean front;
    final int wantedHeight,outputWidth,outputHeight;
    final SelfieEffects effects;
    AvcEncoder avc;final boolean preferAvc;long avcStarted;boolean avcReady;
    boolean effectWarning;
    Runnable closeDone;boolean cleaned,cleanupStarted,deviceClosed;
    byte[] sized;
    final Listener listener;
    final HandlerThread worker=new HandlerThread("cepwebcam-camera");
    Handler handler;
    volatile boolean closed,mirror,failed;
    volatile int displayDegrees,extraRotation;
    CameraDevice camera;
    boolean opening;
    CameraCaptureSession session;
    ImageReader reader;
    int sensorRotation;
    int quality;
    byte[] nv21,rotated;
    final ByteArrayOutputStream jpeg=new ByteArrayOutputStream(256000);
    long lastFrame;
    CaptureEngine(Context context,boolean front,int wantedHeight,boolean mirror,int rotation,boolean portrait,int effect,java.io.File imageFile,boolean preferAvc,Listener listener) {
        this.preferAvc=preferAvc;this.manager=(CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
        this.front=front;this.wantedHeight=wantedHeight;this.mirror=mirror;
        outputWidth=portrait?wantedHeight:Nv21.longSide(wantedHeight);outputHeight=portrait?Nv21.longSide(wantedHeight):wantedHeight;
        effects=new SelfieEffects(context,effect,imageFile,outputWidth,outputHeight);
        this.displayDegrees=rotation;this.listener=listener;this.quality=wantedHeight>=1080?82:78;
    }
    void start(){worker.start();handler=new Handler(worker.getLooper());handler.post(this::open);}
    @SuppressLint("MissingPermission")
    private void open(){
        if(closed)return;
        if(preferAvc)try{
            avc=new AvcEncoder(outputWidth,outputHeight,wantedHeight>=1080?12:18,new AvcEncoder.Listener(){
                public void config(RtpAvc.Config config){listener.avcConfig(config);}
                public void frame(RtpAvc frame){avcReady=true;listener.avcFrame(frame);}
            });listener.codec(true);
        }catch(Exception e){avc=null;listener.codec(false);}
        else listener.codec(false);
        try{
            String chosen=null;
            int desired=front?CameraCharacteristics.LENS_FACING_FRONT:CameraCharacteristics.LENS_FACING_BACK;
            for(String id:manager.getCameraIdList()){
                Integer facing=manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if(facing!=null&&facing==desired){chosen=id;break;}
            }
            if(chosen==null){fail("Seçilen kamera bulunamadı.");return;}
            CameraCharacteristics cc=manager.getCameraCharacteristics(chosen);
            Integer angle=cc.get(CameraCharacteristics.SENSOR_ORIENTATION);sensorRotation=angle==null?90:angle;
            android.hardware.camera2.params.StreamConfigurationMap map=cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(map==null)throw new IllegalStateException();
            Size size=chooseSize(map.getOutputSizes(ImageFormat.YUV_420_888),wantedHeight);
            reader=ImageReader.newInstance(size.getWidth(),size.getHeight(),ImageFormat.YUV_420_888,3);
            reader.setOnImageAvailableListener(this::image,handler);
            opening=true;
            manager.openCamera(chosen,new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice c){
                    opening=false;camera=c;deviceClosed=false;if(closed){cleanup();return;}configure(cc,size);
                }
                public void onDisconnected(CameraDevice c){opening=false;camera=c;c.close();if(closed){cleanup();return;}fail("Kamera bağlantısı kesildi.");}
                public void onError(CameraDevice c,int e){opening=false;camera=c;c.close();if(closed){cleanup();return;}fail("Kamera açılamadı. Başka bir uygulama kullanıyor olabilir (kod "+e+").");}
                @Override public void onClosed(CameraDevice c){deviceClosed=true;if(cleanupStarted)finishCleanup();}
            },handler);
        }catch(SecurityException e){opening=false;fail("Kamera izni yok.");}
        catch(Exception e){opening=false;fail("Kamera başlatılamadı: "+e.getClass().getSimpleName());}
    }
    static Size chooseSize(Size[] sizes,int height){
        if(sizes==null||sizes.length==0)throw new IllegalArgumentException("YUV output unavailable");
        final int width=height*16/9;
        Size best=null;double score=Double.POSITIVE_INFINITY;
        for(Size s:sizes){
            int w=s.getWidth(),h=s.getHeight();
            if((w&1)!=0||(h&1)!=0)continue;
            int l=Math.max(w,h),a=Math.min(w,h);
            double diff=Math.abs(Math.log((double)l*a/(width*(double)height)));
            double ratio=Math.abs((double)l/a-16.0/9)*0.6;
            double oversize=(l>width*1.15||a>height*1.15)?0.8:0;
            if(diff+ratio+oversize<score){score=diff+ratio+oversize;best=s;}
        }
        if(best==null)throw new IllegalArgumentException("No even YUV sizes");
        return best;
    }
    private void configure(CameraCharacteristics cc,Size size){
        try {
            Surface target=reader.getSurface();
            CaptureRequest.Builder request=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(target);
            int[] af=cc.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            if(af!=null)for(int m:af)if(m==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO){request.set(CaptureRequest.CONTROL_AF_MODE,m);break;}
            Range<Integer>[] ranges=cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if(ranges!=null&&ranges.length>0){
                Range<Integer> best=null;int score=Integer.MAX_VALUE;
                for(Range<Integer> r:ranges){
                    int s=Math.abs(r.getUpper()-30)*3+Math.abs(r.getLower()-15);
                    if(s<score){score=s;best=r;}
                }
                if(best!=null)request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,best);
            }
            camera.createCaptureSession(Collections.singletonList(target),new CameraCaptureSession.StateCallback(){
                public void onConfigured(CameraCaptureSession cs){
                    if(closed){cs.close();return;}
                    session=cs;
                    try{cs.setRepeatingRequest(request.build(),null,handler);listener.ready(outputWidth,outputHeight);}
                    catch(Exception e){fail("Canlı çekim başlatılamadı.");}
                }
                public void onConfigureFailed(CameraCaptureSession cs){cs.close();fail("Bu kamera ayarı desteklenmiyor. Daha düşük çözünürlük deneyin.");}
            },handler);
        }catch(Exception e){fail("Kamera oturumu oluşturulamadı.");}
    }
    private void image(ImageReader r){
        try(Image img=r.acquireLatestImage()){
            if(img==null||closed)return;
            long now=SystemClock.elapsedRealtime();
            if(now-lastFrame<(wantedHeight>=1080?83:55))return;
            lastFrame=now;
            Rect crop=img.getCropRect();int w=crop.width(),h=crop.height();
            if((w&1)!=0||(h&1)!=0||(crop.left&1)!=0||(crop.top&1)!=0)return;
            int area=w*h,n=area*3/2;
            if(nv21==null||nv21.length!=n){nv21=new byte[n];rotated=new byte[n];}
            Image.Plane[] p=img.getPlanes();
            copyY(p[0],crop,nv21,w,h);
            copyUV(p[2],p[1],crop,nv21,w,h);
            int rot=(sensorRotation+(front?displayDegrees:-displayDegrees)+extraRotation+720)%360;
            byte[] data=Nv21.transform(nv21,w,h,rot,mirror,rotated);
            int ow=(rot==90||rot==270)?h:w,oh=(rot==90||rot==270)?w:h;
            data=Nv21.resizeCrop(data,ow,oh,outputWidth,outputHeight,sized);
            if(ow!=outputWidth||oh!=outputHeight)sized=data;
            if(!effects.apply(data)&&!effectWarning){effectWarning=true;listener.effectWarning();}
            if(closed)return;
            if(avc!=null){
                if(avcStarted==0)avcStarted=now;
                try{
                    avc.offer(data,SystemClock.elapsedRealtimeNanos()/1000,listener.keyFrameRequested());
                    if(!avcReady&&now-avcStarted>5000)throw new IllegalStateException("AVC produced no frame");
                }catch(Exception e){avc.close();avc=null;listener.codec(false);}
            }
            jpeg.reset();
            if(new YuvImage(data,ImageFormat.NV21,outputWidth,outputHeight,null).compressToJpeg(new Rect(0,0,outputWidth,outputHeight),quality,jpeg)){
                listener.frame(jpeg.toByteArray(),outputWidth,outputHeight);
            }
        }catch(Exception e){if(!closed)fail("Kamera görüntüsü işlenemedi. Çözünürlüğü düşürüp tekrar deneyin.");}
    }
    private static void copyY(Image.Plane p,Rect crop,byte[] dst,int w,int h){
        ByteBuffer b=p.getBuffer().duplicate();int base=b.position(),row=p.getRowStride(),pixel=p.getPixelStride();
        for(int y=0;y<h;y++){
            int pos=base+(crop.top+y)*row+crop.left*pixel;
            if(pixel==1){b.position(pos);b.get(dst,y*w,w);}
            else for(int x=0;x<w;x++)dst[y*w+x]=b.get(pos+x*pixel);
        }
    }
    private static void copyUV(Image.Plane v,Image.Plane u,Rect crop,byte[] dst,int w,int h){
        ByteBuffer vb=v.getBuffer().duplicate(),ub=u.getBuffer().duplicate();
        int vp=vb.position(),up=ub.position(),vr=v.getRowStride(),ur=u.getRowStride(),vs=v.getPixelStride(),us=u.getPixelStride();
        int area=w*h,cw=w/2,ch=h/2;
        for(int y=0;y<ch;y++){
            int vi=vp+(crop.top/2+y)*vr+(crop.left/2)*vs,ui=up+(crop.top/2+y)*ur+(crop.left/2)*us,di=area+y*w;
            for(int x=0;x<cw;x++){dst[di+x*2]=vb.get(vi+x*vs);dst[di+x*2+1]=ub.get(ui+x*us);}
        }
    }
    private void fail(String msg){if(!closed&&!failed){failed=true;listener.error(msg);}}
    void close(){close(null);}
    void close(Runnable done){
        closeDone=done;closed=true;
        if(handler!=null)handler.post(()->{if(!opening)cleanup();else handler.postDelayed(this::cleanup,10000);});
    }
    private void cleanup(){
        if(cleanupStarted)return;cleanupStarted=true;
        if(avc!=null){avc.close();avc=null;}effects.close();
        try{if(session!=null)session.close();}catch(Exception ignored){}
        try{if(camera!=null)camera.close();}catch(Exception ignored){}
        try{if(reader!=null)reader.close();}catch(Exception ignored){}
        // CameraDevice onClosed confirms that the old sensor is released before opening another.
        if(camera!=null&&!deviceClosed)handler.postDelayed(this::finishCleanup,2500);
        else finishCleanup();
    }
    private void finishCleanup(){
        if(cleaned)return;cleaned=true;
        handler.removeCallbacksAndMessages(null);
        worker.quitSafely();if(closeDone!=null)closeDone.run();
    }
}
