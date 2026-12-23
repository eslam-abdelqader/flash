import com.eslam.flash.core.Qr;
public class QrDump {
    public static void main(String[] a) throws Exception {
        boolean[][] m = Qr.encode("Flash");
        StringBuilder sb = new StringBuilder();
        for (boolean[] row : m) {
            for (boolean v : row) sb.append(v ? '1' : '0');
            sb.append('\n');
        }
        java.nio.file.Files.write(java.nio.file.Paths.get("/tmp/mine.txt"), sb.toString().getBytes("UTF-8"));
        System.out.println("dumped " + m.length);
    }
}
