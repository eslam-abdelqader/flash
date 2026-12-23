import com.eslam.flash.core.TransferReceiver;
import com.eslam.flash.core.TransferSender;
import com.eslam.flash.core.Proto;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Loopback proof + throughput measurement of the transfer protocol. */
public final class Harness {

    public static void main(String[] args) throws Exception {
        long sizeMb = args.length > 0 ? Long.parseLong(args[0]) : 512;
        int files = args.length > 1 ? Integer.parseInt(args[1]) : 1;
        File dir = new File("/tmp/harness/recv");
        dir.mkdirs();
        for (File f : dir.listFiles()) f.delete();

        List<File> src = new ArrayList<>();
        for (int i = 0; i < files; i++) {
            File f = new File("/tmp/harness/src/file" + i + ".bin");
            if (!f.getParentFile().exists()) f.getParentFile().mkdirs();
            if (!f.exists() || f.length() != sizeMb * 1024 * 1024) {
                try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
                    raf.setLength(sizeMb * 1024 * 1024);
                    raf.seek(0);
                    byte[] b = new byte[1 << 20];
                    new java.util.Random(42 + i).nextBytes(b);
                    raf.write(b);
                }
            }
            src.add(f);
        }

        final AtomicLong lastPrint = new AtomicLong(System.currentTimeMillis());
        TransferReceiver[] holder = new TransferReceiver[1];
        TransferReceiver recv = new TransferReceiver(Proto.PORT, dir, new TransferReceiver.Listener() {
            public void onListening(int port) {
                System.out.println("listening on " + port);
            }

            public void onSession(String name, int count, long total) {
                System.out.println("session from " + name + ": " + count + " files, " + Proto.human(total));
            }

            public void onFileStart(int index, String name, long size) {
                System.out.println("  -> " + name + " " + Proto.human(size));
            }

            public void onProgress(long done, long total) {
                long now = System.currentTimeMillis();
                if (now - lastPrint.get() > 1000) {
                    lastPrint.set(now);
                    System.out.println("  recv " + Proto.human(done) + " / " + Proto.human(total));
                }
            }

            public void onFileDone(int index, String name, long size, long ms) {
                System.out.println("  ok " + name + " " + Proto.human(size) + " in " + ms + " ms ("
                        + Proto.speed(size, ms) + ")");
            }

            public void onComplete(long total, long ms, List<String> names) {
                System.out.println("DONE " + Proto.human(total) + " in " + ms + " ms = " + Proto.speed(total, ms));
                System.out.println("files=" + names);
            }

            public void onError(Throwable t) {
                System.out.println("recv error: " + t);
                t.printStackTrace(System.out);
            }
        });
        holder[0] = recv;
        recv.start();

        List<TransferSender.Item> items = new ArrayList<>();
        for (File f : src) items.add(new TransferSender.Item(f.getName(), f));

        TransferSender sender = new TransferSender("127.0.0.1", Proto.PORT, "harness", items,
                new TransferSender.Listener() {
                    public void onConnected(int parallelism) {
                        System.out.println("connected, parallelism=" + parallelism);
                    }

                    public void onProgress(long done, long total) {
                        long now = System.currentTimeMillis();
                        if (now - lastPrint.get() > 1000) {
                            lastPrint.set(now);
                            System.out.println("  sent " + Proto.human(done) + " / " + Proto.human(total));
                        }
                    }

                    public void onFileDone(String name, long size, long ms) {
                        System.out.println("  sent " + name + " " + Proto.human(size) + " in " + ms + " ms");
                    }

                    public void onComplete(long total, long ms) {
                        System.out.println("SEND DONE " + Proto.human(total) + " in " + ms + " ms = "
                                + Proto.speed(total, ms));
                    }

                    public void onError(Throwable t) {
                        System.out.println("send error: " + t);
                    }
                });

        long t0 = System.currentTimeMillis();
        sender.send();
        long ms = System.currentTimeMillis() - t0;
        System.out.println("elapsed " + ms + " ms");

        // verify bytes
        boolean allOk = true;
        for (File f : src) {
            File r = new File(dir, f.getName());
            if (!r.exists() || r.length() != f.length()) {
                System.out.println("MISSING/SIZE MISMATCH " + f.getName());
                allOk = false;
                continue;
            }
            if (sha(f).equals(sha(r))) {
                System.out.println("verify ok " + f.getName() + " " + sha(f));
            } else {
                System.out.println("HASH MISMATCH " + f.getName());
                allOk = false;
            }
        }
        System.out.println(allOk ? "ALL VERIFIED" : "VERIFY FAILED");
        recv.stop();
        System.exit(allOk ? 0 : 1);
    }

    static String sha(File f) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        try (java.io.InputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[1 << 20];
            int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte x : md.digest()) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
