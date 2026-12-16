package tr.olgun.cepwebcam;

import java.io.*;
import java.util.*;

/** RFC 2435 baseline JPEG: strip standalone JPEG headers, carry quantization tables
 * and fragment the entropy-coded scan into MTU-sized RTP payloads.
 */
final class RtpJpeg {
    interface Sink { void send(byte[] packet,int length)throws IOException; }
    final int width,height,type,restart,scanStart,scanEnd;
    final byte[] jpeg,tables;
    private RtpJpeg(byte[] jpeg,int w,int h,int type,int restart,int start,int end,byte[] tables){
        this.jpeg=jpeg;this.width=w;this.height=h;this.type=type;this.restart=restart;this.scanStart=start;this.scanEnd=end;this.tables=tables;
    }
    static int u(byte[] b,int p){return b[p]&255;}
    static int u16(byte[] b,int p){return (u(b,p)<<8)|u(b,p+1);}
    static RtpJpeg parse(byte[] b)throws IOException{
        if(b==null||b.length<100||u16(b,0)!=0xffd8)throw new IOException("Invalid JPEG");
        byte[][] q=new byte[4][];int w=0,h=0,type=-1,restart=0,start=-1,end=-1;
        int p=2;
        while(p+3<b.length){
            if(u(b,p++)!=255)throw new IOException("JPEG marker");
            while(p<b.length&&u(b,p)==255)p++;
            if(p>=b.length)break;
            int marker=u(b,p++);
            if(marker==0xd9)break;
            if(p+2>b.length)break;
            int len=u16(b,p),s=p+2,limit=p+len;
            if(len<2||limit>b.length)throw new IOException("JPEG segment");
            if(marker==0xdb){
                for(int z=s;z<limit;){int id=u(b,z++);if((id>>4)!=0||(id&15)>3||z+64>limit)throw new IOException("JPEG quantization");q[id&15]=Arrays.copyOfRange(b,z,z+64);z+=64;}
            }else if(marker==0xc0){
                if(len<17||u(b,s)!=8||u(b,s+5)!=3)throw new IOException("JPEG components");
                h=u16(b,s+1);w=u16(b,s+3);int sample=u(b,s+7);
                type=sample==0x22?1:sample==0x21?0:-1;
                if(type<0||u(b,s+10)!=0x11||u(b,s+13)!=0x11||u(b,s+8)!=0||u(b,s+11)!=1||u(b,s+14)!=1)throw new IOException("Unsupported JPEG sampling");
            }else if(marker>=0xc1&&marker<=0xcf&&marker!=0xc4&&marker!=0xc8&&marker!=0xcc){
                throw new IOException("Not baseline JPEG");
            }else if(marker==0xdd){
                if(len!=4)throw new IOException("JPEG restart interval");restart=u16(b,s);
            }else if(marker==0xda){
                start=limit;end=b.length;
                for(int z=start;z+1<b.length;z++){
                    if(u(b,z)==255&&u(b,z+1)==0xd9){end=z;break;}
                }
                break;
            }
            p=limit;
        }
        if(w<8||h<8||w>2040||h>2040||type<0||q[0]==null||q[1]==null||start<0||end<=start||end-start>=0x1000000)throw new IOException("JPEG not RTP compatible");
        byte[] tables=new byte[128];System.arraycopy(q[0],0,tables,0,64);System.arraycopy(q[1],0,tables,64,64);
        return new RtpJpeg(b,w,h,type,restart,start,end,tables);
    }
    int send(int seq,int timestamp,int ssrc,Sink sink)throws IOException{
        int offset=0,total=scanEnd-scanStart;byte[] packet=new byte[1200];
        while(offset<total){
            int pos=20;boolean first=offset==0;
            packet[0]=(byte)0x80;packet[1]=26;put16(packet,2,seq++);put32(packet,4,timestamp);put32(packet,8,ssrc);
            packet[12]=0;packet[13]=(byte)(offset>>16);packet[14]=(byte)(offset>>8);packet[15]=(byte)offset;
            packet[16]=(byte)(type+(restart>0?64:0));packet[17]=(byte)255;
            packet[18]=(byte)((width+7)/8);packet[19]=(byte)((height+7)/8);
            if(restart>0){put16(packet,pos,restart);put16(packet,pos+2,0xffff);pos+=4;}
            if(first){packet[pos]=0;packet[pos+1]=0;put16(packet,pos+2,tables.length);pos+=4;System.arraycopy(tables,0,packet,pos,tables.length);pos+=tables.length;}
            int n=Math.min(total-offset,packet.length-pos);
            if(offset+n==total)packet[1]=(byte)(0x80|26);
            System.arraycopy(jpeg,scanStart+offset,packet,pos,n);
            sink.send(packet,pos+n);offset+=n;
        }
        return seq&0xffff;
    }
    static void put16(byte[] b,int p,int value){b[p]=(byte)(value>>8);b[p+1]=(byte)value;}
    static void put32(byte[] b,int p,int value){b[p]=(byte)(value>>24);b[p+1]=(byte)(value>>16);b[p+2]=(byte)(value>>8);b[p+3]=(byte)value;}
}

