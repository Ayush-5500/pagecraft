package app.pagecraft.pdf;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Builds a new PDF from pages of other PDFs, keeping text and quality (no re-rendering). */
public final class PdfOps {
    private PdfOps() {}

    /** One output page: a page of a source document, extra rotation and things stamped on it. */
    public static final class PageSpec {
        public final PdfReader doc;
        public final int index;
        public int rotate;
        public final List<Overlay> overlays = new ArrayList<>();
        /** Draws comments, highlights and form values into the page itself; the ones numbered in leaveOut are dropped. */
        public boolean flatten;
        public final Set<Integer> leaveOut = new HashSet<>();
        /** Drops what the page lists but does not use: pages often share one list, which would carry along what was blacked out on another page. */
        public boolean onlyUsed;
        private final PdfReader.Page page;

        public PageSpec(PdfReader doc, int index) {
            this.doc = doc;
            this.index = index;
            page = doc.pages.get(index);
        }

        /** An empty page of this size in points. */
        public PageSpec(double w, double h) {
            doc = null;
            index = 0;
            Pdf.Dict d = new Pdf.Dict();
            d.put("Type", Pdf.name("Page"));
            d.put("MediaBox", Pdf.list(0L, 0L, w, h));
            page = new PdfReader.Page(null, d, new Pdf.Dict());
        }
    }

    /** An image, or a whole page of another PDF, placed on a page. x, y, w, h are fractions of the page as shown (top-left origin). */
    public static final class Overlay {
        public final Pdf.Indirect image;
        public final double x, y, w, h;
        private double[] toUnit; // maps the thing's own measurements to a 1 x 1 square; null for an image, which is one already

        public Overlay(Pdf.Indirect image, double x, double y, double w, double h) {
            this.image = image; this.x = x; this.y = y; this.w = w; this.h = h;
        }

        /** A page as it is shown, with its text kept as text. */
        public Overlay(PdfReader.Page p, double x, double y, double w, double h) throws IOException {
            this(form(p), x, y, w, h);
            Pdf.Dict d = whole(p);
            double[] b = box(d);
            double W = b[2] - b[0], H = b[3] - b[1];
            switch (norm(Pdf.intOf(d.get("Rotate"), 0))) {
                case 90: toUnit = new double[] {0, -1 / W, 1 / H, 0, -b[1] / H, 1 + b[0] / W}; break;
                case 180: toUnit = new double[] {-1 / W, 0, 0, -1 / H, b[2] / W, 1 + b[1] / H}; break;
                case 270: toUnit = new double[] {0, 1 / W, -1 / H, 0, b[3] / H, 1 - b[2] / W}; break;
                default: toUnit = new double[] {1 / W, 0, 0, 1 / H, -b[0] / W, -b[1] / H};
            }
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
                PdfReader.Page p = s.page;
                Pdf.Dict d = new Pdf.Dict(p.dict);
                d.remove("Parent");
                for (String k : PdfReader.INHERITED) if (!d.containsKey(k) && p.inherited.containsKey(k)) d.put(k, p.inherited.get(k));
                if (Pdf.rect(d.get("MediaBox")) == null) d.put("MediaBox", Pdf.list(0L, 0L, 612L, 792L));
                if (Pdf.dict(d.get("Resources")) == null) d.put("Resources", new Pdf.Dict());
                d.put("Parent", pagesI);
                int oldRot = norm(Pdf.intOf(d.get("Rotate"), 0));
                if (s.onlyUsed) {
                    d.put("Resources", used(d.get("Resources"), contents(d), 0));
                    for (String k : new String[]{"Metadata", "PieceInfo", "B", "AA", "Thumb"}) d.remove(k);
                }
                if (s.flatten) flatten(d, s.leaveOut);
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
        Pdf.Dict d = whole(p);
        double[] b = box(d);
        int rot = norm(Pdf.intOf(d.get("Rotate"), 0));
        double w = b[2] - b[0], h = b[3] - b[1];
        return rot % 180 == 0 ? new double[]{w, h} : new double[]{h, w};
    }

