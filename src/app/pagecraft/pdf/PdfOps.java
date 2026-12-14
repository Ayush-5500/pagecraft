package app.pagecraft.pdf;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/** Builds a new PDF from pages of other PDFs, keeping text and quality (no re-rendering). */
public final class PdfOps {
    private PdfOps() {}

    /** One output page: a page of a source document, extra rotation and things stamped on it. */
    public static final class PageSpec {
        public final PdfReader doc;
        public final int index;
        public int rotate;
        public final List<Overlay> overlays = new ArrayList<>();
        public PageSpec(PdfReader doc, int index) { this.doc = doc; this.index = index; }
    }

    /** An image placed on a page. x, y, w, h are fractions of the page as shown (top-left origin). */
    public static final class Overlay {
        public final Pdf.Indirect image;
        public final double x, y, w, h;
        public Overlay(Pdf.Indirect image, double x, double y, double w, double h) {
            this.image = image; this.x = x; this.y = y; this.w = w; this.h = h;
        }
    }

    /** Writes the pages to out. password may be null (no protection). */
    public static void write(List<PageSpec> specs, File out, String password) throws IOException {
        write(specs, out, password, false);
    }

    /** squeeze: also compress data the source stored uncompressed (lossless). */
    public static void write(List<PageSpec> specs, File out, String password, boolean squeeze) throws IOException {
        if (specs.isEmpty()) throw new IOException("No pages to save");
        byte[] id = new byte[16];
        new SecureRandom().nextBytes(id);
        Security sec = password == null ? null : Security.forWriting(password, id);
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out), 1 << 16)) {
            PdfWriter w = new PdfWriter(os, sec, squeeze);
            List<Object> kids = new ArrayList<>();
            Pdf.Dict pagesD = new Pdf.Dict();
            pagesD.put("Type", Pdf.name("Pages"));
            pagesD.put("Kids", kids);
            pagesD.put("Count", (long) specs.size());
            Pdf.Indirect pagesI = new Pdf.Indirect(pagesD);
            for (PageSpec s : specs) {
                PdfReader.Page p = s.doc.pages.get(s.index);
                Pdf.Dict d = new Pdf.Dict(p.dict);
                d.remove("Parent");
                for (String k : PdfReader.INHERITED) if (!d.containsKey(k) && p.inherited.containsKey(k)) d.put(k, p.inherited.get(k));
                if (Pdf.rect(d.get("MediaBox")) == null) d.put("MediaBox", Pdf.list(0L, 0L, 612L, 792L));
                if (Pdf.dict(d.get("Resources")) == null) d.put("Resources", new Pdf.Dict());
                d.put("Parent", pagesI);
                int oldRot = norm(Pdf.intOf(d.get("Rotate"), 0));
                if (!s.overlays.isEmpty()) stamp(d, oldRot, s.overlays);
                int rot = norm(oldRot + s.rotate);
                if (rot == 0) d.remove("Rotate");
                else d.put("Rotate", (long) rot);
                Pdf.Indirect pi = new Pdf.Indirect(d);
                kids.add(pi);
                if (p.ref != null) w.alias(p.ref, pi);
            }
            Pdf.Dict cat = new Pdf.Dict();
            cat.put("Type", Pdf.name("Catalog"));
            cat.put("Pages", pagesI);
            Pdf.Dict info = new Pdf.Dict();
            info.put("Producer", new Pdf.Str("Pagecraft".getBytes(StandardCharsets.ISO_8859_1)));
            w.finish(new Pdf.Indirect(cat), info, id);
        }
    }

    static int norm(int r) {
        r = Math.round(r / 90f) * 90;
        return ((r % 360) + 360) % 360;
    }

    /** Page size as displayed (after its own rotation), in points: {width, height}. */
    public static double[] shownSize(PdfReader.Page p) {
        Pdf.Dict d = new Pdf.Dict(p.inherited);
        d.putAll(p.dict);
        double[] b = box(d);
        int rot = norm(Pdf.intOf(d.get("Rotate"), 0));
        double w = b[2] - b[0], h = b[3] - b[1];
        return rot % 180 == 0 ? new double[]{w, h} : new double[]{h, w};
    }

    /** Visible page area: CropBox clipped to MediaBox. */
    static double[] box(Pdf.Dict d) {
        double[] mb = Pdf.rect(d.get("MediaBox"));
        if (mb == null) mb = new double[]{0, 0, 612, 792};
        double[] cb = Pdf.rect(d.get("CropBox"));
        if (cb == null) return mb;
        double[] r = {Math.max(mb[0], cb[0]), Math.max(mb[1], cb[1]), Math.min(mb[2], cb[2]), Math.min(mb[3], cb[3])};
        return r[2] - r[0] < 1 || r[3] - r[1] < 1 ? mb : r;
    }

    /** Maps a point given as fractions of the displayed page (top-left origin) to PDF page space. */
    static double[] map(double[] b, int rot, double u, double v) {
        double W = b[2] - b[0], H = b[3] - b[1];
        switch (rot) {
            case 90: return new double[]{b[0] + v * W, b[1] + u * H};
            case 180: return new double[]{b[2] - u * W, b[1] + v * H};
            case 270: return new double[]{b[2] - v * W, b[3] - u * H};
            default: return new double[]{b[0] + u * W, b[3] - v * H};
        }
    }

    private static void stamp(Pdf.Dict d, int rot, List<Overlay> overlays) {
        Pdf.Dict res = new Pdf.Dict(Pdf.dict(d.get("Resources")));
        Pdf.Dict xo0 = Pdf.dict(res.get("XObject"));
        Pdf.Dict xo = xo0 == null ? new Pdf.Dict() : new Pdf.Dict(xo0);
        double[] b = box(d);
        StringBuilder cs = new StringBuilder("Q\n");
        int n = 0;
        for (Overlay o : overlays) {
            String nm;
            do { nm = "PcImg" + (n++); } while (xo.containsKey(nm));
            xo.put(nm, o.image);
            double[] bl = map(b, rot, o.x, o.y + o.h), br = map(b, rot, o.x + o.w, o.y + o.h), tl = map(b, rot, o.x, o.y);
            cs.append("q ")
                    .append(PdfWriter.num(br[0] - bl[0])).append(' ').append(PdfWriter.num(br[1] - bl[1])).append(' ')
                    .append(PdfWriter.num(tl[0] - bl[0])).append(' ').append(PdfWriter.num(tl[1] - bl[1])).append(' ')
                    .append(PdfWriter.num(bl[0])).append(' ').append(PdfWriter.num(bl[1]))
                    .append(" cm /").append(nm).append(" Do Q\n");
        }
        res.put("XObject", xo);
        d.put("Resources", res);
        List<Object> contents = new ArrayList<>();
        contents.add(new Pdf.Indirect(stream("q\n")));
        Object c = d.get("Contents");
        Object rc = c instanceof Pdf.Ref ? Pdf.resolve(c) : c;
        if (rc instanceof List) contents.addAll((List<?>) rc);
        else if (c != null) contents.add(c);
        contents.add(new Pdf.Indirect(stream(cs.toString())));
        d.put("Contents", contents);
    }

    private static Pdf.Stream stream(String s) {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        Pdf.Dict d = new Pdf.Dict();
        d.put("Length", (long) b.length);
        return new Pdf.Stream(d, b);
    }

    /** Image object from ARGB pixels (transparent parts stay see-through). */
    public static Pdf.Indirect image(int[] argb, int w, int h) {
        byte[] rgb = new byte[w * h * 3], a = new byte[w * h];
        boolean alpha = false;
        for (int i = 0; i < w * h; i++) {
            int c = argb[i];
            rgb[i * 3] = (byte) (c >> 16);
            rgb[i * 3 + 1] = (byte) (c >> 8);
            rgb[i * 3 + 2] = (byte) c;
            a[i] = (byte) (c >>> 24);
            if ((c >>> 24) != 255) alpha = true;
        }
        Pdf.Dict d = imageDict(w, h, "DeviceRGB");
        if (alpha) d.put("SMask", new Pdf.Indirect(new Pdf.Stream(imageDict(w, h, "DeviceGray"), Pdf.deflate(a))));
        return new Pdf.Indirect(new Pdf.Stream(d, Pdf.deflate(rgb)));
    }

    private static Pdf.Dict imageDict(int w, int h, String cs) {
        Pdf.Dict d = new Pdf.Dict();
        d.put("Type", Pdf.name("XObject"));
        d.put("Subtype", Pdf.name("Image"));
        d.put("Width", (long) w);
        d.put("Height", (long) h);
        d.put("ColorSpace", Pdf.name(cs));
        d.put("BitsPerComponent", 8L);
        d.put("Filter", Pdf.name("FlateDecode"));
        return d;
    }
}
