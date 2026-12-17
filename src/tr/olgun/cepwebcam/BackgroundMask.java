package tr.olgun.cepwebcam;

import java.util.Arrays;

/** Local NV21 person matte. Edge-aware soft alpha, conservative background rejection. */
final class BackgroundMask {
    static final int NORMAL=0,PERSON=1,IMAGE=2,GRAY=3;
    static void grayscale(byte[] data,int w,int h){Arrays.fill(data,w*h,data.length,(byte)128);}
    static void black(byte[] data,int w,int h){
        Arrays.fill(data,0,w*h,(byte)16);Arrays.fill(data,w*h,data.length,(byte)128);
    }
    // Smooth transition instead of a binary 75% cut. Low confidence stays fully hidden.
    static float opacity(float p){
        float t=Math.max(0f,Math.min(1f,(p-.35f)/.48f));
        return t*t*(3f-2f*t);
    }
    static int mix(int source,int target,int a){return (source*a+target*(255-a)+127)/255;}

    /** Pixel-centre bilinear resampling; reused for inference and the guidance image. */
    static final class Axis {
        final int[] low,high;
        final float[] fraction;
        Axis(int from,int to){
            low=new int[to];high=new int[to];fraction=new float[to];
            for(int i=0;i<to;i++){
                float p=Math.max(0f,Math.min(from-1f,((i+.5f)*from/to)-.5f));
                low[i]=(int)p;high[i]=Math.min(low[i]+1,from-1);fraction[i]=p-low[i];
            }
        }
    }
    static float blend(float a,float b,float t){return a+(b-a)*t;}
    static float sample(byte[] data,int offset,int rowStride,int step,Axis xs,Axis ys,int x,int y){
        int a=offset+ys.low[y]*rowStride,b=offset+ys.high[y]*rowStride;
        float u=xs.fraction[x],v=ys.fraction[y];
        return blend(blend(data[a+xs.low[x]*step]&255,data[a+xs.high[x]*step]&255,u),
                     blend(data[b+xs.low[x]*step]&255,data[b+xs.high[x]*step]&255,u),v);
    }
    /** Reuses buffers and retains only the previous low-resolution confidence/guide.
     * A currently absent person is never resurrected by the history. */
    static final class Refiner {
        final int w,h,mw,mh,area;
        final Axis upX,upY,downX,downY;
        final float[] guide,previousGuide,previous,stable;
        final byte[] alpha;
        boolean hasPrevious;
        Refiner(int w,int h,int mw,int mh){
            if(w<=0||h<=0||(w&1)!=0||(h&1)!=0||mw<=0||mh<=0)throw new IllegalArgumentException("Mask geometry");
            this.w=w;this.h=h;this.mw=mw;this.mh=mh;area=w*h;
            upX=new Axis(mw,w);upY=new Axis(mh,h);
            downX=new Axis(w,mw);downY=new Axis(h,mh);
            guide=new float[mw*mh];previousGuide=new float[mw*mh];previous=new float[mw*mh];stable=new float[mw*mh];
            alpha=new byte[area];
        }
        void clear(){hasPrevious=false;Arrays.fill(previous,0);Arrays.fill(previousGuide,0);Arrays.fill(stable,0);Arrays.fill(alpha,(byte)0);}
        private static float edgeWeight(float guide,float value){
            float d=guide-value;
            // Soft joint bilateral weights follow real luminance boundaries without hard snapping.
            return 1f/(1f+d*d/144f);
        }
        boolean apply(byte[] image,float[] mask,byte[] background){
            if(image==null||image.length!=area*3/2)throw new IllegalArgumentException("NV21 size");
            if(mask==null||mask.length!=mw*mh||(background!=null&&background.length!=image.length)){
                clear();black(image,w,h);return false;
            }
            // Reject the entire frame if inference returns even one invalid confidence.
            for(float p:mask)if(Float.isNaN(p)||Float.isInfinite(p)||p<0f||p>1f){
                clear();black(image,w,h);return false;
            }
            for(int y=0;y<mh;y++)for(int x=0;x<mw;x++){
                int i=y*mw+x;float p=mask[i],l=sample(image,0,w,1,downX,downY,x,y);
                guide[i]=l;
                // Smooth only small, static confidence fluctuations near uncertain edges.
                // Sudden motion or a confidently empty current mask bypasses history.
                if(hasPrevious&&p>.35f&&p<.83f&&Math.abs(p-previous[i])<.18f&&Math.abs(l-previousGuide[i])<13f)
                    p=blend(p,previous[i],.30f);
                stable[i]=p;
            }
            for(int y=0;y<h;y++){
                int y0=upY.low[y]*mw,y1=upY.high[y]*mw;float v=upY.fraction[y];
                for(int x=0;x<w;x++){
                    int x0=upX.low[x],x1=upX.high[x],i=y*w+x;float u=upX.fraction[x];
                    int a=y0+x0,b=y0+x1,c=y1+x0,d=y1+x1;
                    float wa=(1-u)*(1-v),wb=u*(1-v),wc=(1-u)*v,wd=u*v;
                    float plain=wa*stable[a]+wb*stable[b]+wc*stable[c]+wd*stable[d],p=plain;
                    // Uniform confidently foreground/background areas require no expensive filtering.
                    if(plain>.12f&&plain<.96f){
                        float l=image[i]&255;
                        float ea=wa*edgeWeight(guide[a],l),eb=wb*edgeWeight(guide[b],l),
                              ec=wc*edgeWeight(guide[c],l),ed=wd*edgeWeight(guide[d],l);
                        float guided=(ea*stable[a]+eb*stable[b]+ec*stable[c]+ed*stable[d])/(ea+eb+ec+ed);
                        // Blend a little plain interpolation in to prevent hard halos on weak color edges.
                        p=blend(plain,guided,.86f);
                    }
                    alpha[i]=(byte)Math.round(opacity(p)*255);
                }
            }
            System.arraycopy(stable,0,previous,0,stable.length);
            System.arraycopy(guide,0,previousGuide,0,guide.length);hasPrevious=true;
            // Blend both luma and subsampled chroma. Averaged 2x2 alpha avoids gray rims.
            for(int y=0;y<h;y+=2)for(int x=0;x<w;x+=2){
                int i=y*w+x,j=i+w;
                int a=alpha[i]&255,b=alpha[i+1]&255,c=alpha[j]&255,d=alpha[j+1]&255;
                image[i]=(byte)mix(image[i]&255,background==null?16:background[i]&255,a);
                image[i+1]=(byte)mix(image[i+1]&255,background==null?16:background[i+1]&255,b);
                image[j]=(byte)mix(image[j]&255,background==null?16:background[j]&255,c);
                image[j+1]=(byte)mix(image[j+1]&255,background==null?16:background[j+1]&255,d);
                int k=area+y/2*w+x,e=(a+b+c+d+2)/4;
                image[k]=(byte)mix(image[k]&255,background==null?128:background[k]&255,e);
                image[k+1]=(byte)mix(image[k+1]&255,background==null?128:background[k+1]&255,e);
            }
            return true;
        }
    }
    static void apply(byte[] image,int w,int h,float[] mask,int mw,int mh,byte[] background){
        if(mw<=0||mh<=0){black(image,w,h);return;}
        new Refiner(w,h,mw,mh).apply(image,mask,background);
    }
}
