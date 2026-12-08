package io.cypher;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import javax.crypto.SecretKey;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Same-origin local dashboard bridge. All messaging operations traverse real Java TCP sockets. */
public final class Dashboard implements AutoCloseable {
    private record Session(String name,TcpClient client,Instant created) {}
    private final ConcurrentMap<String,Session> sessions=new ConcurrentHashMap<>();
    private final ConcurrentMap<String,ArrayDeque<Long>> attempts=new ConcurrentHashMap<>();
    private final HttpServer http;
    private final TcpServer tcp;
    private final Store store;
    private final ExecutorService workers=new ThreadPoolExecutor(8,16,60,TimeUnit.SECONDS,new ArrayBlockingQueue<>(128),new ThreadPoolExecutor.AbortPolicy());
    private final ScheduledExecutorService cleaner=Executors.newSingleThreadScheduledExecutor();
    public Dashboard(TcpServer tcp,Store store,int port) throws IOException {
        this.tcp=tcp; this.store=store; http=HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(),port),64);
        http.setExecutor(workers); http.createContext("/",this::handle);
    }
    public void start() { http.start(); cleaner.scheduleAtFixedRate(this::expire,30,30,TimeUnit.SECONDS); }
    public int port() { return http.getAddress().getPort(); }
    private void expire() { sessions.forEach((token,s)->{ if(s.created.plusSeconds(3600).isBefore(Instant.now())&&sessions.remove(token,s)) disconnect(s); }); }
    private void disconnect(Session s) { try { s.client.close(); } catch(IOException ignored) {} }
    private String token(HttpExchange x) {
        String cookie=x.getRequestHeaders().getFirst("Cookie"); if(cookie==null) return "";
        for(String part:cookie.split(";")) if(part.trim().startsWith("cypher=")) {
            String value=part.trim().substring(7);
            return value.length()>1&&value.startsWith("\"")&&value.endsWith("\"")?value.substring(1,value.length()-1):value;
        } return "";
    }
    private void handle(HttpExchange x) throws IOException {
        try(x) {
            x.getResponseHeaders().set("Cache-Control","no-store"); x.getResponseHeaders().set("X-Content-Type-Options","nosniff");
            x.getResponseHeaders().set("X-Frame-Options","DENY"); x.getResponseHeaders().set("Referrer-Policy","no-referrer");
            x.getResponseHeaders().set("Content-Security-Policy","default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
            String host=x.getRequestHeaders().getFirst("Host");
            if(!Set.of("localhost:"+port(),"127.0.0.1:"+port(),"[::1]:"+port()).contains(host==null?"":host)) { json(x,403,TcpServer.error("Invalid host")); return; }
            String origin=x.getRequestHeaders().getFirst("Origin");
            if(origin!=null&&!origin.equals("http://"+host)) { json(x,403,TcpServer.error("Cross-origin access rejected")); return; }
            String path=x.getRequestURI().getPath();
            if(!path.startsWith("/api/")) { asset(x,path); return; }
            if(!x.getRequestMethod().equals("POST")||!Optional.ofNullable(x.getRequestHeaders().getFirst("Content-Type")).orElse("").startsWith("application/json")) { json(x,405,TcpServer.error("POST application/json required")); return; }
            byte[] body=x.getRequestBody().readNBytes(16_385); if(body.length>16_384) { json(x,413,TcpServer.error("Request too large")); return; }
            try {
                JsonObject data=JsonParser.parseString(new String(body,StandardCharsets.UTF_8)).getAsJsonObject();
                if(path.equals("/api/register")||path.equals("/api/login")) { auth(x,path,data); return; }
                String token=token(x); Session s=sessions.get(token);
                if(s==null||s.created.plusSeconds(3600).isBefore(Instant.now())) { if(s!=null&&sessions.remove(token,s)) disconnect(s); json(x,401,TcpServer.error("Sign in to continue")); return; }
                switch(path) {
                    case "/api/logout" -> { sessions.remove(token,s); disconnect(s); x.getResponseHeaders().add("Set-Cookie","cypher=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0"); json(x,200,TcpServer.ok("Disconnected")); }
                    case "/api/state" -> {
                        try { var poll=s.client.request(Map.of("op","POLL")); json(x,200,Map.of("ok",true,"name",s.name,"stats",tcp.stats(),"events",store.events(),"messages",poll.get("messages"))); }
                        catch(Exception e) { sessions.remove(token,s); disconnect(s); json(x,401,TcpServer.error("TCP session ended; sign in to reconnect")); }
                    }
                    case "/api/send" -> json(x,200,s.client.request(Map.of("op","SEND","to",TcpServer.str(data,"to"),"text",TcpServer.str(data,"text"))));
                    case "/api/lab" -> lab(x,data);
                    default -> json(x,404,TcpServer.error("Unknown API route"));
                }
            } catch(IllegalArgumentException|JsonParseException|IllegalStateException e) { json(x,400,TcpServer.error("Malformed request or invalid fields")); }
            catch(Exception e) { json(x,503,TcpServer.error("Operation failed; verify the connection and try again")); }
        }
    }
    private void auth(HttpExchange x,String path,JsonObject data) throws Exception {
        // Bound expensive password checks per loopback address, regardless of submitted username.
        String ip=x.getRemoteAddress().getAddress().getHostAddress(); var queue=attempts.computeIfAbsent(ip,k->new ArrayDeque<>());
        synchronized(queue) { long now=System.currentTimeMillis(); while(!queue.isEmpty()&&queue.peek()<now-60_000) queue.remove(); if(queue.size()>=15) { json(x,429,TcpServer.error("Too many attempts. Try again in a minute.")); return; } queue.add(now); }
        String name=TcpServer.str(data,"name"),password=TcpServer.str(data,"password"); Store.validate(name,password);
        TcpClient client=new TcpClient("localhost",tcp.port(),tcp.publicKey()); boolean keep=false;
        try {
            var result=client.request(Map.of("op",path.endsWith("register")?"REGISTER":"LOGIN","name",name,"password",password));
            if(path.endsWith("login")&&result.get("ok").getAsBoolean()) {
                String old=token(x); Session prior=sessions.remove(old); if(prior!=null) disconnect(prior);
                String token=Crypto.b64(Crypto.random(32)); sessions.put(token,new Session(name,client,Instant.now())); keep=true;
                x.getResponseHeaders().add("Set-Cookie","cypher="+token+"; HttpOnly; SameSite=Strict; Path=/; Max-Age=3600");
            }
            json(x,result.get("ok").getAsBoolean()?200:400,result);
        } finally { if(!keep) client.close(); }
    }
    private void lab(HttpExchange x,JsonObject data) throws Exception {
        String text=TcpServer.str(data,"text"); if(text.isBlank()||text.length()>4096) throw new IllegalArgumentException();
        SecretKey key=Crypto.aes(); byte[] sealed=Crypto.seal(key,text.getBytes(StandardCharsets.UTF_8));
        String recovered=new String(Crypto.open(key,sealed),StandardCharsets.UTF_8); byte[] tampered=sealed.clone(); tampered[tampered.length-1]^=1;
        boolean rejected=false; try { Crypto.open(key,tampered); } catch(java.security.GeneralSecurityException expected) { rejected=true; }
        json(x,200,Map.of("ok",true,"ciphertext",Crypto.b64(sealed),"nonce",Crypto.b64(Arrays.copyOf(sealed,12)),"recovered",recovered,"tamperRejected",rejected,"bytes",sealed.length));
    }
    private void asset(HttpExchange x,String path) throws IOException {
        if(!x.getRequestMethod().equals("GET")) { json(x,405,TcpServer.error("GET required")); return; }
        String file=switch(path) { case "/" -> "index.html"; case "/app.js" -> "app.js"; case "/style.css" -> "style.css"; default -> null; };
        if(file==null) { json(x,404,TcpServer.error("Not found")); return; }
        try(var stream=Dashboard.class.getResourceAsStream("/web/"+file)) {
            if(stream==null) { json(x,404,TcpServer.error("Asset missing")); return; }
            String type=file.endsWith("js")?"text/javascript":file.endsWith("css")?"text/css":"text/html";
            x.getResponseHeaders().set("Content-Type",type+"; charset=utf-8"); byte[] bytes=stream.readAllBytes(); x.sendResponseHeaders(200,bytes.length); x.getResponseBody().write(bytes);
        }
    }
    private void json(HttpExchange x,int status,Object body) throws IOException { byte[] bytes=TcpServer.JSON.toJson(body).getBytes(StandardCharsets.UTF_8); x.getResponseHeaders().set("Content-Type","application/json; charset=utf-8"); x.sendResponseHeaders(status,bytes.length); x.getResponseBody().write(bytes); }
    @Override public void close() { http.stop(1); cleaner.shutdownNow(); sessions.values().forEach(this::disconnect); sessions.clear(); workers.shutdownNow(); }
}
