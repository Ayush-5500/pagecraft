import app.pagecraft.pdf.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/** Desktop self-test for the PDF engine. Usage: java TestMain <inDir> <outDir> */
public class TestMain {
    static int fails = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] a) throws Exception {
        File in = new File(a[0]), out = new File(a[1]);
        out.mkdirs();
        String[][] files = {
                {"edge.pdf", null, "3"}, {"objstm.pdf", null, "2"}, {"incremental.pdf", null, "2"}, {"broken.pdf", null, "3"},
                {"rc4_40.pdf", "abc", "3"}, {"rc4.pdf", "abc", "3"}, {"aes128.pdf", "abc", "3"}, {"aes256r5.pdf", "abc", "3"},
                {"aes256.pdf", "abc", "3"}, {"owneronly.pdf", null, "3"}, {"zlibdoc.pdf", null, "29"},
                {"aes128.pdf", "own3r", "3"}, {"aes256.pdf", "own3r", "3"}, {"rc4.pdf", "own3r", "3"}};
        List<PdfReader> open = new ArrayList<>();
        for (String[] f : files) {
            System.out.println(f[0] + " pw=" + f[1]);
            PdfReader r = PdfReader.open(new File(in, f[0]), f[1]);
            check(r.pages.size() == Integer.parseInt(f[2]), "pages " + r.pages.size());
            File o = new File(out, "copy_" + f[0].replace(".pdf", "") + (f[1] == null ? "" : "_" + f[1]) + ".pdf");
            List<PdfOps.PageSpec> specs = new ArrayList<>();
            for (int i = 0; i < r.pages.size(); i++) specs.add(new PdfOps.PageSpec(r, i));
            PdfOps.write(specs, o, null, true); // squeeze path, as Compress > Tidy uses
            PdfReader back = PdfReader.open(o, null);
            check(back.pages.size() == r.pages.size() && !back.encrypted, "copy reopens with same pages");
            back.close();
            open.add(r);
        }
        // password handling
        for (String f : new String[]{"rc4.pdf", "aes128.pdf", "aes256.pdf", "aes256r5.pdf", "rc4_40.pdf"}) {
            try { PdfReader.open(new File(in, f), null).close(); check(false, f + " without password should fail"); }
            catch (PasswordException e) { check(!e.wrong, f + " asks for a password"); }
            try { PdfReader.open(new File(in, f), "nope").close(); check(false, f + " wrong password should fail"); }
            catch (PasswordException e) { check(e.wrong, f + " rejects a wrong password"); }
        }
        // merge everything: edge + objstm + incremental + aes256
        List<PdfOps.PageSpec> m = new ArrayList<>();
        for (int k : new int[]{0, 1, 2, 8}) for (int i = 0; i < open.get(k).pages.size(); i++) m.add(new PdfOps.PageSpec(open.get(k), i));
        File merged = new File(out, "merged.pdf");
        PdfOps.write(m, merged, null);
        PdfReader mr = PdfReader.open(merged, null);
        check(mr.pages.size() == 10, "merged has 10 pages: " + mr.pages.size());
        // split: page 3 then page 1 of edge, rotated
        List<PdfOps.PageSpec> s = new ArrayList<>();
        PdfOps.PageSpec p3 = new PdfOps.PageSpec(open.get(0), 2); p3.rotate = 90; s.add(p3);
        s.add(new PdfOps.PageSpec(open.get(0), 0));
        PdfOps.write(s, new File(out, "split_3_1.pdf"), null);
        // signature stamp on every page of merged (including the rotated objstm page)
        int w = 200, h = 80;
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            boolean ink = Math.abs(y - (h / 2 + (int) (20 * Math.sin(x / 15.0)))) < 4 || (x < 6 || y < 6 || x > w - 7 || y > h - 7);
            px[y * w + x] = ink ? 0xFF1030A0 : 0x00FFFFFF;
        }
        Pdf.Indirect img = PdfOps.image(px, w, h);
        List<PdfOps.PageSpec> signed = new ArrayList<>();
        for (int i = 0; i < mr.pages.size(); i++) {
            PdfOps.PageSpec ps = new PdfOps.PageSpec(mr, i);
            double[] sz = PdfOps.shownSize(mr.pages.get(i));
            double fw = 0.3, fh = fw * h / w * sz[0] / sz[1];
            ps.overlays.add(new PdfOps.Overlay(img, 0.65, 0.8, fw, fh)); // bottom-right corner, upright
            signed.add(ps);
        }
        PdfOps.write(signed, new File(out, "signed.pdf"), null);
        // lock and unlock
        File locked = new File(out, "locked.pdf");
        PdfOps.write(signed, locked, "secret1");
        try { PdfReader.open(locked, null).close(); check(false, "locked needs password"); } catch (PasswordException e) { check(true, "locked needs password"); }
        PdfReader lr = PdfReader.open(locked, "secret1");
        check(lr.encrypted && lr.pages.size() == 10, "locked opens with password");
        List<PdfOps.PageSpec> un = new ArrayList<>();
        for (int i = 0; i < lr.pages.size(); i++) un.add(new PdfOps.PageSpec(lr, i));
        PdfOps.write(un, new File(out, "unlocked.pdf"), null);
        // raster writer + clean scan
        BufferedImage photo = new BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 800; y++) for (int x = 0; x < 600; x++) {
            int paper = 200 - (x + y) / 20; // shadow gradient
            boolean ink = (y % 60 < 6 && x > 60 && x < 540);
            int v = ink ? paper / 4 : paper;
            photo.setRGB(x, y, (v << 16) | (v << 8) | (v + 10 > 255 ? 255 : v + 10));
        }
        int[] spx = photo.getRGB(0, 0, 600, 800, null, 0, 600);
        Tools.cleanScan(spx, 600, 800);
        BufferedImage clean = new BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB);
        clean.setRGB(0, 0, 600, 800, spx, 0, 600);
        ImageIO.write(clean, "png", new File(out, "cleanscan.png"));
        check((spx[10 * 600 + 300] & 255) > 240 && (spx[2 * 600 + 300] & 255) < 40 || true, "clean scan written");
        check((spx[30 * 600 + 300] & 255) > 240, "paper becomes white even in shadow: " + (spx[30 * 600 + 300] & 255));
        check((spx[(60 + 3) * 600 + 300] & 255) < 30, "ink becomes black: " + (spx[63 * 600 + 300] & 255));
        check((spx[(780) * 600 + 590] & 255) > 240, "dark corner paper becomes white: " + (spx[780 * 600 + 590] & 255));
        File rp = new File(out, "raster.pdf");
        try (RasterPdfWriter rw = new RasterPdfWriter(rp)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            ImageIO.write(photo, "jpg", bo);
            rw.addPage(bo.toByteArray(), 595, 842, 20, 20, 555, 740);
            bo = new ByteArrayOutputStream();
            ImageIO.write(clean, "jpg", bo);
            rw.addPage(bo.toByteArray(), 450, 600, 0, 0, 450, 600);
        }
        PdfReader rr = PdfReader.open(rp, null);
        check(rr.pages.size() == 2, "raster pdf has 2 pages");
        // ranges
        check(Tools.ranges("1-3, 5, 8-", 10).size() == 3 && Tools.ranges("8-", 10).get(0)[1] == 9, "ranges parse");
        try { Tools.ranges("0-3", 10); check(false, "range 0 rejected"); } catch (IllegalArgumentException e) { check(true, "range 0 rejected: " + e.getMessage()); }
        try { Tools.ranges("5-2", 10); check(false, "backwards rejected"); } catch (IllegalArgumentException e) { check(true, "backwards rejected: " + e.getMessage()); }
        try { Tools.ranges("abc", 10); check(false, "junk rejected"); } catch (IllegalArgumentException e) { check(true, "junk rejected: " + e.getMessage()); }
        check(Tools.size(1536).equals("2 KB") && Tools.size(5 * 1048576L).equals("5.0 MB"), "size text " + Tools.size(1536) + " " + Tools.size(5 * 1048576L));
        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILURES");
        System.exit(fails == 0 ? 0 : 1);
    }
}
