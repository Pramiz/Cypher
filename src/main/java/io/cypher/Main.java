package io.cypher;
import java.util.*;

public final class Main {
    public static void main(String[] args) throws Exception {
        if(args.length>0&&args[0].equals("client")) { console(args); return; }
        int tcp=Integer.parseInt(System.getenv().getOrDefault("CYPHER_TCP_PORT","9090"));
        int http=Integer.parseInt(System.getenv().getOrDefault("CYPHER_HTTP_PORT","8080"));
        Store store=new Store(System.getenv().getOrDefault("CYPHER_DB","data/cypher.db"));
        TcpServer server;
        try { server=new TcpServer(store,tcp); }
        catch(Exception e) { store.close(); throw e; }
        Dashboard dashboard;
        try { dashboard=new Dashboard(server,store,http); }
        catch(Exception e) { server.close(); store.close(); throw e; }
        try { server.start(); dashboard.start(); }
        catch(Exception e) { dashboard.close(); server.close(); store.close(); throw e; }
        Runtime.getRuntime().addShutdownHook(new Thread(()->{ try { dashboard.close(); server.close(); store.close(); } catch(Exception ignored) {} }));
        System.out.println("CYPHER | Secure Every Connection.");
        System.out.println("Dashboard: http://localhost:"+http+" | TCP: localhost:"+server.port());
        System.out.println("Server public-key SHA-256: "+server.fingerprint());
    }
    private static void console(String[] args) throws Exception {
        int port=args.length>1?Integer.parseInt(args[1]):9090;
        // Local loopback CLI demo. Dashboard additionally pins the in-process server key.
        try(var client=new TcpClient("localhost",port,null);var input=new Scanner(System.in)) {
            var terminal=System.console(); System.out.print("Username: "); String name=input.nextLine();
            if(terminal==null) throw new IllegalStateException("Use an interactive terminal for hidden password entry");
            char[] secret=terminal.readPassword("Password (12+ characters): "); String password=new String(secret); Arrays.fill(secret,'\0');
            System.out.print("Register new account? [y/N]: ");
            if(input.nextLine().equalsIgnoreCase("y")) System.out.println(client.request(Map.of("op","REGISTER","name",name,"password",password)));
            var login=client.request(Map.of("op","LOGIN","name",name,"password",password)); password=null; System.out.println(login);
            if(!login.get("ok").getAsBoolean()) return;
            System.out.println("Commands: send <recipient> <message> | poll | status | quit");
            while(input.hasNextLine()) { String line=input.nextLine(); if(line.equals("quit")) break;
                if(line.startsWith("send ")) { String[] p=line.split(" ",3); if(p.length==3) System.out.println(client.request(Map.of("op","SEND","to",p[1],"text",p[2]))); }
                else if(line.equals("poll")||line.equals("status")) System.out.println(client.request(Map.of("op",line.toUpperCase(Locale.ROOT))));
            }
        }
    }
}