    private static Pdf.Dict whole(PdfReader.Page p) {
        Pdf.Dict d = new Pdf.Dict(p.inherited);
        d.putAll(p.dict);
        return d;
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

    /** The other way round: a point in PDF page space as fractions of the displayed page. */
    static double[] unmap(double[] b, int rot, double x, double y) {
        double W = b[2] - b[0], H = b[3] - b[1];
        switch (rot) {
            case 90: return new double[]{(y - b[1]) / H, (x - b[0]) / W};
            case 180: return new double[]{(b[2] - x) / W, (y - b[1]) / H};
            case 270: return new double[]{(b[3] - y) / H, (b[2] - x) / W};
            default: return new double[]{(x - b[0]) / W, (b[3] - y) / H};
        }
    }

    private static void stamp(Pdf.Dict d, int rot, List<Overlay> overlays) {
        double[] b = box(d);
        List<Object> things = new ArrayList<>();
        List<double[]> places = new ArrayList<>();
        for (Overlay o : overlays) {
            double[] bl = map(b, rot, o.x, o.y + o.h), br = map(b, rot, o.x + o.w, o.y + o.h), tl = map(b, rot, o.x, o.y);
            double[] at = {br[0] - bl[0], br[1] - bl[1], tl[0] - bl[0], tl[1] - bl[1], bl[0], bl[1]};
            things.add(o.image);
            places.add(o.toUnit == null ? at : PdfText.times(o.toUnit, at));
        }
        draw(d, things, places);
    }

    /** Adds things (image or form objects) on top of a page, each with its own placement matrix. */
    private static void draw(Pdf.Dict d, List<Object> things, List<double[]> places) {
        Pdf.Dict res = new Pdf.Dict(Pdf.dict(d.get("Resources")));
        Pdf.Dict xo0 = Pdf.dict(res.get("XObject"));
        Pdf.Dict xo = xo0 == null ? new Pdf.Dict() : new Pdf.Dict(xo0);
        StringBuilder cs = new StringBuilder("Q\n");
        int n = 0;
        for (int k = 0; k < things.size(); k++) {
            String nm;
            do { nm = "PcImg" + (n++); } while (xo.containsKey(nm));
            xo.put(nm, things.get(k));
            cs.append("q ");
            for (double v : places.get(k)) cs.append(PdfWriter.num(v)).append(' ');
            cs.append("cm /").append(nm).append(" Do Q\n");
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

    private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("/([^\\s/<>\\[\\](){}%]+)");

    /** A copy of a resource list with only the things these drawing instructions name. */
    private static Pdf.Dict used(Object res, byte[] content, int depth) throws IOException {
        if (depth > 12) throw new IOException("This page is nested too deeply");
        Pdf.Dict from = Pdf.dict(res), out = new Pdf.Dict();
        if (from == null) return out;
        Set<String> names = new HashSet<>();
        names(content, names);
        Pdf.Dict xo = Pdf.dict(from.get("XObject"));
        for (int size = -1; xo != null && size != names.size(); ) { // a form without a list of its own uses the page's
            size = names.size();
            for (String k : new ArrayList<>(names)) {
                Object v = Pdf.resolve(xo.get(k));
                if (v instanceof Pdf.Stream && "Form".equals(((Pdf.Stream) v).dict.name("Subtype")) && Pdf.dict(((Pdf.Stream) v).dict.get("Resources")) == null)
                    names(Pdf.decode((Pdf.Stream) v), names);
            }
        }
        for (java.util.Map.Entry<String, Object> e : from.entrySet()) {
            Pdf.Dict group = Pdf.dict(e.getValue());
            if (group == null) { out.put(e.getKey(), e.getValue()); continue; }
            Pdf.Dict keep = new Pdf.Dict();
            for (String k : group.keySet()) {
                if (!names.contains(k)) continue;
                Object v = Pdf.resolve(group.get(k));
                Pdf.Stream s = v instanceof Pdf.Stream ? (Pdf.Stream) v : null;
                if (s == null || Pdf.dict(s.dict.get("Resources")) == null) { keep.put(k, group.get(k)); continue; }
                Pdf.Dict d = new Pdf.Dict(s.dict);
                d.put("Resources", used(d.get("Resources"), Pdf.decode(s), depth + 1));
                keep.put(k, new Pdf.Indirect(new Pdf.Stream(d, s.data)));
            }
            out.put(e.getKey(), keep);
        }
        return out;
    }

    private static void names(byte[] content, Set<String> into) {
        java.util.regex.Matcher m = NAME.matcher(new String(content, StandardCharsets.ISO_8859_1));
        while (m.find()) {
            String n = m.group(1);
            for (int i = n.indexOf('#'); i >= 0 && i + 2 < n.length(); i = n.indexOf('#', i + 1))
                if (n.substring(i + 1, i + 3).matches("[0-9A-Fa-f]{2}")) n = n.substring(0, i) + (char) Integer.parseInt(n.substring(i + 1, i + 3), 16) + n.substring(i + 3);
            into.add(n);
        }
    }

    /** A page turned into one drawable object. */
    private static Pdf.Indirect form(PdfReader.Page p) throws IOException {
        Pdf.Dict page = whole(p), d = new Pdf.Dict();
        double[] b = box(page);
        d.put("Type", Pdf.name("XObject"));
        d.put("Subtype", Pdf.name("Form"));
        d.put("BBox", Pdf.list(b[0], b[1], b[2], b[3]));
        d.put("Resources", Pdf.dict(page.get("Resources")) == null ? new Pdf.Dict() : page.get("Resources"));
        d.put("Filter", Pdf.name("FlateDecode"));
        return new Pdf.Indirect(new Pdf.Stream(d, Pdf.deflate(contents(page))));
    }

    /** A page's drawing instructions, unpacked and joined. */
    static byte[] contents(Pdf.Dict page) throws IOException {
        Object c = Pdf.resolve(page.get("Contents"));
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (Object part : c instanceof List ? (List<?>) c : java.util.Collections.singletonList(c)) {
            Object s = Pdf.resolve(part);
            if (!(s instanceof Pdf.Stream)) continue;
            byte[] x = Pdf.decode((Pdf.Stream) s);
            all.write(x, 0, x.length);
            all.write('\n');
        }
        return all.toByteArray();
    }

    /** True when some page has comments, highlights or form values, which the phone's own PDF drawing leaves out. */
    public static boolean hasNotes(PdfReader r) {
        for (PdfReader.Page p : r.pages) {
            Object l = Pdf.resolve(p.dict.get("Annots"));
            if (l instanceof List) for (Object a : (List<?>) l) {
                Pdf.Dict d = Pdf.dict(a);
                if (d != null && !"Link".equals(d.name("Subtype")) && look(d) != null) return true;
            }
        }
        return false;
    }

    /** The picture of itself that a comment or form field carries, or null. */
    private static Object look(Pdf.Dict annot) {
        Pdf.Dict ap = Pdf.dict(annot.get("AP"));
        Object n = ap == null ? null : ap.get("N"), v = Pdf.resolve(n);
        if (v instanceof Pdf.Dict) {
            String state = annot.name("AS");
            n = state == null ? null : ((Pdf.Dict) v).get(state);
            v = Pdf.resolve(n);
        }
        return v instanceof Pdf.Stream ? n : null;
    }

    private static void flatten(Pdf.Dict page, Set<Integer> leaveOut) {
        Object l = Pdf.resolve(page.get("Annots"));
        if (!(l instanceof List)) return;
        List<Object> keep = new ArrayList<>(), things = new ArrayList<>();
        List<double[]> places = new ArrayList<>();
        int k = -1;
        for (Object a : (List<?>) l) {
            k++;
            Pdf.Dict d = Pdf.dict(a);
            if (d == null || leaveOut.contains(k)) continue;
            Object n = "Link".equals(d.name("Subtype")) ? null : look(d);
            if (n == null) { // a link, or something with no picture to draw
                if (!"Widget".equals(d.name("Subtype"))) keep.add(a);
                continue;
            }
            if ((Pdf.intOf(d.get("F"), 0) & (2 | 32)) != 0 || "Popup".equals(d.name("Subtype"))) continue; // hidden
            Pdf.Dict f = Pdf.dict(n);
            double[] box = Pdf.rect(f.get("BBox")), rect = Pdf.rect(d.get("Rect"));
            if (box == null || rect == null) continue;
            double[] m = {1, 0, 0, 1, 0, 0};
            Object mo = Pdf.resolve(f.get("Matrix"));
            if (mo instanceof List && ((List<?>) mo).size() >= 6)
                for (int i = 0; i < 6; i++) {
                    Object v = Pdf.resolve(((List<?>) mo).get(i));
                    if (v instanceof Number) m[i] = ((Number) v).doubleValue();
                }
            double x0 = 1e9, y0 = 1e9, x1 = -1e9, y1 = -1e9;
            for (int i = 0; i < 4; i++) {
                double x = box[(i & 1) * 2], y = box[(i >> 1) * 2 + 1];
                double tx = m[0] * x + m[2] * y + m[4], ty = m[1] * x + m[3] * y + m[5];
                x0 = Math.min(x0, tx); x1 = Math.max(x1, tx); y0 = Math.min(y0, ty); y1 = Math.max(y1, ty);
            }
            if (x1 - x0 < 1e-6 || y1 - y0 < 1e-6) continue;
            double sx = (rect[2] - rect[0]) / (x1 - x0), sy = (rect[3] - rect[1]) / (y1 - y0);
            things.add(n);
            places.add(new double[] {sx, 0, 0, sy, rect[0] - x0 * sx, rect[1] - y0 * sy});
        }
        if (!things.isEmpty()) draw(page, things, places);
        if (keep.isEmpty()) page.remove("Annots");
        else page.put("Annots", keep);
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
