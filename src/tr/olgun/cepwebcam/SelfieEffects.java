package tr.olgun.cepwebcam;
import android.content.Context;
import android.graphics.*;
import java.io.*;
import java.nio.*;
import java.util.Arrays;
import org.tensorflow.lite.Interpreter;
import org.tensorflow.lite.DataType;

/** Bundled model only, CPU inference, no network access or persistent frame storage. */
final class SelfieEffects implements AutoCloseable {
    private static final int SIZE=256;
    private final Context context;
    private final int mode,w,h;
    private final File imageFile;
    private Interpreter model;
    private ByteBuffer input,output,modelBytes;
    private float[] mask;
    private BackgroundMask.Refiner refiner;
    private BackgroundMask.Axis uvX,uvY;
    private byte[] background;
    private boolean broken;
    SelfieEffects(Context context,int mode,File imageFile,int w,int h){
        this.context=context;this.mode=mode;this.imageFile=imageFile;this.w=w;this.h=h;
    }
    private static int clip(int v){return Math.max(0,Math.min(255,v));}
    private void init() throws IOException{
        try(InputStream in=context.getAssets().open("selfie_segmenter.tflite")){
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)bytes.write(buf,0,n);
            byte[] raw=bytes.toByteArray();modelBytes=ByteBuffer.allocateDirect(raw.length).order(ByteOrder.nativeOrder());modelBytes.put(raw).rewind();
        }
        model=new Interpreter(modelBytes,new Interpreter.Options().setNumThreads(2));
        if(!Arrays.equals(model.getInputTensor(0).shape(),new int[]{1,SIZE,SIZE,3})||
            !Arrays.equals(model.getOutputTensor(0).shape(),new int[]{1,SIZE,SIZE,1})||
            model.getInputTensor(0).dataType()!=DataType.FLOAT32||model.getOutputTensor(0).dataType()!=DataType.FLOAT32)throw new IOException("Unexpected model tensor");
        input=ByteBuffer.allocateDirect(SIZE*SIZE*3*4).order(ByteOrder.nativeOrder());
        output=ByteBuffer.allocateDirect(SIZE*SIZE*4).order(ByteOrder.nativeOrder());mask=new float[SIZE*SIZE];
        refiner=new BackgroundMask.Refiner(w,h,SIZE,SIZE);
        uvX=new BackgroundMask.Axis(w/2,SIZE);uvY=new BackgroundMask.Axis(h/2,SIZE);
        if(mode==BackgroundMask.IMAGE){
            Bitmap source=BitmapFactory.decodeFile(imageFile.getAbsolutePath());
            if(source==null)throw new IOException("No background image");
            Bitmap canvas=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            Canvas c=new Canvas(canvas);c.drawColor(Color.BLACK);
            float scale=Math.max((float)w/source.getWidth(),(float)h/source.getHeight());
            float sw=source.getWidth()*scale,sh=source.getHeight()*scale;
            c.drawBitmap(source,null,new RectF((w-sw)/2,(h-sh)/2,(w+sw)/2,(h+sh)/2),new Paint(Paint.FILTER_BITMAP_FLAG));
            source.recycle();
            int[] pixels=new int[w*h];canvas.getPixels(pixels,0,w,0,0,w,h);canvas.recycle();
            background=new byte[w*h*3/2];
            for(int y=0;y<h;y+=2)for(int x=0;x<w;x+=2){
                int vs=0,us=0;
                for(int dy=0;dy<2;dy++)for(int dx=0;dx<2;dx++){
                    int i=(y+dy)*w+x+dx,p=pixels[i];int r=(p>>16)&255,g=(p>>8)&255,b=p&255;
                    background[i]=(byte)clip(((66*r+129*g+25*b+128)>>8)+16);
                    us+=clip(((-38*r-74*g+112*b+128)>>8)+128);vs+=clip(((112*r-94*g-18*b+128)>>8)+128);
                }
                int i=w*h+y/2*w+x;background[i]=(byte)(vs/4);background[i+1]=(byte)(us/4);
            }
        }
    }
    /** Returns false on failure, after replacing the entire frame with black. */
    boolean apply(byte[] frame){
        if(mode==BackgroundMask.NORMAL)return true;
        if(mode==BackgroundMask.GRAY){BackgroundMask.grayscale(frame,w,h);return true;}
        if(broken){BackgroundMask.black(frame,w,h);return false;}
        try{
            if(model==null)init();
            input.rewind();output.rewind();
            for(int y=0;y<SIZE;y++){
                for(int x=0;x<SIZE;x++){
                    int l=Math.max(0,Math.round(BackgroundMask.sample(frame,0,w,1,refiner.downX,refiner.downY,x,y))-16);
                    int v=Math.round(BackgroundMask.sample(frame,w*h,w,2,uvX,uvY,x,y))-128;
                    int u=Math.round(BackgroundMask.sample(frame,w*h+1,w,2,uvX,uvY,x,y))-128;
                    input.putFloat(clip((298*l+409*v+128)>>8)/255f);
                    input.putFloat(clip((298*l-100*u-208*v+128)>>8)/255f);
                    input.putFloat(clip((298*l+516*u+128)>>8)/255f);
                }
            }
            input.rewind();model.run(input,output);output.rewind();output.asFloatBuffer().get(mask);
            if(!refiner.apply(frame,mask,background))throw new IOException("Invalid person mask");return true;
        }catch(Exception|LinkageError e){broken=true;close();BackgroundMask.black(frame,w,h);return false;}
    }
    @Override public void close(){if(model!=null){try{model.close();}catch(Exception ignored){}model=null;}if(refiner!=null){refiner.clear();refiner=null;}}
}
