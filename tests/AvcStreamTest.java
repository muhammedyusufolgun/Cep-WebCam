package tr.olgun.cepwebcam;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.charset.StandardCharsets;
/** Real decoder integration: feed an encoded AVC clip to the actual local RTSP server,
 * then decode the resulting RTP/UDP stream with ffmpeg. No phone or internet needed. */
public final class AvcStreamTest {
    static void require(boolean c,String message){if(!c)throw new AssertionError(message);}
    static void run(List<String> command,Path log)throws Exception{
        Process p=new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if(!p.waitFor(30,TimeUnit.SECONDS)){p.destroyForcibly();throw new IOException("Timed out: "+log);}
        if(p.exitValue()!=0)throw new IOException("Decode/encode failed: "+new String(Files.readAllBytes(log)));
    }
    public static void main(String[] args)throws Exception{
        Path dir=Paths.get(args[0]);Files.createDirectories(dir);
        Path clip=dir.resolve("test.h264"),log=dir.resolve("encoder.log"),out=dir.resolve("decoded.txt");
        run(Arrays.asList("ffmpeg","-hide_banner","-loglevel","error","-y","-f","lavfi","-i","testsrc2=size=320x240:rate=15","-t","3","-c:v","libx264","-profile:v","baseline","-preset","ultrafast","-tune","zerolatency","-x264-params","aud=1:repeat-headers=1:keyint=15:min-keyint=15:scenecut=0","-threads","1","-f","h264",clip.toString()),log);
        byte[] avcc=new byte[4+0x165];avcc[2]=1;avcc[3]=0x65;avcc[4]=0x65;Arrays.fill(avcc,5,avcc.length,(byte)0x55);
        require(RtpAvc.split(avcc,4,true).get(0).length==0x165,"ambiguous AVCC length parsed as length, not start code");
        List<byte[]> raw=RtpAvc.split(Files.readAllBytes(clip),4);
        byte[] sps=null,pps=null;List<List<byte[]>> units=new ArrayList<>();List<byte[]> unit=new ArrayList<>();
        for(byte[] n:raw){int t=n[0]&31;if(t==9&&!unit.isEmpty()){units.add(unit);unit=new ArrayList<>();}unit.add(n);if(t==7)sps=n;if(t==8)pps=n;}if(!unit.isEmpty())units.add(unit);
        RtpAvc.Config config=new RtpAvc.Config(sps,pps);require(units.size()>=40,"encoded access units");
        // Test fragmentation, timestamp and marker on the real encoded access unit.
        RtpAvc first=new RtpAvc(units.get(0),1000).withParameterSets(config);require(first.key,"IDR");
        List<byte[]> packets=new ArrayList<>();int end=first.send(100,90000,123,(packet,n)->packets.add(Arrays.copyOf(packet,n)));
        require(end==100+packets.size()&&packets.size()>2&&(packets.get(packets.size()-1)[1]&128)!=0,"RTP FU-A/marker");
        boolean fragment=false;for(byte[] p:packets){require(p.length<=1200&&(p[1]&127)==96,"RTP payload/MTU");if((p[12]&31)==28)fragment=true;}require(fragment,"NAL fragmentation");
        byte[] rtcp=NativeCameraServer.senderReport(System.currentTimeMillis(),90000,123,8,1700);require(rtcp.length>28&&(rtcp[29]&255)==202,"compound RTCP SR/SDES");
        final String user="MYO-test",pass="9fe81242ac018ded";
        NativeCameraServer camera=new NativeCameraServer(LocalNetwork.loopbackForTest(),UUID.randomUUID().toString(),user,pass,new NativeCameraServer.Trust(){public String known(){return "127.0.0.1";}public void save(String p){}},r->r.finish(true),0,0,false);
        ScheduledExecutorService executor=Executors.newSingleThreadScheduledExecutor();
        try{
            camera.setCaptureEpoch(1,320,240);camera.setCodec(1,true);camera.publishAvcConfig(config,1);
            String soap="<s:Envelope xmlns:s=\""+OnvifSoap.SOAP+"\" xmlns:m=\""+OnvifSoap.MEDIA+"\"><s:Body><m:GetProfiles/></s:Body></s:Envelope>";
            require(!camera.soap.avc,"H264 hidden until actual IDR"); camera.startAdvertisement();require(camera.discoverable(),"early discovery while H264 prepares"); camera.publishAvc(first,1);
            String profiles=camera.soap.response(OnvifSoap.operation(OnvifSoap.parse(soap.getBytes(StandardCharsets.UTF_8))));
            require(profiles.contains("<tt:Encoding>H264</tt:Encoding>")&&profiles.contains("<tt:H264Profile>Baseline</tt:H264Profile>")&&profiles.contains("<tt:Encoding>JPEG</tt:Encoding>"),"ONVIF concurrent AVC/JPEG profiles");
            String path="/onvif/media_service";
            String avcProfile=NativeCameraTest.call(camera,path,"GetStreamUri","<x:ProfileToken>cep-avc</x:ProfileToken>");
            String jpegProfile=NativeCameraTest.call(camera,path,"GetStreamUri","<x:ProfileToken>cep-profile</x:ProfileToken>");
            require(avcProfile.contains(camera.soap.avcUri)&&jpegProfile.contains(camera.soap.jpegUri),"stable distinct authenticated stream URIs");
            String options=NativeCameraTest.call(camera,path,"GetVideoEncoderConfigurationOptions","");
            require(options.contains("<tt:JPEG>")&&options.contains("<tt:H264>")&&options.contains("<tt:BitrateRange>"),"both codecs with bitrate constraints");
            NativeCameraTest.call(camera,path,"CreateProfile","<x:Name>Windows AVC</x:Name><x:Token>win-avc</x:Token>");
            NativeCameraTest.call(camera,path,"AddVideoSourceConfiguration","<x:ProfileToken>win-avc</x:ProfileToken><x:ConfigurationToken>source-config</x:ConfigurationToken>");
            NativeCameraTest.call(camera,path,"AddVideoEncoderConfiguration","<x:ProfileToken>win-avc</x:ProfileToken><x:ConfigurationToken>encoder-avc</x:ConfigurationToken>");
            require(NativeCameraTest.call(camera,path,"GetStreamUri","<x:ProfileToken>win-avc</x:ProfileToken>").contains(camera.soap.avcUri),"Windows-created AVC profile");
            BufferedImage bothImage=new BufferedImage(320,240,BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<240;y++)for(int x=0;x<320;x++)bothImage.setRGB(x,y,(x*257+y*659)&0xffffff);
            ByteArrayOutputStream bothBytes=new ByteArrayOutputStream();require(ImageIO.write(bothImage,"jpeg",bothBytes),"JPEG encoding");byte[] bothJpeg=bothBytes.toByteArray();
            final long[] index={0};
            executor.scheduleAtFixedRate(()->{
                long i=index[0]++;RtpAvc au=new RtpAvc(units.get((int)(i%units.size())),i*66667L).withParameterSets(config);camera.publishAvc(au,1);camera.publish(bothJpeg,320,240,1);
            },0,67,TimeUnit.MILLISECONDS);
            String address="rtsp://"+user+":"+pass+"@127.0.0.1:"+camera.rtsp.getLocalPort()+"/h264";
            run(Arrays.asList("ffmpeg","-hide_banner","-loglevel","error","-y","-rtsp_transport","udp","-i",address,"-an","-frames:v","12","-f","framecrc",out.toString()),dir.resolve("decoder.log"));
            long decoded=Files.lines(out).filter(l->!l.startsWith("#")&&!l.trim().isEmpty()).count();
            require(decoded==12&&camera.networkFrames>=12,"twelve decoded AVC frames over RTSP/RTP UDP");
            System.out.println("PASS: authenticated H.264 RTSP/RTP UDP: "+decoded+" decoded 320x240 frames, FU-A, SPS/PPS, compound RTCP.");
            Path concurrentJpeg=dir.resolve("dual-jpeg-decoded.txt");
            run(Arrays.asList("ffmpeg","-hide_banner","-loglevel","error","-y","-rtsp_transport","udp","-i","rtsp://"+user+":"+pass+"@127.0.0.1:"+camera.rtsp.getLocalPort()+"/jpeg","-an","-frames:v","12","-f","framecrc",concurrentJpeg.toString()),dir.resolve("dual-jpeg-decoder.log"));
            require(Files.lines(concurrentJpeg).filter(l->!l.startsWith("#")&&!l.trim().isEmpty()).count()==12&&camera.soap.avc,"MJPEG decoded while H264 enabled");
            System.out.println("PASS: independent authenticated ONVIF AVC and JPEG profiles, both decoded with AVC enabled.");
        }finally{executor.shutdownNow();camera.close();}
        NativeCameraServer jpegCamera=new NativeCameraServer(LocalNetwork.loopbackForTest(),UUID.randomUUID().toString(),user,pass,new NativeCameraServer.Trust(){public String known(){return "127.0.0.1";}public void save(String p){}},r->r.finish(true),0,0,false);
        ScheduledExecutorService jpegFeed=Executors.newSingleThreadScheduledExecutor();
        try{
            jpegCamera.setCaptureEpoch(2,1280,720);jpegCamera.setCodec(2,false);
            BufferedImage im=new BufferedImage(1280,720,BufferedImage.TYPE_INT_RGB);for(int y=0;y<720;y++)for(int x=0;x<1280;x++)im.setRGB(x,y,(x*257+y*659)&0xffffff);
            ByteArrayOutputStream b=new ByteArrayOutputStream();require(ImageIO.write(im,"jpeg",b),"JPEG encoding");byte[] jpg=b.toByteArray();
            ScheduledFuture<?> landscapeFeed=jpegFeed.scheduleAtFixedRate(()->jpegCamera.publish(jpg,1280,720,2),0,33,TimeUnit.MILLISECONDS);
            String landscapeProfile=NativeCameraTest.call(jpegCamera,"/onvif/media_service","GetProfiles","");
            require(landscapeProfile.contains("<tt:Width>1280</tt:Width><tt:Height>720</tt:Height>"),"advertised HD landscape profile");
            String landscapeOptions=NativeCameraTest.call(jpegCamera,"/onvif/media_service","GetVideoEncoderConfigurationOptions","");
            require(landscapeOptions.contains("<tt:Width>1280</tt:Width><tt:Height>720</tt:Height>")&&!landscapeOptions.contains("<tt:H264>"),"only the working JPEG HD format is advertised");
            Path fallback=dir.resolve("jpeg-decoded.txt");
            run(Arrays.asList("ffmpeg","-hide_banner","-loglevel","error","-y","-rtsp_transport","udp","-i","rtsp://"+user+":"+pass+"@127.0.0.1:"+jpegCamera.rtsp.getLocalPort()+"/live","-an","-frames:v","12","-f","framecrc",fallback.toString()),dir.resolve("jpeg-decoder.log"));
            long decoded=Files.lines(fallback).filter(l->!l.startsWith("#")&&!l.trim().isEmpty()).count();require(decoded==12,"twelve MJPEG HD frames");
            System.out.println("PASS: authenticated Windows HD MJPEG RTSP/RTP UDP: "+decoded+" decoded 1280x720 frames.");
            require(Files.readString(fallback).contains("#dimensions 0: 1280x720"),"decoded landscape dimensions");
            Path tcp=dir.resolve("jpeg-tcp-decoded.txt");
            run(Arrays.asList("ffmpeg","-hide_banner","-loglevel","error","-y","-rtsp_transport","tcp","-i","rtsp://"+user+":"+pass+"@127.0.0.1:"+jpegCamera.rtsp.getLocalPort()+"/live","-an","-frames:v","12","-f","framecrc",tcp.toString()),dir.resolve("jpeg-tcp-decoder.log"));
            require(Files.lines(tcp).filter(l->!l.startsWith("#")&&!l.trim().isEmpty()).count()==12&&Files.readString(tcp).contains("#dimensions 0: 1280x720"),"HD RTP/TCP marker flush decodes twelve frames");
            System.out.println("PASS: HD MJPEG RTSP interleaved TCP, 12 decoded frames with frame-end flush.");
            landscapeFeed.cancel(false);
            // Orientation changes must update the advertised profile, clear the old frame
            // epoch and transmit a real 720x1280 stream, not just rotate the phone UI.
            jpegCamera.setCaptureEpoch(3,720,1280);jpegCamera.setCodec(3,false);
            BufferedImage portrait=new BufferedImage(720,1280,BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<1280;y++)for(int x=0;x<720;x++)portrait.setRGB(x,y,(x*257+y*659)&0xffffff);
            ByteArrayOutputStream pb=new ByteArrayOutputStream();require(ImageIO.write(portrait,"jpeg",pb),"portrait JPEG encoding");
            byte[] pj=pb.toByteArray();
            jpegCamera.publish(jpg,1280,720,2);
            require(jpegCamera.soap.width==720&&jpegCamera.soap.height==1280,"old epoch cannot replace portrait dimensions");
            String portraitProfile=NativeCameraTest.call(jpegCamera,"/onvif/media_service","GetProfiles","");
            require(portraitProfile.contains("<tt:Width>720</tt:Width><tt:Height>1280</tt:Height>"),"advertised portrait profile");
            jpegFeed.scheduleAtFixedRate(()->jpegCamera.publish(pj,720,1280,3),0,33,TimeUnit.MILLISECONDS);
            Path portraitOut=dir.resolve("portrait-decoded.txt");
            run(Arrays.asList("ffmpeg","-hide_banner","-loglevel","error","-y","-rtsp_transport","udp","-i","rtsp://"+user+":"+pass+"@127.0.0.1:"+jpegCamera.rtsp.getLocalPort()+"/jpeg","-an","-frames:v","12","-f","framecrc",portraitOut.toString()),dir.resolve("portrait-decoder.log"));
            long portraitFrames=Files.lines(portraitOut).filter(l->!l.startsWith("#")&&!l.trim().isEmpty()).count();
            require(portraitFrames==12&&Files.readString(portraitOut).contains("#dimensions 0: 720x1280"),"twelve actual portrait MJPEG frames");
            System.out.println("PASS: real portrait 720x1280 MJPEG, 12 decoded frames after landscape-to-portrait profile switch.");
        }finally{jpegFeed.shutdownNow();jpegCamera.close();}
    }
}

