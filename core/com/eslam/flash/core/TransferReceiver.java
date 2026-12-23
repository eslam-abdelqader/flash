package com.eslam.flash.core;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;

/**
 * Receives files over one control connection plus N parallel data connections.
 * Pure java: the Android layer only supplies a target directory and a listener.
 */
public final class TransferReceiver {

    public interface Listener {
        void onListening(int port);

        void onSession(String senderName, int fileCount, long totalBytes);

        void onFileStart(int index, String name, long size);

        void onProgress(long doneBytes, long totalBytes);

        void onFileDone(int index, String name, long size, long millis);

        void onComplete(long totalBytes, long millis, List<String> names);

        void onError(Throwable t);
    }

    private final int port;
    private final File dir;
    private final Listener listener;

    private volatile ServerSocket server;
    private volatile boolean running;
    private Thread acceptThread;

    // session state (one transfer at a time)
    private final Object lock = new Object();
    private final AtomicLong sessionDone = new AtomicLong();
    private long sessionTotal;
    private long sessionStart;
    private final List<String> sessionNames = new ArrayList<>();

    private int curIndex;
    private String curName;
    private long curSize;
    private int curPartsLeft;
    private RandomAccessFile curRaf;
    private FileChannel curCh;
    private File curFile;
    private boolean curFailed;
    private volatile DataOutputStream curCtl;

    public TransferReceiver(int port, File dir, Listener listener) {
        this.port = port;
        this.dir = dir;
        this.listener = listener;
    }

    public void start() throws IOException {
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(port), 16);
        running = true;
        acceptThread = new Thread(this::acceptLoop, "nq-accept");
        acceptThread.start();
        if (listener != null) listener.onListening(port);
    }

    public int port() {
        return server == null ? port : server.getLocalPort();
    }

    public void stop() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
    }

    private void acceptLoop() {
        while (running) {
            Socket s = null;
            try {
                s = server.accept();
                Proto.tune(s);
                final Socket sock = s;
                Thread t = new Thread(() -> handle(sock), "nq-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running && listener != null) listener.onError(e);
                try {
                    if (s != null) s.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private void handle(Socket s) {
        try {
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 64 * 1024));
            byte type = in.readByte();
            if (type == Proto.T_CONTROL) {
                handleControl(s, in);
            } else if (type == Proto.T_DATA) {
                handleData(s, in);
            } else {
                s.close();
            }
        } catch (Throwable t) {
            fail(t);
        }
    }

    private void fail(Throwable t) {
        synchronized (lock) {
            curFailed = true;
            lock.notifyAll();
        }
        if (listener != null) listener.onError(t);
    }

    private void handleControl(Socket s, DataInputStream in) throws IOException {
        String magic = in.readUTF();
        if (!Proto.MAGIC.equals(magic)) throw new IOException("bad magic " + magic);
        String senderName = in.readUTF();
        int fileCount = in.readInt();
        long total = in.readLong();

        DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(s.getOutputStream(), 64 * 1024));
        synchronized (lock) {
            curCtl = out;
            sessionTotal = total;
            sessionDone.set(0);
            sessionStart = System.currentTimeMillis();
            sessionNames.clear();
        }
        out.writeUTF("OK");
        out.writeInt(parallelism(total));
        out.flush();
        if (listener != null) listener.onSession(senderName, fileCount, total);

        while (true) {
            byte op = in.readByte();
            if (op == Proto.OP_FILE) {
                int index = in.readInt();
                String name = in.readUTF();
                long size = in.readLong();
                int parts = in.readInt();
                File target = uniqueFile(Proto.sanitize(name));
                RandomAccessFile raf = new RandomAccessFile(target, "rw");
                raf.setLength(size);
                FileChannel ch = raf.getChannel();
                synchronized (lock) {
                    curIndex = index;
                    curName = name;
                    curSize = size;
                    curPartsLeft = parts;
                    curRaf = raf;
                    curCh = ch;
                    curFile = target;
                    curFailed = false;
                    sessionNames.add(target.getName());
                    lock.notifyAll();
                }
                out.writeByte(Proto.OP_ACCEPT);
                out.writeInt(index);
                out.flush();
                if (listener != null) listener.onFileStart(index, Proto.sanitize(name), size);

                long fileStart = System.currentTimeMillis();
                try {
                    synchronized (lock) {
                        long idleSince = System.currentTimeMillis();
                        long seen = sessionDone.get();
                        while (curPartsLeft > 0 && !curFailed) {
                            lock.wait(500);
                            if (sessionDone.get() != seen) {
                                seen = sessionDone.get();
                                idleSince = System.currentTimeMillis();
                            } else if (System.currentTimeMillis() - idleSince > 60000) {
                                throw new IOException("peer stopped sending " + name);
                            }
                        }
                        if (curFailed) throw new IOException("transfer failed on " + name);
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted");
                }
                synchronized (lock) {
                    curRaf = null;
                    curCh = null;
                }
                raf.close();
                out.writeByte(Proto.OP_FILE_DONE);
                out.writeInt(index);
                out.writeLong(size);
                out.flush();
                if (listener != null) {
                    listener.onFileDone(index, target.getName(), size,
                            System.currentTimeMillis() - fileStart);
                }
            } else if (op == Proto.OP_END) {
                long ms = System.currentTimeMillis() - sessionStart;
                out.writeByte(Proto.OP_END_OK);
                out.writeLong(sessionDone.get());
                out.flush();
                List<String> names;
                synchronized (lock) {
                    names = new ArrayList<>(sessionNames);
                }
                if (listener != null) listener.onComplete(sessionDone.get(), ms, names);
                break;
            } else {
                throw new IOException("unexpected op " + op);
            }
        }
        try {
            s.close();
        } catch (IOException ignored) {
        }
    }

    private int parallelism(long total) {
        return 4;
    }

    private void handleData(Socket s, DataInputStream in) throws IOException {
        int index = in.readInt();
        long offset = in.readLong();
        long length = in.readLong();
        FileChannel ch;
        synchronized (lock) {
            if (index != curIndex || curCh == null) throw new IOException("data for unknown file " + index);
            ch = curCh;
        }
        CRC32 crc = new CRC32();
        byte[] buf = new byte[Proto.CHUNK];
        long left = length;
        long pos = offset;
        while (left > 0) {
            int want = (int) Math.min(buf.length, left);
            int n = in.read(buf, 0, want);
            if (n < 0) throw new IOException("data stream ended early");
            ByteBuffer bb = ByteBuffer.wrap(buf, 0, n);
            long at = pos;
            while (bb.hasRemaining()) {
                at += ch.write(bb, at);
            }
            crc.update(buf, 0, n);
            left -= n;
            pos += n;
            long done = sessionDone.addAndGet(n);
            if (listener != null) listener.onProgress(done, sessionTotal);
        }
        long expected = in.readLong();
        if (expected != crc.getValue()) {
            throw new IOException("checksum mismatch on part at " + offset + " of " + curName);
        }
        synchronized (lock) {
            curPartsLeft--;
            lock.notifyAll();
        }
        try {
            s.close();
        } catch (IOException ignored) {
        }
    }

    private File uniqueFile(String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 10000; i++) {
            File c = new File(dir, base + " (" + i + ")" + ext);
            if (!c.exists()) return c;
        }
        return new File(dir, System.currentTimeMillis() + "-" + name);
    }
}
