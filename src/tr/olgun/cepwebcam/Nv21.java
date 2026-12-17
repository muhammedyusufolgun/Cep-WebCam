package tr.olgun.cepwebcam;
final class Nv21 {
  // Rotate clockwise and optionally mirror horizontally in output coordinates.
  static byte[] transform(byte[] in, int w, int h, int rotation, boolean mirror, byte[] output) {
    if(rotation==0 && !mirror) return in;
    int frame=w*h;
    if(output==null||output.length!=in.length) output=new byte[in.length];
    rotatePlane(in,output,0,w,h,rotation,mirror,1);
    rotatePlane(in,output,frame,w/2,h/2,rotation,mirror,2);
    return output;
  }

  // Walk destination rows contiguously; compute source mapping once per row.
  private static void rotatePlane(byte[] in,byte[] out,int base,int w,int h,int rotation,boolean mirror,int channels){
    int ow=(rotation==90||rotation==270)?h:w,oh=(rotation==90||rotation==270)?w:h;
    int x0=mirror?ow-1:0,dx=mirror?-1:1,step;
    switch(rotation){
      case 90: step=-w*dx;break;
      case 180: step=-dx;break;
      case 270: step=w*dx;break;
      default: step=dx;
    }
    for(int y=0;y<oh;y++){
      int start;
      switch(rotation){
        case 90: start=(h-1-x0)*w+y;break;
        case 180: start=(h-1-y)*w+w-1-x0;break;
        case 270: start=x0*w+w-1-y;break;
        default: start=y*w+x0;
      }
      int src=base+start*channels,dst=base+y*ow*channels,inc=step*channels;
      if(step==1){System.arraycopy(in,src,out,dst,ow*channels);continue;}
      if(channels==1){for(int x=0;x<ow;x++,src+=inc)out[dst++]=in[src];}
      else for(int x=0;x<ow;x++,src+=inc){out[dst++]=in[src];out[dst++]=in[src+1];}
    }
  }
  // Center crop to fixed even output dimensions; preserve the subject's aspect ratio.
  static byte[] resizeCrop(byte[] in,int w,int h,int ow,int oh,byte[] out){
    if(w==ow&&h==oh)return in;
    int cw=w,ch=h;
    if((long)w*oh>(long)h*ow)cw=Math.max(2,(int)((long)h*ow/oh)&~1);
    else ch=Math.max(2,(int)((long)w*oh/ow)&~1);
    int left=((w-cw)/2)&~1,top=((h-ch)/2)&~1;
    if(out==null||out.length!=ow*oh*3/2)out=new byte[ow*oh*3/2];
    if(cw==ow&&ch==oh){
      for(int y=0;y<oh;y++)System.arraycopy(in,(top+y)*w+left,out,y*ow,ow);
      for(int y=0;y<oh/2;y++)System.arraycopy(in,w*h+(top/2+y)*w+left,out,ow*oh+y*ow,ow);
      return out;
    }
    int[] lumaX=new int[ow],chromaX=new int[ow/2];
    for(int x=0;x<ow;x++)lumaX[x]=x*cw/ow;
    for(int x=0;x<ow/2;x++)chromaX[x]=(x*(cw/2)/(ow/2))*2;
    for(int y=0;y<oh;y++){
      int row=(top+y*ch/oh)*w+left,dest=y*ow;
      for(int x=0;x<ow;x++)out[dest+x]=in[row+lumaX[x]];
    }
    for(int y=0;y<oh/2;y++){
      int row=w*h+(top/2+y*(ch/2)/(oh/2))*w+left,dest=ow*oh+y*ow;
      for(int x=0;x<ow/2;x++){
        int p=row+chromaX[x],d=dest+2*x;
        out[d]=in[p];out[d+1]=in[p+1];
      }
    }
    return out;
  }
  static int longSide(int height){return height==480?848:height==720?1280:1920;}
}
