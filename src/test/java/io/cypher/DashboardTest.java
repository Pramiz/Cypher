package io.cypher;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.net.*;
import java.net.http.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DashboardTest {
    @TempDir Path temp;
    @Test void browserApiEnforcesAuthOriginAndRunsRealTcpAndLab() throws Exception {
        try(var store=new Store(temp.resolve("web.db").toString());var tcp=new TcpServer(store,0,temp.resolve("transfers"))) {
            tcp.start(); try(var web=new Dashboard(tcp,store,0)) {
                web.start(); String base="http://localhost:"+web.port(); var cookie=new CookieManager(); cookie.setCookiePolicy(CookiePolicy.ACCEPT_ALL);
                try(var client=HttpClient.newBuilder().cookieHandler(cookie).build()) {
                    assertEquals(401,post(client,base,"state","{}",null).statusCode());
                    assertEquals(403,post(client,base,"register","{}","https://evil.example").statusCode());
                    assertEquals(400,post(client,base,"login","not-json",null).statusCode());
                    String credentials="{\"name\":\"web_user\",\"password\":\"a browser password 123\"}";
                    assertEquals(200,post(client,base,"register",credentials,null).statusCode());
                    var login=post(client,base,"login",credentials,null); assertEquals(200,login.statusCode()); assertTrue(login.headers().firstValue("set-cookie").orElseThrow().contains("HttpOnly; SameSite=Strict"));
                    var state=post(client,base,"state","{}",null); assertEquals(200,state.statusCode(),state.body()); assertTrue(state.body().contains("web_user"),state.body()); assertEquals(1,((Number)tcp.stats().get("activeClients")).intValue());
                    assertEquals(200,post(client,base,"send","{\"to\":\"web_user\",\"text\":\"test web message\"}",null).statusCode());
                    assertTrue(post(client,base,"state","{}",null).body().contains("test web message"));
                    String lab=post(client,base,"lab","{\"text\":\"verified plaintext\"}",null).body(); assertTrue(lab.contains("\"tamperRejected\":true")); assertTrue(lab.contains("verified plaintext"));
                    var html=client.send(HttpRequest.newBuilder(URI.create(base+"/")).GET().build(),HttpResponse.BodyHandlers.ofString()); assertEquals(200,html.statusCode()); assertTrue(html.body().contains("CYPHER")); assertTrue(html.headers().firstValue("Content-Security-Policy").isPresent());
                    for(String svg:new String[]{"/favicon.svg","/assets/cypher-symbol.svg","/assets/cypher-logo.svg","/assets/cypher-mono.svg"}) {
                        var assetRes=client.send(HttpRequest.newBuilder(URI.create(base+svg)).GET().build(),HttpResponse.BodyHandlers.ofString());
                        assertEquals(200,assetRes.statusCode(),svg);
                        assertTrue(assetRes.headers().firstValue("Content-Type").orElse("").contains("image/svg+xml"),svg);
                    }
                    assertEquals(200,post(client,base,"logout","{}",null).statusCode()); assertEquals(401,post(client,base,"state","{}",null).statusCode());
                }
            }
        }
    }
    @Test void browserBridgeTransfersChunkedFilesOverTcpAndEnforcesAuthorization() throws Exception {
        Path transferDir=temp.resolve("web-transfers");
        try(var store=new Store(temp.resolve("web-xfer.db").toString());var tcp=new TcpServer(store,0,transferDir,60,60)) {
            tcp.start(); try(var web=new Dashboard(tcp,store,0)) {
                web.start(); String base="http://localhost:"+web.port();
                try(var sender=newClient();var recipient=newClient();var intruder=newClient()) {
                    registerAndLogin(sender,base,"sender_u");
                    registerAndLogin(recipient,base,"recip_u");
                    registerAndLogin(intruder,base,"intrude_u");

                    byte[] payload=new byte[70_000];
                    new java.security.SecureRandom().nextBytes(payload);
                    String sha=Crypto.sha256Hex(payload);

                    var init=post(sender,base,"file/init","{\"to\":\"recip_u\",\"filename\":\"bridge.bin\",\"size\":"+payload.length+",\"sha256\":\""+sha+"\"}",null);
                    assertEquals(200,init.statusCode(),init.body());
                    String id=TcpServer.JSON.fromJson(init.body(),com.google.gson.JsonObject.class).get("id").getAsString();

                    int chunkSize=TcpServer.CHUNK_SIZE;
                    for(int off=0,idx=0;off<payload.length;off+=chunkSize,idx++) {
                        byte[] slice=Arrays.copyOfRange(payload,off,Math.min(payload.length,off+chunkSize));
                        var chunkReq=HttpRequest.newBuilder(URI.create(base+"/api/file/chunk?id="+id+"&index="+idx))
                            .header("Content-Type","application/octet-stream")
                            .POST(HttpRequest.BodyPublishers.ofByteArray(slice)).build();
                        var chunkRes=sender.send(chunkReq,HttpResponse.BodyHandlers.ofString());
                        assertEquals(200,chunkRes.statusCode(),chunkRes.body());
                        assertTrue(chunkRes.body().contains("\"ok\":true"),chunkRes.body());
                    }
                    var complete=post(sender,base,"file/complete","{\"id\":\""+id+"\"}",null);
                    assertEquals(200,complete.statusCode(),complete.body());
                    assertTrue(complete.body().contains("SERVER_ACCEPTED"),complete.body());

                    // Recipient polls state and receives file offer
                    var recipState=post(recipient,base,"state","{}",null);
                    assertEquals(200,recipState.statusCode());
                    assertTrue(recipState.body().contains("bridge.bin"),recipState.body());

                    // Sender polls state and sees RECIPIENT_RECEIVED
                    var senderState=post(sender,base,"state","{}",null);
                    assertTrue(senderState.body().contains("RECIPIENT_RECEIVED"),senderState.body());

                    // Intruder cannot download
                    var forbidden=intruder.send(HttpRequest.newBuilder(URI.create(base+"/api/file/download?id="+id)).GET().build(),HttpResponse.BodyHandlers.ofByteArray());
                    assertEquals(403,forbidden.statusCode());

                    // Recipient downloads exact bytes
                    var dl=recipient.send(HttpRequest.newBuilder(URI.create(base+"/api/file/download?id="+id)).GET().build(),HttpResponse.BodyHandlers.ofByteArray());
                    assertEquals(200,dl.statusCode());
                    assertArrayEquals(payload,dl.body());
                    assertEquals(sha,dl.headers().firstValue("X-File-SHA256").orElse(""));
                    assertTrue(dl.headers().firstValue("Content-Disposition").orElse("").contains("bridge.bin"));

                    // Sender sees DOWNLOADED
                    var senderDone=post(sender,base,"state","{}",null);
                    assertTrue(senderDone.body().contains("DOWNLOADED"),senderDone.body());

                    // Cancel flow via HTTP
                    var initCancel=post(sender,base,"file/init","{\"to\":\"recip_u\",\"filename\":\"c.bin\",\"size\":4,\"sha256\":\""+Crypto.sha256Hex(new byte[4])+"\"}",null);
                    String cid=TcpServer.JSON.fromJson(initCancel.body(),com.google.gson.JsonObject.class).get("id").getAsString();
                    var cancelRes=post(sender,base,"file/cancel","{\"id\":\""+cid+"\"}",null);
                    assertEquals(200,cancelRes.statusCode());
                    assertTrue(cancelRes.body().contains("CANCELLED"));
                }
            }
        }
    }
    private HttpClient newClient() {
        var cookie=new CookieManager(); cookie.setCookiePolicy(CookiePolicy.ACCEPT_ALL);
        return HttpClient.newBuilder().cookieHandler(cookie).build();
    }
    private void registerAndLogin(HttpClient c,String base,String name) throws Exception {
        String creds="{\"name\":\""+name+"\",\"password\":\"a browser password 123\"}";
        assertEquals(200,post(c,base,"register",creds,null).statusCode());
        assertEquals(200,post(c,base,"login",creds,null).statusCode());
    }
    HttpResponse<String> post(HttpClient client,String base,String route,String body,String origin) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create(base+"/api/"+route)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if(origin!=null) builder.header("Origin",origin); return client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }
}
