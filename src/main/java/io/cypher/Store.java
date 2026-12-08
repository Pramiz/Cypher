package io.cypher;
import java.nio.file.*;
import java.sql.*;
import java.security.*;
import java.time.Instant;
import java.util.*;

/** Serialized access to one JDBC connection. Persist metadata only, never message bodies. */
public final class Store implements AutoCloseable {
    private final Connection db;
    public Store(String file) throws Exception {
        Path parent=Path.of(file).toAbsolutePath().getParent(); Files.createDirectories(parent);
        db=DriverManager.getConnection("jdbc:sqlite:"+file);
        try(var s=db.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL"); s.execute("PRAGMA busy_timeout=5000");
            s.execute("CREATE TABLE IF NOT EXISTS users(name TEXT PRIMARY KEY,salt TEXT NOT NULL,hash TEXT NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS events(id INTEGER PRIMARY KEY,at TEXT NOT NULL,kind TEXT NOT NULL,actor TEXT NOT NULL,detail TEXT NOT NULL)");
        }
    }
    static void validate(String name,String password) {
        if(name==null||!name.matches("[A-Za-z0-9_]{3,24}")) throw new IllegalArgumentException("Username: 3-24 letters, numbers or underscores");
        if(password==null||password.length()<12||password.length()>128) throw new IllegalArgumentException("Password: 12-128 characters");
    }
    public synchronized void register(String name,String password) throws Exception {
        validate(name,password); byte[] salt=Crypto.random(16); String hash=Crypto.password(password.toCharArray(),salt);
        try(var s=db.prepareStatement("INSERT INTO users VALUES(?,?,?)")) { s.setString(1,name); s.setString(2,Crypto.b64(salt)); s.setString(3,hash); s.executeUpdate(); }
    }
    public synchronized boolean login(String name,String password) throws Exception {
        validate(name,password);
        try(var s=db.prepareStatement("SELECT salt,hash FROM users WHERE name=?")) {
            s.setString(1,name); try(var r=s.executeQuery()) {
                // Perform the KDF even for unknown users to reduce username timing leakage.
                boolean exists=r.next(); byte[] salt=exists?Crypto.unb64(r.getString(1)):new byte[16];
                String expected=exists?r.getString(2):Crypto.b64(new byte[32]);
                return MessageDigest.isEqual(Crypto.unb64(Crypto.password(password.toCharArray(),salt)),Crypto.unb64(expected))&&exists;
            }
        }
    }
    public synchronized void event(String kind,String actor,String detail) {
        try(var s=db.prepareStatement("INSERT INTO events(at,kind,actor,detail) VALUES(?,?,?,?)")) {
            s.setString(1,Instant.now().toString()); s.setString(2,kind); s.setString(3,actor); s.setString(4,detail); s.executeUpdate();
        } catch(SQLException e) { System.err.println("Metadata persistence failed: "+e.getClass().getSimpleName()); }
    }
    public synchronized List<Map<String,Object>> events() throws SQLException {
        var list=new ArrayList<Map<String,Object>>();
        try(var s=db.createStatement();var r=s.executeQuery("SELECT * FROM events ORDER BY id DESC LIMIT 100")) {
            while(r.next()) list.add(Map.of("at",r.getString("at"),"kind",r.getString("kind"),"actor",r.getString("actor"),"detail",r.getString("detail")));
        } return list;
    }
    @Override public synchronized void close() throws SQLException { db.close(); }
}
