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
        void frame(byte[] jpg,int width,int height,long capturedAt);
        long recentSendNanos();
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
    Runnable closeDone;boolean cleaned,cleanupStarted,deviceClosed,sensorReleased,processingDone;
    byte[] sized;
    final Listener listener;
    final HandlerThread worker=new HandlerThread("cepwebcam-camera");
    Handler handler;
    volatile boolean closed,mirror,failed;
    volatile int displayDegrees,extraRotation;
    // Camera callbacks only copy pixels, then immediately release ImageReader buffers.
    final LiveVideo.Latest<RawFrame> pending=new LiveVideo.Latest<>();
    final ArrayDeque<byte[]> buffers=new ArrayDeque<>(3);
    final LiveVideo.AdaptiveJpeg adaptive=new LiveVideo.AdaptiveJpeg();
    final LiveVideo.FrameClock clock=new LiveVideo.FrameClock();
    Thread processor;
    static final class RawFrame {
        final byte[] data;final int w,h,rotation;final boolean mirror;final long time;
        RawFrame(byte[] data,int w,int h,int rotation,boolean mirror,long time){this.data=data;this.w=w;this.h=h;this.rotation=rotation;this.mirror=mirror;this.time=time;}
    }
    CameraDevice camera;
    boolean opening;
    CameraCaptureSession session;
    ImageReader reader;
    int sensorRotation;
    byte[] rotated;
    byte[] vRow,uRow;
    final ByteArrayOutputStream jpeg=new ByteArrayOutputStream(256000);

    CaptureEngine(Context context,boolean front,int wantedHeight,boolean mirror,int rotation,boolean portrait,int effect,java.io.File imageFile,boolean preferAvc,Listener listener) {
        this.preferAvc=preferAvc;this.manager=(CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
        this.front=front;this.wantedHeight=wantedHeight;this.mirror=mirror;
        int longSide=Nv21.longSide(wantedHeight);outputWidth=portrait?wantedHeight:longSide;outputHeight=portrait?longSide:wantedHeight;
        effects=new SelfieEffects(context,effect,imageFile,outputWidth,outputHeight);
        this.displayDegrees=rotation;this.listener=listener;
    }
    void start(){
        worker.start();handler=new Handler(worker.getLooper());
        processor=new Thread(this::processLoop,"cepwebcam-encode");processor.start();
        handler.post(this::open);
    }
    @SuppressLint("MissingPermission")
    private void open(){
        if(closed)return;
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
                    int s=Math.abs(r.getUpper()-30)*4+Math.abs(r.getLower()-30);
                    if(s<score){score=s;best=r;}
                }
                if(best!=null)request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,best);
            }
            int[] noise=cc.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES);
            if(noise!=null)for(int m:noise)if(m==CaptureRequest.NOISE_REDUCTION_MODE_FAST){request.set(CaptureRequest.NOISE_REDUCTION_MODE,m);break;}
            camera.createCaptureSession(Collections.singletonList(target),new CameraCaptureSession.StateCallback(){
                public void onConfigured(CameraCaptureSession cs){
                    if(closed){cs.close();return;}
                    session=cs;
                    try{cs.setRepeatingRequest(request.build(),null,handler);listener.ready(outputWidth,outputHeight);}
                    catch(Exception e){fail("Canlı çekim başlatılamadı.");}
                }
                public void onConfigureFailed(CameraCaptureSession cs){cs.close();fail("Kamera ayarı desteklenmiyor. Kamerayı yeniden açın.");}
            },handler);
        }catch(Exception e){fail("Kamera oturumu oluşturulamadı.");}
    }
    private byte[] acquireBuffer(int size){
        synchronized(buffers){
            while(!buffers.isEmpty()){byte[] b=buffers.removeFirst();if(b.length==size)return b;}
        }
        return new byte[size];
    }
    private void releaseBuffer(byte[] data){
        if(data==null)return;
        synchronized(buffers){if(buffers.size()<3)buffers.addLast(data);}
    }
    private void image(ImageReader r){
        byte[] raw=null;
        try(Image img=r.acquireLatestImage()){
            if(img==null||closed)return;
            long now=System.nanoTime();
            if(!clock.accept(now,adaptive.fps()))return;
            Rect crop=img.getCropRect();int w=crop.width(),h=crop.height();
            if((w&1)!=0||(h&1)!=0||(crop.left&1)!=0||(crop.top&1)!=0)return;
            raw=acquireBuffer(w*h*3/2);
            Image.Plane[] p=img.getPlanes();
            copyY(p[0],crop,raw,w,h);
            copyUV(p[2],p[1],crop,raw,w,h);
            int rot=(sensorRotation+(front?displayDegrees:-displayDegrees)+extraRotation+720)%360;
            RawFrame dropped=pending.offer(new RawFrame(raw,w,h,rot,mirror,now));raw=null;
            if(dropped!=null)releaseBuffer(dropped.data);
        }catch(Exception e){if(!closed)fail("Kamera görüntüsü alınamadı. Kamerayı yeniden açın.");}
        finally{releaseBuffer(raw);}
    }
    private void processLoop(){
        try{
        if(preferAvc)try{
            avc=new AvcEncoder(outputWidth,outputHeight,LiveVideo.MAX_FPS,new AvcEncoder.Listener(){
                public void config(RtpAvc.Config config){listener.avcConfig(config);}
                public void frame(RtpAvc frame){avcReady=true;listener.avcFrame(frame);}
            });listener.codec(true);
        }catch(Exception e){avc=null;listener.codec(false);}
        else listener.codec(false);
            RawFrame raw;
            while(!closed&&(raw=pending.take())!=null){
                try{if(!closed)process(raw);}finally{releaseBuffer(raw.data);}
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(Exception e){if(!closed)fail("Kamera görüntüsü işlenemedi. Kamerayı yeniden açın.");}
        finally{
            if(avc!=null){avc.close();avc=null;}effects.close();
            handler.post(()->{processingDone=true;maybeFinishCleanup();});
        }
    }
    private void process(RawFrame raw){
        int w=raw.w,h=raw.h,rot=raw.rotation;
        if(rotated==null||rotated.length!=raw.data.length)rotated=new byte[raw.data.length];
        byte[] data=Nv21.transform(raw.data,w,h,rot,raw.mirror,rotated);
        int ow=(rot==90||rot==270)?h:w,oh=(rot==90||rot==270)?w:h;
        data=Nv21.resizeCrop(data,ow,oh,outputWidth,outputHeight,sized);
        if(ow!=outputWidth||oh!=outputHeight)sized=data;
        if(!effects.apply(data)&&!effectWarning){effectWarning=true;listener.effectWarning();}
        if(closed)return;
        if(avc!=null){
            long now=SystemClock.elapsedRealtime();
            if(avcStarted==0)avcStarted=now;
            try{
                avc.offer(data,raw.time/1000,listener.keyFrameRequested());
                if(!avcReady&&now-avcStarted>5000)throw new IllegalStateException("AVC produced no frame");
            }catch(Exception e){avc.close();avc=null;listener.codec(false);}
        }
        jpeg.reset();
        if(new YuvImage(data,ImageFormat.NV21,outputWidth,outputHeight,null).compressToJpeg(new Rect(0,0,outputWidth,outputHeight),adaptive.quality(),jpeg)){
            byte[] compressed=jpeg.toByteArray();
            adaptive.observe(compressed.length,listener.recentSendNanos());
            if(!closed)listener.frame(compressed,outputWidth,outputHeight,raw.time);
        }
    }
    private static void copyY(Image.Plane p,Rect crop,byte[] dst,int w,int h){
        ByteBuffer b=p.getBuffer().duplicate();int base=b.position(),row=p.getRowStride(),pixel=p.getPixelStride();
        for(int y=0;y<h;y++){
            int pos=base+(crop.top+y)*row+crop.left*pixel;
            if(pixel==1){b.position(pos);b.get(dst,y*w,w);}
            else for(int x=0;x<w;x++)dst[y*w+x]=b.get(pos+x*pixel);
        }
    }
    private void copyUV(Image.Plane v,Image.Plane u,Rect crop,byte[] dst,int w,int h){
        ByteBuffer vb=v.getBuffer().duplicate(),ub=u.getBuffer().duplicate();
        int vp=vb.position(),up=ub.position(),vr=v.getRowStride(),ur=u.getRowStride(),vs=v.getPixelStride(),us=u.getPixelStride();
        int area=w*h,cw=w/2,ch=h/2;
        int vn=(cw-1)*vs+1,un=(cw-1)*us+1;
        if(vRow==null||vRow.length<vn)vRow=new byte[vn];
        if(uRow==null||uRow.length<un)uRow=new byte[un];
        for(int y=0;y<ch;y++){
            int vi=vp+(crop.top/2+y)*vr+(crop.left/2)*vs,ui=up+(crop.top/2+y)*ur+(crop.left/2)*us,di=area+y*w;
            vb.position(vi);vb.get(vRow,0,vn);ub.position(ui);ub.get(uRow,0,un);
            for(int x=0;x<cw;x++){dst[di+x*2]=vRow[x*vs];dst[di+x*2+1]=uRow[x*us];}
        }
    }
    private synchronized void fail(String msg){if(!closed&&!failed){failed=true;listener.error(msg);}}
    void close(){close(null);}
    void close(Runnable done){
        closeDone=done;closed=true;RawFrame dropped=pending.close();if(dropped!=null)releaseBuffer(dropped.data);
        if(handler!=null)handler.post(()->{if(!opening)cleanup();else handler.postDelayed(this::cleanup,10000);});
    }
    private void cleanup(){
        if(cleanupStarted)return;cleanupStarted=true;
        try{if(session!=null)session.close();}catch(Exception ignored){}
        try{if(camera!=null)camera.close();}catch(Exception ignored){}
        try{if(reader!=null)reader.close();}catch(Exception ignored){}
        // CameraDevice onClosed confirms that the old sensor is released before opening another.
        if(camera!=null&&!deviceClosed)handler.postDelayed(this::finishCleanup,2500);
        else finishCleanup();
    }
    private void finishCleanup(){sensorReleased=true;maybeFinishCleanup();}
    private void maybeFinishCleanup(){
        if(cleaned||!sensorReleased||!processingDone)return;cleaned=true;
        handler.removeCallbacksAndMessages(null);
        worker.quitSafely();if(closeDone!=null)closeDone.run();
    }
}

