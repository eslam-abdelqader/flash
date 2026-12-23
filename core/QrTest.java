import com.eslam.flash.core.Qr;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

public class QrTest {
    static void render(String text, String file) throws Exception {
        boolean[][] m = Qr.encode(text);
        int quiet = 4, scale = 8;
        int size = (m.length + quiet * 2) * scale;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int mx = x / scale - quiet;
                int my = y / scale - quiet;
                boolean dark = mx >= 0 && my >= 0 && mx < m.length && my < m.length && m[my][mx];
                img.setRGB(x, y, dark ? 0x000000 : 0xFFFFFF);
            }
        }
        ImageIO.write(img, "png", new File(file));
        System.out.println("rendered " + file + " modules=" + m.length + " text=[" + text + "]");
    }

    public static void main(String[] a) throws Exception {
        render("WIFI:T:WPA;S:Flash-2481;P:x7k2mq9z;;", "/tmp/qr_wifi.png");
        render("http://192.168.43.1:8080/", "/tmp/qr_url.png");
        render("Flash", "/tmp/qr_short.png");
        render("WIFI:T:WPA;S:AndroidShare_9912;P:aB3!xY-9zz;;", "/tmp/qr_wifi2.png");
        render("http://10.0.0.1:8080/?a=1&b=2", "/tmp/qr_url2.png");
    }
}
