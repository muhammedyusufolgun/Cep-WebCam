package tr.olgun.cepwebcam;
import android.media.*;
import android.os.Bundle;
import android.os.Build;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

/** Hardware-backed local AVC encoding of the already filtered camera frame. */
final class AvcEncoder implements AutoCloseable {
    interface Listener {void config(RtpAvc.Config config);void frame(RtpAvc frame);}
    final Listener listener; final int w,h,fps,bitrate;
    MediaCodec codec;
    int color,lengthSize=4,heldInput=-1;
    boolean avcc;byte[] sps,pps;RtpAvc.Config config;
    final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
    long lastPts=-1;
    AvcEncoder(int w,int h,int fps,Listener listener)throws IOException{
        this.w=w;this.h=h;this.fps=fps;this.listener=listener;bitrate=Math.max(800000,Math.min(6500000,w*h*3));
        IOException last=new IOException("No AVC encoder");
        for(MediaCodecInfo ci:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
            if(!ci.isEncoder())continue;boolean avc=false;for(String type:ci.getSupportedTypes())if("video/avc".equalsIgnoreCase(type))avc=true;if(!avc)continue;
            MediaCodecInfo.CodecCapabilities caps;
            try{caps=ci.getCapabilitiesForType("video/avc");if(!caps.getVideoCapabilities().isSizeSupported(w,h))continue;}catch(Exception e){continue;}
            for(int cf:new int[]{MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar}){
                boolean supported=false;for(int c:caps.colorFormats)if(c==cf)supported=true;if(!supported)continue;
                MediaCodec candidate=null;
                try{
                    MediaFormat f=MediaFormat.createVideoFormat("video/avc",w,h);
                    f.setInteger(MediaFormat.KEY_COLOR_FORMAT,cf);f.setInteger(MediaFormat.KEY_BIT_RATE,bitrate);f.setInteger(MediaFormat.KEY_FRAME_RATE,fps);f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
                    f.setInteger(MediaFormat.KEY_PROFILE,MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
                    if(Build.VERSION.SDK_INT>=29)f.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
                    candidate=MediaCodec.createByCodecName(ci.getName());candidate.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);candidate.start();
                    int first=candidate.dequeueInputBuffer(250000);
                    // If a vendor advertises flexible YUV but cannot expose its planes, try another supported format.
                    if(first>=0&&cf==MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible&&candidate.getInputImage(first)==null)throw new IOException("Flexible input planes unavailable");
                    heldInput=first>=0?first:-1;color=cf;codec=candidate;return;
                }catch(Exception e){last=new IOException("AVC encoder could not start",e);if(candidate!=null)try{candidate.release();}catch(Exception ignored){}}
            }
        }
        throw last;
    }
    void offer(byte[] nv21,long ptsUs,boolean requestKey)throws IOException{
        drain();
        if(requestKey){try{Bundle b=new Bundle();b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);codec.setParameters(b);}catch(Exception ignored){}}
        int i=heldInput>=0?heldInput:codec.dequeueInputBuffer(0);heldInput=-1;if(i<0)return;
        int size=w*h*3/2;
        Image image=null;try{image=codec.getInputImage(i);}catch(IllegalStateException|IllegalArgumentException e){if(color==MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)throw e;}
        if(image!=null){
            Image.Plane[] p=image.getPlanes();if(p.length!=3)throw new IOException("Encoder YUV planes");
            putPlane(p[0],nv21,0,w,h,w,1);
            putPlane(p[1],nv21,w*h+1,w/2,h/2,w,2);
            putPlane(p[2],nv21,w*h,w/2,h/2,w,2);
        }else{
            ByteBuffer b=codec.getInputBuffer(i);if(b==null||b.capacity()<size||color==MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)throw new IOException("Flexible AVC input unavailable");
            b.clear();b.put(nv21,0,w*h);
            if(color==MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar){
                for(int p=w*h+1;p<size;p+=2)b.put(nv21[p]);for(int p=w*h;p<size;p+=2)b.put(nv21[p]);
            }else for(int p=w*h;p<size;p+=2){b.put(nv21[p+1]);b.put(nv21[p]);}
        }
        long pts=Math.max(lastPts+1,ptsUs);lastPts=pts;codec.queueInputBuffer(i,0,size,pts,0);drain();
    }
    private static void putPlane(Image.Plane plane,byte[] data,int from,int width,int height,int row,int pixel){
        ByteBuffer b=plane.getBuffer();int base=b.position(),stride=plane.getRowStride(),step=plane.getPixelStride();
        for(int y=0;y<height;y++){
            int src=from+y*row,dst=base+y*stride;
            if(step==1&&pixel==1){ByteBuffer copy=b.duplicate();copy.position(dst);copy.put(data,src,width);}
            else for(int x=0;x<width;x++)b.put(dst+x*step,data[src+x*pixel]);
        }
    }
    private static byte[] bytes(ByteBuffer src){if(src==null)return null;ByteBuffer b=src.duplicate();byte[] out=new byte[b.remaining()];b.get(out);return out;}
    private void readHeaders(byte[] data)throws IOException{
        if(data==null||data.length==0)return;
        if(data.length>=7&&data[0]==1&&(data[4]&0xfc)==0xfc&&(data[5]&0xe0)==0xe0){
            avcc=true;lengthSize=(data[4]&3)+1;int pos=6,count=data[5]&31;
            for(int i=0;i<count;i++){if(pos+2>data.length)throw new IOException("AVCC SPS");int len=RtpJpeg.u16(data,pos);pos+=2;if(len<1||pos+len>data.length)throw new IOException("AVCC SPS");sps=Arrays.copyOfRange(data,pos,pos+len);pos+=len;}
            if(pos>=data.length)throw new IOException("AVCC PPS");count=data[pos++]&255;
            for(int i=0;i<count;i++){if(pos+2>data.length)throw new IOException("AVCC PPS");int len=RtpJpeg.u16(data,pos);pos+=2;if(len<1||pos+len>data.length)throw new IOException("AVCC PPS");pps=Arrays.copyOfRange(data,pos,pos+len);pos+=len;}
        }else for(byte[] n:RtpAvc.split(data,lengthSize)){int t=n[0]&31;if(t==7)sps=n;if(t==8)pps=n;}
        notifyConfig();
    }
    private void notifyConfig(){
        if(sps==null||sps.length<4||pps==null||pps.length<2)return;
        if(config==null||!Arrays.equals(config.sps,sps)||!Arrays.equals(config.pps,pps)){config=new RtpAvc.Config(sps,pps);listener.config(config);}
    }
    private void drain()throws IOException{
        for(int n=0;n<24;n++){
            int index=codec.dequeueOutputBuffer(info,0);
            if(index==MediaCodec.INFO_TRY_AGAIN_LATER)return;
            if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){MediaFormat format=codec.getOutputFormat();readHeaders(bytes(format.getByteBuffer("csd-0")));readHeaders(bytes(format.getByteBuffer("csd-1")));continue;}
            if(index<0)continue;
            try{
                if(info.size>0){
                    ByteBuffer src=codec.getOutputBuffer(index);if(src==null)continue;ByteBuffer b=src.duplicate();b.position(info.offset);b.limit(info.offset+info.size);byte[] data=bytes(b);
                    if((info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0){readHeaders(data);continue;}
                    List<byte[]> units=RtpAvc.split(data,lengthSize,avcc);
                    for(byte[] unit:units){int t=unit[0]&31;if(t==7)sps=unit;if(t==8)pps=unit;}notifyConfig();
                    RtpAvc frame=new RtpAvc(units,info.presentationTimeUs);
                    if(config!=null&&frame.hasVcl())listener.frame(frame.withParameterSets(config));
                }
            }finally{codec.releaseOutputBuffer(index,false);}
        }
    }
    @Override public void close(){MediaCodec c=codec;codec=null;if(c!=null){try{c.stop();}catch(Exception ignored){}try{c.release();}catch(Exception ignored){}}}
}

