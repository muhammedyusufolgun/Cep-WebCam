package tr.olgun.cepwebcam;
final class Nv21 {
  // Rotate clockwise and optionally mirror horizontally in output coordinates.
  static byte[] transform(byte[] in, int w, int h, int rotation, boolean mirror, byte[] output) {
    if(rotation==0 && !mirror) return in;
    int ow=(rotation==90||rotation==270)?h:w;
    int oh=(rotation==90||rotation==270)?w:h;
    int frame=w*h;
    if(output==null||output.length!=in.length) output=new byte[in.length];
    for(int y=0;y<h;y++) for(int x=0;x<w;x++){
      int dx,dy;
      switch(rotation){
        case 90: dx=h-1-y;dy=x;break;
        case 180: dx=w-1-x;dy=h-1-y;break;
        case 270: dx=y;dy=w-1-x;break;
        default: dx=x;dy=y;
      }
      if(mirror) dx=ow-1-dx;
      output[dy*ow+dx]=in[y*w+x];
    }
    int cw=w/2,ch=h/2,ocw=ow/2;
    for(int y=0;y<ch;y++) for(int x=0;x<cw;x++){
      int dx,dy;
      switch(rotation){
        case 90: dx=ch-1-y;dy=x;break;
        case 180: dx=cw-1-x;dy=ch-1-y;break;
        case 270: dx=y;dy=cw-1-x;break;
        default: dx=x;dy=y;
      }
      if(mirror) dx=ocw-1-dx;
      int from=frame+(y*cw+x)*2,to=ow*oh+(dy*ocw+dx)*2;
      output[to]=in[from];output[to+1]=in[from+1];
    }
    return output;
  }
}
