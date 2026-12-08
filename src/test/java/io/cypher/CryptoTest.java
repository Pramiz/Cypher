package io.cypher;
import org.junit.jupiter.api.Test;
import javax.crypto.Cipher;
import java.security.GeneralSecurityException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CryptoTest {
    @Test void roundTripUnicodeAndFreshNonce() throws Exception {
        var key=Crypto.aes(); byte[] plain="CYPHER नमस्ते 🔒".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] a=Crypto.seal(key,plain),b=Crypto.seal(key,plain);
        assertEquals(32,key.getEncoded().length); assertArrayEquals(plain,Crypto.open(key,a)); assertFalse(Arrays.equals(Arrays.copyOf(a,12),Arrays.copyOf(b,12)));
    }
    @Test void rejectsModifiedCiphertextNonceAndWrongKey() throws Exception {
        var key=Crypto.aes(); byte[] packet=Crypto.seal(key,new byte[]{1,2,3});
        byte[] modified=packet.clone(); modified[modified.length-1]^=1;
        assertThrows(GeneralSecurityException.class,()->Crypto.open(key,modified));
        byte[] nonce=packet.clone(); nonce[0]^=1; assertThrows(GeneralSecurityException.class,()->Crypto.open(key,nonce));
        assertThrows(GeneralSecurityException.class,()->Crypto.open(Crypto.aes(),packet));
        assertThrows(GeneralSecurityException.class,()->Crypto.open(key,new byte[3]));
    }
    @Test void rsaOaepProtectsSessionKey() throws Exception {
        var keys=Crypto.rsa(); byte[] aes=Crypto.aes().getEncoded();
        assertArrayEquals(aes,Crypto.rsaCrypt(Cipher.DECRYPT_MODE,keys.getPrivate(),Crypto.rsaCrypt(Cipher.ENCRYPT_MODE,keys.getPublic(),aes)));
    }
    @Test void passwordHashIsSaltedAndDeterministic() throws Exception {
        byte[] salt=Crypto.random(16); String a=Crypto.password("correct horse battery".toCharArray(),salt);
        assertEquals(a,Crypto.password("correct horse battery".toCharArray(),salt)); assertNotEquals(a,Crypto.password("correct horse battery".toCharArray(),Crypto.random(16)));
    }
}
