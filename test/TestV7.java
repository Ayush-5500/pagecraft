import app.pagecraft.pdf.*;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

/** Self-check for version 7. java TestV7 outDir [folder made by make_excel.ps1] */
public class TestV7 {
    static int failed;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    public static void main(String[] a) throws Exception {
        File out = new File(a[0]);
        out.mkdirs();
        search(out);
        blackOut(out);
        sheets(out);
        pictures(out);
        fields(out);
        info();
        zips(out);
        numbers();
        paper(out);
        if (a.length > 1) excel(new File(a[1]));
        if (failed > 0) throw new AssertionError(failed + " FAILED");
        System.out.println("ALL PASSED");
    }

    /** A PDF from object bodies; number 1 is the catalog. */
    static File pdf(File f, String... objects) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write("%PDF-1.4\n".getBytes());
        int[] at = new int[objects.length];
        for (int k = 0; k < objects.length; k++) {
            at[k] = o.size();
            o.write(((k + 1) + " 0 obj\n" + objects[k] + "\nendobj\n").getBytes(StandardCharsets.ISO_8859_1));
        }
        int x = o.size();
        StringBuilder t = new StringBuilder("xref\n0 " + (at.length + 1) + "\n0000000000 65535 f \n");
        for (int v : at) t.append(String.format("%010d 00000 n \n", v));
        t.append("trailer\n<</Size ").append(at.length + 1).append("/Root 1 0 R>>\nstartxref\n").append(x).append("\n%%EOF\n");
        o.write(t.toString().getBytes());
        Files.write(f.toPath(), o.toByteArray());
        return f;
    }

    static String stream(String dict, String body) { return "<<" + dict + "/Length " + body.length() + ">>\nstream\n" + body + "\nendstream"; }

    static final String FONT = "<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>";

    static void search(File out) throws Exception {
        // as real turned pages are made: the words stand upright once the page is turned
        String[] turn = {"1 0 0 1 100 700", "0 1 -1 0 100 100", "-1 0 0 -1 500 100", "0 -1 1 0 500 700"};
        for (int rot : new int[] {0, 90, 180, 270}) {
            File f = pdf(new File(out, "search" + rot + ".pdf"), "<</Type/Catalog/Pages 2 0 R>>", "<</Type/Pages/Kids[3 0 R 6 0 R]/Count 2>>",
                    "<</Type/Page/Parent 2 0 R/MediaBox[0 0 600 800]/Rotate " + rot + "/Resources<</Font<</F 5 0 R>>>>/Contents 4 0 R>>",
                    stream("", "BT /F 20 Tf " + turn[rot / 90] + " Tm (Hello Needle world) Tj 0 -30 Td (split at the) Tj 0 -30 Td (line end) Tj ET"), FONT,
                    "<</Type/Page/Parent 2 0 R/MediaBox[0 0 600 800]/Resources<<>>>>");
            try (PdfReader r = PdfReader.open(f, null)) {
                List<PdfText.Words> w = PdfText.words(r, 0);
                List<List<float[]>> hits = PdfText.find(w, "  needle ");
                check(hits.size() == 1 && hits.get(0).size() == 1, "search finds a word whatever its capitals, turned " + rot);
                float[] b = hits.get(0).get(0);
                double cx = (b[0] + b[2]) / 2, cy = (b[1] + b[3]) / 2;
                double[] want = rot % 180 == 0 ? new double[] {0.317, 0.12} : new double[] {0.24, 0.16};
                check(Math.abs(cx - want[0]) < 0.05 && Math.abs(cy - want[1]) < 0.03, "and knows where it is: " + cx + ", " + cy);
                check(PdfText.find(w, "the line").size() == 1 && PdfText.find(w, "the line").get(0).size() == 2, "words split over two lines are found");
                check(PdfText.find(w, "absent").isEmpty() && PdfText.find(w, " ").isEmpty(), "nothing found for a missing or empty word");
                check(PdfText.words(r, 1).isEmpty(), "an empty page has no words");
            }
        }
    }

    /** Page 1 is replaced by a picture; nothing of it may be left in the file, also when page 2 shares its lists, links to it or holds its form. */
    static void blackOut(File out) throws Exception {
        File f = pdf(new File(out, "secret.pdf"), "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[11 0 R]>>>>",
                "<</Type/Pages/Kids[3 0 R 4 0 R]/Count 2/MediaBox[0 0 600 800]/Resources<</Font<</F 5 0 R>>/XObject<</Secret 8 0 R/Open 9 0 R>>/Properties<</M <</ActualText(SECRET-PROP)>>>>>>>>",
                "<</Type/Page/Parent 2 0 R/Contents 6 0 R/Annots[12 0 R]>>",
                "<</Type/Page/Parent 2 0 R/Contents 7 0 R/Annots[10 0 R 13 0 R]>>", FONT,
                stream("", "BT /F 12 Tf 50 700 Td (SECRET-TEXT) Tj ET /Secret Do"), stream("", "BT /F 12 Tf 50 700 Td (open text) Tj ET /Open Do"),
                stream("/Type/XObject/Subtype/Form/BBox[0 0 9 9]", "% SECRET-FORM"), stream("/Type/XObject/Subtype/Form/BBox[0 0 9 9]/Resources<</XObject<</Secret 8 0 R/In 14 0 R>>>>", "/In Do % OPEN-FORM"),
                "<</Type/Annot/Subtype/Link/Rect[0 0 9 9]/Dest[3 0 R/Fit]>>", "<</FT/Tx/T(x)/V(SECRET-VALUE)/Kids[12 0 R 13 0 R]>>",
                "<</Type/Annot/Subtype/Widget/Parent 11 0 R/Rect[0 0 50 20]>>", "<</Type/Annot/Subtype/Widget/Parent 11 0 R/Rect[0 0 50 20]>>",
                stream("/Type/XObject/Subtype/Form/BBox[0 0 9 9]", "% INNER-FORM"));
        File picture = new File(out, "picture.pdf"), done = new File(out, "blacked.pdf");
        try (RasterPdfWriter w = new RasterPdfWriter(picture)) { w.addPage(jpeg(new BufferedImage(60, 80, 1)), 600, 800, 0, 0, 600, 800); }
        try (PdfReader r = PdfReader.open(f, null); PdfReader p = PdfReader.open(picture, null)) {
            PdfOps.PageSpec two = new PdfOps.PageSpec(r, 1);
            two.flatten = two.onlyUsed = true;
            PdfOps.write(Arrays.asList(new PdfOps.PageSpec(p, 0), two), done, null);
        }
        String raw = new String(Files.readAllBytes(done.toPath()), StandardCharsets.ISO_8859_1);
        // texts are written as hex
        check(!raw.contains("SECRET") && !raw.contains("534543524554"), "nothing of the blacked-out page is left in the file");
        check(raw.contains("open text") && raw.contains("OPEN-FORM") && raw.contains("INNER-FORM"), "the other page keeps what it shows");
        try (PdfReader r = PdfReader.open(done, null)) {
            check(r.pages.size() == 2 && PdfText.words(r, 0).isEmpty() && PdfText.find(PdfText.words(r, 1), "open text").size() == 1, "it opens, and only the open page has text");
        }
    }

    static void sheets(File out) throws Exception {
        File f = new File(out, "search90.pdf"), done = new File(out, "two.pdf");
        try (PdfReader r = PdfReader.open(f, null)) {
            PdfOps.PageSpec s = new PdfOps.PageSpec(842, 595);
            double[] size = PdfOps.shownSize(r.pages.get(0));
            check(size[0] == 800 && size[1] == 600, "a turned page is measured as shown");
            s.overlays.add(new PdfOps.Overlay(r.pages.get(0), 0, 0, 0.5, 0.5));
            s.overlays.add(new PdfOps.Overlay(r.pages.get(1), 0.5, 0, 0.5, 1));
            PdfOps.write(Arrays.asList(s), done, null);
        }
        try (PdfReader r = PdfReader.open(done, null)) {
            List<List<float[]>> h = PdfText.find(PdfText.words(r, 0), "needle");
            check(r.pages.size() == 1 && h.size() == 1, "two pages on one sheet keep their text");
            float[] b = h.get(0).get(0);
            check(b[2] - b[0] > b[3] - b[1] && b[2] < 0.5 && b[3] < 0.5, "and the turned page stands the right way up: " + Arrays.toString(b));
        }
    }

    static byte[] jpeg(BufferedImage b) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(b, "jpg", o);
        return o.toByteArray();
    }

    static void pictures(File out) throws Exception {
        byte[] j = jpeg(new BufferedImage(50, 40, 1));
        File f = new File(out, "pics.pdf");
        try (RasterPdfWriter w = new RasterPdfWriter(f)) { w.addPage(j, 50, 40, 0, 0, 50, 40); w.addPage(j, 50, 40, 0, 0, 50, 40); }
        List<byte[]> got = new ArrayList<>();
        List<int[]> px = new ArrayList<>();
        Pictures.Sink sink = new Pictures.Sink() {
            @Override public void jpeg(byte[] d) { got.add(d); }
            @Override public void pixels(int[] argb, int w, int h) { px.add(argb); }
        };
        try (PdfReader r = PdfReader.open(f, null)) { check(Pictures.each(r, sink) == 0 && got.size() == 2 && Arrays.equals(got.get(0), j), "photos come out exactly as they went in"); }
        StringBuilder raw = new StringBuilder();
        for (int k = 0; k < 30 * 30; k++) raw.append(k % 2 == 0 ? '\1' : '\0');
        f = pdf(new File(out, "indexed.pdf"), "<</Type/Catalog/Pages 2 0 R>>", "<</Type/Pages/Kids[3 0 R]/Count 1>>",
                "<</Type/Page/Parent 2 0 R/MediaBox[0 0 9 9]/Resources<</XObject<</A 4 0 R/B 5 0 R>>>>>>",
                stream("/Subtype/Image/Width 30/Height 30/BitsPerComponent 8/ColorSpace[/Indexed/DeviceRGB 1<0000FFFF8000>]", raw.toString()),
                stream("/Subtype/Image/Width 30/Height 30/Filter/JPXDecode", "xx"));
        try (PdfReader r = PdfReader.open(f, null)) {
            check(Pictures.each(r, sink) == 1 && px.size() == 1 && px.get(0)[0] == 0xFFFF8000 && px.get(0)[1] == 0xFF0000FF, "a drawing with a colour list is read, an unreadable kind is counted");
        }
    }

    static void fields(File out) throws Exception {
        File f = pdf(new File(out, "form.pdf"), "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R 6 0 R 7 0 R]>>>>", "<</Type/Pages/Kids[3 0 R]/Count 1>>",
                "<</Type/Page/Parent 2 0 R/MediaBox[0 0 600 800]/Resources<<>>/Contents 4 0 R/Annots[5 0 R 6 0 R 7 0 R 8 0 R]>>", stream("", "0 g"),
                "<</Subtype/Widget/FT/Tx/T(name)/V(OLD-VALUE)/Rect[60 700 360 720]/AP<</N 9 0 R>>>>",
                "<</Subtype/Widget/FT/Btn/T(tick)/AS/Yes/Rect[60 600 80 620]/AP<</N<</Yes 10 0 R/Off 11 0 R>>>>>>",
                "<</Subtype/Widget/FT/Ch/T(pick)/Opt[(Red)[(b)(Blue)]]/V(Red)/Rect[60 500 160 520]>>",
                "<</Subtype/Highlight/Rect[100 100 200 120]/AP<</N 12 0 R>>>>",
                stream("/Subtype/Form/BBox[0 0 300 20]", "% OLD-LOOK"), stream("/Subtype/Form/BBox[0 0 20 20]", "% TICK-ON"), stream("/Subtype/Form/BBox[0 0 20 20]", "% TICK-OFF"),
                stream("/Subtype/Form/BBox[0 0 50 10]", "% HIGHLIGHT"));
        File done = new File(out, "filled.pdf");
        try (PdfReader r = PdfReader.open(f, null)) {
            List<Fields.Field> l = Fields.on(r, 0);
            check(l.size() == 3 && l.get(0).value.equals("OLD-VALUE") && l.get(1).on && l.get(2).options.equals(Arrays.asList("Red", "Blue")), "form boxes are found with their values");
            check(Math.abs(l.get(0).x - 0.1) < 1e-6 && Math.abs(l.get(0).y - 0.1) < 1e-6 && Math.abs(l.get(0).w - 0.5) < 1e-6, "in the right place");
            check(PdfOps.hasNotes(r), "a page with form values or highlights is noticed");
            PdfOps.PageSpec s = new PdfOps.PageSpec(r, 0);
            s.flatten = true;
            s.leaveOut.add(l.get(0).index);
            PdfOps.write(Arrays.asList(s), done, null);
        }
        String raw = new String(Files.readAllBytes(done.toPath()), StandardCharsets.ISO_8859_1);
        check(raw.contains("TICK-ON") && raw.contains("HIGHLIGHT") && !raw.contains("TICK-OFF") && !raw.contains("OLD-"), "values are drawn into the page, and a replaced one is gone");
        try (PdfReader r = PdfReader.open(done, null)) { check(!PdfOps.hasNotes(r) && Fields.on(r, 0).isEmpty(), "and nothing is left to fill in"); }
    }

    static void info() throws Exception {
        BufferedImage img = new BufferedImage(64, 48, 1);
        Random rnd = new Random(1);
        for (int k = 0; k < 64 * 48; k++) img.setRGB(k % 64, k / 64, rnd.nextInt());
        byte[] j = jpeg(img), gps = "Exif\0\0GPS-PLACE".getBytes(StandardCharsets.ISO_8859_1);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(j, 0, 2);
        o.write(new byte[] {(byte) 0xFF, (byte) 0xE1, 0, (byte) (gps.length + 2)}); o.write(gps);
        o.write(new byte[] {(byte) 0xFF, (byte) 0xFE, 0, 9}); o.write("CAPTION".getBytes());
        o.write(j, 2, j.length - 2);
        o.write("TRAILING-GPS".getBytes());
        byte[] c = PhotoInfo.clean(o.toByteArray(), 6);
        String s = new String(c, StandardCharsets.ISO_8859_1);
        check(!s.contains("GPS") && !s.contains("CAPTION"), "place, captions and anything after the photo are gone");
        check(s.contains("Exif\0\0MM"), "which way up it goes is kept");
        BufferedImage a = ImageIO.read(new ByteArrayInputStream(j)), b = ImageIO.read(new ByteArrayInputStream(c));
        boolean same = true;
        for (int k = 0; k < 64 * 48; k++) same &= a.getRGB(k % 64, k / 64) == b.getRGB(k % 64, k / 64);
        check(same, "the picture itself is not touched");
        check(PhotoInfo.clean("GIF89a".getBytes(), 1) == null, "another kind of photo is left to the app");
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        ImageIO.write(img, "png", p);
        byte[] png = p.toByteArray(), with = new byte[png.length + 12 + 8];
        System.arraycopy(png, 0, with, 0, 33);
        System.arraycopy("\0\0\0\10tEXtGPS-TEXT\0\0\0\0".getBytes(StandardCharsets.ISO_8859_1), 0, with, 33, 20);
        System.arraycopy(png, 33, with, 53, png.length - 33);
        check(Arrays.equals(PhotoInfo.clean(with, 1), png), "words hidden in a PNG are gone");
    }

    static void zips(File out) throws Exception {
        check(Zips.safe("../../etc/passwd").equals("etc/passwd") && Zips.safe("C:\\a\\..\\b?.txt").equals("C_/a/b_.txt") && Zips.safe("/..").equals("file"), "names in a ZIP can't lead outside the folder");
        Set<String> used = new HashSet<>();
        check(Zips.unique("a.txt", used).equals("a.txt") && Zips.unique("A.txt", used).equals("A (1).txt"), "two files with one name are both kept");
        File f = new File(out, "plain.zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(f.toPath()))) { z.putNextEntry(new ZipEntry("a.txt")); z.write(65); z.closeEntry(); }
        try (ZipFile z = Zips.open(f)) { check(z.size() == 1, "a ZIP opens"); }
        byte[] d = Files.readAllBytes(f.toPath());
        for (int k = 0; k < d.length - 4; k++) if (d[k] == 'P' && d[k + 1] == 'K' && d[k + 2] == 1 && d[k + 3] == 2) d[k + 8] |= 1;
        File l = new File(out, "locked.zip");
        Files.write(l.toPath(), d);
        try { Zips.open(l).close(); check(false, "a locked ZIP is refused"); } catch (IOException e) { check(e.getMessage().contains("password"), "a locked ZIP is refused with a reason"); }
        Files.write(l.toPath(), "not a zip at all, only text".getBytes());
        try { Zips.open(l).close(); check(false, "a broken ZIP is refused"); } catch (IOException e) { check(e.getMessage().contains("damaged"), "a broken ZIP is refused with a reason"); }
    }

    static void numbers() {
        Object[][] t = {{45291.0, "dd/mm/yyyy", "31/12/2023"}, {45291.75, "d mmm yy h:mm AM/PM", "31 Dec 23 6:00 PM"}, {1.5, "[h]:mm:ss", "36:00:00"}, {0.5, "hh:mm", "12:00"},
                {1234567.891, "#,##0.00", "1,234,567.89"}, {-5.0, "0.00", "-5.00"}, {-1234.0, "#,##0;(#,##0)", "(1,234)"}, {0.0, "0;-0;\"nil\"", "nil"}, {0.125, "0.0%", "12.5%"},
                {12345678.0, "[>=10000000]##\\,##\\,##\\,##0;[>=100000]##\\,##\\,##0;##,##0", "1,23,45,678"}, {500.0, "[$\u20b9-4009]\\ #,##0", "\u20b9 500"}, {7.0, "000", "007"}, {0.5, "#.##", ".5"},
                {3.0, "General", "3"}, {0.1 + 0.2, "General", "0.3"}, {-2.5, "General", "-2.5"}, {12500.0, "0.00E+00", "1.25E+04"}, {1500000.0, "0.0,,\"M\"", "1.5M"}, {-0.001, "0.00", "0.00"}, {60.0, "d/m/yy", "28/2/00"},
                {1500.0, "_(* #,##0.00_);_(* (#,##0.00);_(* \"-\"??_);_(@_)", "1,500.00"}, {5.0, "0 \"kg\"", "5 kg"}, {5.0, ";;;", ""}};
        for (Object[] r : t) {
            String got = Excel.format((Double) r[0], (String) r[1], false).trim();
            check(got.equals(r[2]), r[0] + " as " + r[1] + " is " + r[2] + (got.equals(r[2]) ? "" : ", got " + got));
        }
    }

    // ---------------- finding paper in photos ----------------

    static BufferedImage desk(int w, int h, Color c, long seed) {
        BufferedImage b = new BufferedImage(w, h, 1);
        Graphics2D g = b.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        Random r = new Random(seed);
        for (int k = 0; k < 60; k++) { // grain
            g.setColor(new Color(0, 0, 0, 6 + r.nextInt(14)));
            int y = r.nextInt(h);
            g.drawLine(0, y, w, y + r.nextInt(30) - 15);
        }
        g.dispose();
        return b;
    }

    static void sheet(BufferedImage b, int[] q, boolean print) {
        Graphics2D g = b.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0, 0, 0, 40));
        g.fill(new Polygon(new int[] {q[0] + 8, q[2] + 8, q[4] + 8, q[6] + 8}, new int[] {q[1] + 8, q[3] + 8, q[5] + 8, q[7] + 8}, 4));
        g.setColor(new Color(238, 236, 228));
        g.fill(new Polygon(new int[] {q[0], q[2], q[4], q[6]}, new int[] {q[1], q[3], q[5], q[7]}, 4));
        if (print) {
            g.setColor(new Color(50, 50, 60));
            for (int k = 2; k < 28; k++) {
                double v = k / 30.0;
                double lx = q[0] + (q[6] - q[0]) * v, ly = q[1] + (q[7] - q[1]) * v, rx = q[2] + (q[4] - q[2]) * v, ry = q[3] + (q[5] - q[3]) * v;
                AffineTransform old = g.getTransform();
                g.translate(lx + (rx - lx) * 0.1, ly + (ry - ly) * 0.1);
                g.rotate(Math.atan2(ry - ly, rx - lx));
                g.setFont(new Font("Serif", Font.PLAIN, 13));
                g.drawString(k % 6 == 0 ? "A short line." : "The quick brown fox jumps over the lazy dog and runs away from it all", 0, 0);
                g.setTransform(old);
            }
            g.setColor(new Color(40, 90, 160)); // a photo in the text, with strong edges of its own
            g.fillRect((q[0] + q[4]) / 2 - 60, (q[1] + q[5]) / 2 - 30, 130, 90);
        }
        g.dispose();
    }

    static int[] pixels(BufferedImage b) { return b.getRGB(0, 0, b.getWidth(), b.getHeight(), null, 0, b.getWidth()); }

    static void noise(BufferedImage b, boolean shadow) {
        Random r = new Random(5);
        for (int y = 0; y < b.getHeight(); y++) for (int x = 0; x < b.getWidth(); x++) {
            int p = b.getRGB(x, y), n = r.nextInt(17) - 8;
            double s = shadow ? 1 - 0.45 * x / b.getWidth() : 1;
            int out = 0;
            for (int k = 16; k >= 0; k -= 8) out = out << 8 | (int) Math.max(0, Math.min(255, (p >> k & 255) * s + n));
            b.setRGB(x, y, out);
        }
    }

    static void paper(File out) throws Exception {
        int[][] shapes = {{150, 120, 620, 100, 660, 880, 110, 900}, {90, 200, 600, 130, 700, 800, 180, 910}, {60, 60, 690, 60, 690, 950, 60, 950}, {200, 250, 560, 260, 550, 760, 190, 750}};
        Color[] desks = {new Color(110, 70, 40), new Color(40, 42, 48), new Color(170, 160, 150), new Color(205, 200, 190)};
        long time = 0;
        int n = 0;
        for (int s = 0; s < shapes.length; s++) for (int d = 0; d < desks.length; d++) for (boolean shadow : new boolean[] {false, true}) {
            BufferedImage b = desk(750, 1000, desks[d], s * 10 + d);
            sheet(b, shapes[s], true);
            noise(b, shadow);
            int[] px = pixels(b);
            long t = System.nanoTime();
            float[] q = Scan.corners(px, 750, 1000);
            time += System.nanoTime() - t;
            n++;
            double off = 999;
            if (q != null) {
                off = 0;
                for (int k = 0; k < 4; k++) off = Math.max(off, Math.hypot(q[2 * k] * 750 - shapes[s][2 * k], q[2 * k + 1] * 1000 - shapes[s][2 * k + 1]));
            }
            check(off < 16, "paper " + s + " on desk " + d + (shadow ? " in shadow" : "") + ", off by " + Math.round(off) + " of 1000");
            if (off >= 16) ImageIO.write(b, "png", new File(out, "miss_" + s + "_" + d + "_" + shadow + ".png"));
        }
        System.out.println("     finding the edges takes " + time / n / 1000000 + " ms here");
        BufferedImage empty = desk(750, 1000, desks[0], 3);
        noise(empty, false);
        check(Scan.corners(pixels(empty), 750, 1000) == null, "an empty desk is not taken for paper");

        // an open book: brightness falls towards the fold, which is off the middle
        int w = 1000, h = 700;
        BufferedImage book = new BufferedImage(w, h, 1);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int v = (int) (235 - 110 * Math.exp(-Math.abs(x - 530) / 18.0));
            if ((x < 480 || x > 580) && x > 40 && x < 960 && y % 20 < 8 && (x * 7 + y * 3) % 11 < 5) v = 60;
            book.setRGB(x, y, v * 0x010101);
        }
        noise(book, true);
        float fold = Scan.fold(pixels(book), w, h);
        check(Math.abs(fold - 0.53) < 0.015, "the fold of a book is found: " + fold);
        int[] flat = new int[w * h];
        Arrays.fill(flat, 0xFFEEEEEE);
        check(Scan.fold(flat, w, h) == 0.5f, "without a fold the middle is used");

        BufferedImage page = new BufferedImage(600, 800, 1);
        Graphics2D g = page.createGraphics();
        g.setColor(new Color(225, 215, 180));
        g.fillRect(0, 0, 600, 800);
        g.setColor(new Color(40, 40, 40));
        g.setFont(new Font("Serif", Font.PLAIN, 18));
        for (int k = 2; k < 30; k++) g.drawString("The quick brown fox jumps over the lazy dog", 60, k * 25);
        g.setColor(new Color(190, 30, 30));
        g.fillRect(300, 400, 60, 60);
        g.dispose();
        noise(page, true);
        int[] px = pixels(page);
        Scan.colour(px, 600, 800);
        int white = mean(px, 20), dark = mean(px, 570), red = px[430 * 600 + 330];
        check((white & 255) > 240 && (dark & 255) > 240 && (dark >> 16 & 255) > 240, "shadow and yellow light are evened out: " + Integer.toHexString(white) + " " + Integer.toHexString(dark));
        check((red >> 16 & 255) > 2 * (red & 255), "colours stay");

        // a strip of table along the top, and one printed line beside the fold shadow at the right
        int[] e = new int[600 * 800];
        for (int y = 0; y < 800; y++) for (int x = 0; x < 600; x++) {
            int v = (int) (230 * (1 - 0.75 * Math.exp(-(599 - x) / 20.0)));
            e[y * 600 + x] = 0xFF000000 | (y < 2 + x / 100 ? 60 : y > 400 && y < 406 && x > 450 ? v / 5 : v) * 0x010101;
        }
        Scan.unfold(e, 600, 800, true);
        Scan.colour(e, 600, 800);
        Scan.edges(e, 600, 800);
        check((e[600 * 2 + 300] & 255) > 225 && (e[600 + 590] & 255) > 225, "strips of table are painted over");
        check((e[600 * 200 + 590] & 255) > 225 && (e[600 * 200 + 598] & 255) > 200, "the fold shadow goes: " + (e[600 * 200 + 590] & 255) + " " + (e[600 * 200 + 598] & 255));
        check((e[600 * 403 + 560] & 255) < 120, "print beside the fold stays");
        int[] photo = new int[600 * 800];
        Arrays.fill(photo, 0xFF404040);
        Scan.edges(photo, 600, 800);
        check(photo[0] == 0xFF404040, "a dark page is left alone");
    }

    /** The average colour of a small square of bare paper. */
    static int mean(int[] px, int x0) {
        int[] c = new int[3];
        for (int y = 10; y < 20; y++) for (int x = x0; x < x0 + 10; x++) for (int k = 0; k < 3; k++) c[k] += px[y * 600 + x] >> (16 - 8 * k) & 255;
        return c[0] / 100 << 16 | c[1] / 100 << 8 | c[2] / 100;
    }

    static void excel(File dir) throws Exception {
        for (String n : new String[] {"book.xlsx", "book.xls"}) {
            OfficeLayout.Doc d = Excel.read(new File(dir, n));
            OfficeLayout.Table t = (OfficeLayout.Table) d.sections.get(0).blocks.get(0);
            check(d.sections.size() == 3 && d.sections.get(1).width > 800, n + ": first sheet, then the wide one over two sideways pages: " + d.sections.size());
            check(text(t, 0, 0).equals("Monthly bill") && t.rows.get(0).cells.get(0).span == 5 && t.rows.get(0).cells.get(0).fill == 0xFFFFFF00, n + ": merged yellow title");
            check(text(t, 3, 1).equals("04/01/2024") && text(t, 3, 2).equals("1,234,571.50") && text(t, 3, 3).equals("12.5%") && text(t, 3, 4).equals("TRUE"),
                    n + ": date, money, percent, true: " + text(t, 3, 1) + " " + text(t, 3, 2) + " " + text(t, 3, 3) + " " + text(t, 3, 4));
            check(text(t, 60, 0).equals("Total") && text(t, 60, 2).equals("70,372,171.50"), n + ": formulas show their results: " + text(t, 60, 2));
            check(text(t, 62, 0).endsWith("caf\u00e9 \u20b9500") && t.rows.get(62).cells.get(0).span > 1, n + ": a long note runs on over empty cells");
            check(t.rows.get(5).cells.get(0).l != null && ((OfficeLayout.Para) t.rows.get(5).cells.get(2).blocks.get(0)).align == 2, n + ": lines, and numbers on the right");
            check(Math.abs(t.cols[0] - 98) < 8, n + ": column width " + t.cols[0]);
        }
    }

    static String text(OfficeLayout.Table t, int row, int cell) {
        List<Object> b = t.rows.get(row).cells.get(cell).blocks;
        return b.isEmpty() ? "" : ((OfficeLayout.Para) b.get(0)).runs.get(0).text;
    }
}
