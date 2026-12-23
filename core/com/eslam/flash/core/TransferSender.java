package com.eslam.flash.core;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;

/** Sends files to a {@link TransferReceiver}: one control connection, N parallel data connections. */
public final class TransferSender {

    public interface Listener {
        void onConnected(int parallelism);

        void onProgress(long doneBytes, long totalBytes);

        void onFileDone(String name, long size, long millis);

        void onComplete(long totalBytes, long millis);

        void onError(Throwable t);
    }

    public static final class Item {
        public final String name;
        public final Source source;

        public Item(String name, Source source) {
            this.name = name;
            this.source = source;
        }

        public Item(String name, File file) {
            this(name, new Source.FileSource(name, file));
        }
    }

    private final String host;
    private final int port;
    private final String senderName;
    private final List<Item> items;
    private final Listener listener;
    private final AtomicLong done = new AtomicLong();
    private long total;

    public TransferSender(String host, int port, String senderName, List<Item> items, Listener listener) {
        this.host = host;
        this.port = port;
        this.senderName = senderName;
        this.items = items;
        this.listener = listener;
    }

    public void send() throws Exception {
        for (Item it : items) total += it.source.size();
        long started = System.currentTimeMillis();

        Socket ctl = connect();
        DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(ctl.getOutputStream(), 64 * 1024));
        DataInputStream in = new DataInputStream(new BufferedInputStream(ctl.getInputStream(), 64 * 1024));
        try {
            out.writeByte(Proto.T_CONTROL);
            out.writeUTF(Proto.MAGIC);
            out.writeUTF(senderName);
            out.writeInt(items.size());
            out.writeLong(total);
            out.flush();

            String ok = in.readUTF();
            if (!"OK".equals(ok)) throw new IOException("receiver refused: " + ok);
            int streams = in.readInt();
            if (streams < 1) streams = 1;
            if (listener != null) listener.onConnected(streams);

            for (int i = 0; i < items.size(); i++) {
                Item it = items.get(i);
                long size = it.source.size();
                int parts = partsFor(size, streams);
                out.writeByte(Proto.OP_FILE);
                out.writeInt(i);
                out.writeUTF(it.name);
                out.writeLong(size);
                out.writeInt(parts);
                out.flush();

                byte op = in.readByte();
                int idx = in.readInt();
                if (op != Proto.OP_ACCEPT || idx != i) throw new IOException("receiver rejected " + it.name);

                long fileStart = System.currentTimeMillis();
                sendParts(i, it, parts);
                byte doneOp = in.readByte();
                in.readInt();
                in.readLong();
                if (doneOp != Proto.OP_FILE_DONE) throw new IOException("file not confirmed: " + it.name);
                if (listener != null) {
                    listener.onFileDone(it.name, size, System.currentTimeMillis() - fileStart);
                }
            }

            out.writeByte(Proto.OP_END);
            out.flush();
            byte endOp = in.readByte();
            in.readLong();
            if (endOp != Proto.OP_END_OK) throw new IOException("transfer not confirmed");
            if (listener != null) listener.onComplete(done.get(), System.currentTimeMillis() - started);
        } finally {
            try {
                ctl.close();
            } catch (IOException ignored) {
            }
        }
    }

    private int partsFor(long size, int streams) {
        int bySize = (int) Math.max(1, Math.min(streams, (size + Proto.MIN_PART - 1) / Proto.MIN_PART));
        return Math.max(1, bySize);
    }

    private void sendParts(int index, Item it, int parts) throws Exception {
        long size = it.source.size();
        long chunk = (size + parts - 1) / parts;
        List<Callable0> tasks = new ArrayList<>();
        for (int p = 0; p < parts; p++) {
            long off = (long) p * chunk;
            long len = Math.min(chunk, size - off);
            if (len <= 0) continue;
            tasks.add(new Callable0(index, it.source, off, len));
        }
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (Callable0 t : tasks) futures.add(pool.submit(t));
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (java.util.concurrent.ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof Exception) throw (Exception) cause;
                    throw new IOException(cause);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private final class Callable0 implements Runnable {
        final int index;
        final Source source;
        final long offset;
        final long length;

        Callable0(int index, Source source, long offset, long length) {
            this.index = index;
            this.source = source;
            this.offset = offset;
            this.length = length;
        }

        @Override
        public void run() {
            Socket s = null;
            try {
                s = connect();
                DataOutputStream o = new DataOutputStream(new java.io.BufferedOutputStream(s.getOutputStream(), 256 * 1024));
                o.writeByte(Proto.T_DATA);
                o.writeInt(index);
                o.writeLong(offset);
                o.writeLong(length);
                o.flush();

                java.io.InputStream src = source.open(offset);
                try {
                    byte[] buf = new byte[Proto.CHUNK];
                    CRC32 crc = new CRC32();
                    long left = length;
                    while (left > 0) {
                        int want = (int) Math.min(buf.length, left);
                        int n = src.read(buf, 0, want);
                        if (n < 0) throw new IOException("source ended early: " + source.name());
                        o.write(buf, 0, n);
                        crc.update(buf, 0, n);
                        left -= n;
                        long d = done.addAndGet(n);
                        if (listener != null) listener.onProgress(d, total);
                    }
                    o.writeLong(crc.getValue());
                    o.flush();
                } finally {
                    src.close();
                }
            } catch (IOException e) {
                throw new RuntimeException(e);
            } finally {
                if (s != null) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }
    }

    private Socket connect() throws IOException {
        Socket s = new Socket();
        Proto.tune(s);
        s.connect(new InetSocketAddress(host, port), 6000);
        Proto.tune(s);
        return s;
    }
}
