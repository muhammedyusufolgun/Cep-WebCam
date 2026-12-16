package tr.olgun.cepwebcam;

import java.io.*;
import java.util.*;
/** AVC access units and RFC 6184 packetization mode 1, without Android dependencies. */
final class RtpAvc {
    static final int PT=96;
    final List<byte[]> nals;
    final boolean key;
    final long ptsUs;
    RtpAvc(List<byte[]> nals,long ptsUs){
        this.nals=Collections.unmodifiableList(new ArrayList<>(nals));this.ptsUs=ptsUs;
        boolean idr=false;for(byte[] n:nals)if(n.length>0&&(n[0]&31)==5)idr=true;key=idr;
    }
    boolean hasVcl(){for(byte[] n:nals){int t=n[0]&31;if(t>=1&&t<=5)return true;}return false;}
    static final class Config {
        final byte[] sps,pps;
        Config(byte[] sps,byte[] pps){if(sps==null||sps.length<4||pps==null||pps.length<2)throw new IllegalArgumentException("AVC parameter sets");this.sps=sps.clone();this.pps=pps.clone();}
        String fmtp(){return "packetization-mode=1;profile-level-id="+String.format(Locale.US,"%02X%02X%02X",sps[1]&255,sps[2]&255,sps[3]&255)+";sprop-parameter-sets="+base64(sps)+","+base64(pps);}
    }
    static String base64(byte[] b){
        final String a="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";StringBuilder s=new StringBuilder();
        for(int i=0;i<b.length;i+=3){int v=(b[i]&255)<<16;if(i+1<b.length)v|=(b[i+1]&255)<<8;if(i+2<b.length)v|=b[i+2]&255;
            s.append(a.charAt((v>>>18)&63)).append(a.charAt((v>>>12)&63)).append(i+1<b.length?a.charAt((v>>>6)&63):'=').append(i+2<b.length?a.charAt(v&63):'=');
        }return s.toString();
    }
    private static int startCode(byte[] b,int p){if(p+3<=b.length&&b[p]==0&&b[p+1]==0&&b[p+2]==1)return 3;if(p+4<=b.length&&b[p]==0&&b[p+1]==0&&b[p+2]==0&&b[p+3]==1)return 4;return 0;}
    static List<byte[]> split(byte[] data,int lengthSize)throws IOException{
        return split(data,lengthSize,false);
    }
    static List<byte[]> split(byte[] data,int lengthSize,boolean avcc)throws IOException{
        List<byte[]> out=new ArrayList<>();if(data.length==0)return out;
        if(avcc&&lengthSize>=1&&lengthSize<=4){
            int pos=0;boolean valid=true;
            while(pos<data.length){
                if(pos+lengthSize>data.length){valid=false;break;}long n=0;for(int i=0;i<lengthSize;i++)n=(n<<8)|(data[pos++]&255);
                if(n<1||n>data.length-pos||(data[pos]&128)!=0||(data[pos]&31)==0||(data[pos]&31)>23){valid=false;break;}
                out.add(Arrays.copyOfRange(data,pos,pos+(int)n));pos+=(int)n;
            }
            if(valid&&pos==data.length)return out;out.clear();
        }
        int first=-1,sc=0;
        for(int i=0;i<Math.min(4,data.length);i++){if((sc=startCode(data,i))>0){first=i;break;}if(data[i]!=0)break;}
        if(first>=0){
            int from=first+sc;
            for(int i=from;i<data.length;){int n=startCode(data,i);if(n>0){if(i>from)out.add(Arrays.copyOfRange(data,from,i));from=i+n;i=from;}else i++;}
            if(from<data.length)out.add(Arrays.copyOfRange(data,from,data.length));
        }else{
            // MediaCodec can emit AVCC length-prefixed output rather than Annex B.
            int p=0;boolean valid=lengthSize>=1&&lengthSize<=4;
            while(valid&&p<data.length){
                if(p+lengthSize>data.length){valid=false;break;}long n=0;for(int i=0;i<lengthSize;i++)n=(n<<8)|(data[p++]&255);
                if(n<=0||n>data.length-p){valid=false;break;}out.add(Arrays.copyOfRange(data,p,p+(int)n));p+=(int)n;
            }
            if(!valid||p!=data.length){out.clear();int t=data[0]&31;if((data[0]&128)!=0||t<1||t>23)throw new IOException("Invalid AVC NAL");out.add(data.clone());}
        }
        for(byte[] n:out)if(n.length==0||(n[0]&128)!=0||(n[0]&31)==0||(n[0]&31)>23)throw new IOException("Invalid AVC NAL");
        return out;
    }
    RtpAvc withParameterSets(Config config){
        if(!key)return this;boolean s=false,p=false;for(byte[] n:nals){s|=(n[0]&31)==7;p|=(n[0]&31)==8;}
        if(s&&p)return this;List<byte[]> units=new ArrayList<>();if(!s)units.add(config.sps);if(!p)units.add(config.pps);units.addAll(nals);return new RtpAvc(units,ptsUs);
    }
    int send(int seq,int timestamp,int ssrc,RtpJpeg.Sink sink)throws IOException{
        byte[] packet=new byte[1200];
        for(int i=0;i<nals.size();i++){
            byte[] nal=nals.get(i);boolean last=i==nals.size()-1;if(nal.length==0)continue;
            if(nal.length<=packet.length-12){
                header(packet,seq++,timestamp,ssrc,last);System.arraycopy(nal,0,packet,12,nal.length);sink.send(packet,12+nal.length);
            }else{
                int p=1;while(p<nal.length){
                    int count=Math.min(packet.length-14,nal.length-p);boolean start=p==1,end=p+count==nal.length;
                    header(packet,seq++,timestamp,ssrc,last&&end);packet[12]=(byte)((nal[0]&0xe0)|28);packet[13]=(byte)((nal[0]&31)|(start?128:0)|(end?64:0));
                    System.arraycopy(nal,p,packet,14,count);sink.send(packet,14+count);p+=count;
                }
            }
        }return seq&65535;
    }
    static void header(byte[] p,int seq,int ts,int ssrc,boolean marker){p[0]=(byte)0x80;p[1]=(byte)(PT|(marker?128:0));RtpJpeg.put16(p,2,seq);RtpJpeg.put32(p,4,ts);RtpJpeg.put32(p,8,ssrc);}
}

