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
    public record DownloadedFile(String id,String filename,String sha256,byte[] data) {}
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
    public JsonObject sendFile(String to,String filename,byte[] data) throws Exception {
        if(data.length>TcpServer.MAX_FILE_SIZE) throw new IllegalArgumentException("File exceeds 10 MiB limit");
        String sha256=Crypto.sha256Hex(data);
        JsonObject init=request(Map.of("op","FILE_INIT","to",to,"filename",filename,"size",data.length,"sha256",sha256));
        if(!init.get("ok").getAsBoolean()) return init;
        String id=init.get("id").getAsString();
        int chunkSize=init.has("chunkSize")?init.get("chunkSize").getAsInt():TcpServer.CHUNK_SIZE;
        for(int offset=0,index=0;offset<data.length;offset+=chunkSize,index++) {
            int len=Math.min(chunkSize,data.length-offset);
            byte[] slice=Arrays.copyOfRange(data,offset,offset+len);
            JsonObject ack=request(Map.of("op","FILE_CHUNK","id",id,"index",index,"data",Crypto.b64(slice)));
            if(!ack.get("ok").getAsBoolean()) {
                try { request(Map.of("op","FILE_CANCEL","id",id)); } catch(Exception ignored) {}
                return ack;
            }
        }
        return request(Map.of("op","FILE_COMPLETE","id",id));
    }
    public DownloadedFile downloadFile(String id) throws Exception {
        ByteArrayOutputStream baos=new ByteArrayOutputStream();
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        long offset=0;
        String filename="download.bin", expectedSha=null;
        while(true) {
            JsonObject chunk=request(Map.of("op","FILE_GET_CHUNK","id",id,"offset",offset,"length",TcpServer.CHUNK_SIZE));
            if(!chunk.get("ok").getAsBoolean()) throw new IOException(chunk.has("message")?chunk.get("message").getAsString():"Download failed");
            filename=chunk.get("filename").getAsString();
            expectedSha=chunk.get("sha256").getAsString();
            long totalBytes=chunk.get("totalBytes").getAsLong();
            if(totalBytes<0||totalBytes>TcpServer.MAX_FILE_SIZE) throw new IOException("Invalid file size");
            String b64=chunk.get("data").getAsString();
            byte[] bytes=b64.isEmpty()?new byte[0]:Crypto.unb64(b64);
            if(baos.size()+bytes.length>TcpServer.MAX_FILE_SIZE) throw new IOException("Downloaded data exceeds maximum size");
            if(bytes.length>0) { baos.write(bytes); digest.update(bytes); offset+=bytes.length; }
            if(chunk.get("eof").getAsBoolean()) {
                if(offset!=totalBytes) throw new IOException("Truncated file download");
                break;
            }
            if(bytes.length==0) throw new IOException("Empty chunk before EOF");
        }
        byte[] actual=digest.digest();
        byte[] expected=HexFormat.of().parseHex(expectedSha);
        if(!MessageDigest.isEqual(actual,expected)) throw new GeneralSecurityException("Downloaded file SHA-256 verification failed");
        request(Map.of("op","FILE_ACK","id",id,"status","DOWNLOADED"));
        return new DownloadedFile(id,filename,expectedSha,baos.toByteArray());
    }
    @Override public void close() throws IOException { socket.close(); }
}
