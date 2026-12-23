import com.eslam.flash.core.Qr;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

public class QrEscTest {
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
    }

    public static void main(String[] a) throws Exception {
        render("WIFI:T:WPA;S:Flash\\;1;P:a\\:b\\,c\\\\d;;", "/tmp/qr_esc.png");
        render("WIFI:T:WPA;S:AndroidShare_9912;P:12345678;;", "/tmp/qr_wifi3.png");
        System.out.println("ok");
    }
}
