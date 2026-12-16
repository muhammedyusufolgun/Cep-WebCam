package tr.olgun.cepwebcam;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.regex.*;

/** Digest authentication compatible with native Windows ONVIF/RTSP clients.
 * No plaintext password is sent to the network.
 */
final class DigestAuth {
    static final String REALM="Cep WebCam";
    private final String username,password,nonce;
    private final boolean requireQop;
    private final LinkedHashMap<String,Long> counters=new LinkedHashMap<>();
    private static final Pattern FIELD=Pattern.compile("(?:^|,)[ \\t]*([A-Za-z0-9_-]+)[ \\t]*=[ \\t]*(?:\"([^\"]*)\"|([^, \\t]+))");
    DigestAuth(String user,String password,boolean requireQop){
        this.username=user;this.password=password;this.requireQop=requireQop;
        byte[] b=new byte[24];new SecureRandom().nextBytes(b);nonce=hex(b);
    }
    String challenge(){return "Digest realm=\""+REALM+"\", nonce=\""+nonce+"\", algorithm=MD5"+(requireQop?", qop=\"auth\"":"");}
    String nonce(){return nonce;}
    static String hex(byte[] b){StringBuilder out=new StringBuilder();for(byte x:b)out.append(String.format(Locale.US,"%02x",x&255));return out.toString();}
    static String md5(String text){
        try{return hex(MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8)));}
        catch(GeneralSecurityException e){throw new IllegalStateException(e);}
    }
    synchronized boolean verify(String authorization,String method,String target){
        if(authorization==null||authorization.length()>4096||!authorization.regionMatches(true,0,"Digest ",0,7))return false;
        Matcher m=FIELD.matcher(authorization.substring(7));
        Map<String,String> f=new HashMap<>();
        while(m.find()){String k=m.group(1).toLowerCase(Locale.US);if(f.put(k,m.group(2)!=null?m.group(2):m.group(3))!=null)return false;}
        if(!username.equals(f.get("username"))||!REALM.equals(f.get("realm"))||!nonce.equals(f.get("nonce"))||!target.equals(f.get("uri")))return false;
        String algorithm=f.get("algorithm");if(algorithm!=null&&!algorithm.equalsIgnoreCase("MD5"))return false;
        String qop=f.get("qop"),nc=f.get("nc"),cnonce=f.get("cnonce"),response=f.get("response");
        if(response==null||!response.matches("[a-fA-F0-9]{32}"))return false;
        String a1=md5(username+":"+REALM+":"+password),a2=md5(method+":"+target);
        long count=0;String expected;
        if(qop!=null){
            if(!"auth".equals(qop)||nc==null||!nc.matches("[a-fA-F0-9]{8}")||cnonce==null||cnonce.length()<1||cnonce.length()>128)return false;
            count=Long.parseLong(nc,16);if(count==0||count<=counters.getOrDefault(cnonce,0L))return false;
            expected=md5(a1+":"+nonce+":"+nc+":"+cnonce+":auth:"+a2);
        }else{
            if(requireQop)return false;
            expected=md5(a1+":"+nonce+":"+a2);
        }
        if(!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),response.toLowerCase(Locale.US).getBytes(StandardCharsets.US_ASCII)))return false;
        if(qop!=null){counters.put(cnonce,count);if(counters.size()>256)counters.remove(counters.keySet().iterator().next());}
        return true;
    }
}
