package tr.olgun.cepwebcam;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** The Windows password is encrypted in app-private storage with an Android Keystore key. */
final class LocalCredentials {
    private static final String ALIAS="cepwebcam.local.password.v2";
    private static final String PREF="protected_password";
    private static SecretKey key()throws Exception{
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(ks.containsAlias(ALIAS))return (SecretKey)ks.getKey(ALIAS,null);
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build());
        return g.generateKey();
    }
    static String read(SharedPreferences prefs){
        String v=prefs.getString(PREF,null);if(v==null)return null;
        try{
            byte[] b=Base64.decode(v,Base64.NO_WRAP);
            if(b.length<29)return null;
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,b,0,12));
            String result=new String(c.doFinal(b,12,b.length-12),StandardCharsets.UTF_8);
            return CredentialRules.validPassword(result)?result:null;
        }catch(Exception e){return null;}
    }
    static boolean write(SharedPreferences prefs,String password){return write(prefs,null,password);}
    static boolean write(SharedPreferences prefs,String user,String password){
        try{
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());
            byte[] iv=c.getIV(),encrypted=c.doFinal(password.getBytes(StandardCharsets.UTF_8));
            if(iv.length!=12)throw new IllegalStateException();
            byte[] b=new byte[iv.length+encrypted.length];System.arraycopy(iv,0,b,0,iv.length);System.arraycopy(encrypted,0,b,iv.length,encrypted.length);
            SharedPreferences.Editor edit=prefs.edit().putString(PREF,Base64.encodeToString(b,Base64.NO_WRAP)).remove("password");
            if(user!=null)edit.putString("camera_user",user).remove("trusted_peer").remove("trusted_scope");
            return edit.commit();
        }catch(Exception e){return false;}
    }
}

