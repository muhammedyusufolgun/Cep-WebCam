package tr.olgun.cepwebcam;
import java.nio.charset.StandardCharsets;
import java.text.*;
import java.util.*;
import java.security.*;
import org.w3c.dom.*;

/** ONVIF legacy WS-Security UsernameToken PasswordDigest, with timestamp and nonce replay checks. */
final class WsUsernameToken {
    static final String WSSE="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd";
    static final String WSU="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd";
    static final String DIGEST="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest";
    static final String BASE64="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary";
    static final int ABSENT=0,VALID=1,INVALID=2;
    private final String username,password;
    private final Map<String,Long> used=new HashMap<>();
    private static final long SKEW=300_000, RETAIN=600_000_000_000L;
    WsUsernameToken(String user,String pass){username=user;password=pass;}
    private static Element child(Element parent,String ns,String name){
        Element match=null;
        for(Node n=parent.getFirstChild();n!=null;n=n.getNextSibling())if(n instanceof Element&&ns.equals(n.getNamespaceURI())&&name.equals(n.getLocalName())){
            if(match!=null)throw new IllegalArgumentException("Duplicate WS-Security element");match=(Element)n;
        }
        return match;
    }
    private static String content(Element e){if(e==null)throw new IllegalArgumentException();for(Node n=e.getFirstChild();n!=null;n=n.getNextSibling())if(n instanceof Element)throw new IllegalArgumentException();return e.getTextContent().trim();}
    // java.util.Base64 is API 26, but the app supports API 23.
    static byte[] decode(String s){
        if(s==null||s.length()==0||s.length()>256||s.length()%4!=0||!s.matches("[A-Za-z0-9+/]+={0,2}"))throw new IllegalArgumentException();
        int pad=s.endsWith("==")?2:s.endsWith("=")?1:0;
        byte[] out=new byte[s.length()/4*3-pad];int pos=0;
        String alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        for(int i=0;i<s.length();i+=4){int a=alphabet.indexOf(s.charAt(i)),b=alphabet.indexOf(s.charAt(i+1)),c=s.charAt(i+2)=='='?0:alphabet.indexOf(s.charAt(i+2)),d=s.charAt(i+3)=='='?0:alphabet.indexOf(s.charAt(i+3));
            if(a<0||b<0||c<0||d<0)throw new IllegalArgumentException();int bits=a<<18|b<<12|c<<6|d;
            if(pos<out.length)out[pos++]=(byte)(bits>>16);if(pos<out.length)out[pos++]=(byte)(bits>>8);if(pos<out.length)out[pos++]=(byte)bits;
        }
        return out;
    }
    static long timestamp(String s)throws Exception{
        if(!s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,9})?Z"))throw new IllegalArgumentException();
        SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss",Locale.US);f.setLenient(false);f.setTimeZone(TimeZone.getTimeZone("UTC"));
        long ms=f.parse(s.substring(0,19)).getTime();
        if(s.length()>20){String frac=s.substring(20,s.length()-1)+"000";ms+=Integer.parseInt(frac.substring(0,3));}
        return ms;
    }
    synchronized int verify(Document doc){
        try{
            Element root=doc.getDocumentElement(),header=child(root,root.getNamespaceURI(),"Header");
            if(header==null)return ABSENT;
            Element security=child(header,WSSE,"Security");if(security==null)return ABSENT;
            Element token=child(security,WSSE,"UsernameToken");if(token==null)return INVALID;
            Element pass=child(token,WSSE,"Password"),nonce=child(token,WSSE,"Nonce");
            if(!username.equals(content(child(token,WSSE,"Username")))||pass==null||nonce==null||!DIGEST.equals(pass.getAttribute("Type")))return INVALID;
            String encoding=nonce.getAttribute("EncodingType");if(!encoding.isEmpty()&&!BASE64.equals(encoding))return INVALID;
            String created=content(child(token,WSU,"Created"));long stamp=timestamp(created),now=System.currentTimeMillis();
            if(stamp<now-SKEW||stamp>now+SKEW)return INVALID;
            byte[] n=decode(content(nonce)),p=decode(content(pass));if(n.length<8||n.length>64||p.length!=20)return INVALID;
            MessageDigest sha=MessageDigest.getInstance("SHA-1");sha.update(n);sha.update(created.getBytes(StandardCharsets.UTF_8));sha.update(password.getBytes(StandardCharsets.UTF_8));
            if(!MessageDigest.isEqual(sha.digest(),p))return INVALID;
            long mono=System.nanoTime();Iterator<Map.Entry<String,Long>> it=used.entrySet().iterator();while(it.hasNext())if(mono-it.next().getValue()>RETAIN)it.remove();
            String key=DigestAuth.hex(n);if(used.containsKey(key)||used.size()>=4096)return INVALID;used.put(key,mono);
            return VALID;
        }catch(Exception e){return INVALID;}
    }
}

