package tr.olgun.cepwebcam;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import javax.xml.parsers.*;
import org.w3c.dom.*;
import org.xml.sax.InputSource;

/** Minimal ONVIF Device and Media 1 SOAP implementation for one local JPEG camera. */
final class OnvifSoap {
    static final String SOAP="http://www.w3.org/2003/05/soap-envelope", DEVICE="http://www.onvif.org/ver10/device/wsdl", MEDIA="http://www.onvif.org/ver10/media/wsdl", TT="http://www.onvif.org/ver10/schema";
    static final String NS=" xmlns:s=\""+SOAP+"\" xmlns:tds=\""+DEVICE+"\" xmlns:trt=\""+MEDIA+"\" xmlns:tt=\""+TT+"\" xmlns:a=\"http://www.w3.org/2005/08/addressing\"";
    static final String SCOPES="onvif://www.onvif.org/type/video_encoder onvif://www.onvif.org/Profile/Streaming onvif://www.onvif.org/hardware/Olgun-Kamera";
    static String scopes(boolean alias){return SCOPES+" onvif://www.onvif.org/name/Cep-WebCam";}
    static final String JPEG_CONFIG="encoder-config",AVC_CONFIG="encoder-avc",JPEG_PROFILE="cep-profile",AVC_PROFILE="cep-avc";
    static String esc(String s){return s==null?"":s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;");}
    static Document parse(byte[] data)throws Exception{
        if(data.length>65536)throw new IOException("XML length");
        String xml;
        if(data.length>=2&&(data[0]&255)==255&&(data[1]&255)==254)xml=new String(data,2,data.length-2,StandardCharsets.UTF_16LE);
        else if(data.length>=2&&(data[0]&255)==254&&(data[1]&255)==255)xml=new String(data,2,data.length-2,StandardCharsets.UTF_16BE);
        else if(data.length>=4&&data[0]==0&&data[1]=='<')xml=new String(data,StandardCharsets.UTF_16BE);
        else if(data.length>=4&&data[0]=='<'&&data[1]==0)xml=new String(data,StandardCharsets.UTF_16LE);
        else xml=new String(data,StandardCharsets.UTF_8);
        if(!xml.isEmpty()&&xml.charAt(0)=='\ufeff')xml=xml.substring(1);
        String upper=xml.toUpperCase(Locale.US);
        if(upper.contains("<!DOCTYPE")||upper.contains("<!ENTITY")||xml.indexOf(0)>=0)throw new IOException("XML declarations rejected");
        DocumentBuilderFactory f=DocumentBuilderFactory.newInstance();f.setNamespaceAware(true);f.setExpandEntityReferences(false);
        try{f.setFeature("http://xml.org/sax/features/external-general-entities",false);}catch(Exception ignored){}
        try{f.setFeature("http://xml.org/sax/features/external-parameter-entities",false);}catch(Exception ignored){}
        try{f.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);}catch(Exception ignored){}
        DocumentBuilder b=f.newDocumentBuilder();b.setEntityResolver((publicId,systemId)->new InputSource(new StringReader("")));
        return b.parse(new InputSource(new StringReader(xml)));
    }
    static Element first(Element e,String local){
        NodeList n=e.getElementsByTagNameNS("*",local);return n.getLength()==0?null:(Element)n.item(0);
    }
    static String value(Element e,String local){Element x=first(e,local);return x==null?"":x.getTextContent().trim();}
    static Element operation(Document d)throws IOException{
        NodeList bodies=d.getElementsByTagNameNS(SOAP,"Body");if(bodies.getLength()!=1)throw new IOException("SOAP body");
        Node n=bodies.item(0).getFirstChild();while(n!=null&&!(n instanceof Element))n=n.getNextSibling();
        if(n==null)throw new IOException("SOAP operation");return (Element)n;
    }
    final String device,media,rtsp,jpegUri,avcUri,snapshotUri,id,ip,iface,username;
    final boolean alias;
    final int prefix;
    volatile int width=1280,height=720;
    volatile boolean avc;
    int fps(){return LiveVideo.MAX_FPS;}
    int bitrate(){return Math.max(800,Math.min(6500,width*height*3/1000));}
    static final class Profile {
        final String name;boolean source;String encoder;
        Profile(String name,boolean source,String encoder){this.name=name;this.source=source;this.encoder=encoder;}
    }
    interface ProfileStore {String load();void save(String state);}
    final ProfileStore store;
    final LinkedHashMap<String,Profile> profiles=new LinkedHashMap<>();
    OnvifSoap(String ip,int port,int rtspPort,String id,String iface,int prefix,String username,ProfileStore store){
        this(ip,port,rtspPort,id,iface,prefix,username,store,false);
    }
    OnvifSoap(String ip,int port,int rtspPort,String id,String iface,int prefix,String username,ProfileStore store,boolean alias){
        this.alias=alias;this.store=store;this.username=username;this.id=id;this.ip=ip;this.iface=iface;this.prefix=prefix;
        device="http://"+ip+":"+port+"/onvif/device_service";
        media="http://"+ip+":"+port+"/onvif/media_service";
        rtsp="rtsp://"+ip+":"+rtspPort+"/live";
        jpegUri="rtsp://"+ip+":"+rtspPort+"/jpeg";avcUri="rtsp://"+ip+":"+rtspPort+"/h264";
        snapshotUri="http://"+ip+":"+port+"/onvif/snapshot";
        profiles.put(AVC_PROFILE,new Profile("H264",true,AVC_CONFIG));
        profiles.put(JPEG_PROFILE,new Profile("MJPEG",true,JPEG_CONFIG));
        String saved=store==null?null:store.load();
        if(saved!=null&&saved.length()<=2048)for(String line:saved.split("\n")){
            String[] a=line.split("\t",3);
            if(a.length==3&&a[0].matches("[!-~]{1,64}")&&!profiles.containsKey(a[0])&&a[1].matches("1[12]")&&a[2].length()<=64&&profiles.size()<8)
                profiles.put(a[0],new Profile(a[2],a[1].charAt(0)=='1',a[1].charAt(1)=='2'?AVC_CONFIG:a[1].charAt(1)=='1'?JPEG_CONFIG:null));
        }
    }
    static final String TRANSFER_OLD="http://schemas.xmlsoap.org/ws/2004/09/transfer",TRANSFER_NEW="http://www.w3.org/2009/09/ws-tra";
    static final String DPWS_OLD="http://schemas.xmlsoap.org/ws/2006/02/devprof",DPWS_NEW="http://docs.oasis-open.org/ws-dd/ns/dpws/2009/01";
    String metadata(Document document){
        Element root=document.getDocumentElement(),action=first(root,"Action");
        if(action==null)return null;
        String request=action.getTextContent().trim();
        if(!request.equals(TRANSFER_OLD+"/Get")&&!request.equals(TRANSFER_NEW+"/Get"))return null;
        String addr=action.getNamespaceURI();
        boolean modern="http://www.w3.org/2005/08/addressing".equals(addr);
        if(!modern&&!"http://schemas.xmlsoap.org/ws/2004/08/addressing".equals(addr))return null;
        String transfer=request.substring(0,request.length()-4),dpws=modern?DPWS_NEW:DPWS_OLD;
        // DPWS 1.1 uses WS-Addressing 2005/08 together with WS-Transfer
        // and WS-MetadataExchange 2004/09. The addressing version is not
        // the metadata exchange version.
        String mex=TRANSFER_NEW.equals(transfer)?"http://www.w3.org/2009/09/ws-mex":"http://schemas.xmlsoap.org/ws/2004/09/mex";
        String legacyHostId=modern?"":"<dp:ServiceId>urn:uuid:"+esc(id)+"</dp:ServiceId>";
        // WS-Transfer device description is metadata only, never credentials or image content.
        String relates=esc(value(root,"MessageID")),epr="<a:EndpointReference><a:Address>urn:uuid:"+esc(id)+"</a:Address></a:EndpointReference>";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><s:Envelope xmlns:s=\""+SOAP+"\" xmlns:a=\""+addr+"\" xmlns:mex=\""+mex+"\" xmlns:dp=\""+dpws+"\" xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\" xmlns:tds=\""+DEVICE+"\" xmlns:trt=\""+MEDIA+"\"><s:Header>"+
            "<a:Action>"+transfer+"/GetResponse</a:Action><a:MessageID>urn:uuid:"+UUID.randomUUID()+"</a:MessageID><a:RelatesTo>"+relates+"</a:RelatesTo><a:To>"+addr+(modern?"/anonymous":"/role/anonymous")+"</a:To></s:Header><s:Body><mex:Metadata>"+
            "<mex:MetadataSection Dialect=\""+dpws+"/ThisModel\"><dp:ThisModel><dp:Manufacturer xml:lang=\"en-US\">Olgun</dp:Manufacturer><dp:ModelName xml:lang=\"en-US\">Camera</dp:ModelName><dp:ModelName xml:lang=\"tr-TR\">Kamera</dp:ModelName><dp:ModelNumber>3.9</dp:ModelNumber></dp:ThisModel></mex:MetadataSection>"+
            "<mex:MetadataSection Dialect=\""+dpws+"/ThisDevice\"><dp:ThisDevice><dp:FriendlyName xml:lang=\"en-US\">Cep-WebCam</dp:FriendlyName><dp:FirmwareVersion>3.9</dp:FirmwareVersion><dp:SerialNumber>"+esc(id)+"</dp:SerialNumber></dp:ThisDevice></mex:MetadataSection>"+
            "<mex:MetadataSection Dialect=\""+dpws+"/Relationship\"><dp:Relationship Type=\""+dpws+"/host\"><dp:Host>"+epr+"<dp:Types>dn:NetworkVideoTransmitter tds:Device dp:Device</dp:Types>"+legacyHostId+"</dp:Host><dp:Hosted><a:EndpointReference><a:Address>"+esc(device)+"</a:Address></a:EndpointReference><dp:Types>tds:Device</dp:Types><dp:ServiceId>urn:cepwebcam:"+esc(id)+":device</dp:ServiceId></dp:Hosted><dp:Hosted><a:EndpointReference><a:Address>"+esc(media)+"</a:Address></a:EndpointReference><dp:Types>trt:Media</dp:Types><dp:ServiceId>urn:cepwebcam:"+esc(id)+":media</dp:ServiceId></dp:Hosted></dp:Relationship></mex:MetadataSection></mex:Metadata></s:Body></s:Envelope>";
    }
    static String envelope(String xml){return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><s:Envelope"+NS+"><s:Body>"+xml+"</s:Body></s:Envelope>";}
    static String fault(String reason){return fault(reason,null);}
    static String fault(String reason,String subcode){return envelope("<s:Fault xmlns:ter=\"http://www.onvif.org/ver10/error\"><s:Code><s:Value>s:Sender</s:Value>"+(subcode==null?"":"<s:Subcode><s:Value>ter:"+esc(subcode)+"</s:Value></s:Subcode>")+"</s:Code><s:Reason><s:Text xml:lang=\"en\">"+esc(reason)+"</s:Text></s:Reason></s:Fault>");}
    static String addressResponse(Document doc,String response,String action){
        Element message=first(doc.getDocumentElement(),"MessageID");
        if(message==null)return response;
        String addr=message.getNamespaceURI();
        boolean modern="http://www.w3.org/2005/08/addressing".equals(addr);
        if(!modern&&!"http://schemas.xmlsoap.org/ws/2004/08/addressing".equals(addr))return response;
        String anonymous=addr+(modern?"/anonymous":"/role/anonymous");
        return response.replace("<s:Body>","<s:Header xmlns:w=\""+addr+"\"><w:Action>"+esc(action)+"</w:Action><w:MessageID>urn:uuid:"+UUID.randomUUID()+"</w:MessageID><w:RelatesTo>"+esc(message.getTextContent())+"</w:RelatesTo><w:To>"+anonymous+"</w:To></s:Header><s:Body>");
    }
    private void persist(){
        if(store==null)return;StringBuilder b=new StringBuilder();
        for(Map.Entry<String,Profile> e:profiles.entrySet())if(!fixed(e.getKey())&&e.getValue().source&&e.getValue().encoder!=null){
            Profile p=e.getValue();b.append(e.getKey()).append('\t').append(p.source?'1':'0').append(AVC_CONFIG.equals(p.encoder)?'2':JPEG_CONFIG.equals(p.encoder)?'1':'0').append('\t').append(p.name).append('\n');
        }
        store.save(b.toString());
    }
    synchronized void pruneIncompleteProfiles(){
        java.util.Iterator<Map.Entry<String,Profile>> it=profiles.entrySet().iterator();
        while(it.hasNext()){Map.Entry<String,Profile> e=it.next();if(!fixed(e.getKey())&&(!e.getValue().source||e.getValue().encoder==null))it.remove();}
        persist();
    }
    private String resolution(){return "<tt:Width>"+width+"</tt:Width><tt:Height>"+height+"</tt:Height>";}
    private int sourceUseCount(){int count=0;for(Map.Entry<String,Profile> e:profiles.entrySet())if(available(e.getKey())&&e.getValue().source)count++;return count;}
    private String sourceConfig(){return "<tt:Name>Local Camera</tt:Name><tt:UseCount>"+sourceUseCount()+"</tt:UseCount><tt:SourceToken>source0</tt:SourceToken><tt:Bounds x=\"0\" y=\"0\" width=\""+width+"\" height=\""+height+"\"/>";}
    private String encoderConfig(boolean h264){
        return "<tt:Name>"+(h264?"H264":"MJPEG")+"</tt:Name><tt:UseCount>"+useCount(h264?AVC_CONFIG:JPEG_CONFIG)+"</tt:UseCount><tt:Encoding>"+(h264?"H264":"JPEG")+"</tt:Encoding><tt:Resolution>"+resolution()+"</tt:Resolution><tt:Quality>78</tt:Quality><tt:RateControl><tt:FrameRateLimit>"+fps()+"</tt:FrameRateLimit><tt:EncodingInterval>1</tt:EncodingInterval><tt:BitrateLimit>"+(h264?bitrate():12000)+"</tt:BitrateLimit></tt:RateControl>"+
            (h264?"<tt:H264><tt:GovLength>"+fps()+"</tt:GovLength><tt:H264Profile>Baseline</tt:H264Profile></tt:H264>":"")+
            "<tt:Multicast><tt:Address><tt:Type>IPv4</tt:Type><tt:IPv4Address>0.0.0.0</tt:IPv4Address></tt:Address><tt:Port>0</tt:Port><tt:TTL>0</tt:TTL><tt:AutoStart>false</tt:AutoStart></tt:Multicast><tt:SessionTimeout>PT60S</tt:SessionTimeout>";
    }
    private int useCount(String encoder){int count=0;for(Map.Entry<String,Profile> e:profiles.entrySet())if(available(e.getKey())&&encoder.equals(e.getValue().encoder))count++;return count;}
    private String encoderOptions(boolean jpeg,boolean h264){
        String common="<tt:ResolutionsAvailable>"+resolution()+"</tt:ResolutionsAvailable>";
        String rate="<tt:FrameRateRange><tt:Min>"+LiveVideo.MIN_FPS+"</tt:Min><tt:Max>"+fps()+"</tt:Max></tt:FrameRateRange><tt:EncodingIntervalRange><tt:Min>1</tt:Min><tt:Max>1</tt:Max></tt:EncodingIntervalRange>";
        String j=common+rate,h=common+"<tt:GovLengthRange><tt:Min>"+fps()+"</tt:Min><tt:Max>"+fps()+"</tt:Max></tt:GovLengthRange>"+rate+"<tt:H264ProfilesSupported>Baseline</tt:H264ProfilesSupported>";
        return "<trt:Options><tt:QualityRange><tt:Min>"+LiveVideo.MIN_QUALITY+"</tt:Min><tt:Max>"+LiveVideo.MAX_QUALITY+"</tt:Max></tt:QualityRange>"+
            (jpeg?"<tt:JPEG>"+j+"</tt:JPEG>":"")+(h264?"<tt:H264>"+h+"</tt:H264>":"")+
            "<tt:Extension>"+(jpeg?"<tt:JPEG>"+j+"<tt:BitrateRange><tt:Min>12000</tt:Min><tt:Max>12000</tt:Max></tt:BitrateRange></tt:JPEG>":"")+
            (h264?"<tt:H264>"+h+"<tt:BitrateRange><tt:Min>"+bitrate()+"</tt:Min><tt:Max>"+bitrate()+"</tt:Max></tt:BitrateRange></tt:H264>":"")+"</tt:Extension></trt:Options>";
    }
    private boolean fixed(String token){return JPEG_PROFILE.equals(token)||AVC_PROFILE.equals(token);}
    private boolean encoderAvailable(String token){return JPEG_CONFIG.equals(token)||(avc&&AVC_CONFIG.equals(token));}
    private boolean available(String token){Profile p=profiles.get(token);return p!=null&&(!AVC_PROFILE.equals(token)||avc)&&(p.encoder==null||encoderAvailable(p.encoder));}
    private String encoderElement(String tag,String token){return "<"+tag+" token=\""+token+"\">"+encoderConfig(AVC_CONFIG.equals(token))+"</"+tag+">";}
    private String profile(String tag,String token,Profile p){
        return "<trt:"+tag+" token=\""+esc(token)+"\" fixed=\""+fixed(token)+"\"><tt:Name>"+esc(p.name)+"</tt:Name>"+
            (p.source?"<tt:VideoSourceConfiguration token=\"source-config\">"+sourceConfig()+"</tt:VideoSourceConfiguration>":"")+
            (p.encoder!=null&&encoderAvailable(p.encoder)?encoderElement("tt:VideoEncoderConfiguration",p.encoder):"")+"</trt:"+tag+">";
    }
    private String deviceCaps(){return "<tds:Network IPFilter=\"false\" ZeroConfiguration=\"false\" IPVersion6=\"false\" DynDNS=\"false\"/><tds:Security HttpDigest=\"true\" UsernameToken=\"true\" TLS1.2=\"false\" MaxUsers=\"1\" MaxUserNameLength=\"32\" MaxPasswordLength=\"64\"/><tds:System DiscoveryResolve=\"true\" DiscoveryBye=\"true\" RemoteDiscovery=\"false\" UserConfigNotSupported=\"true\"/>";}
    private String mediaCaps(){return "<trt:ProfileCapabilities MaximumNumberOfProfiles=\"8\"/><trt:StreamingCapabilities RTPMulticast=\"false\" RTP_TCP=\"false\" RTP_RTSP_TCP=\"true\"/>";}
    private String capabilities(){
        return "<tds:Capabilities><tt:Device><tt:XAddr>"+device+"</tt:XAddr><tt:Network><tt:IPFilter>false</tt:IPFilter><tt:ZeroConfiguration>false</tt:ZeroConfiguration><tt:IPVersion6>false</tt:IPVersion6><tt:DynDNS>false</tt:DynDNS></tt:Network><tt:System><tt:DiscoveryResolve>true</tt:DiscoveryResolve><tt:DiscoveryBye>true</tt:DiscoveryBye><tt:RemoteDiscovery>false</tt:RemoteDiscovery><tt:SystemBackup>false</tt:SystemBackup><tt:SystemLogging>false</tt:SystemLogging><tt:FirmwareUpgrade>false</tt:FirmwareUpgrade><tt:SupportedVersions><tt:Major>2</tt:Major><tt:Minor>0</tt:Minor></tt:SupportedVersions></tt:System><tt:Security><tt:TLS1.1>false</tt:TLS1.1><tt:TLS1.2>false</tt:TLS1.2><tt:OnboardKeyGeneration>false</tt:OnboardKeyGeneration><tt:AccessPolicyConfig>false</tt:AccessPolicyConfig><tt:X.509Token>false</tt:X.509Token><tt:SAMLToken>false</tt:SAMLToken><tt:KerberosToken>false</tt:KerberosToken><tt:RELToken>false</tt:RELToken></tt:Security></tt:Device><tt:Media><tt:XAddr>"+media+"</tt:XAddr><tt:StreamingCapabilities><tt:RTPMulticast>false</tt:RTPMulticast><tt:RTP_TCP>false</tt:RTP_TCP><tt:RTP_RTSP_TCP>true</tt:RTP_RTSP_TCP></tt:StreamingCapabilities><tt:Extension><tt:ProfileCapabilities><tt:MaximumNumberOfProfiles>8</tt:MaximumNumberOfProfiles></tt:ProfileCapabilities></tt:Extension></tt:Media></tds:Capabilities>";
    }
    private String dateTime(){
        Calendar c=Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        return "<tds:SystemDateAndTime><tt:DateTimeType>Manual</tt:DateTimeType><tt:DaylightSavings>false</tt:DaylightSavings><tt:TimeZone><tt:TZ>UTC0</tt:TZ></tt:TimeZone><tt:UTCDateTime><tt:Time><tt:Hour>"+c.get(Calendar.HOUR_OF_DAY)+"</tt:Hour><tt:Minute>"+c.get(Calendar.MINUTE)+"</tt:Minute><tt:Second>"+c.get(Calendar.SECOND)+"</tt:Second></tt:Time><tt:Date><tt:Year>"+c.get(Calendar.YEAR)+"</tt:Year><tt:Month>"+(c.get(Calendar.MONTH)+1)+"</tt:Month><tt:Day>"+c.get(Calendar.DAY_OF_MONTH)+"</tt:Day></tt:Date></tt:UTCDateTime></tds:SystemDateAndTime>";
    }
    synchronized String response(Element op)throws IOException{
        String name=op.getLocalName(),ns=op.getNamespaceURI(),a="",p;
        if(DEVICE.equals(ns)){
            p="tds";
            switch(name){
                case "GetDeviceInformation":a="<tds:Manufacturer>Olgun</tds:Manufacturer><tds:Model>Kamera</tds:Model><tds:FirmwareVersion>3.9</tds:FirmwareVersion><tds:SerialNumber>"+esc(id)+"</tds:SerialNumber><tds:HardwareId>CepWebCam</tds:HardwareId>";break;
                case "GetSystemDateAndTime":a=dateTime();break;
                case "GetCapabilities":a=capabilities();NodeList categories=op.getElementsByTagNameNS("*","Category");boolean dev=false,med=false;
                    if(categories.getLength()==0){dev=true;med=true;}
                    for(int i=0;i<categories.getLength();i++){String category=categories.item(i).getTextContent().trim();
                        if("All".equals(category)){dev=true;med=true;}else if("Device".equals(category))dev=true;else if("Media".equals(category))med=true;else throw new IOException("No such service");
                    }
                    if(dev&&!med)a=a.substring(0,a.indexOf("<tt:Media>"))+"</tds:Capabilities>";
                    else if(med&&!dev)a="<tds:Capabilities>"+a.substring(a.indexOf("<tt:Media>"));break;
                case "GetServices":
                    String dc=("true".equalsIgnoreCase(value(op,"IncludeCapability"))||"1".equals(value(op,"IncludeCapability")))?"<tds:Capabilities><tds:Capabilities>"+deviceCaps()+"</tds:Capabilities></tds:Capabilities>":"",mc=("true".equalsIgnoreCase(value(op,"IncludeCapability"))||"1".equals(value(op,"IncludeCapability")))?"<tds:Capabilities><trt:Capabilities SnapshotUri=\"true\">"+mediaCaps()+"</trt:Capabilities></tds:Capabilities>":"";
                    a="<tds:Service><tds:Namespace>"+DEVICE+"</tds:Namespace><tds:XAddr>"+device+"</tds:XAddr>"+dc+"<tds:Version><tt:Major>2</tt:Major><tt:Minor>0</tt:Minor></tds:Version></tds:Service><tds:Service><tds:Namespace>"+MEDIA+"</tds:Namespace><tds:XAddr>"+media+"</tds:XAddr>"+mc+"<tds:Version><tt:Major>2</tt:Major><tt:Minor>0</tt:Minor></tds:Version></tds:Service>";break;
                case "GetServiceCapabilities":a="<tds:Capabilities>"+deviceCaps()+"</tds:Capabilities>";break;
                case "GetScopes":for(String scope:scopes(alias).split(" "))a+="<tds:Scopes><tt:ScopeDef>Fixed</tt:ScopeDef><tt:ScopeItem>"+scope+"</tt:ScopeItem></tds:Scopes>";break;
                case "GetEndpointReference":a="<tds:GUID>urn:uuid:"+id+"</tds:GUID>";break;
                case "GetHostname":a="<tds:HostnameInformation><tt:FromDHCP>false</tt:FromDHCP><tt:Name>Cep-WebCam</tt:Name></tds:HostnameInformation>";break;
                case "GetDiscoveryMode":a="<tds:DiscoveryMode>Discoverable</tds:DiscoveryMode>";break;
                case "GetNetworkInterfaces":a="<tds:NetworkInterfaces token=\"wifi\"><tt:Enabled>true</tt:Enabled><tt:Info><tt:Name>"+esc(iface)+"</tt:Name><tt:HwAddress>02:00:00:00:00:01</tt:HwAddress><tt:MTU>1500</tt:MTU></tt:Info><tt:IPv4><tt:Enabled>true</tt:Enabled><tt:Config><tt:Manual><tt:Address>"+ip+"</tt:Address><tt:PrefixLength>"+prefix+"</tt:PrefixLength></tt:Manual><tt:DHCP>false</tt:DHCP></tt:Config></tt:IPv4></tds:NetworkInterfaces>";break;
                case "GetNetworkProtocols":a="<tds:NetworkProtocols><tt:Name>HTTP</tt:Name><tt:Enabled>true</tt:Enabled><tt:Port>"+device.substring(device.indexOf(':',7)+1,device.indexOf('/',7))+"</tt:Port></tds:NetworkProtocols><tds:NetworkProtocols><tt:Name>RTSP</tt:Name><tt:Enabled>true</tt:Enabled><tt:Port>"+rtsp.substring(rtsp.indexOf(':',7)+1,rtsp.indexOf('/',7))+"</tt:Port></tds:NetworkProtocols>";break;
                case "GetNTP":a="<tds:NTPInformation><tt:FromDHCP>false</tt:FromDHCP></tds:NTPInformation>";break;
                case "GetUsers":a="<tds:User><tt:Username>"+esc(username)+"</tt:Username><tt:UserLevel>Administrator</tt:UserLevel></tds:User>";break;
                default:throw new IOException("Unsupported device operation");
            }
        }else if(MEDIA.equals(ns)){
            p="trt";String token=value(op,"ProfileToken");
            switch(name){
                case "GetServiceCapabilities":a="<trt:Capabilities SnapshotUri=\"true\">"+mediaCaps()+"</trt:Capabilities>";break;
                case "GetProfiles":for(Map.Entry<String,Profile> e:profiles.entrySet())if(available(e.getKey()))a+=profile("Profiles",e.getKey(),e.getValue());break;
                case "GetProfile":if(!available(token))throw new IOException("Unknown profile");a=profile("Profile",token,profiles.get(token));break;
                case "CreateProfile":
                    token=value(op,"Token");if(token.isEmpty())token="profile-"+UUID.randomUUID();
                    if(!token.matches("[!-~]{1,64}")||fixed(token))throw new IOException("Invalid profile");
                    String title=value(op,"Name").replaceAll("[\\r\\n\\t]"," ");if(title.length()>64)throw new IOException("Profile name");
                    Profile created=profiles.get(token);
                    // Windows may repeat the same CreateProfile after a lost response.
                    // Return the existing profile only when token and name match exactly.
                    if(created!=null){if(!created.name.equals(title))throw new IOException("Profile token already used");}
                    else{if(profiles.size()>=8){pruneIncompleteProfiles();if(profiles.size()>=8)throw new IOException("Maximum profiles");}created=new Profile(title,false,null);profiles.put(token,created);persist();}
                    a=profile("Profile",token,created);break;
                case "DeleteProfile":if(fixed(token)||profiles.remove(token)==null)throw new IOException("Fixed/unknown profile");persist();break;
                case "GetVideoSources":a="<trt:VideoSources token=\"source0\"><tt:Framerate>"+fps()+"</tt:Framerate><tt:Resolution>"+resolution()+"</tt:Resolution></trt:VideoSources>";break;
                case "GetVideoSourceConfigurations":case "GetCompatibleVideoSourceConfigurations":a="<trt:Configurations token=\"source-config\">"+sourceConfig()+"</trt:Configurations>";break;
                case "GetVideoSourceConfiguration":a="<trt:Configuration token=\"source-config\">"+sourceConfig()+"</trt:Configuration>";break;
                case "GetVideoEncoderConfigurations":case "GetCompatibleVideoEncoderConfigurations":
                    a=encoderElement("trt:Configurations",JPEG_CONFIG)+(avc?encoderElement("trt:Configurations",AVC_CONFIG):"");break;
                case "GetVideoEncoderConfiguration":
                    String configToken=value(op,"ConfigurationToken");if(!encoderAvailable(configToken))throw new IOException("Unknown encoder");a=encoderElement("trt:Configuration",configToken);break;
                case "GetVideoEncoderConfigurationOptions":
                    String optionToken=value(op,"ConfigurationToken");
                    if(optionToken.isEmpty()&&profiles.containsKey(token)){String assigned=profiles.get(token).encoder;if(assigned!=null)optionToken=assigned;}
                    if(!optionToken.isEmpty()&&!encoderAvailable(optionToken))throw new IOException("Unknown encoder");
                    a=encoderOptions(!AVC_CONFIG.equals(optionToken),avc&&!JPEG_CONFIG.equals(optionToken));break;
                case "GetVideoSourceConfigurationOptions":a="<trt:Options><tt:BoundsRange><tt:XRange><tt:Min>0</tt:Min><tt:Max>0</tt:Max></tt:XRange><tt:YRange><tt:Min>0</tt:Min><tt:Max>0</tt:Max></tt:YRange><tt:WidthRange><tt:Min>"+width+"</tt:Min><tt:Max>"+width+"</tt:Max></tt:WidthRange><tt:HeightRange><tt:Min>"+height+"</tt:Min><tt:Max>"+height+"</tt:Max></tt:HeightRange></tt:BoundsRange><tt:VideoSourceTokensAvailable>source0</tt:VideoSourceTokensAvailable></trt:Options>";break;
                case "AddVideoSourceConfiguration":if(!profiles.containsKey(token)||!"source-config".equals(value(op,"ConfigurationToken")))throw new IOException("Invalid source");profiles.get(token).source=true;persist();break;
                case "AddVideoEncoderConfiguration":String chosen=value(op,"ConfigurationToken");if(!profiles.containsKey(token)||!encoderAvailable(chosen)||(fixed(token)&&!chosen.equals(profiles.get(token).encoder)))throw new IOException("Invalid encoder");profiles.get(token).encoder=chosen;persist();break;
                case "RemoveVideoSourceConfiguration":if(!profiles.containsKey(token)||fixed(token))throw new IOException("Fixed/unknown profile");profiles.get(token).source=false;persist();break;
                case "RemoveVideoEncoderConfiguration":if(!profiles.containsKey(token)||fixed(token))throw new IOException("Fixed/unknown profile");profiles.get(token).encoder=null;persist();break;
                case "GetGuaranteedNumberOfVideoEncoderInstances":a="<trt:TotalNumber>"+(avc?2:1)+"</trt:TotalNumber><trt:JPEG>1</trt:JPEG>"+(avc?"<trt:H264>1</trt:H264>":"");break;
                case "SetSynchronizationPoint":if(!profiles.containsKey(token))throw new IOException("Unknown profile");break;
                case "SetVideoSourceConfiguration":if(!"source0".equals(value(op,"SourceToken")))throw new IOException("Fixed source");break;
                case "SetVideoEncoderConfiguration":
                    Element cfg=first(op,"Configuration");String key=cfg==null?"":cfg.getAttribute("token");
                    if(!encoderAvailable(key)||!(AVC_CONFIG.equals(key)?"H264":"JPEG").equals(value(op,"Encoding"))||!String.valueOf(width).equals(value(op,"Width"))||!String.valueOf(height).equals(value(op,"Height")))throw new IOException("Only the configured video format and resolution are supported");break;
                case "GetStreamUri":
                    if(!available(token)||!profiles.get(token).source||profiles.get(token).encoder==null)throw new IOException("Incomplete or unknown profile");
                    if(value(op,"Stream").toLowerCase(Locale.US).contains("multicast"))throw new IOException("Multicast video disabled");
                    a="<trt:MediaUri><tt:Uri>"+(AVC_CONFIG.equals(profiles.get(token).encoder)?avcUri:jpegUri)+"</tt:Uri><tt:InvalidAfterConnect>false</tt:InvalidAfterConnect><tt:InvalidAfterReboot>false</tt:InvalidAfterReboot><tt:Timeout>PT0S</tt:Timeout></trt:MediaUri>";break;
                case "GetSnapshotUri":if(!available(token)||!profiles.get(token).source)throw new IOException("Unknown profile");
                    a="<trt:MediaUri><tt:Uri>"+snapshotUri+"</tt:Uri><tt:InvalidAfterConnect>false</tt:InvalidAfterConnect><tt:InvalidAfterReboot>false</tt:InvalidAfterReboot><tt:Timeout>PT0S</tt:Timeout></trt:MediaUri>";break;
                case "GetAudioSources":case "GetAudioSourceConfigurations":case "GetAudioEncoderConfigurations":case "GetMetadataConfigurations":case "GetVideoAnalyticsConfigurations":break;
                default:throw new IOException("Unsupported media operation");
            }
        }else throw new IOException("Unsupported namespace");
        return envelope("<"+p+":"+name+"Response>"+a+"</"+p+":"+name+"Response>");
    }
}

