package io.cypher;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.BindException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class TransferSafetyTest {
    @TempDir Path temp;

    @Test void cleanupOnlyRemovesOwnedTransferArtifacts() throws Exception {
        Path dir=Files.createDirectory(temp.resolve("staging"));
        Path userFile=Files.writeString(dir.resolve("notes.txt"),"Keep this user work");
        Path unrelated=Files.writeString(dir.resolve("manual.bin"),"Not a transfer");
        Path artifact=Files.writeString(dir.resolve(UUID.randomUUID()+".part"),"abandoned upload");
        try(var store=new Store(temp.resolve("store.db").toString());var server=new TcpServer(store,0,dir)) {
            assertFalse(Files.exists(artifact));
            assertEquals("Keep this user work",Files.readString(userFile));
            assertTrue(Files.exists(unrelated));
        }
        assertTrue(Files.exists(userFile));
        assertTrue(Files.exists(unrelated));
    }

    @Test void failedSecondStartupDoesNotTouchTransferStorage() throws Exception {
        Path dir=Files.createDirectory(temp.resolve("staging"));
        try(var store=new Store(temp.resolve("store.db").toString());var server=new TcpServer(store,0,dir)) {
            Path active=Files.writeString(dir.resolve(UUID.randomUUID()+".part"),"active upload");
            assertThrows(BindException.class,()->new TcpServer(store,server.port(),dir));
            assertEquals("active upload",Files.readString(active));
        }
    }

    @Test void numericFieldsRejectFractionsAndOverflow() {
        for(String value:new String[]{"0.5","9223372036854775808","-9223372036854775809","1e100"}) {
            var request=JsonParser.parseString("{\"size\":"+value+"}").getAsJsonObject();
            assertThrows(IllegalArgumentException.class,()->TcpServer.num(request,"size"));
        }
        assertEquals(32768,TcpServer.num(JsonParser.parseString("{\"size\":32768}").getAsJsonObject(),"size"));
    }

    @Test void prematureReceiptCannotDiscardAnUploadingFile() throws Exception {
        try(var store=new Store(temp.resolve("store.db").toString());var server=new TcpServer(store,0,temp.resolve("transfers"))) {
            server.start();
            try(var sender=user(server,"sender");var recipient=user(server,"recipient")) {
                var init=sender.request(Map.of("op","FILE_INIT","to","recipient","filename","payload.bin","size",1,"sha256",Crypto.sha256Hex(new byte[]{42})));
                String id=init.get("id").getAsString();
                for(String status:new String[]{"RECEIVED","DOWNLOADED"}) {
                    assertFalse(recipient.request(Map.of("op","FILE_ACK","id",id,"status",status)).get("ok").getAsBoolean());
                }
                assertTrue(sender.request(Map.of("op","FILE_CHUNK","id",id,"index",0,"data",Crypto.b64(new byte[]{42}))).get("ok").getAsBoolean());
                assertTrue(sender.request(Map.of("op","FILE_COMPLETE","id",id)).get("ok").getAsBoolean());
                assertArrayEquals(new byte[]{42},recipient.downloadFile(id).data());
            }
        }
    }

    @Test void simultaneousAdmissionsRespectServerQuota() throws Exception {
        try(var store=new Store(temp.resolve("store.db").toString());var server=new TcpServer(store,0,temp.resolve("transfers"))) {
            server.start(); var senders=new ArrayList<TcpClient>();
            try(var recipient=user(server,"receiver");var pool=Executors.newFixedThreadPool(9)) {
                for(int i=0;i<9;i++) senders.add(user(server,"sender_"+i));
                var gate=new CountDownLatch(1); var tasks=new ArrayList<Callable<Integer>>();
                for(var sender:senders) tasks.add(()->{
                    gate.await(); int accepted=0;
                    for(int i=0;i<2;i++) if(sender.request(Map.of("op","FILE_INIT","to","receiver","filename","small.bin","size",1,"sha256",Crypto.sha256Hex(new byte[]{1}))).get("ok").getAsBoolean()) accepted++;
                    return accepted;
                });
                var futures=new ArrayList<Future<Integer>>(); for(var task:tasks) futures.add(pool.submit(task)); gate.countDown();
                int accepted=0;for(var future:futures) accepted+=future.get(15,TimeUnit.SECONDS);
                assertEquals(TcpServer.MAX_ACTIVE_TRANSFERS,accepted);
                assertEquals(TcpServer.MAX_ACTIVE_TRANSFERS,((Number)server.stats().get("activeTransfers")).intValue());
            } finally { for(var sender:senders) sender.close(); }
        }
    }

    private TcpClient user(TcpServer server,String name) throws Exception {
        var client=new TcpClient("localhost",server.port(),server.publicKey());
        assertTrue(client.request(Map.of("op","REGISTER","name",name,"password","synthetic test password 123")).get("ok").getAsBoolean());
        assertTrue(client.request(Map.of("op","LOGIN","name",name,"password","synthetic test password 123")).get("ok").getAsBoolean());
        return client;
    }
}
