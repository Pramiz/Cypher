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
        try(var store=new Store(temp.resolve("web.db").toString());var tcp=new TcpServer(store,0)) {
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
                    assertEquals(200,post(client,base,"logout","{}",null).statusCode()); assertEquals(401,post(client,base,"state","{}",null).statusCode());
                }
            }
        }
    }
    HttpResponse<String> post(HttpClient client,String base,String route,String body,String origin) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create(base+"/api/"+route)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if(origin!=null) builder.header("Origin",origin); return client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }
}
