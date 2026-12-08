package io.cypher;

import com.google.gson.*;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Real Java TCP server. The trusted server decrypts and re-encrypts routed messages. */
public final class TcpServer implements AutoCloseable {
    static final Gson JSON=new Gson();
    private final Store store;
    private final KeyPair keys;
    private final ServerSocket listener;
    private final ExecutorService workers=Executors.newFixedThreadPool(64);
    private final Semaphore slots=new Semaphore(64);
    private final Set<Socket> sockets=ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<String,Peer> peers=new ConcurrentHashMap<>();
    private final AtomicLong messages=new AtomicLong(), failures=new AtomicLong(), connections=new AtomicLong();
    private volatile boolean running=true;
    private Thread acceptor;
    public TcpServer(Store store,int port) throws Exception {
        this.store=store; keys=Crypto.rsa(); listener=new ServerSocket();
        listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),port));
    }
    public int port() { return listener.getLocalPort(); }
    public byte[] publicKey() { return keys.getPublic().getEncoded(); }
    public String fingerprint() throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(publicKey())); }
    public void start() {
        acceptor=new Thread(()->{ while(running) try {
            Socket s=listener.accept(); if(!slots.tryAcquire()) { s.close(); continue; }
            sockets.add(s); connections.incrementAndGet();
            workers.execute(()->{ try { handle(s); } finally { sockets.remove(s); slots.release(); } });
        } catch(IOException e) { if(running) System.err.println("TCP accept failed"); } },"cypher-accept"); acceptor.start();
    }
    public Map<String,Object> stats() { return Map.of("online",running,"clients",new TreeSet<>(peers.keySet()),"activeClients",peers.size(),"messages",messages.get(),"errors",failures.get(),"connections",connections.get(),"tcpPort",port()); }
    private final class Peer {
        final String name;
        final BlockingQueue<Map<String,Object>> inbox=new ArrayBlockingQueue<>(100);
        Peer(String name) { this.name=name; }
    }
    private void handle(Socket socket) {
        Peer peer=null;
        try(socket;var in=new DataInputStream(socket.getInputStream());var out=new DataOutputStream(socket.getOutputStream())) {
            socket.setSoTimeout(15_000);
            Wire.write(out,publicKey());
            byte[] raw=Crypto.rsaCrypt(Cipher.DECRYPT_MODE,keys.getPrivate(),Wire.read(in));
            if(raw.length!=32) throw new GeneralSecurityException("Invalid session key");
            SecretKey key=new SecretKeySpec(raw,"AES"); Arrays.fill(raw,(byte)0);
            long received=0,sent=0; int authAttempts=0;
            while(running) {
                JsonObject request=JsonParser.parseString(new String(Crypto.open(key,Wire.read(in)),StandardCharsets.UTF_8)).getAsJsonObject();
                if(request.get("seq").getAsLong()!=++received) throw new GeneralSecurityException("Out-of-order frame");
                String op=str(request,"op"); Map<String,Object> response;
                try {
                    if(peer==null) {
                        if(++authAttempts>5) throw new IOException("Authentication attempt limit");
                        String name=str(request,"name"), password=str(request,"password");
                        if(op.equals("REGISTER")) { store.register(name,password); response=ok("Account created. Sign in to connect."); }
                        else if(op.equals("LOGIN")&&store.login(name,password)) {
                            Peer candidate=new Peer(name); if(peers.putIfAbsent(name,candidate)!=null) response=error("Account already connected");
                            else { peer=candidate; store.event("CONNECTED",name,"TCP session established"); response=ok("Connected"); socket.setSoTimeout(120_000); }
                        } else { failures.incrementAndGet(); store.event("AUTH_FAILURE","anonymous","Authentication rejected"); response=error("Invalid credentials or operation"); }
                    } else response=dispatch(peer,op,request);
                } catch(IllegalArgumentException e) { response=error("Invalid input: check field lengths and format"); }
                catch(java.sql.SQLException e) { response=error("Account unavailable"); }
                response=new LinkedHashMap<>(response); response.put("seq",++sent);
                Wire.write(out,Crypto.seal(key,JSON.toJson(response).getBytes(StandardCharsets.UTF_8)));
            }
        } catch(EOFException|SocketException ignored) {
            // Normal disconnect; resources and client registry are cleaned in finally.
        } catch(Exception e) { failures.incrementAndGet(); store.event("SECURITY","transport",e instanceof SocketTimeoutException?"Session timed out":"Malformed or unauthenticated frame rejected"); }
        finally { if(peer!=null) { peers.remove(peer.name,peer); store.event("DISCONNECTED",peer.name,"TCP session closed"); } }
    }
    private Map<String,Object> dispatch(Peer peer,String op,JsonObject request) {
        return switch(op) {
            case "SEND" -> {
                String to=str(request,"to"),text=str(request,"text");
                if(text.isBlank()||text.length()>4096||!to.matches("[A-Za-z0-9_]{3,24}")) yield error("Recipient or message invalid (maximum 4096 characters)");
                Peer target=peers.get(to); if(target==null) yield error("Recipient is disconnected");
                String id=UUID.randomUUID().toString(),at=Instant.now().toString();
                var message=Map.<String,Object>of("id",id,"from",peer.name,"to",to,"text",text,"at",at);
                if(!target.inbox.offer(message)) yield error("Recipient inbox is full; retry later");
                messages.incrementAndGet(); store.event("MESSAGE",peer.name,"Routed to "+to+"; UTF-8 bytes="+text.getBytes(StandardCharsets.UTF_8).length);
                yield Map.of("ok",true,"id",id,"at",at,"message","Accepted into recipient inbox");
            }
            case "POLL" -> { var list=new ArrayList<Map<String,Object>>(); peer.inbox.drainTo(list); yield Map.of("ok",true,"messages",list); }
            case "STATUS" -> Map.of("ok",true,"stats",stats());
            default -> error("Unknown operation");
        };
    }
    static String str(JsonObject obj,String key) { var e=obj.get(key); if(e==null||!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Missing field"); return e.getAsString(); }
    static Map<String,Object> ok(String msg) { return Map.of("ok",true,"message",msg); }
    static Map<String,Object> error(String msg) { return Map.of("ok",false,"message",msg); }
    @Override public void close() throws IOException {
        running=false; listener.close(); for(Socket s:sockets) try { s.close(); } catch(IOException ignored) {}
        workers.shutdownNow(); try { workers.awaitTermination(5,TimeUnit.SECONDS); if(acceptor!=null) acceptor.join(1000); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
