package io.cypher;
import com.google.gson.*;
import javax.crypto.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;

/** One encrypted request/response channel; callers serialize access per TCP connection. */
public final class TcpClient implements AutoCloseable {
    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final SecretKey key;
    private long sent,received;
    public TcpClient(String host,int port,byte[] expectedKey) throws Exception {
        socket=new Socket();
        try {
            socket.connect(new InetSocketAddress(host,port),5000); socket.setSoTimeout(10_000);
            in=new DataInputStream(socket.getInputStream()); out=new DataOutputStream(socket.getOutputStream());
            byte[] encoded=Wire.read(in);
            if(expectedKey!=null&&!MessageDigest.isEqual(expectedKey,encoded)) throw new GeneralSecurityException("Server identity mismatch");
            var pub=KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encoded)); key=Crypto.aes();
            Wire.write(out,Crypto.rsaCrypt(Cipher.ENCRYPT_MODE,pub,key.getEncoded()));
        } catch(Exception e) { socket.close(); throw e; }
    }
    public synchronized JsonObject request(Map<String,?> body) throws Exception {
        var request=new LinkedHashMap<String,Object>(body); request.put("seq",++sent);
        try {
            Wire.write(out,Crypto.seal(key,TcpServer.JSON.toJson(request).getBytes(StandardCharsets.UTF_8)));
            JsonObject response=JsonParser.parseString(new String(Crypto.open(key,Wire.read(in)),StandardCharsets.UTF_8)).getAsJsonObject();
            if(response.get("seq").getAsLong()!=++received) throw new GeneralSecurityException("Response sequence mismatch"); return response;
        } catch(Exception e) { close(); throw e; }
    }
    @Override public void close() throws IOException { socket.close(); }
}
