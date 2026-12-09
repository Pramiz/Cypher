package io.cypher;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import static org.junit.jupiter.api.Assertions.*;

class PlatformTest {
    @TempDir Path temp;
    Store store; TcpServer server;
    @BeforeEach void start() throws Exception { store=new Store(temp.resolve("test.db").toString()); server=new TcpServer(store,0,temp.resolve("transfers")); server.start(); }
    @AfterEach void stop() throws Exception { server.close(); store.close(); }
    TcpClient user(String name) throws Exception {
        var client=new TcpClient("localhost",server.port(),server.publicKey());
        assertTrue(client.request(Map.of("op","REGISTER","name",name,"password","a test password 123")).get("ok").getAsBoolean());
        assertTrue(client.request(Map.of("op","LOGIN","name",name,"password","a test password 123")).get("ok").getAsBoolean()); return client;
    }
    @Test void routesEncryptedMessagesAndAcknowledgmentsWithoutPersistingBody() throws Exception {
        try(var alice=user("alice");var bob=user("bob")) {
            var ack=alice.request(Map.of("op","SEND","to","bob","text","private payload नमस्ते")); assertTrue(ack.get("ok").getAsBoolean());
            var list=bob.request(Map.of("op","POLL")).getAsJsonArray("messages"); assertEquals(1,list.size()); assertEquals("private payload नमस्ते",list.get(0).getAsJsonObject().get("text").getAsString());
            assertEquals(ack.get("id"),list.get(0).getAsJsonObject().get("id")); assertFalse(store.events().toString().contains("private payload"));
        }
    }
    @Test void concurrentClientsSendAndReconnect() throws Exception {
        try(var receiver=user("receiver");var pool=Executors.newFixedThreadPool(6)) {
            var tasks=new ArrayList<Callable<Boolean>>();
            for(int i=0;i<6;i++) { final int id=i; tasks.add(()->{try(var client=user("client_"+id)) {return client.request(Map.of("op","SEND","to","receiver","text","packet "+id)).get("ok").getAsBoolean();}}); }
            for(var result:pool.invokeAll(tasks)) assertTrue(result.get());
            assertEquals(6,receiver.request(Map.of("op","POLL")).getAsJsonArray("messages").size());
        }
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3); while(((Number)server.stats().get("activeClients")).intValue()!=0&&System.nanoTime()<until) Thread.sleep(10);
        try(var reconnected=new TcpClient("localhost",server.port(),server.publicKey())) { assertTrue(reconnected.request(Map.of("op","LOGIN","name","receiver","password","a test password 123")).get("ok").getAsBoolean()); }
    }
    @Test void rejectsInvalidCredentialsDuplicatesAndDisconnectedRecipient() throws Exception {
        try(var alice=user("alice");var other=new TcpClient("localhost",server.port(),server.publicKey())) {
            assertFalse(other.request(Map.of("op","LOGIN","name","alice","password","wrong password 123")).get("ok").getAsBoolean());
            assertFalse(other.request(Map.of("op","LOGIN","name","alice","password","a test password 123")).get("ok").getAsBoolean());
            assertFalse(alice.request(Map.of("op","SEND","to","missing","text","Hello")).get("ok").getAsBoolean());
            assertFalse(alice.request(Map.of("op","SEND","to","alice","text"," ")).get("ok").getAsBoolean());
            assertFalse(alice.request(Map.of("op","UNKNOWN")).get("ok").getAsBoolean());
        }
    }
    @Test void rejectsOversizedAndTruncatedFrames() throws Exception {
        for(int length:new int[]{-1,0,Wire.MAX+1}) {
            try(var socket=new Socket("localhost",server.port())) { socket.setSoTimeout(3000); var in=new DataInputStream(socket.getInputStream()); Wire.read(in); var out=new DataOutputStream(socket.getOutputStream()); out.writeInt(length); out.flush(); assertEquals(-1,in.read()); }
        }
        var bytes=new ByteArrayOutputStream(); var out=new DataOutputStream(bytes); out.writeInt(5); out.writeByte(1);
        assertThrows(EOFException.class,()->Wire.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
    }
    @Test void rejectsReplayAndMalformedEncryptedJson() throws Exception {
        for(String json:new String[]{"{\"seq\":2,\"op\":\"LOGIN\"}","not json"}) {
            try(var socket=new Socket("localhost",server.port())) {
                socket.setSoTimeout(3000); var in=new DataInputStream(socket.getInputStream()); var out=new DataOutputStream(socket.getOutputStream()); Wire.read(in);
                var key=Crypto.aes(); Wire.write(out,Crypto.rsaCrypt(Cipher.ENCRYPT_MODE,java.security.KeyFactory.getInstance("RSA").generatePublic(new java.security.spec.X509EncodedKeySpec(server.publicKey())),key.getEncoded()));
                Wire.write(out,Crypto.seal(key,json.getBytes(java.nio.charset.StandardCharsets.UTF_8))); assertEquals(-1,in.read());
            }
        }
    }
    @Test void validatesRegistrationAndPinsServerIdentity() throws Exception {
        assertThrows(IllegalArgumentException.class,()->store.register("bad'name","short"));
        assertThrows(java.security.GeneralSecurityException.class,()->new TcpClient("localhost",server.port(),new byte[]{0}));
        store.register("valid_user","a long password 123"); assertTrue(store.login("valid_user","a long password 123")); assertFalse(store.login("unknown_user","a long password 123"));
        assertThrows(java.sql.SQLException.class,()->store.register("valid_user","a long password 123"));
    }
}
