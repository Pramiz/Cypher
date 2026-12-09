package io.cypher;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class StartupTest {
    @TempDir Path temp;

    @Test void unavailableHttpPortDoesNotLeaveTcpWorkersRunning() throws Exception {
        try(var occupied=new ServerSocket(0,1,InetAddress.getLoopbackAddress())) {
            String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
            var builder=new ProcessBuilder(java,"-cp",System.getProperty("java.class.path"),"io.cypher.Main");
            builder.environment().put("CYPHER_TCP_PORT","0");
            builder.environment().put("CYPHER_HTTP_PORT",String.valueOf(occupied.getLocalPort()));
            builder.environment().put("CYPHER_DB",temp.resolve("startup.db").toString());
            // Keep the child process away from live application staging, even on failure.
            builder.directory(temp.toFile());
            builder.redirectErrorStream(true).redirectOutput(temp.resolve("startup.log").toFile());
            Process child=builder.start();
            try {
                assertTrue(child.waitFor(15,TimeUnit.SECONDS),"Failed HTTP startup left a background TCP service running");
                assertNotEquals(0,child.exitValue());
                assertTrue(Files.readString(temp.resolve("startup.log")).contains("BindException"));
            } finally { if(child.isAlive()) { child.destroyForcibly(); child.waitFor(5,TimeUnit.SECONDS); } }
        }
    }
}
