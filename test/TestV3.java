import app.pagecraft.pdf.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.*;
import javax.imageio.ImageIO;

/** Desktop self-test for the v3 helpers. Usage: java TestV3 <outDir> (leaves pages.docx and pages.pptx there to open in Office). */
public class TestV3 {
    static int fails = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
        if (!ok) fails++;
    }

    static File put(File d, String n, String s) throws Exception {
        File f = new File(d, n);
        Files.write(f.toPath(), s.getBytes("UTF-8"));
        return f;
    }

    /** Every channel of every pixel within tol of what was written. */
    static boolean matches(byte[] file, int[] px, int w, int h, int tol) throws Exception {
        BufferedImage im = ImageIO.read(new ByteArrayInputStream(file));
        if (im == null || im.getWidth() != w || im.getHeight() != h) return false;
        for (int i = 0; i < px.length; i++) {
            int got = im.getRGB(i % w, i / w);
            for (int s = 0; s <= 16; s += 8) if (Math.abs((got >> s & 255) - (px[i] >> s & 255)) > tol) return false;
        }
        return true;
    }

    public static void main(String[] a) throws Exception {
        File out = new File(a[0]);
        out.mkdirs();

        int[] px = {0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFFFF, 0xFF000000, 0xFF123456};
        ByteArrayOutputStream bmp = new ByteArrayOutputStream();
        ImageOut.bmp(px, 3, 2, bmp);
        BufferedImage back = ImageIO.read(new ByteArrayInputStream(bmp.toByteArray()));
        boolean same = back != null && back.getWidth() == 3 && back.getHeight() == 2;
        for (int i = 0; same && i < 6; i++) same = back.getRGB(i % 3, i / 3) == px[i];
        check(same, "BMP reads back pixel for pixel");

        ByteArrayOutputStream tif = new ByteArrayOutputStream();
        ImageOut.tiff(px, 3, 2, tif);
        check(matches(tif.toByteArray(), px, 3, 2, 0), "TIFF reads back pixel for pixel");

        // few colours stay exact; enough noise to fill the LZW table several times over
        Random rnd = new Random(1);
        int[] few = new int[300 * 200], many = new int[300 * 200];
        for (int k = 0; k < few.length; k++) {
            few[k] = 0xFF000000 | rnd.nextInt(256) * 0x010203;
            int x = k % 300, y = k / 300;
            many[k] = 0xFF000000 | x * 255 / 299 << 16 | y * 255 / 199 << 8 | 128;
        }
        for (int[][] t : new int[][][]{{few, {0}}, {many, {32}}}) {
            ByteArrayOutputStream gif = new ByteArrayOutputStream();
            ImageOut.gif(t[0], 300, 200, gif);
            check(matches(gif.toByteArray(), t[0], 300, 200, t[1][0]), "GIF reads back within " + t[1][0] + " per channel");
        }
        ByteArrayOutputStream one = new ByteArrayOutputStream();
        ImageOut.gif(new int[]{px[5]}, 1, 1, one);
        check(matches(one.toByteArray(), new int[]{px[5]}, 1, 1, 0), "one-pixel GIF");

        ByteArrayOutputStream ico = new ByteArrayOutputStream();
        ImageOut.ico(new byte[]{9, 8, 7}, 256, 16, ico);
        byte[] i = ico.toByteArray();
        check(i.length == 25 && i[2] == 1 && i[6] == 0 && i[7] == 16 && i[14] == 3 && i[18] == 22 && i[22] == 9, "ICO header");

        File a1 = put(out, "a1", "hello world"), a2 = put(out, "a2", "hello world"), b = put(out, "b", "hello WORLD"), c = put(out, "c", "x");
        List<List<File>> g = Dupes.exact(Arrays.asList(a1, a2, b, c), (d, t) -> {});
        check(g.size() == 1 && g.get(0).equals(Arrays.asList(a1, a2)), "exact copies only, same size is not enough");
        check(Dupes.deletable(g, new HashSet<>(Arrays.asList(a2))).equals(Arrays.asList(a2)), "one ticked copy can go");
        check(Dupes.deletable(g, new HashSet<>(Arrays.asList(a1, a2))).isEmpty(), "never every copy");
        a1.delete();
        check(Dupes.deletable(g, new HashSet<>(Arrays.asList(a2))).isEmpty(), "kept copy vanished, so nothing goes");

        check(Dupes.similar(Arrays.asList(0L, 0b111L, -1L), 8).equals(Arrays.asList(Arrays.asList(0, 1))), "look-alike grouping");
        int[] ramp = new int[72];
        for (int k = 0; k < 72; k++) ramp[k] = 200 - k % 9;
        check(Dupes.dhash(ramp) == -1L, "dHash of a ramp");

        for (PageDoc doc : new PageDoc[]{new DocxOut(new File(out, "pages.docx")), new PptxOut(new File(out, "pages.pptx"))}) {
            double[][] sizes = {{595, 842}, {842, 595}, {200, 3000}};
            for (double[] s : sizes) {
                BufferedImage im = new BufferedImage((int) s[0], (int) s[1], BufferedImage.TYPE_INT_RGB);
                java.awt.Graphics2D gr = im.createGraphics();
                gr.setColor(java.awt.Color.ORANGE);
                gr.fillRect(20, 20, (int) s[0] - 40, (int) s[1] - 40);
                gr.dispose();
                ByteArrayOutputStream j = new ByteArrayOutputStream();
                ImageIO.write(im, "jpg", j);
                doc.addPage(j.toByteArray(), s[0], s[1]);
            }
            doc.close();
        }
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
