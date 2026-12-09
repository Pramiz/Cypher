package io.cypher;

import com.google.gson.*;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Real Java TCP server. The trusted server decrypts and re-encrypts routed messages and file chunks. */
public final class TcpServer implements AutoCloseable {
    static final Gson JSON=new Gson();
    public static final long MAX_FILE_SIZE=10L*1024*1024;
    public static final int CHUNK_SIZE=32*1024;
    static final int MAX_FILENAME_LENGTH=128;
    static final int MAX_ACTIVE_TRANSFERS=16;
    static final int MAX_USER_UPLOADS=2;
    static final long MAX_STORAGE_BYTES=128L*1024*1024;
    static final long UPLOAD_TIMEOUT_SECONDS=120;
    static final long READY_TTL_SECONDS=600;

    private final Store store;
    private final KeyPair keys;
    private final ServerSocket listener;
    private final Path transferDir;
    private final long uploadTimeoutSeconds;
    private final long readyTtlSeconds;
    private final ExecutorService workers=Executors.newFixedThreadPool(64);
    private final ScheduledExecutorService cleaner=Executors.newSingleThreadScheduledExecutor();
    private final Semaphore slots=new Semaphore(64);
    private final Set<Socket> sockets=ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<String,Peer> peers=new ConcurrentHashMap<>();
    private final ConcurrentMap<String,Transfer> transfers=new ConcurrentHashMap<>();
    private final AtomicLong messages=new AtomicLong(), failures=new AtomicLong(), connections=new AtomicLong(), files=new AtomicLong();
    private volatile boolean running=true;
    private Thread acceptor;

