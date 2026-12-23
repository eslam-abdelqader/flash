package com.eslam.flash.core;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;

/** Wire protocol shared by sender and receiver. Plain java, no Android deps. */
public final class Proto {

    public static final String MAGIC = "NQ1";
    public static final int PORT = 8988;
    public static final int UDP_PORT = 8990;

    public static final byte T_CONTROL = 1;
    public static final byte T_DATA = 2;

    public static final byte OP_FILE = 0x10;
    public static final byte OP_ACCEPT = 0x11;
    public static final byte OP_FILE_DONE = 0x13;
    public static final byte OP_END = 0x20;
    public static final byte OP_END_OK = 0x21;

    /** Socket buffers: big enough that the kernel never starves the pipe. */
    public static final int SOCK_BUF = 4 << 20;
    /** Read/write chunk. */
    public static final int CHUNK = 1 << 20;
    /** Smallest slice worth its own connection. */
    public static final long MIN_PART = 4L << 20;

    private Proto() {}

    public static void tune(Socket s) {
        try {
            s.setSendBufferSize(SOCK_BUF);
            s.setReceiveBufferSize(SOCK_BUF);
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
        } catch (Exception ignored) {
        }
    }

    /** Reads exactly len bytes or throws EOFException. */
    public static void readFully(InputStream in, byte[] b, int off, int len) throws IOException {
        int got = 0;
        while (got < len) {
            int n = in.read(b, off + got, len - got);
            if (n < 0) throw new EOFException("stream ended after " + got + " of " + len + " bytes");
            got += n;
        }
    }

    public static long copy(InputStream in, OutputStream out, long len, byte[] buf) throws IOException {
        long left = len;
        long done = 0;
        while (left > 0) {
            int want = (int) Math.min(buf.length, left);
            int n = in.read(buf, 0, want);
            if (n < 0) throw new EOFException("stream ended after " + done + " of " + len + " bytes");
            out.write(buf, 0, n);
            left -= n;
            done += n;
        }
        return done;
    }

    /** Copies len bytes from in to out while folding them into crc. */
    public static long copyCrc(InputStream in, OutputStream out, long len, byte[] buf, java.util.zip.CRC32 crc)
            throws IOException {
        long left = len;
        long done = 0;
        while (left > 0) {
            int want = (int) Math.min(buf.length, left);
            int n = in.read(buf, 0, want);
            if (n < 0) throw new EOFException("stream ended after " + done + " of " + len + " bytes");
            out.write(buf, 0, n);
            crc.update(buf, 0, n);
            left -= n;
            done += n;
        }
        return done;
    }

    public static String sanitize(String name) {
        if (name == null) return "file";
        String base = name.replace('\\', '_').replace('/', '_');
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if (c < 32 || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        String out = sb.toString().trim();
        if (out.isEmpty() || out.equals(".") || out.equals("..")) out = "file";
        return out.length() > 180 ? out.substring(out.length() - 180) : out;
    }

    public static String human(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(java.util.Locale.US, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(java.util.Locale.US, "%.1f MB", mb);
        return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0);
    }

    public static String speed(long bytes, long millis) {
        if (millis <= 0) return "--";
        double mbs = (bytes / 1048576.0) / (millis / 1000.0);
        return String.format(java.util.Locale.US, "%.1f MB/s", mbs);
    }
}
