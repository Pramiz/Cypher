package io.cypher;

import javax.crypto.*;
import javax.crypto.spec.*;
import java.security.*;
import java.security.spec.MGF1ParameterSpec;
import java.util.*;

/** Standard JCA primitives. Each ciphertext carries its own fresh 96-bit nonce. */
public final class Crypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private Crypto() {}
    public static byte[] random(int size) { byte[] b = new byte[size]; RANDOM.nextBytes(b); return b; }
    public static String b64(byte[] b) { return Base64.getEncoder().encodeToString(b); }
    public static byte[] unb64(String b) { return Base64.getDecoder().decode(b); }
    public static SecretKey aes() throws GeneralSecurityException { var g=KeyGenerator.getInstance("AES"); g.init(256); return g.generateKey(); }
    public static KeyPair rsa() throws GeneralSecurityException { var g=KeyPairGenerator.getInstance("RSA"); g.initialize(3072); return g.generateKeyPair(); }
    public static byte[] seal(SecretKey key, byte[] plain) throws GeneralSecurityException {
        byte[] nonce=random(12); var c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,key,new GCMParameterSpec(128,nonce));
        byte[] encrypted=c.doFinal(plain); byte[] out=Arrays.copyOf(nonce,nonce.length+encrypted.length); System.arraycopy(encrypted,0,out,12,encrypted.length); return out;
    }
    public static byte[] open(SecretKey key, byte[] packet) throws GeneralSecurityException {
        if(packet.length<28) throw new GeneralSecurityException("Truncated encrypted frame");
        var c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,Arrays.copyOf(packet,12))); return c.doFinal(packet,12,packet.length-12);
    }
    public static byte[] rsaCrypt(int mode, Key key, byte[] input) throws GeneralSecurityException {
        var c=Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        c.init(mode,key,new OAEPParameterSpec("SHA-256","MGF1",MGF1ParameterSpec.SHA256,PSource.PSpecified.DEFAULT)); return c.doFinal(input);
    }
    public static String password(char[] password, byte[] salt) throws GeneralSecurityException {
        var spec=new PBEKeySpec(password,salt,210_000,256);
        try { return b64(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded()); } finally { spec.clearPassword(); Arrays.fill(password,'\0'); }
    }
    public static String sha256Hex(byte[] data) throws GeneralSecurityException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}
