package io.cypher;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.crypto.Cipher;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class FileTransferTest {
    @TempDir Path temp;
    Store store;
    TcpServer server;
    Path transferDir;

    @BeforeEach void start() throws Exception {
        store=new Store(temp.resolve("xfer.db").toString());
        transferDir=temp.resolve("transfers");
        server=new TcpServer(store,0,transferDir);
        server.start();
    }
    @AfterEach void stop() throws Exception { server.close(); store.close(); }

    TcpClient user(String name) throws Exception {
        return user(server,name);
    }
    TcpClient user(TcpServer target,String name) throws Exception {
        var client=new TcpClient("localhost",target.port(),target.publicKey());
        assertTrue(client.request(Map.of("op","REGISTER","name",name,"password","a test password 123")).get("ok").getAsBoolean());
        assertTrue(client.request(Map.of("op","LOGIN","name",name,"password","a test password 123")).get("ok").getAsBoolean());
        return client;
    }

    static byte[] randomBytes(int len) {
        byte[] b=new byte[len];
        new SecureRandom().nextBytes(b);
        return b;
    }

    static long fileCount(Path dir) throws IOException {
        try(var s=Files.list(dir)) { return s.filter(Files::isRegularFile).count(); }
    }

    @Test void exactBinaryRoundtripMultiChunkAndSha256Cleanup() throws Exception {
        byte[] payload=randomBytes(100_000); // spans 4 chunks (32 KiB each)
        try(var alice=user("alice");var bob=user("bob")) {
            var ack=alice.sendFile("bob","report_2026.bin",payload);
            assertTrue(ack.get("ok").getAsBoolean());
            assertEquals("SERVER_ACCEPTED",ack.get("status").getAsString());
            String id=ack.get("id").getAsString();

            var poll=bob.request(Map.of("op","POLL"));
            var files=poll.getAsJsonArray("files");
            assertEquals(1,files.size());
            assertEquals("report_2026.bin",files.get(0).getAsJsonObject().get("filename").getAsString());

            var aliceUpdates=alice.request(Map.of("op","POLL")).getAsJsonArray("fileUpdates");
            assertEquals(1,aliceUpdates.size());
            assertEquals("RECIPIENT_RECEIVED",aliceUpdates.get(0).getAsJsonObject().get("status").getAsString());

            var downloaded=bob.downloadFile(id);
            assertArrayEquals(payload,downloaded.data());
            assertEquals(Crypto.sha256Hex(payload),downloaded.sha256());

            var aliceDone=alice.request(Map.of("op","POLL")).getAsJsonArray("fileUpdates");
            assertEquals(1,aliceDone.size());
            assertEquals("DOWNLOADED",aliceDone.get(0).getAsJsonObject().get("status").getAsString());
            assertEquals(0,fileCount(transferDir));
        }
    }

    @Test void emptyFileRoundtrip() throws Exception {
        byte[] empty=new byte[0];
        try(var alice=user("alice");var bob=user("bob")) {
            var ack=alice.sendFile("bob","empty.txt",empty);
            assertTrue(ack.get("ok").getAsBoolean());
            String id=ack.get("id").getAsString();
            var downloaded=bob.downloadFile(id);
            assertArrayEquals(empty,downloaded.data());
            assertEquals(Crypto.sha256Hex(empty),downloaded.sha256());
            assertEquals(0,fileCount(transferDir));
        }
    }

    @Test void maxFileSizeAcceptedAndOversizedRejected() throws Exception {
        byte[] maxBytes=new byte[(int)TcpServer.MAX_FILE_SIZE];
        Arrays.fill(maxBytes,(byte)0x5A);
        try(var alice=user("alice");var bob=user("bob")) {
            var ack=alice.sendFile("bob","max10m.bin",maxBytes);
            assertTrue(ack.get("ok").getAsBoolean());
            var downloaded=bob.downloadFile(ack.get("id").getAsString());
            assertEquals(maxBytes.length,downloaded.data().length);
            assertEquals(Crypto.sha256Hex(maxBytes),downloaded.sha256());

            var tooBig=alice.request(Map.of("op","FILE_INIT","to","bob","filename","huge.bin","size",TcpServer.MAX_FILE_SIZE+1,"sha256",Crypto.sha256Hex(new byte[1])));
            assertFalse(tooBig.get("ok").getAsBoolean());
            assertEquals(0,fileCount(transferDir));
        }
    }

    @Test void rejectsIncorrectHashInvalidChunkOrderAndMalformedRequests() throws Exception {
        byte[] data="hello binary world".getBytes(StandardCharsets.UTF_8);
        String wrongHash=Crypto.sha256Hex("different".getBytes(StandardCharsets.UTF_8));
        try(var alice=user("alice");var bob=user("bob")) {
            // Wrong SHA-256 hash rejected on FILE_COMPLETE and temp file deleted
            var init=alice.request(Map.of("op","FILE_INIT","to","bob","filename","badhash.bin","size",data.length,"sha256",wrongHash));
            assertTrue(init.get("ok").getAsBoolean());
            String id=init.get("id").getAsString();
            assertTrue(alice.request(Map.of("op","FILE_CHUNK","id",id,"index",0,"data",Crypto.b64(data))).get("ok").getAsBoolean());
            var complete=alice.request(Map.of("op","FILE_COMPLETE","id",id));
            assertFalse(complete.get("ok").getAsBoolean());
            assertEquals(0,fileCount(transferDir));

            // Invalid chunk order rejected
            var init2=alice.request(Map.of("op","FILE_INIT","to","bob","filename","order.bin","size",data.length,"sha256",Crypto.sha256Hex(data)));
            String id2=init2.get("id").getAsString();
            assertFalse(alice.request(Map.of("op","FILE_CHUNK","id",id2,"index",1,"data",Crypto.b64(data))).get("ok").getAsBoolean());
            assertTrue(alice.request(Map.of("op","FILE_CANCEL","id",id2)).get("ok").getAsBoolean());

            // Malformed requests
            assertFalse(alice.request(Map.of("op","FILE_INIT","to","bob","filename","x.bin","size",-5,"sha256",wrongHash)).get("ok").getAsBoolean());
            assertFalse(alice.request(Map.of("op","FILE_INIT","to","bob","filename","x.bin","size",5,"sha256","not-hex")).get("ok").getAsBoolean());
            assertFalse(alice.request(Map.of("op","FILE_CHUNK","id","missing","index",0,"data","AAAA")).get("ok").getAsBoolean());
            assertEquals(0,fileCount(transferDir));
        }
    }

    @Test void rejectsModifiedCiphertextFrameDuringTransfer() throws Exception {
        try(var socket=new Socket("localhost",server.port())) {
            socket.setSoTimeout(3000);
            var in=new DataInputStream(socket.getInputStream());
            var out=new DataOutputStream(socket.getOutputStream());
            Wire.read(in);
            var key=Crypto.aes();
            var pub=KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(server.publicKey()));
            Wire.write(out,Crypto.rsaCrypt(Cipher.ENCRYPT_MODE,pub,key.getEncoded()));
            byte[] sealed=Crypto.seal(key,"{\"op\":\"FILE_INIT\",\"seq\":1}".getBytes(StandardCharsets.UTF_8));
            sealed[sealed.length-1]^=1; // tamper GCM tag
            Wire.write(out,sealed);
            assertEquals(-1,in.read()); // server terminates connection on invalid tag
        }
    }

    @Test void rejectsUnauthorizedUserAccessToTransfer() throws Exception {
        byte[] secret="confidential bytes".getBytes(StandardCharsets.UTF_8);
        try(var alice=user("alice");var bob=user("bob");var mallory=user("mallory")) {
            var ack=alice.sendFile("bob","secret.txt",secret);
            assertTrue(ack.get("ok").getAsBoolean());
            String id=ack.get("id").getAsString();

            assertFalse(mallory.request(Map.of("op","FILE_GET_CHUNK","id",id,"offset",0,"length",1024)).get("ok").getAsBoolean());
            assertFalse(mallory.request(Map.of("op","FILE_ACK","id",id,"status","DOWNLOADED")).get("ok").getAsBoolean());
            assertFalse(mallory.request(Map.of("op","FILE_CANCEL","id",id)).get("ok").getAsBoolean());
            assertFalse(mallory.request(Map.of("op","FILE_CHUNK","id",id,"index",0,"data","AAAA")).get("ok").getAsBoolean());

            assertArrayEquals(secret,bob.downloadFile(id).data());
            assertEquals(0,fileCount(transferDir));
        }
    }

    @Test void rejectsUnsafeFilenamesAndPathTraversal() throws Exception {
        String hash=Crypto.sha256Hex(new byte[]{1,2,3});
        try(var alice=user("alice");var bob=user("bob")) {
            for(String bad:new String[]{"",".","..","../../etc/passwd","..\\Windows\\win.ini","bad\0file.txt","line\nbreak.txt"}) {
                var res=alice.request(Map.of("op","FILE_INIT","to","bob","filename",bad,"size",3,"sha256",hash));
                assertFalse(res.get("ok").getAsBoolean(),"Should reject: "+bad);
            }
            assertEquals("etc_passwd",TcpServer.sanitizeDownloadFilename("etc/passwd"));
            assertEquals("download.bin",TcpServer.sanitizeDownloadFilename("..."));
            assertEquals("report _1_.pdf",TcpServer.sanitizeDownloadFilename("report (1).pdf"));
        }
    }

    @Test void cancellationDisconnectAndTimeoutCleanUpTempFiles() throws Exception {
        byte[] chunk=randomBytes(1024);
        // 1. Explicit cancellation
        try(var alice=user("alice");var bob=user("bob")) {
            var init=alice.request(Map.of("op","FILE_INIT","to","bob","filename","cancel.bin","size",chunk.length,"sha256",Crypto.sha256Hex(chunk)));
            String id=init.get("id").getAsString();
            assertTrue(alice.request(Map.of("op","FILE_CHUNK","id",id,"index",0,"data",Crypto.b64(chunk))).get("ok").getAsBoolean());
            assertEquals(1,fileCount(transferDir));
            assertTrue(alice.request(Map.of("op","FILE_CANCEL","id",id)).get("ok").getAsBoolean());
            assertEquals(0,fileCount(transferDir));
        }

        // 2. Sender disconnect mid-upload cleans up .part file
        try(var bob=user("bob2")) {
            try(var alice=user("alice2")) {
                var init=alice.request(Map.of("op","FILE_INIT","to","bob2","filename","drop.bin","size",chunk.length,"sha256",Crypto.sha256Hex(chunk)));
                assertTrue(init.get("ok").getAsBoolean());
                assertEquals(1,fileCount(transferDir));
            }
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(fileCount(transferDir)>0&&System.nanoTime()<until) Thread.sleep(20);
            assertEquals(0,fileCount(transferDir));
        }

        // 3. Expiration cleanup removes unclaimed ready file
        Path expiryDir=temp.resolve("expiry-transfers");
        try(var expiring=new TcpServer(store,0,expiryDir,120,1)) {
            expiring.start();
            try(var alice=user(expiring,"alice3");var bob=user(expiring,"bob3")) {
                var ack=alice.sendFile("bob3","expire.bin",chunk);
                assertTrue(ack.get("ok").getAsBoolean(),"sendFile failed: "+ack);
                assertEquals(1,fileCount(expiryDir),"expected 1 ready file");
                Thread.sleep(1250);
                expiring.expireTransfers();
                assertEquals(0,fileCount(expiryDir),"expected expired file to be deleted");
            }
        }
    }

    @Test void concurrentTransfersAndTextMessagingDuringTransfer() throws Exception {
        byte[] fileA=randomBytes(120_000);
        byte[] fileB=randomBytes(110_000);
        try(var alice=user("alice");var bob=user("bob");var carol=user("carol");var pool=Executors.newFixedThreadPool(3)) {
            var f1=pool.submit(()->alice.sendFile("bob","a.bin",fileA));
            var f2=pool.submit(()->carol.sendFile("bob","b.bin",fileB));
            var msg=pool.submit(()->alice.request(Map.of("op","SEND","to","bob","text","interleaved text")));

            assertTrue(f1.get().get("ok").getAsBoolean());
            assertTrue(f2.get().get("ok").getAsBoolean());
            assertTrue(msg.get().get("ok").getAsBoolean());

            var poll=bob.request(Map.of("op","POLL"));
            assertEquals(1,poll.getAsJsonArray("messages").size());
            assertEquals("interleaved text",poll.getAsJsonArray("messages").get(0).getAsJsonObject().get("text").getAsString());
            var files=poll.getAsJsonArray("files");
            assertEquals(2,files.size());
            for(var el:files) {
                var obj=el.getAsJsonObject();
                var dl=bob.downloadFile(obj.get("id").getAsString());
                if(obj.get("filename").getAsString().equals("a.bin")) assertArrayEquals(fileA,dl.data());
                else assertArrayEquals(fileB,dl.data());
            }
            assertEquals(0,fileCount(transferDir));
        }
    }
}