    public TcpServer(Store store,int port) throws Exception {
        this(store,port,Path.of("tmp","transfers"),UPLOAD_TIMEOUT_SECONDS,READY_TTL_SECONDS);
    }
    public TcpServer(Store store,int port,Path transferDir) throws Exception {
        this(store,port,transferDir,UPLOAD_TIMEOUT_SECONDS,READY_TTL_SECONDS);
    }
    TcpServer(Store store,int port,Path transferDir,long uploadTimeoutSeconds,long readyTtlSeconds) throws Exception {
        this.store=store; this.transferDir=transferDir.toAbsolutePath().normalize();
        this.uploadTimeoutSeconds=uploadTimeoutSeconds; this.readyTtlSeconds=readyTtlSeconds;
        listener=new ServerSocket();
        try {
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),port));
            Files.createDirectories(this.transferDir);
            keys=Crypto.rsa();
            purgeTransferDirectory();
        } catch(Exception e) { listener.close(); throw e; }
    }
    public int port() { return listener.getLocalPort(); }
    public byte[] publicKey() { return keys.getPublic().getEncoded(); }
    public String fingerprint() throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(publicKey())); }
    public Path transferDir() { return transferDir; }
    public void start() {
        cleaner.scheduleAtFixedRate(this::expireTransfers,15,15,TimeUnit.SECONDS);
        acceptor=new Thread(()->{ while(running) try {
            Socket s=listener.accept(); if(!slots.tryAcquire()) { s.close(); continue; }
            sockets.add(s); connections.incrementAndGet();
            workers.execute(()->{ try { handle(s); } finally { sockets.remove(s); slots.release(); } });
        } catch(IOException e) { if(running) System.err.println("TCP accept failed"); } },"cypher-accept"); acceptor.start();
    }
    public Map<String,Object> stats() {
        return Map.of("online",running,"clients",new TreeSet<>(peers.keySet()),"activeClients",peers.size(),"messages",messages.get(),"files",files.get(),"activeTransfers",transfers.size(),"errors",failures.get(),"connections",connections.get(),"tcpPort",port());
    }
    private final class Peer {
        final String name;
        final BlockingQueue<Map<String,Object>> inbox=new ArrayBlockingQueue<>(100);
        final BlockingQueue<Map<String,Object>> fileInbox=new ArrayBlockingQueue<>(50);
        final BlockingQueue<Map<String,Object>> statusInbox=new ArrayBlockingQueue<>(100);
        Peer(String name) { this.name=name; }
    }
    private enum TransferState { UPLOADING, READY, DELIVERED, DOWNLOADED, CANCELLED, FAILED }
    private final class Transfer {
        final String id, sender, recipient, filename, expectedSha256;
        final long size;
        final Path partPath, finalPath;
        OutputStream out;
        final MessageDigest digest;
        long receivedBytes=0;
        int nextChunkIndex=0;
        volatile TransferState state=TransferState.UPLOADING;
        Instant lastActivity=Instant.now();
        Instant completedAt, expiresAt;
        Transfer(String id,String sender,String recipient,String filename,long size,String expectedSha256) throws Exception {
            this.id=id; this.sender=sender; this.recipient=recipient; this.filename=filename; this.size=size; this.expectedSha256=expectedSha256;
            this.partPath=transferDir.resolve(id+".part"); this.finalPath=transferDir.resolve(id+".bin");
            this.out=new BufferedOutputStream(Files.newOutputStream(partPath,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE));
            this.digest=MessageDigest.getInstance("SHA-256");
        }
        synchronized void closeAndDelete() {
            if(out!=null) { try { out.close(); } catch(IOException ignored) {} out=null; }
            try { Files.deleteIfExists(partPath); } catch(IOException ignored) {}
            try { Files.deleteIfExists(finalPath); } catch(IOException ignored) {}
        }
    }
    private void purgeTransferDirectory() {
        try(var stream=Files.list(transferDir)) {
            stream.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))
                .filter(p->p.getFileName().toString().matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(part|bin)"))
                .forEach(p->{ try { Files.deleteIfExists(p); } catch(IOException ignored) {} });
        } catch(IOException ignored) {}
    }
    void expireTransfers() {
        Instant now=Instant.now();
        for(Transfer t:transfers.values()) {
            boolean expired=false; String reason=null;
            synchronized(t) {
                if(t.state==TransferState.UPLOADING&&t.lastActivity.plusSeconds(uploadTimeoutSeconds).isBefore(now)) {
                    t.state=TransferState.FAILED; expired=true; reason="UPLOAD_TIMEOUT";
                } else if((t.state==TransferState.READY||t.state==TransferState.DELIVERED)&&t.expiresAt!=null&&t.expiresAt.isBefore(now)) {
                    t.state=TransferState.CANCELLED; expired=true; reason="EXPIRED";
                }
            }
            if(expired&&transfers.remove(t.id,t)) {
                t.closeAndDelete();
                notifyStatus(t.sender,t.id,reason,"Transfer expired and temporary storage was cleaned up");
                notifyStatus(t.recipient,t.id,reason,"Transfer expired and was removed");
                store.event("FILE_EXPIRED",t.sender,"Transfer "+t.id+" removed ("+reason+")");
            }
        }
    }
    private void notifyStatus(String username,String transferId,String status,String detail) {
        Peer p=peers.get(username);
        if(p!=null) p.statusInbox.offer(Map.of("id",transferId,"status",status,"detail",detail,"at",Instant.now().toString()));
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
                } catch(IllegalArgumentException e) { response=error(e.getMessage()!=null&&!e.getMessage().isBlank()?e.getMessage():"Invalid input: check field lengths and format"); }
                catch(java.sql.SQLException e) { response=error("Account unavailable"); }
                response=new LinkedHashMap<>(response); response.put("seq",++sent);
                Wire.write(out,Crypto.seal(key,JSON.toJson(response).getBytes(StandardCharsets.UTF_8)));
            }
        } catch(EOFException|SocketException ignored) {
            // Normal disconnect; resources and client registry are cleaned in finally.
        } catch(Exception e) { failures.incrementAndGet(); store.event("SECURITY","transport",e instanceof SocketTimeoutException?"Session timed out":"Malformed or unauthenticated frame rejected"); }
        finally {
            if(peer!=null) {
                peers.remove(peer.name,peer);
                cleanupPeerTransfers(peer.name);
                store.event("DISCONNECTED",peer.name,"TCP session closed");
            }
        }
    }
    private void cleanupPeerTransfers(String username) {
        for(Transfer t:transfers.values()) {
            boolean remove=false;
            synchronized(t) {
                if(t.sender.equals(username)&&t.state==TransferState.UPLOADING) {
                    t.state=TransferState.FAILED; remove=true;
                } else if(t.recipient.equals(username)&&(t.state==TransferState.READY||t.state==TransferState.DELIVERED)) {
                    t.state=TransferState.CANCELLED; remove=true;
                }
            }
            if(remove&&transfers.remove(t.id,t)) {
                t.closeAndDelete();
                String other=t.sender.equals(username)?t.recipient:t.sender;
                notifyStatus(other,t.id,"CANCELLED","Peer disconnected; transfer cleaned up");
                store.event("FILE_CLEANUP",username,"Removed transfer "+t.id+" on disconnect");
            }
        }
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
            case "POLL" -> {
                var list=new ArrayList<Map<String,Object>>(); peer.inbox.drainTo(list);
                var incomingFiles=new ArrayList<Map<String,Object>>(); peer.fileInbox.drainTo(incomingFiles);
                for(var f:incomingFiles) {
                    String tid=String.valueOf(f.get("id"));
                    Transfer t=transfers.get(tid);
                    if(t!=null) {
                        boolean transitioned=false;
                        synchronized(t) {
                            if(t.state==TransferState.READY) { t.state=TransferState.DELIVERED; transitioned=true; }
                        }
                        if(transitioned) notifyStatus(t.sender,t.id,"RECIPIENT_RECEIVED","Recipient "+peer.name+" received the file offer");
                    }
                }
                var statusUpdates=new ArrayList<Map<String,Object>>(); peer.statusInbox.drainTo(statusUpdates);
                yield Map.of("ok",true,"messages",list,"files",incomingFiles,"fileUpdates",statusUpdates);
            }
            case "STATUS" -> Map.of("ok",true,"stats",stats());
            case "FILE_INIT" -> handleFileInit(peer,request);
            case "FILE_CHUNK" -> handleFileChunk(peer,request);
            case "FILE_COMPLETE" -> handleFileComplete(peer,request);
            case "FILE_CANCEL" -> handleFileCancel(peer,request);
            case "FILE_GET_CHUNK" -> handleFileGetChunk(peer,request);
            case "FILE_ACK" -> handleFileAck(peer,request);
            default -> error("Unknown operation");
        };
    }
    private synchronized Map<String,Object> handleFileInit(Peer peer,JsonObject request) {
        String to=str(request,"to"), filename=str(request,"filename"), sha256=str(request,"sha256").toLowerCase(Locale.ROOT);
        long size=num(request,"size");
        if(!to.matches("[A-Za-z0-9_]{3,24}")) return error("Invalid recipient");
        if(peers.get(to)==null) return error("Recipient is disconnected");
        if(!isValidFilename(filename)) return error("Invalid filename");
        if(size<0||size>MAX_FILE_SIZE) return error("File size exceeds 10 MiB limit");
        if(!sha256.matches("[0-9a-f]{64}")) return error("Invalid SHA-256 digest format");
        if(transfers.size()>=MAX_ACTIVE_TRANSFERS) return error("Server transfer capacity reached; retry later");
        long userUploads=transfers.values().stream().filter(t->t.sender.equals(peer.name)&&t.state==TransferState.UPLOADING).count();
        if(userUploads>=MAX_USER_UPLOADS) return error("Too many concurrent uploads for this user");
        long allocatedBytes=transfers.values().stream().mapToLong(t->t.size).sum();
        if(allocatedBytes+size>MAX_STORAGE_BYTES) return error("Temporary transfer storage quota reached; retry later");
        String id=UUID.randomUUID().toString();
        try {
            Transfer t=new Transfer(id,peer.name,to,filename,size,sha256);
            transfers.put(id,t);
            store.event("FILE_INIT",peer.name,"Transfer "+id+" to "+to+"; bytes="+size);
            return Map.of("ok",true,"id",id,"chunkSize",CHUNK_SIZE,"maxSize",MAX_FILE_SIZE,"message","Transfer initialized");
        } catch(Exception e) {
            return error("Failed to allocate transfer storage");
        }
    }
    private Map<String,Object> handleFileChunk(Peer peer,JsonObject request) {
        String id=str(request,"id"), dataB64=str(request,"data");
        long index=num(request,"index");
        Transfer t=transfers.get(id);
        if(t==null) return error("Unknown transfer");
        if(!t.sender.equals(peer.name)) {
            failures.incrementAndGet(); store.event("SECURITY",peer.name,"Unauthorized FILE_CHUNK for "+id);
            return error("Unauthorized transfer access");
        }
        byte[] chunk;
        try { chunk=Crypto.unb64(dataB64); }
        catch(IllegalArgumentException e) { return error("Malformed Base64 chunk"); }
        if(chunk.length==0||chunk.length>CHUNK_SIZE) return error("Invalid chunk length");
        synchronized(t) {
            if(t.state!=TransferState.UPLOADING) return error("Transfer is not accepting chunks");
            if(index!=t.nextChunkIndex) return error("Invalid chunk order: expected "+t.nextChunkIndex);
            if(t.receivedBytes+chunk.length>t.size) return error("Chunk exceeds declared file size");
            try {
                t.out.write(chunk);
                t.digest.update(chunk);
                t.receivedBytes+=chunk.length;
                t.nextChunkIndex++;
                t.lastActivity=Instant.now();
                return Map.of("ok",true,"id",id,"index",index,"receivedBytes",t.receivedBytes,"totalBytes",t.size);
            } catch(IOException e) {
                t.state=TransferState.FAILED;
                transfers.remove(id,t);
                t.closeAndDelete();
                return error("Failed writing transfer chunk");
            }
        }
    }
    private Map<String,Object> handleFileComplete(Peer peer,JsonObject request) {
        String id=str(request,"id");
        Transfer t=transfers.get(id);
        if(t==null) return error("Unknown transfer");
        if(!t.sender.equals(peer.name)) {
            failures.incrementAndGet(); store.event("SECURITY",peer.name,"Unauthorized FILE_COMPLETE for "+id);
            return error("Unauthorized transfer access");
        }
        synchronized(t) {
            if(t.state!=TransferState.UPLOADING) return error("Transfer is not in uploading state");
            if(t.receivedBytes!=t.size) {
                t.state=TransferState.FAILED; transfers.remove(id,t); t.closeAndDelete();
                failures.incrementAndGet(); store.event("SECURITY",peer.name,"Incomplete file size for "+id);
                return error("Incomplete transfer: byte count mismatch");
            }
            try {
                t.out.flush(); t.out.close(); t.out=null;
                byte[] actualHash=t.digest.digest();
                byte[] expectedHash=HexFormat.of().parseHex(t.expectedSha256);
                if(!MessageDigest.isEqual(actualHash,expectedHash)) {
                    t.state=TransferState.FAILED; transfers.remove(id,t); t.closeAndDelete();
                    failures.incrementAndGet(); store.event("SECURITY",peer.name,"SHA-256 mismatch for "+id);
                    return error("Integrity check failed: SHA-256 mismatch");
                }
                Peer target=peers.get(t.recipient);
                if(target==null) {
                    t.state=TransferState.FAILED; transfers.remove(id,t); t.closeAndDelete();
                    return error("Recipient is disconnected");
                }
                Files.move(t.partPath,t.finalPath,StandardCopyOption.REPLACE_EXISTING);
                t.completedAt=Instant.now();
                t.expiresAt=t.completedAt.plusSeconds(readyTtlSeconds);
                t.state=TransferState.READY;
                var offer=Map.<String,Object>of("id",t.id,"from",t.sender,"to",t.recipient,"filename",t.filename,"size",t.size,"sha256",t.expectedSha256,"at",t.completedAt.toString(),"status","READY");
                if(!target.fileInbox.offer(offer)) {
                    t.state=TransferState.FAILED; transfers.remove(id,t); t.closeAndDelete();
                    return error("Recipient file inbox is full; retry later");
                }
                store.event("FILE_READY",peer.name,"Transfer "+id+" verified and queued for "+t.recipient+"; bytes="+t.size);
                return Map.of("ok",true,"id",id,"at",t.completedAt.toString(),"sha256",t.expectedSha256,"status","SERVER_ACCEPTED","message","File verified and accepted into recipient inbox");
            } catch(IOException e) {
                t.state=TransferState.FAILED; transfers.remove(id,t); t.closeAndDelete();
                return error("Failed to finalize transfer");
            }
        }
    }
    private Map<String,Object> handleFileCancel(Peer peer,JsonObject request) {
        String id=str(request,"id");
        Transfer t=transfers.get(id);
        if(t==null) return error("Unknown transfer");
        if(!t.sender.equals(peer.name)&&!t.recipient.equals(peer.name)) {
            failures.incrementAndGet(); store.event("SECURITY",peer.name,"Unauthorized FILE_CANCEL for "+id);
            return error("Unauthorized transfer access");
        }
        synchronized(t) { t.state=TransferState.CANCELLED; }
        transfers.remove(id,t);
        t.closeAndDelete();
        String other=t.sender.equals(peer.name)?t.recipient:t.sender;
        notifyStatus(other,t.id,"CANCELLED","Transfer cancelled by "+peer.name);
        store.event("FILE_CANCELLED",peer.name,"Cancelled transfer "+id);
        return Map.of("ok",true,"id",id,"status","CANCELLED","message","Transfer cancelled");
    }
    private Map<String,Object> handleFileGetChunk(Peer peer,JsonObject request) {
        String id=str(request,"id");
        long offset=num(request,"offset");
        int length=(int)Math.min(CHUNK_SIZE,Math.max(0,num(request,"length")));
        Transfer t=transfers.get(id);
        if(t==null) return error("Unknown or expired transfer");
        if(!t.recipient.equals(peer.name)) {
            failures.incrementAndGet(); store.event("SECURITY",peer.name,"Unauthorized FILE_GET_CHUNK for "+id);
            return error("Unauthorized transfer access");
        }
        synchronized(t) {
            if(t.state!=TransferState.READY&&t.state!=TransferState.DELIVERED) return error("Transfer is not available for download");
            if(offset<0||offset>t.size) return error("Invalid chunk offset");
            if(t.size==0) {
                t.lastActivity=Instant.now();
                return Map.of("ok",true,"id",id,"offset",0L,"data","","bytesRead",0,"totalBytes",0L,"eof",true,"sha256",t.expectedSha256,"filename",t.filename);
            }
            int toRead=(int)Math.min(length,t.size-offset);
            byte[] buf=new byte[toRead];
            try(FileChannel ch=FileChannel.open(t.finalPath,StandardOpenOption.READ)) {
                ByteBuffer bb=ByteBuffer.wrap(buf);
                ch.position(offset);
                int readTotal=0;
                while(bb.hasRemaining()) {
                    int n=ch.read(bb);
                    if(n<0) break;
                    readTotal+=n;
                }
                if(readTotal<toRead) buf=Arrays.copyOf(buf,readTotal);
                t.lastActivity=Instant.now();
                boolean eof=(offset+buf.length)>=t.size;
                return Map.of("ok",true,"id",id,"offset",offset,"data",Crypto.b64(buf),"bytesRead",buf.length,"totalBytes",t.size,"eof",eof,"sha256",t.expectedSha256,"filename",t.filename);
            } catch(IOException e) {
                return error("Failed reading transfer chunk");
            }
        }
    }
    private Map<String,Object> handleFileAck(Peer peer,JsonObject request) {
        String id=str(request,"id"), status=str(request,"status");
        Transfer t=transfers.get(id);
        if(t==null) return error("Unknown or expired transfer");
        if(!t.recipient.equals(peer.name)) {
            failures.incrementAndGet(); store.event("SECURITY",peer.name,"Unauthorized FILE_ACK for "+id);
            return error("Unauthorized transfer access");
        }
        synchronized(t) {
            if(t.state!=TransferState.READY&&t.state!=TransferState.DELIVERED)
                return error("Transfer is not available for acknowledgment");
        }
        if(status.equals("RECEIVED")) {
            boolean notify=false;
            synchronized(t) { if(t.state==TransferState.READY) { t.state=TransferState.DELIVERED; notify=true; } }
            if(notify) notifyStatus(t.sender,t.id,"RECIPIENT_RECEIVED","Recipient "+peer.name+" received the file offer");
            return Map.of("ok",true,"id",id,"status","RECIPIENT_RECEIVED","message","Receipt acknowledged");
        }
        if(status.equals("DOWNLOADED")) {
            synchronized(t) { t.state=TransferState.DOWNLOADED; }
            transfers.remove(id,t);
            t.closeAndDelete();
            files.incrementAndGet();
            notifyStatus(t.sender,t.id,"DOWNLOADED","Recipient "+peer.name+" completed verified download");
            store.event("FILE_DOWNLOADED",peer.name,"Transfer "+id+" downloaded and verified ("+t.size+" bytes)");
            return Map.of("ok",true,"id",id,"status","DOWNLOADED","message","Download acknowledged and temporary storage cleaned up");
        }
        return error("Invalid acknowledgment status");
    }
    public static boolean isValidFilename(String name) {
        if(name==null||name.isBlank()||name.length()>MAX_FILENAME_LENGTH) return false;
        if(name.equals(".")||name.equals("..")||name.contains("..")||name.indexOf('/')>=0||name.indexOf('\\')>=0||name.indexOf('\0')>=0) return false;
        for(int i=0;i<name.length();i++) { char c=name.charAt(i); if(c<0x20||c==0x7F) return false; }
        return true;
    }
    public static String sanitizeDownloadFilename(String name) {
        if(name==null||name.isBlank()) return "download.bin";
        String cleaned=name.replaceAll("[^A-Za-z0-9._ -]","_").replaceAll("^[. ]+","");
        if(cleaned.length()>MAX_FILENAME_LENGTH) cleaned=cleaned.substring(0,MAX_FILENAME_LENGTH);
        return cleaned.isBlank()?"download.bin":cleaned;
    }
    static String str(JsonObject obj,String key) { var e=obj.get(key); if(e==null||!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Missing field"); return e.getAsString(); }
    static long num(JsonObject obj,String key) {
        var e=obj.get(key);
        if(e==null||!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Missing numeric field");
        try { return e.getAsBigDecimal().longValueExact(); }
        catch(ArithmeticException|NumberFormatException ex) { throw new IllegalArgumentException("Numeric field must be an exact 64-bit integer"); }
    }
    static Map<String,Object> ok(String msg) { return Map.of("ok",true,"message",msg); }
    static Map<String,Object> error(String msg) { return Map.of("ok",false,"message",msg); }
    @Override public void close() throws IOException {
        running=false; cleaner.shutdownNow(); listener.close();
        for(Transfer t:transfers.values()) t.closeAndDelete();
        transfers.clear();
        purgeTransferDirectory();
        for(Socket s:sockets) try { s.close(); } catch(IOException ignored) {}
        workers.shutdownNow(); try { workers.awaitTermination(5,TimeUnit.SECONDS); if(acceptor!=null) acceptor.join(1000); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
