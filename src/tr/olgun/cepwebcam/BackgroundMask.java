package tr.olgun.cepwebcam;
import java.util.Arrays;
/** Pure NV21 compositing. A conservative hard mask replaces everything outside the person. */
final class BackgroundMask {
    static final int NORMAL=0,PERSON=1,IMAGE=2,GRAY=3;
    static void grayscale(byte[] data,int w,int h){Arrays.fill(data,w*h,data.length,(byte)128);}
    static void black(byte[] data,int w,int h){
        Arrays.fill(data,0,w*h,(byte)16);Arrays.fill(data,w*h,data.length,(byte)128);
    }
    static boolean person(float p){return (!Float.isNaN(p)&&!Float.isInfinite(p))&&p>=0.75f;}
    static void apply(byte[] image,int w,int h,float[] mask,int mw,int mh,byte[] background){
        if(mask==null||mask.length!=mw*mh||mw<=0||mh<=0){black(image,w,h);return;}
        if(background!=null&&background.length!=image.length){black(image,w,h);return;}
        int area=w*h;
        for(int y=0;y<h;y+=2){
            int a=y*mh/h*mw,b=(y+1)*mh/h*mw;
            for(int x=0;x<w;x+=2){
                int m=x*mw/w,n=(x+1)*mw/w;
                boolean p=person(mask[a+m]),q=person(mask[a+n]),r=person(mask[b+m]),s=person(mask[b+n]);
                int i=y*w+x,j=i+w;
                if(!p)image[i]=background==null?16:background[i];
                if(!q)image[i+1]=background==null?16:background[i+1];
                if(!r)image[j]=background==null?16:background[j];
                if(!s)image[j+1]=background==null?16:background[j+1];
                if(!(p&&q&&r&&s)){
                    int k=area+(y/2)*w+x;
                    image[k]=background==null?(byte)128:background[k];
                    image[k+1]=background==null?(byte)128:background[k+1];
                }
            }
        }
    }
}
