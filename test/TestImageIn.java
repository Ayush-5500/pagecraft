import app.pagecraft.pdf.ImageIn;
import app.pagecraft.pdf.ImageOut;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/** java TestImageIn outDir [refsDir]: self-check, then compare the files make_images.py wrote. */
public class TestImageIn {
    static int failed;

    static final ImageIn.Jpeg JPEG = (data, size) -> {
        BufferedImage b = ImageIO.read(new ByteArrayInputStream(data));
        size[0] = b.getWidth();
        size[1] = b.getHeight();
        int[] px = b.getRGB(0, 0, size[0], size[1], null, 0, size[0]);
        if (b.getRaster().getNumBands() == 1) { // getRGB would brighten grey pictures; take the stored values
            for (int i = 0; i < px.length; i++) px[i] = 0xFF000000 | b.getRaster().getSample(i % size[0], i / size[0], 0) * 0x10101;
        }
        return px;
    };

    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        dir.mkdirs();
        int[] px = {0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFF102030, 0xFFFFFFFF, 0xFF000000};
        File t = new File(dir, "own.tif");
        try (OutputStream o = new FileOutputStream(t)) {
            ImageOut.tiff(px, 3, 2, o);
        }
        same("our own TIFF", t, 3, 2, px);
        same("QOI with a run", write(dir, "a.qoi", "qoif\0\0\0\3\0\0\0\1\3\0\376\12\24\36\301\0\0\0\0\0\0\0\1"),
                3, 1, 0xFF0A141E, 0xFF0A141E, 0xFF0A141E);
        same("plain PBM", write(dir, "a.pbm", "P1\n2 2\n1001\n"), 2, 2, 0xFF000000, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF000000);
        ImageIn.Image small = ImageIn.read(write(dir, "big.pgm", "P2 8 8 255 " + "7 ".repeat(64)), 2, JPEG);
        check(small.w == 2 && small.h == 2, "a big picture is shrunk while decoding");
        bad(dir, "cut.qoi", "qoif\0\0\0\11\0\0\0\11\3\0\376");
        bad(dir, "huge.ppm", "P6 90000 90000 255 x");
        bad(dir, "nomap.tga", "\0\0\1\0\0\0\0\0\0\0\0\0\2\0\2\0\10\0abcd");
        bad(dir, "loop.tif", "II*\0\377\377\377\377");
        check(ImageIn.read(write(dir, "a.txt", "just some text"), 100, JPEG) == null, "other files are left alone");

        if (args.length > 1) refs(new File(args[1]));
        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        System.exit(failed == 0 ? 0 : 1);
    }

    static void refs(File dir) throws IOException {
        int n = 0;
        for (File ref : dir.listFiles((d, name) -> name.endsWith(".ref"))) {
            File f = new File(dir, ref.getName().substring(0, ref.getName().length() - 4));
            try (DataInputStream in = new DataInputStream(new FileInputStream(ref))) {
                int w = in.readInt(), h = in.readInt(), tolerance = in.readInt();
                ImageIn.Image img = ImageIn.readable(f) ? ImageIn.read(f, 100000, JPEG) : null;
                if (img == null || img.w != w || img.h != h) {
                    check(false, f.getName() + (img == null ? " not readable" : " is " + img.w + "x" + img.h));
                    continue;
                }
                int worst = 0;
                for (int i = 0; i < w * h; i++) {
                    int want = in.readInt(), got = img.px[i]; // want is RGBA, got is ARGB
                    int rgba = got << 8 | got >>> 24;
                    for (int s = 0; s < 32; s += 8) worst = Math.max(worst, Math.abs((want >>> s & 255) - (rgba >>> s & 255)));
                }
                if (worst > tolerance) check(false, f.getName() + " differs by " + worst);
                if (f.getName().equals("turned.tif")) check(img.rotation == 90, "the camera turn is reported");
                n++;
            } catch (IOException e) {
                check(false, f.getName() + ": " + e.getMessage());
            }
        }
        System.out.println("compared " + n + " files");
    }

    static File write(File dir, String name, String content) throws IOException {
        File f = new File(dir, name);
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(content.getBytes("ISO-8859-1"));
        }
        return f;
    }

    static void same(String what, File f, int w, int h, int... want) throws IOException {
        ImageIn.Image img = ImageIn.read(f, 1000, JPEG);
        check(img != null && img.w == w && img.h == h && java.util.Arrays.equals(img.px, want), what);
    }

    static void bad(File dir, String name, String content) throws IOException {
        File f = write(dir, name, content);
        try {
            ImageIn.read(f, 1000, JPEG);
            check(false, name + " should be refused");
        } catch (IOException e) {
            check(e.getMessage() != null, name + " is refused with a message");
        }
    }

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }
}
