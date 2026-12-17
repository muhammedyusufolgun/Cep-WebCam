package tr.olgun.cepwebcam;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.regex.*;

/** HTTP and RTSP digest, including legacy clients; never accepts Basic authentication. */
final class DigestAuth {
    static final String REALM="Cep WebCam";
    private static final long TTL=300_000_000_000L;
    private final String username,password;
    private final boolean offerQop;
    private final SecureRandom random=new SecureRandom();
    private final LinkedHashMap<String,Nonce> nonces=new LinkedHashMap<>();
    private static final class Nonce {
        final long time=System.nanoTime();
        final Map<String,Counter> counters=new HashMap<>();
        final Set<String> legacy=new HashSet<>();
    }
    /** Allow bounded out-of-order delivery of parallel authenticated requests, never a repeated count. */
    private static final class Counter {
        long high,bits;
        boolean accepts(long n){return n>high||(high-n<64&&((bits>>>(int)(high-n))&1)==0);}
        void add(long n){if(n>high){long step=n-high;bits=step>=64?1:(bits<<step)|1;high=n;}else bits|=1L<<(int)(high-n);}
    }
    private static final Pattern FIELD=Pattern.compile("(?:^|,)[ \\t]*([A-Za-z0-9_-]+)[ \\t]*=[ \\t]*(?:\"([^\"]*)\"|([^, \\t]+))");
    DigestAuth(String user,String password,boolean offerQop){this.username=user;this.password=password;this.offerQop=offerQop;}
    String challenge(){return challenge(false);}
    synchronized String challenge(boolean stale){
        byte[] b=new byte[24];random.nextBytes(b);String nonce=hex(b);
        nonces.put(nonce,new Nonce());
        while(nonces.size()>128)nonces.remove(nonces.keySet().iterator().next());
        return "Digest realm=\""+REALM+"\", nonce=\""+nonce+"\", algorithm=MD5"+(offerQop?", qop=\"auth\"":"")+(stale?", stale=true":"");
    }
    static String hex(byte[] b){StringBuilder out=new StringBuilder();for(byte x:b)out.append(String.format(Locale.US,"%02x",x&255));return out.toString();}
    static String md5(String text){
        try{return hex(MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8)));}
        catch(GeneralSecurityException e){throw new IllegalStateException(e);}
    }
    // Reconnects may present a nonce cached by WinHTTP before the phone restarted.
    synchronized boolean stale(String header){
        if(header==null||header.length()>4096||!header.regionMatches(true,0,"Digest ",0,7))return false;
        Matcher m=FIELD.matcher(header.substring(7));Map<String,String> f=new HashMap<>();
        while(m.find()){if(f.put(m.group(1).toLowerCase(Locale.US),m.group(2)!=null?m.group(2):m.group(3))!=null)return false;}
        String token=f.get("nonce");
        if(!username.equals(f.get("username"))||!REALM.equals(f.get("realm"))||token==null||!token.matches("[a-f0-9]{48}"))return false;
        Nonce n=nonces.get(token);
        return n==null||System.nanoTime()-n.time>TTL;
    }
    synchronized boolean stale(String header,String method,String target,String origin){
        if(stale(header))return true;
        if(header==null||header.length()>4096||!header.regionMatches(true,0,"Digest ",0,7))return false;
        Matcher m=FIELD.matcher(header.substring(7));Map<String,String> f=new HashMap<>();
        while(m.find()){if(f.put(m.group(1).toLowerCase(Locale.US),m.group(2)!=null?m.group(2):m.group(3))!=null)return false;}
        String signed=f.get("uri"),response=f.get("response"),token=f.get("nonce");
        Nonce n=nonces.get(token);String alg=f.get("algorithm");
        if(n==null||!username.equals(f.get("username"))||!REALM.equals(f.get("realm"))||!sameTarget(signed,target,origin)||response==null||!response.matches("[a-fA-F0-9]{32}")||(alg!=null&&!alg.equalsIgnoreCase("MD5")))return false;
        String a1=md5(username+":"+REALM+":"+password),a2=md5(method+":"+signed),qop=f.get("qop"),expected;
        if(qop==null){
            if(!n.legacy.contains(method+" "+signed))return false;
            expected=md5(a1+":"+token+":"+a2);
        }else{
            String nc=f.get("nc"),cnonce=f.get("cnonce");if(!"auth".equalsIgnoreCase(qop)||nc==null||!nc.matches("[a-fA-F0-9]{8}")||cnonce==null)return false;
            long count=Long.parseLong(nc,16);Counter c=n.counters.get(cnonce);if(c==null||count==0||c.accepts(count))return false;
            expected=md5(a1+":"+token+":"+nc+":"+cnonce+":"+qop+":"+a2);
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),response.toLowerCase(Locale.US).getBytes(StandardCharsets.US_ASCII));
    }
    // Diagnostic categories only: no actual username, password, digest, or URI logged.
    synchronized String failureReason(String header,String method,String target,String origin){
        if(header==null||header.length()>4096||!header.regionMatches(true,0,"Digest ",0,7))return "HTTP Digest biçimi desteklenmedi";
        Matcher m=FIELD.matcher(header.substring(7));Map<String,String> f=new HashMap<>();
        while(m.find()){if(f.put(m.group(1).toLowerCase(Locale.US),m.group(2)!=null?m.group(2):m.group(3))!=null)return "HTTP Digest alanı yinelendi";}
        if(!username.equals(f.get("username")))return "Kullanıcı adı uyuşmuyor";
        if(!REALM.equals(f.get("realm")))return "Windows hesap alanı uyuşmuyor";
        if(!sameTarget(f.get("uri"),target,origin))return "HTTP Digest servis adresi uyuşmuyor";
        if(stale(header,method,target,origin))return "Windows oturumu yeniden doğrulanıyor";
        String alg=f.get("algorithm");if(alg!=null&&!alg.equalsIgnoreCase("MD5"))return "HTTP Digest algoritması uyuşmuyor";
        return "HTTP Digest parola doğrulanmadı";
    }
    // Windows can use an absolute URI in Authorization and origin form in the request (or vice versa).
    // Only the same exact local origin/path pair is equivalent.
    static boolean sameTarget(String signed,String actual,String origin){
        if(signed==null)return false;
        if(signed.equals(actual))return true;
        if(origin==null)return false;
        return (actual.startsWith("/")&&signed.equals(origin+actual))||(signed.startsWith("/")&&actual.equals(origin+signed));
    }
    boolean verify(String authorization,String method,String target){return verify(authorization,method,target,null);}
    synchronized boolean verify(String authorization,String method,String target,String localOrigin){
        if(authorization==null||authorization.length()>4096||!authorization.regionMatches(true,0,"Digest ",0,7))return false;
        Matcher m=FIELD.matcher(authorization.substring(7));
        Map<String,String> f=new HashMap<>();
        while(m.find()){String k=m.group(1).toLowerCase(Locale.US);if(f.put(k,m.group(2)!=null?m.group(2):m.group(3))!=null)return false;}
        String signed=f.get("uri");
        Nonce nonce=nonces.get(f.get("nonce"));
        if(!username.equals(f.get("username"))||!REALM.equals(f.get("realm"))||nonce==null||System.nanoTime()-nonce.time>TTL||!sameTarget(signed,target,localOrigin))return false;
        String algorithm=f.get("algorithm");if(algorithm!=null&&!algorithm.equalsIgnoreCase("MD5"))return false;
        String qop=f.get("qop"),nc=f.get("nc"),cnonce=f.get("cnonce"),response=f.get("response");
        if(response==null||!response.matches("[a-fA-F0-9]{32}"))return false;
        String a1=md5(username+":"+REALM+":"+password),a2=md5(method+":"+signed);
        long count=0;Counter counter=null;String expected,legacyKey=method+" "+signed;
        if(qop!=null){
            if(!"auth".equalsIgnoreCase(qop)||nc==null||!nc.matches("[a-fA-F0-9]{8}")||cnonce==null||cnonce.length()<1||cnonce.length()>128)return false;
            count=Long.parseLong(nc,16);
            counter=nonce.counters.get(cnonce);if(count==0||(counter!=null&&!counter.accepts(count))||(counter==null&&nonce.counters.size()>=128))return false;
            expected=md5(a1+":"+f.get("nonce")+":"+nc+":"+cnonce+":"+qop+":"+a2);
        }else{
            if(nonce.legacy.contains(legacyKey)||nonce.legacy.size()>=128)return false;
            expected=md5(a1+":"+f.get("nonce")+":"+a2);
        }
        if(!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),response.toLowerCase(Locale.US).getBytes(StandardCharsets.US_ASCII)))return false;
        if(qop!=null){if(counter==null){counter=new Counter();nonce.counters.put(cnonce,counter);}counter.add(count);}else nonce.legacy.add(legacyKey);
        return true;
    }
}

