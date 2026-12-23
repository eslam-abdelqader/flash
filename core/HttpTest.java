import com.eslam.flash.core.HttpShare;
import java.io.File;
import java.util.Arrays;

public class HttpTest {
    public static void main(String[] a) throws Exception {
        File dir = new File("/tmp/httptest/recv");
        dir.mkdirs();
        for (File f : dir.listFiles()) f.delete();
        File big = new File("/tmp/httptest/big.bin");
        if (!big.exists()) {
            try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(big, "rw")) {
                r.setLength(300L * 1024 * 1024);
                r.seek(0);
                r.write("HEADER".getBytes());
            }
        }
        HttpShare s = new HttpShare(18080, dir, new HttpShare.Listener() {
            public void onUpload(String name, long size) { System.out.println("UPLOADED " + name + " " + size); }
            public void onError(Throwable t) { System.out.println("err " + t); }
        });
        s.start();
        s.offer(Arrays.asList(big));
        System.out.println("started on " + s.port());
        Thread.sleep(100000);
    }
}
