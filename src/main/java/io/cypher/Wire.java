package io.cypher;
import java.io.*;

/** Big-endian length-prefixed framing prevents packet coalescing/fragmentation bugs. */
final class Wire {
    static final int MAX=65_536;
    static byte[] read(DataInputStream in) throws IOException {
        int length=in.readInt(); if(length<1||length>MAX) throw new IOException("Invalid frame size");
        byte[] bytes=new byte[length]; in.readFully(bytes); return bytes;
    }
    static void write(DataOutputStream out,byte[] bytes) throws IOException {
        if(bytes.length<1||bytes.length>MAX) throw new IOException("Invalid frame size");
        out.writeInt(bytes.length); out.write(bytes); out.flush();
    }
}
