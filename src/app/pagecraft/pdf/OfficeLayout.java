package app.pagecraft.pdf;

import static app.pagecraft.pdf.Office.attr;
import static app.pagecraft.pdf.Office.big;
import static app.pagecraft.pdf.Office.child;
import static app.pagecraft.pdf.Office.find;
import static app.pagecraft.pdf.Office.first;
import static app.pagecraft.pdf.Office.name;
import static app.pagecraft.pdf.Office.next;
import static app.pagecraft.pdf.Office.number;
import static app.pagecraft.pdf.Office.path;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * What a Word or PowerPoint file looks like: pages, slides, text with its sizes and colours, boxes, tables, pictures.
 * All lengths are in points. Drawing it is done by OfficeDraw, which needs Android; this class does not.
 * shortcut: charts, footnotes, text columns, WordArt and text flowing around pictures are not laid out.
 */
public final class OfficeLayout {
    // ---------------- the model ----------------

    public static final class Run {
        public String text = "";
        public float size = 18, shift;
        public int color = 0xFF000000, highlight;
        public boolean b, i, u, strike, caps, hidden;
        public String font = "";
        public int vert; // 1 superscript, -1 subscript
        public Pic pic;  // a picture sitting in the line, picW x picH
        public float picW, picH;
        public char field; // 'p' page number, 'n' number of pages
    }

    public static final class Para {
        public final List<Run> runs = new ArrayList<>();
        public int align; // 0 left, 1 centre, 2 right, 3 justified
        public float left, right, first, before, after;
        public float line = 1;       // multiple of single spacing
        public float exact, atLeast; // fixed line height, or 0
        public String bullet = "";
        public Run mark = new Run(); // how the bullet and an empty line look
        public int shade;
        public Line top, bottom;
        public boolean pageBreak, keepNext;
        public final List<float[]> tabs = new ArrayList<>(); // {position, 0 left 1 centre 2 right}
        public final List<Box> floats = new ArrayList<>();
        public String style = "";
        public boolean contextual; // no space between it and a neighbour of the same style
        float beforePct, afterPct; // used while reading
    }

    public static final class Line {
        public float width = 0.75f;
        public int color = 0xFF000000;
        public boolean dashed, headArrow, tailArrow;
    }

    public static final class Pic {
        public byte[] data;
        public float cropL, cropT, cropR, cropB; // fractions cut from each side
    }

    public static final class Cell {
        public int col, span = 1, rows = 1;
        public boolean covered; // inside a merged cell above or to the left
        public int fill, anchor; // anchor: 0 top, 1 middle, 2 bottom
        public Line l, t, r, b;
        public float ml = 5.4f, mt, mr = 5.4f, mb;
        public final List<Object> blocks = new ArrayList<>(); // Para or Table
        boolean mergeDown;
    }

    public static final class Row {
        public final List<Cell> cells = new ArrayList<>();
        public float height;
        public boolean exact, header;
    }

    public static final class Table {
        public float[] cols = new float[0];
        public final List<Row> rows = new ArrayList<>();
        public float indent;
        public int align;
    }

    public static final class Box {
        public float x, y, w, h, rot;
        public boolean flipH, flipV;
        public String geom = "rect";
        public float adj = -1;
        public List<float[]> custom; // {0 move,1 line,2 cubic,3 quad,4 close, x,y...} in 0..1
        public int fill;
        public int[] gradient;
        public float[] stops;
        public float angle;
        public Pic pic;
        public Line line;
        public final List<Object> blocks = new ArrayList<>(); // text: Para or Table
        public float li = 7.2f, ti = 3.6f, ri = 7.2f, bi = 3.6f;
        public int anchor, vert;
        public boolean wrap = true, autofit;
        public float fontScale = 1, lineCut;
        public Table table;
        // floating things in a Word page
        public String hRel = "column", vRel = "paragraph", hAlign = "", vAlign = "";
        public boolean behind, takesSpace;
    }

    public static final class Slide {
        public int background = 0xFFFFFFFF;
        public int[] gradient;
        public float[] stops;
        public float angle;
        public Pic picture;
        public final List<Box> boxes = new ArrayList<>();
    }

    public static final class Section {
        public float width = 595.3f, height = 841.9f, left = 72, top = 72, right = 72, bottom = 72, headerAt = 36, footerAt = 36;
        public boolean continuous, titlePage;
        public final List<Object> blocks = new ArrayList<>(), header = new ArrayList<>(), footer = new ArrayList<>(),
                firstHeader = new ArrayList<>(), firstFooter = new ArrayList<>();
    }

    public static final class Doc {
        public boolean slides;
        public float width, height; // of a slide
        public final List<Slide> pages = new ArrayList<>();
        public final List<Section> sections = new ArrayList<>();
        public int skipped;
    }

    // ---------------- reading ----------------

    public static Doc read(File f) throws IOException {
        boolean word = Office.isWord(f);
        int[] lost = {0};
        File use = Office.modern(f, true, lost);
        try (ZipFile z = new ZipFile(use)) {
            OfficeLayout l = new OfficeLayout(new Office.Reader(z));
            l.doc.slides = !word;
            if (word) l.word(); else l.deck();
            l.doc.skipped += lost[0];
            return l.doc;
        } catch (RuntimeException | StackOverflowError e) {
            throw new IOException("This file is damaged and couldn't be read");
        } finally {
            if (use != f) use.delete();
        }
    }

    private final Office.Reader rd;
    private final Doc doc = new Doc();
    private final Map<String, Element> parts = new HashMap<>();
    private final Map<String, byte[]> media = new HashMap<>();
    private Map<String, String[]> rels = new HashMap<>(); // of the part being read
    private final Map<String, Integer> theme = new HashMap<>();
    private Map<String, String> clrMap = new HashMap<>();
    private String majorFont = "", minorFont = "";

    private OfficeLayout(Office.Reader rd) { this.rd = rd; }

    private Element part(String name) throws IOException {
        if (!parts.containsKey(name)) parts.put(name, rd.xmlPart(name));
        return parts.get(name);
    }

    private static String target(Map<String, String[]> m, String type) {
        for (String[] r : m.values()) if (r[1].endsWith("/" + type)) return r[0];
        return "";
    }

    private Pic pic(Element blipFill) throws IOException {
        Element blip = find(blipFill, "blip");
        String[] rel = rels.get(attr(blip, "embed", true));
        if (rel == null) return null;
        if (!rel[0].toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g|gif|bmp|webp)")) { doc.skipped++; return null; }
        Pic p = new Pic();
        p.data = media.get(rel[0]);
        if (p.data == null) {
            p.data = rd.bytes(rel[0]);
            if (p.data == null) return null;
            media.put(rel[0], p.data);
        }
        Element crop = child(blipFill, "srcRect");
        p.cropL = pct(attr(crop, "l"), 0);
        p.cropT = pct(attr(crop, "t"), 0);
        p.cropR = pct(attr(crop, "r"), 0);
        p.cropB = pct(attr(crop, "b"), 0);
        return p;
    }

    private static float emu(String s) { return big(s) / 12700f; }

    private static float twips(String s, float fallback) { return s.isEmpty() ? fallback : decimal(s, fallback * 20) / 20; }

    private static float pct(String s, float fallback) { return s.isEmpty() ? fallback : decimal(s, fallback * 100000) / 100000; }

    private static float decimal(String s, float fallback) {
        try { return Float.parseFloat(s.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    private static boolean yes(String v) { return !v.equals("0") && !v.equals("false") && !v.equals("none") && !v.equals("off"); }

    // ---------------- colours ----------------

    private static Integer hex(String s) {
        if (s.length() != 6) return null;
        try { return 0xFF000000 | Integer.parseInt(s, 16); } catch (NumberFormatException e) { return null; }
    }

    private void readTheme(String name) throws IOException {
        Element t = part(name);
        Element scheme = find(t, "clrScheme");
        for (Element c = first(scheme); c != null; c = next(c)) {
            Element v = first(c);
            Integer rgb = v == null ? null : hex(attr(v, name(v).equals("sysClr") ? "lastClr" : "val"));
            if (rgb != null) theme.put(name(c), rgb);
        }
        majorFont = attr(path(find(t, "fontScheme"), "majorFont", "latin"), "typeface");
        minorFont = attr(path(find(t, "fontScheme"), "minorFont", "latin"), "typeface");
    }

    /** The colour inside e (a fill, a line, a colour list), or 0 when there is none. */
    private int colour(Element e, int placeholder) {
        for (Element c = first(e); c != null; c = next(c)) {
            Integer v = null;
            String val = attr(c, "val");
            switch (name(c)) {
                case "srgbClr": v = hex(val); break;
                case "sysClr": v = hex(attr(c, "lastClr")); break;
                case "prstClr": v = val.equals("white") ? 0xFFFFFFFF : val.equals("red") ? 0xFFFF0000 : 0xFF000000; break;
                case "scrgbClr":
                    v = 0xFF000000 | (int) (255 * pct(attr(c, "r"), 0)) << 16 | (int) (255 * pct(attr(c, "g"), 0)) << 8 | (int) (255 * pct(attr(c, "b"), 0));
                    break;
                case "schemeClr": {
                    if (val.equals("phClr")) { v = placeholder == 0 ? null : placeholder; break; }
                    String key = clrMap.containsKey(val) ? clrMap.get(val) : val;
                    v = theme.get(key);
                    if (v == null) v = key.startsWith("lt") || key.startsWith("bg") ? 0xFFFFFFFF : 0xFF000000;
                    break;
                }
                default: continue;
            }
            return v == null ? 0 : changed(v, c);
        }
        return 0;
    }

    /** lumMod, lumOff, tint, shade and alpha applied to a colour. */
    static int changed(int argb, Element c) {
        float a = (argb >>> 24) / 255f, r = (argb >> 16 & 255) / 255f, g = (argb >> 8 & 255) / 255f, b = (argb & 255) / 255f;
        for (Element m = first(c); m != null; m = next(m)) {
            float v = pct(attr(m, "val"), 1);
            switch (name(m)) {
                case "alpha": a = v; break;
                case "shade": r *= v; g *= v; b *= v; break;
                case "tint": r = 1 - (1 - r) * v; g = 1 - (1 - g) * v; b = 1 - (1 - b) * v; break;
                case "lumMod": case "lumOff": {
                    float hi = Math.max(r, Math.max(g, b)), lo = Math.min(r, Math.min(g, b)), l = (hi + lo) / 2;
                    float nl = Math.max(0, Math.min(1, name(m).equals("lumMod") ? l * v : l + v));
                    // keep hue and saturation: scale the distance from grey to suit the new lightness
                    float k = l <= 0 || l >= 1 ? 0 : (1 - Math.abs(2 * nl - 1)) / (1 - Math.abs(2 * l - 1));
                    r = nl + (r - l) * k; g = nl + (g - l) * k; b = nl + (b - l) * k;
                    break;
                }
                default: break;
            }
        }
        return byteOf(a) << 24 | byteOf(r) << 16 | byteOf(g) << 8 | byteOf(b);
    }

    private static int byteOf(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }

    // ---------------- shapes, shared by both kinds of file ----------------

    /** Fill, outline and geometry from a shape's properties and, failing those, its style. */
    private void look(Box box, Element spPr, Element style) throws IOException {
        Element geom = child(spPr, "prstGeom");
        if (geom != null) {
            box.geom = attr(geom, "prst");
            String f = attr(find(geom, "gd"), "fmla");
            if (f.startsWith("val ")) box.adj = decimal(f.substring(4), -100000) / 100000;
        }
        Element cust = child(spPr, "custGeom");
        if (cust != null) custom(box, cust);

        Element ref = child(style, "fillRef");
        int styled = number(attr(ref, "idx"), 0) > 0 ? colour(ref, 0) : 0;
        if (child(spPr, "noFill") != null) box.fill = 0;
        else if (child(spPr, "solidFill") != null) box.fill = colour(child(spPr, "solidFill"), styled);
        else if (child(spPr, "gradFill") != null) gradient(box, null, child(spPr, "gradFill"), styled);
        else if (child(spPr, "blipFill") != null) box.pic = pic(child(spPr, "blipFill"));
        else box.fill = styled;

        ref = child(style, "lnRef");
        int idx = number(attr(ref, "idx"), 0), lineColour = idx > 0 ? colour(ref, 0) : 0;
        float width = 0.75f * Math.max(1, idx);
        Element ln = child(spPr, "ln");
        if (ln != null) {
            if (child(ln, "noFill") != null) lineColour = 0;
            else if (child(ln, "solidFill") != null) lineColour = colour(child(ln, "solidFill"), lineColour);
            if (!attr(ln, "w").isEmpty()) width = emu(attr(ln, "w"));
        }
        if (lineColour != 0) {
            box.line = new Line();
            box.line.color = lineColour;
            box.line.width = width;
            String dash = attr(child(ln, "prstDash"), "val");
            box.line.dashed = !dash.isEmpty() && !dash.equals("solid");
            box.line.headArrow = !attr(child(ln, "headEnd"), "type").isEmpty() && !attr(child(ln, "headEnd"), "type").equals("none");
            box.line.tailArrow = !attr(child(ln, "tailEnd"), "type").isEmpty() && !attr(child(ln, "tailEnd"), "type").equals("none");
        }
    }

    private void gradient(Box box, Slide slide, Element grad, int placeholder) {
        List<float[]> at = new ArrayList<>();
        List<Integer> colours = new ArrayList<>();
        for (Element gs = first(child(grad, "gsLst")); gs != null; gs = next(gs)) {
            int c = colour(gs, placeholder);
            int k = 0;
            float pos = pct(attr(gs, "pos"), 0);
            while (k < at.size() && at.get(k)[0] <= pos) k++;
            at.add(k, new float[] {pos});
            colours.add(k, c);
        }
        if (colours.isEmpty()) return;
        int[] c = new int[Math.max(2, colours.size())];
        float[] p = new float[c.length];
        for (int k = 0; k < c.length; k++) {
            c[k] = colours.get(Math.min(k, colours.size() - 1));
            p[k] = k < at.size() ? at.get(k)[0] : 1;
        }
        float angle = decimal(attr(child(grad, "lin"), "ang"), 5400000) / 60000;
        if (box != null) { box.gradient = c; box.stops = p; box.angle = angle; box.fill = c[0]; }
        else { slide.gradient = c; slide.stops = p; slide.angle = angle; slide.background = c[0]; }
    }

    private static void custom(Box box, Element cust) {
        box.custom = new ArrayList<>();
        box.geom = "custom";
        for (Element p = first(child(cust, "pathLst")); p != null; p = next(p)) {
            float w = decimal(attr(p, "w"), 0), h = decimal(attr(p, "h"), 0);
            if (w <= 0) w = box.w * 12700;
            if (h <= 0) h = box.h * 12700;
            if (w <= 0) w = 1;
            if (h <= 0) h = 1;
            for (Element s = first(p); s != null; s = next(s)) {
                int kind = name(s).equals("moveTo") ? 0 : name(s).equals("lnTo") ? 1 : name(s).equals("cubicBezTo") ? 2
                        : name(s).equals("quadBezTo") ? 3 : name(s).equals("close") ? 4 : -1;
                if (kind < 0) continue; // shortcut: arcs inside hand-drawn shapes are left out
                List<Float> v = new ArrayList<>();
                v.add((float) kind);
                for (Element pt = first(s); pt != null; pt = next(pt)) {
                    v.add(decimal(attr(pt, "x"), 0) / w);
                    v.add(decimal(attr(pt, "y"), 0) / h);
                }
                if (v.size() < new int[] {3, 3, 7, 5, 1}[kind]) continue;
                float[] a = new float[v.size()];
                for (int k = 0; k < a.length; k++) a[k] = v.get(k);
                box.custom.add(a);
            }
        }
    }

    /** Where a group puts its children: x' = x * sx + dx. */
    private static final class Move {
        float sx = 1, sy = 1, dx, dy;

        void apply(Box b) {
            b.x = b.x * sx + dx;
            b.y = b.y * sy + dy;
            b.w *= sx;
            b.h *= sy;
        }

        Move inside(Element xfrm) {
            Element off = child(xfrm, "off"), ext = child(xfrm, "ext"), chOff = child(xfrm, "chOff"), chExt = child(xfrm, "chExt");
            Move m = new Move();
            float cw = emu(attr(chExt, "cx")), ch = emu(attr(chExt, "cy"));
            float gx = cw > 0 ? emu(attr(ext, "cx")) / cw : 1, gy = ch > 0 ? emu(attr(ext, "cy")) / ch : 1;
            m.sx = sx * gx;
            m.sy = sy * gy;
            m.dx = sx * (emu(attr(off, "x")) - emu(attr(chOff, "x")) * gx) + dx;
            m.dy = sy * (emu(attr(off, "y")) - emu(attr(chOff, "y")) * gy) + dy;
            return m;
        }
    }

    private static boolean place(Box box, Element xfrm) {
        Element off = child(xfrm, "off"), ext = child(xfrm, "ext");
        if (ext == null) return false;
        box.x = emu(attr(off, "x"));
        box.y = emu(attr(off, "y"));
        box.w = emu(attr(ext, "cx"));
        box.h = emu(attr(ext, "cy"));
        box.rot = decimal(attr(xfrm, "rot"), 0) / 60000;
        box.flipH = attr(xfrm, "flipH").equals("1");
        box.flipV = attr(xfrm, "flipV").equals("1");
        return true;
    }

    private static void insets(Box box, Element bodyPr) {
        if (bodyPr == null) return;
        if (!attr(bodyPr, "lIns").isEmpty()) box.li = emu(attr(bodyPr, "lIns"));
        if (!attr(bodyPr, "tIns").isEmpty()) box.ti = emu(attr(bodyPr, "tIns"));
        if (!attr(bodyPr, "rIns").isEmpty()) box.ri = emu(attr(bodyPr, "rIns"));
        if (!attr(bodyPr, "bIns").isEmpty()) box.bi = emu(attr(bodyPr, "bIns"));
        String a = attr(bodyPr, "anchor");
        if (!a.isEmpty()) box.anchor = a.equals("ctr") ? 1 : a.equals("b") ? 2 : 0;
        String v = attr(bodyPr, "vert");
        if (!v.isEmpty()) box.vert = v.equals("vert270") ? 270 : v.startsWith("vert") || v.equals("eaVert") ? 90 : 0;
        if (!attr(bodyPr, "wrap").isEmpty()) box.wrap = !attr(bodyPr, "wrap").equals("none");
        Element fit = child(bodyPr, "normAutofit");
        if (fit != null) {
            box.autofit = true;
            box.fontScale = pct(attr(fit, "fontScale"), 1);
            box.lineCut = pct(attr(fit, "lnSpcReduction"), 0);
        }
        if (child(bodyPr, "spAutoFit") != null || child(bodyPr, "noAutofit") != null) box.autofit = false;
    }

    // ================ PowerPoint ================

    private Element defaults, txStyles;
    private int slideNo;

    private void deck() throws IOException {
        String main = Office.mainPart(rd);
        Map<String, String[]> own = rd.rels(main);
        Element root = part(main);
        Element size = child(root, "sldSz");
        doc.width = size == null ? 960 : emu(attr(size, "cx"));
        doc.height = size == null ? 540 : emu(attr(size, "cy"));
        if (doc.width < 1 || doc.height < 1) { doc.width = 960; doc.height = 540; }
        defaults = child(root, "defaultTextStyle");
        for (Element s = first(child(root, "sldIdLst")); s != null; s = next(s)) {
            String[] rel = own.get(attr(s, "id", true));
            if (rel == null) continue;
            slideNo++;
            Element slide = part(rel[0]);
            if ("0".equals(attr(slide, "show"))) continue; // hidden slides are left out, as PowerPoint does
            if (doc.pages.size() >= 500) throw new IOException("This presentation has too many slides to convert on a phone");
            slide(rel[0], slide);
        }
    }

    private void slide(String name, Element slide) throws IOException {
        Map<String, String[]> sRels = rd.rels(name);
        String layoutName = target(sRels, "slideLayout");
        Map<String, String[]> lRels = rd.rels(layoutName);
        String masterName = target(lRels, "slideMaster");
        Map<String, String[]> mRels = rd.rels(masterName);
        Element layout = part(layoutName), master = part(masterName);

        theme.clear();
        readTheme(target(mRels, "theme"));
        clrMap = new HashMap<>();
        Element map = child(master, "clrMap");
        Element over = path(slide, "clrMapOvr", "overrideClrMapping");
        if (over == null) over = path(layout, "clrMapOvr", "overrideClrMapping");
        for (Element m : new Element[] {map, over}) {
            if (m == null) continue;
            for (String k : new String[] {"bg1", "tx1", "bg2", "tx2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink"}) {
                String v = attr(m, k);
                if (!v.isEmpty()) clrMap.put(k, v);
            }
        }
        txStyles = child(master, "txStyles");

        Slide page = new Slide();
        doc.pages.add(page);
        for (Object[] from : new Object[][] {{slide, sRels}, {layout, lRels}, {master, mRels}}) {
            Element bg = path((Element) from[0], "cSld", "bg");
            if (bg == null) continue;
            @SuppressWarnings("unchecked") Map<String, String[]> r = (Map<String, String[]>) from[1];
            rels = r;
            background(page, bg);
            break;
        }

        List<Element> layoutHolders = new ArrayList<>(), masterHolders = new ArrayList<>();
        holders(path(layout, "cSld", "spTree"), layoutHolders);
        holders(path(master, "cSld", "spTree"), masterHolders);
        if (!"0".equals(attr(slide, "showMasterSp")) && !"0".equals(attr(layout, "showMasterSp"))) {
            rels = mRels;
            tree(page, path(master, "cSld", "spTree"), new Move(), null, null, true);
        }
        if (!"0".equals(attr(slide, "showMasterSp"))) {
            rels = lRels;
            tree(page, path(layout, "cSld", "spTree"), new Move(), null, null, true);
        }
        rels = sRels;
        tree(page, path(slide, "cSld", "spTree"), new Move(), layoutHolders, masterHolders, false);
    }

    private void background(Slide page, Element bg) throws IOException {
        Element pr = child(bg, "bgPr");
        if (pr == null) {
            int c = colour(child(bg, "bgRef"), 0);
            if (c != 0) page.background = c;
        } else if (child(pr, "solidFill") != null) {
            int c = colour(child(pr, "solidFill"), 0);
            if (c != 0) page.background = c;
        } else if (child(pr, "gradFill") != null) {
            gradient(null, page, child(pr, "gradFill"), 0);
        } else if (child(pr, "blipFill") != null) {
            page.picture = pic(child(pr, "blipFill"));
        }
    }

    private static Element ph(Element shape) {
        for (Element c = first(shape); c != null; c = next(c)) {
            if (name(c).startsWith("nv")) return path(c, "nvPr", "ph");
        }
        return null;
    }

    private static void holders(Element tree, List<Element> out) {
        for (Element e = first(tree); e != null; e = next(e)) {
            if (name(e).equals("grpSp")) holders(e, out);
            else if (ph(e) != null) out.add(e);
        }
    }

    private static String kind(String type) {
        if (type.equals("ctrTitle")) return "title";
        if (type.isEmpty() || type.equals("obj") || type.equals("subTitle") || type.equals("tbl") || type.equals("chart")
                || type.equals("pic") || type.equals("media") || type.equals("dgm") || type.equals("clipArt")) return "body";
        return type;
    }

    private static Element matching(List<Element> holders, String idx, String type) {
        if (holders == null) return null;
        if (!idx.isEmpty()) for (Element h : holders) if (idx.equals(attr(ph(h), "idx"))) return h;
        for (Element h : holders) if (kind(type).equals(kind(attr(ph(h), "type")))) return h;
        return null;
    }

    private void tree(Slide page, Element tree, Move move, List<Element> layoutHolders, List<Element> masterHolders, boolean decorationOnly)
            throws IOException {
        for (Element e = first(tree); e != null; e = next(e)) {
            switch (name(e)) {
                case "sp": case "cxnSp": case "pic": {
                    Element ph = ph(e);
                    if (ph != null && decorationOnly) break; // the empty "click to add" boxes are never printed
                    Box box = slideShape(e, ph, layoutHolders, masterHolders);
                    if (box != null) {
                        move.apply(box);
                        page.boxes.add(box);
                    }
                    break;
                }
                case "grpSp":
                    tree(page, e, move.inside(path(e, "grpSpPr", "xfrm")), layoutHolders, masterHolders, decorationOnly);
                    break;
                case "AlternateContent": {
                    Element choice = child(e, "Choice"), fall = child(e, "Fallback");
                    tree(page, fall != null ? fall : choice, move, layoutHolders, masterHolders, decorationOnly);
                    break;
                }
                case "graphicFrame": frame(page, e, move, layoutHolders, masterHolders); break;
                default: break;
            }
        }
    }

    private Box slideShape(Element e, Element ph, List<Element> layoutHolders, List<Element> masterHolders) throws IOException {
        Box box = new Box();
        Element spPr = child(e, "spPr"), style = child(e, "style"), body = child(e, "txBody");
        Element lay = null, mas = null;
        String type = attr(ph, "type");
        if (ph != null) {
            lay = matching(layoutHolders, attr(ph, "idx"), type);
            if (lay != null && type.isEmpty()) type = attr(ph(lay), "type");
            mas = matching(masterHolders, "", type);
        }
        Element xfrm = child(spPr, "xfrm");
        boolean placed = xfrm != null && place(box, xfrm);
        if (!placed) placed = place(box, path(lay, "spPr", "xfrm"));
        if (!placed) placed = place(box, path(mas, "spPr", "xfrm"));
        if (!placed) return null;
        // what the placeholder looks like comes from the master, then the layout, then the slide
        if (mas != null) look(box, child(mas, "spPr"), child(mas, "style"));
        if (lay != null) inherit(box, child(lay, "spPr"), child(lay, "style"));
        if (mas == null && lay == null) look(box, spPr, style);
        else inherit(box, spPr, style);
        if (name(e).equals("pic")) box.pic = pic(child(e, "blipFill"));

        for (Element from : new Element[] {path(mas, "txBody", "bodyPr"), path(lay, "txBody", "bodyPr"), child(body, "bodyPr")}) insets(box, from);
        if (body == null) return box;

        List<Element> levels = new ArrayList<>(); // text styles, weakest first
        int fontColour = 0;
        if (ph != null) {
            String k = kind(type);
            levels.add(child(txStyles, k.equals("title") ? "titleStyle" : k.equals("body") ? "bodyStyle" : "otherStyle"));
            levels.add(path(mas, "txBody", "lstStyle"));
            levels.add(path(lay, "txBody", "lstStyle"));
        } else {
            levels.add(defaults);
        }
        Element fontRef = child(style, "fontRef");
        if (fontRef != null) fontColour = colour(fontRef, 0);
        levels.add(child(body, "lstStyle"));
        String base = ph != null && kind(type).equals("title") || "major".equals(attr(fontRef, "idx")) ? majorFont : minorFont;
        paragraphs(body, levels, fontColour, base, box.blocks);
        return box;
    }

    /** Applies only what this layer actually sets, over what a weaker layer gave. */
    private void inherit(Box box, Element spPr, Element style) throws IOException {
        if (spPr == null && style == null) return;
        boolean fill = child(spPr, "noFill") != null || child(spPr, "solidFill") != null || child(spPr, "gradFill") != null
                || child(spPr, "blipFill") != null || child(style, "fillRef") != null;
        boolean line = child(spPr, "ln") != null || child(style, "lnRef") != null;
        Box own = new Box();
        own.w = box.w;
        own.h = box.h;
        look(own, spPr, style);
        if (child(spPr, "prstGeom") != null || child(spPr, "custGeom") != null) {
            box.geom = own.geom;
            box.adj = own.adj;
            box.custom = own.custom;
        }
        if (fill) {
            box.fill = own.fill;
            box.gradient = own.gradient;
            box.stops = own.stops;
            box.angle = own.angle;
            box.pic = own.pic;
        }
        if (line) box.line = own.line;
    }

    private void paragraphs(Element body, List<Element> levels, int fontColour, String baseFont, List<Object> out) throws IOException {
        Map<Integer, Integer> counts = new HashMap<>();
        for (Element p = first(body); p != null; p = next(p)) {
            if (!name(p).equals("p")) continue;
            Element pPr = child(p, "pPr");
            int level = Math.max(0, Math.min(8, number(attr(pPr, "lvl"), 0)));
            Para para = new Para();
            Run base = new Run();
            base.font = baseFont;
            base.color = theme.containsKey("dk1") ? mapped("tx1") : 0xFF000000;
            String[] bullet = {"", "", "1"}; // character, number format, start
            int[] bulletColour = new int[1];
            float[] bulletSize = {1};
            boolean first = true;
            for (Element list : levels) {
                Element lp = child(list, "lvl" + (level + 1) + "pPr");
                if (first && lp == null) lp = child(list, "defPPr");
                slidePara(para, lp, bullet, bulletColour, bulletSize);
                slideRun(base, child(lp, "defRPr"));
                if (first && fontColour != 0) base.color = fontColour;
                first = false;
            }
            slidePara(para, pPr, bullet, bulletColour, bulletSize);
            slideRun(base, child(pPr, "defRPr"));
            boolean text = false;
            for (Element r = first(p); r != null; r = next(r)) {
                boolean br = name(r).equals("br"), fld = name(r).equals("fld");
                if (!br && !fld && !name(r).equals("r")) continue;
                Run run = copy(base);
                slideRun(run, child(r, "rPr"));
                Element t = child(r, "t");
                run.text = br ? "\n" : t == null ? "" : t.getTextContent();
                if (fld && attr(r, "type").equals("slidenum")) run.text = String.valueOf(slideNo);
                if (run.text.isEmpty()) continue;
                text |= !br;
                para.runs.add(run);
            }
            Run mark = copy(para.runs.isEmpty() ? base : para.runs.get(0));
            if (para.runs.isEmpty()) slideRun(mark, child(p, "endParaRPr"));
            if (bulletColour[0] != 0) mark.color = bulletColour[0];
            mark.size *= bulletSize[0];
            mark.u = false;
            para.mark = mark;
            if (text && !bullet[1].isEmpty()) {
                int n = counts.containsKey(level) ? counts.get(level) + 1 : number(bullet[2], 1);
                counts.put(level, n);
                for (int l = level + 1; l < 9; l++) counts.remove(l);
                para.bullet = autoNumber(bullet[1], n);
            } else {
                if (text) for (int l = level; l < 9; l++) counts.remove(l);
                if (text) para.bullet = bullet[0];
            }
            float size = para.runs.isEmpty() ? mark.size : para.runs.get(0).size;
            if (para.beforePct > 0) para.before = para.beforePct * size * 1.2f;
            if (para.afterPct > 0) para.after = para.afterPct * size * 1.2f;
            out.add(para);
        }
    }

    private int mapped(String key) {
        Integer v = theme.get(clrMap.containsKey(key) ? clrMap.get(key) : key);
        return v == null ? 0xFF000000 : v;
    }

    private void slidePara(Para para, Element pr, String[] bullet, int[] bulletColour, float[] bulletSize) {
        if (pr == null) return;
        String a = attr(pr, "algn");
        if (!a.isEmpty()) para.align = a.equals("ctr") ? 1 : a.equals("r") ? 2 : a.startsWith("just") || a.equals("dist") ? 3 : 0;
        if (!attr(pr, "marL").isEmpty()) para.left = emu(attr(pr, "marL"));
        if (!attr(pr, "indent").isEmpty()) para.first = emu(attr(pr, "indent"));
        for (Element e = first(pr); e != null; e = next(e)) {
            Element pts = child(e, "spcPts"), pc = child(e, "spcPct");
            switch (name(e)) {
                case "lnSpc":
                    if (pc != null) { para.line = pct(attr(pc, "val"), 1); para.exact = 0; }
                    if (pts != null) para.exact = decimal(attr(pts, "val"), 0) / 100;
                    break;
                case "spcBef":
                    para.before = pts != null ? decimal(attr(pts, "val"), 0) / 100 : 0;
                    para.beforePct = pc != null ? pct(attr(pc, "val"), 0) : 0;
                    break;
                case "spcAft":
                    para.after = pts != null ? decimal(attr(pts, "val"), 0) / 100 : 0;
                    para.afterPct = pc != null ? pct(attr(pc, "val"), 0) : 0;
                    break;
                case "buNone": bullet[0] = ""; bullet[1] = ""; break;
                case "buChar": bullet[0] = bulletChar(attr(e, "char")); bullet[1] = ""; break;
                case "buAutoNum":
                    bullet[0] = "";
                    bullet[1] = attr(e, "type");
                    bullet[2] = attr(e, "startAt").isEmpty() ? "1" : attr(e, "startAt");
                    break;
                case "buBlip": bullet[0] = "•"; bullet[1] = ""; break;
                case "buClr": bulletColour[0] = colour(e, 0); break;
                case "buSzPct": bulletSize[0] = pct(attr(e, "val"), 1); break;
                default: break;
            }
        }
    }

    private void slideRun(Run run, Element pr) {
        if (pr == null) return;
        if (!attr(pr, "sz").isEmpty()) run.size = decimal(attr(pr, "sz"), 1800) / 100;
        if (!attr(pr, "b").isEmpty()) run.b = yes(attr(pr, "b"));
        if (!attr(pr, "i").isEmpty()) run.i = yes(attr(pr, "i"));
        if (!attr(pr, "u").isEmpty()) run.u = yes(attr(pr, "u"));
        if (!attr(pr, "strike").isEmpty()) run.strike = !attr(pr, "strike").equals("noStrike");
        if (!attr(pr, "cap").isEmpty()) run.caps = attr(pr, "cap").equals("all");
        if (!attr(pr, "baseline").isEmpty()) {
            float v = pct(attr(pr, "baseline"), 0);
            run.vert = v > 0 ? 1 : v < 0 ? -1 : 0;
        }
        int c = colour(child(pr, "solidFill"), 0);
        if (c == 0) c = colour(path(pr, "gradFill", "gsLst", "gs"), 0);
        if (c != 0) run.color = c;
        if (child(pr, "hlinkClick") != null) {
            run.u = true;
            run.color = mapped("hlink");
        }
        int h = colour(child(pr, "highlight"), 0);
        if (h != 0) run.highlight = h;
        String font = attr(child(pr, "latin"), "typeface");
        if (font.startsWith("+mj")) run.font = majorFont;
        else if (font.startsWith("+mn")) run.font = minorFont;
        else if (!font.isEmpty()) run.font = font;
    }

    private static Run copy(Run r) {
        Run c = new Run();
        c.size = r.size; c.color = r.color; c.highlight = r.highlight; c.b = r.b; c.i = r.i; c.u = r.u; c.strike = r.strike;
        c.caps = r.caps; c.hidden = r.hidden; c.font = r.font; c.vert = r.vert; c.shift = r.shift;
        return c;
    }

    /** Symbol-font bullets would show as empty boxes, so they are swapped for ordinary characters. */
    static String bulletChar(String s) {
        if (s.isEmpty()) return "•";
        switch (s.charAt(0)) {
            case '': case '§': return "▪";
            case '': return "➢";
            case '': return "✓";
            case '': return "❖";
            case '\uf075': return "\u25ba"; // Wingdings 3 triangle, used by several themes
            case 'o': return "◦";
            default: return s.charAt(0) >= '' && s.charAt(0) <= '' || s.equals("·") ? "•" : s;
        }
    }

    static String autoNumber(String format, int n) {
        String v = format.startsWith("alphaLc") ? letters(n) : format.startsWith("alphaUc") ? letters(n).toUpperCase(Locale.ROOT)
                : format.startsWith("romanLc") ? roman(n) : format.startsWith("romanUc") ? roman(n).toUpperCase(Locale.ROOT) : String.valueOf(n);
        return format.endsWith("ParenR") ? v + ")" : format.endsWith("ParenBoth") ? "(" + v + ")" : format.endsWith("Plain") ? v : v + ".";
    }

    private static String letters(int n) {
        if (n < 1) return String.valueOf(n);
        String one = String.valueOf((char) ('a' + (n - 1) % 26));
        StringBuilder s = new StringBuilder();
        for (int k = 0; k <= Math.min(5, (n - 1) / 26); k++) s.append(one);
        return s.toString();
    }

    private static String roman(int n) {
        if (n < 1 || n > 3999) return String.valueOf(n);
        int[] v = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] r = {"m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i"};
        StringBuilder s = new StringBuilder();
        for (int k = 0; k < v.length; k++) while (n >= v[k]) { s.append(r[k]); n -= v[k]; }
        return s.toString();
    }

    private void frame(Slide page, Element e, Move move, List<Element> layoutHolders, List<Element> masterHolders) throws IOException {
        Box box = new Box();
        box.li = box.ti = box.ri = box.bi = 0;
        boolean placed = place(box, child(e, "xfrm"));
        Element ph = ph(e);
        if (!placed && ph != null) {
            Element lay = matching(layoutHolders, attr(ph, "idx"), attr(ph, "type"));
            placed = place(box, path(lay, "spPr", "xfrm"));
        }
        if (!placed) return;
        Element tbl = find(e, "tbl");
        if (tbl != null) {
            box.table = slideTable(tbl);
            move.apply(box);
            page.boxes.add(box);
            return;
        }
        // SmartArt: PowerPoint keeps a ready-drawn copy of it next to the slide
        String smart = find(e, "relIds") != null ? target(rels, "diagramDrawing") : "";
        if (!smart.isEmpty()) {
            Move at = new Move();
            at.sx = move.sx;
            at.sy = move.sy;
            at.dx = box.x * move.sx + move.dx;
            at.dy = box.y * move.sy + move.dy;
            // shortcut: with several SmartArt pictures on one slide, only the first drawing is found
            tree(page, find(part(smart), "spTree"), at, null, null, false);
            return;
        }
        doc.skipped++;
        box.fill = 0xFFEDEFF2;
        Para p = new Para();
        Run r = new Run();
        r.text = "(Chart or object not shown)";
        r.size = 14;
        r.color = 0xFF6B7280;
        p.runs.add(r);
        p.align = 1;
        box.blocks.add(p);
        box.anchor = 1;
        move.apply(box);
        page.boxes.add(box);
    }

    private Table slideTable(Element tbl) throws IOException {
        Table t = new Table();
        List<Float> cols = new ArrayList<>();
        for (Element g = first(child(tbl, "tblGrid")); g != null; g = next(g)) cols.add(emu(attr(g, "w")));
        t.cols = floats(cols);
        Element pr = child(tbl, "tblPr");
        Element idEl = child(pr, "tableStyleId");
        String id = idEl == null ? "" : idEl.getTextContent();
        boolean grid = id.startsWith("{5940675A"), plain = id.startsWith("{2D5ABB26") || id.isEmpty();
        boolean styled = !grid && !plain; // shortcut: every coloured table style is drawn as PowerPoint's default one
        boolean header = attr(pr, "firstRow").equals("1"), banded = attr(pr, "bandRow").equals("1");
        int accent = theme.containsKey("accent1") ? mapped("accent1") : 0xFF4472C4;
        List<Element> levels = new ArrayList<>();
        levels.add(defaults);
        int rowNo = 0;
        for (Element tr = first(tbl); tr != null; tr = next(tr)) {
            if (!name(tr).equals("tr")) continue;
            Row row = new Row();
            row.height = emu(attr(tr, "h"));
            int col = 0;
            for (Element tc = first(tr); tc != null; tc = next(tc)) {
                if (!name(tc).equals("tc")) continue;
                Cell c = new Cell();
                c.col = col++;
                c.span = Math.max(1, number(attr(tc, "gridSpan"), 1));
                c.rows = Math.max(1, number(attr(tc, "rowSpan"), 1));
                c.covered = attr(tc, "hMerge").equals("1") || attr(tc, "vMerge").equals("1");
                c.ml = c.mr = 7.2f;
                c.mt = c.mb = 3.6f;
                Element tcPr = child(tc, "tcPr");
                if (!attr(tcPr, "marL").isEmpty()) c.ml = emu(attr(tcPr, "marL"));
                if (!attr(tcPr, "marR").isEmpty()) c.mr = emu(attr(tcPr, "marR"));
                String a = attr(tcPr, "anchor");
                c.anchor = a.equals("ctr") ? 1 : a.equals("b") ? 2 : 0;
                boolean head = styled && header && rowNo == 0;
                if (styled) {
                    boolean band = banded && (rowNo - (header ? 1 : 0)) % 2 == 0;
                    c.fill = head ? accent : tinted(accent, band ? 0.25f : 0.12f);
                }
                if (child(tcPr, "noFill") != null) c.fill = 0;
                else if (child(tcPr, "solidFill") != null) c.fill = colour(child(tcPr, "solidFill"), 0);
                c.l = cellLine(child(tcPr, "lnL"), grid, styled);
                c.r = cellLine(child(tcPr, "lnR"), grid, styled);
                c.t = cellLine(child(tcPr, "lnT"), grid, styled);
                c.b = cellLine(child(tcPr, "lnB"), grid, styled);
                Element body = child(tc, "txBody");
                List<Element> own = new ArrayList<>(levels);
                own.add(child(body, "lstStyle"));
                paragraphs(body, own, head ? 0xFFFFFFFF : mapped("tx1"), minorFont, c.blocks);
                if (head) for (Object o : c.blocks) for (Run r : ((Para) o).runs) r.b = true;
                row.cells.add(c);
            }
            t.rows.add(row);
            rowNo++;
        }
        return t;
    }

    private static int tinted(int c, float keep) {
        int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
        return 0xFF000000 | Math.round(255 - (255 - r) * keep) << 16 | Math.round(255 - (255 - g) * keep) << 8 | Math.round(255 - (255 - b) * keep);
    }

    private Line cellLine(Element ln, boolean grid, boolean styled) {
        Line l = new Line();
        if (ln != null) {
            if (child(ln, "noFill") != null) return null;
            int c = colour(child(ln, "solidFill"), 0);
            if (c != 0) {
                l.color = c;
                if (!attr(ln, "w").isEmpty()) l.width = emu(attr(ln, "w"));
                return l;
            }
        }
        if (grid) return l;
        if (!styled) return null;
        l.color = 0xFFFFFFFF;
        l.width = 1;
        return l;
    }

    private static float[] floats(List<Float> l) {
        float[] a = new float[l.size()];
        for (int k = 0; k < a.length; k++) a[k] = l.get(k);
        return a;
    }

    // ================ Word ================

    private final Map<String, Element> styles = new HashMap<>();
    private String defaultStyle = "";
    private Element docPPr, docRPr;
    private final Map<String, Map<Integer, Element>> abstracts = new HashMap<>();
    private final Map<String, String> numToAbstract = new HashMap<>();
    private final Map<String, Map<Integer, Integer>> numStart = new HashMap<>();
    private final Map<String, int[]> counters = new HashMap<>();
    private final Set<String> started = new HashSet<>();
    private Section section;
    private int depth;
    private String field = ""; // the instruction of the field being read
    private int fieldState;    // 0 outside, 1 in its instruction, 2 in its shown result
    private boolean fieldUsed;

    private void word() throws IOException {
        String main = Office.mainPart(rd);
        Map<String, String[]> own = rd.rels(main);
        clrMap.put("text1", "dk1");
        clrMap.put("background1", "lt1");
        String themeName = target(own, "theme");
        if (!themeName.isEmpty()) readTheme(themeName);
        Element st = part(target(own, "styles"));
        docPPr = path(st, "docDefaults", "pPrDefault", "pPr");
        docRPr = path(st, "docDefaults", "rPrDefault", "rPr");
        for (Element s = first(st); s != null; s = next(s)) {
            if (!name(s).equals("style")) continue;
            styles.put(attr(s, "styleId"), s);
            if (attr(s, "type").equals("paragraph") && attr(s, "default").equals("1")) defaultStyle = attr(s, "styleId");
        }
        numbering(part(target(own, "numbering")));

        rels = own;
        Element root = part(main);
        Element body = child(root, "body");
        List<Section> sections = doc.sections;
        section = new Section();
        String[][] carried = new String[4][1]; // headers and footers carry over from section to section
        for (Element e = first(body); e != null; e = next(e)) {
            if (name(e).equals("sectPr")) continue;
            block(e, section.blocks, null);
            Element sp = name(e).equals("p") ? path(e, "pPr", "sectPr") : null;
            if (sp != null) {
                page(section, sp, own, carried);
                sections.add(section);
                section = new Section();
            }
        }
        page(section, child(body, "sectPr"), own, carried);
        sections.add(section);
    }

    private void page(Section s, Element sectPr, Map<String, String[]> own, String[][] carried) throws IOException {
        if (sectPr != null) {
            Element size = child(sectPr, "pgSz"), mar = child(sectPr, "pgMar");
            s.width = twips(attr(size, "w"), s.width);
            s.height = twips(attr(size, "h"), s.height);
            s.left = twips(attr(mar, "left"), s.left);
            s.right = twips(attr(mar, "right"), s.right);
            s.top = Math.abs(twips(attr(mar, "top"), s.top));
            s.bottom = Math.abs(twips(attr(mar, "bottom"), s.bottom));
            s.headerAt = twips(attr(mar, "header"), s.headerAt);
            s.footerAt = twips(attr(mar, "footer"), s.footerAt);
            s.continuous = attr(child(sectPr, "type"), "val").equals("continuous");
            s.titlePage = child(sectPr, "titlePg") != null;
            for (Element r = first(sectPr); r != null; r = next(r)) {
                boolean head = name(r).equals("headerReference");
                if (!head && !name(r).equals("footerReference")) continue;
                String type = attr(r, "type");
                if (type.equals("even")) continue;
                String[] rel = own.get(attr(r, "id", true));
                if (rel != null) carried[(head ? 0 : 1) + (type.equals("first") ? 2 : 0)][0] = rel[0];
            }
        }
        if (s.width < 72 || s.height < 72 || s.width - s.left - s.right < 36) { s.width = 595.3f; s.height = 841.9f; s.left = s.right = s.top = s.bottom = 72; }
        List<List<Object>> into = new ArrayList<>();
        into.add(s.header);
        into.add(s.footer);
        into.add(s.firstHeader);
        into.add(s.firstFooter);
        Map<String, String[]> saved = rels;
        for (int k = 0; k < 4; k++) {
            if (carried[k][0] == null) continue;
            rels = rd.rels(carried[k][0]);
            fieldState = 0;
            for (Element e = first(part(carried[k][0])); e != null; e = next(e)) block(e, into.get(k), null);
        }
        rels = saved;
    }

    private void numbering(Element root) {
        for (Element a = first(root); a != null; a = next(a)) {
            if (name(a).equals("abstractNum")) {
                Map<Integer, Element> levels = new HashMap<>();
                for (Element l = first(a); l != null; l = next(l)) if (name(l).equals("lvl")) levels.put(number(attr(l, "ilvl"), 0), l);
                abstracts.put(attr(a, "abstractNumId"), levels);
            } else if (name(a).equals("num")) {
                String id = attr(a, "numId");
                numToAbstract.put(id, attr(child(a, "abstractNumId"), "val"));
                Map<Integer, Integer> starts = new HashMap<>();
                for (Element o = first(a); o != null; o = next(o)) {
                    Element s = child(o, "startOverride");
                    if (s != null) starts.put(number(attr(o, "ilvl"), 0), number(attr(s, "val"), 1));
                }
                numStart.put(id, starts);
            }
        }
    }

    /** A style and everything it is based on, the most basic first. */
    private List<Element> chain(String id) {
        List<Element> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        while (!id.isEmpty() && seen.add(id)) {
            Element s = styles.get(id);
            if (s == null) break;
            out.add(0, s);
            id = attr(child(s, "basedOn"), "val");
        }
        return out;
    }

    /** What a table gives the paragraphs inside it. */
    private static final class InTable {
        final List<Element> pPr = new ArrayList<>(), rPr = new ArrayList<>();
    }

    private void block(Element e, List<Object> out, InTable table) throws IOException {
        if (++depth > 40) throw new IOException("This file is nested too deeply to convert");
        switch (name(e)) {
            case "p": {
                Para para = paragraph(e, table);
                // a framed paragraph (Word's centred page number) shares its line with the empty one after it
                Node before = e.getPreviousSibling();
                while (before != null && !(before instanceof Element)) before = before.getPreviousSibling();
                if (!(para.runs.isEmpty() && before != null && name((Element) before).equals("p") && framed((Element) before))) out.add(para);
                break;
            }
            case "tbl": out.add(table(e)); break;
            case "sdt": for (Element c = first(child(e, "sdtContent")); c != null; c = next(c)) block(c, out, table); break;
            case "customXml": case "ins": case "moveTo": for (Element c = first(e); c != null; c = next(c)) block(c, out, table); break;
            default: break;
        }
        depth--;
    }

    private static boolean framed(Element p) {
        return !attr(child(child(p, "pPr"), "framePr"), "xAlign").isEmpty();
    }

    private Para paragraph(Element p, InTable table) throws IOException {
        Element pPr = child(p, "pPr");
        String style = attr(child(pPr, "pStyle"), "val");
        if (style.isEmpty()) style = defaultStyle;
        List<Element> chain = chain(style);
        Para para = new Para();
        para.style = style;

        String numId = "";
        int level = 0;
        for (Element s : chain) {
            Element num = path(s, "pPr", "numPr");
            if (num == null) continue;
            if (child(num, "numId") != null) numId = attr(child(num, "numId"), "val");
            if (child(num, "ilvl") != null) level = number(attr(child(num, "ilvl"), "val"), 0);
        }
        Element direct = child(pPr, "numPr");
        if (child(direct, "numId") != null) numId = attr(child(direct, "numId"), "val");
        if (child(direct, "ilvl") != null) level = number(attr(child(direct, "ilvl"), "val"), 0);
        Map<Integer, Element> levels = abstracts.get(numToAbstract.get(numId));
        Element lvl = levels == null ? null : levels.get(level);

        wordPara(para, docPPr);
        if (table != null) for (Element e : table.pPr) wordPara(para, e);
        // the list's indents beat the style's when the paragraph itself asks for the list
        if (direct == null) wordPara(para, child(lvl, "pPr"));
        for (Element s : chain) wordPara(para, child(s, "pPr"));
        if (direct != null) wordPara(para, child(lvl, "pPr"));
        wordPara(para, pPr);
        String at = attr(child(pPr, "framePr"), "xAlign");
        if (at.equals("center")) para.align = 1;
        else if (at.equals("right") || at.equals("outside")) para.align = 2;

        Run base = new Run();
        base.size = 10;
        base.font = "Times New Roman";
        wordRun(base, docRPr);
        if (table != null) for (Element e : table.rPr) wordRun(base, e);
        for (Element s : chain) wordRun(base, child(s, "rPr"));

        Run mark = copy(base);
        wordRun(mark, child(pPr, "rPr"));
        para.mark = mark;
        runs(p, para, base);

        if (lvl != null) {
            String abs = numToAbstract.get(numId);
            int[] n = counters.get(abs);
            if (n == null) {
                n = new int[9];
                java.util.Arrays.fill(n, Integer.MIN_VALUE);
                counters.put(abs, n);
            }
            level = Math.max(0, Math.min(8, level));
            if (started.add(numId)) {
                Map<Integer, Integer> over = numStart.get(numId);
                if (over != null) for (Map.Entry<Integer, Integer> o : over.entrySet()) n[Math.max(0, Math.min(8, o.getKey()))] = o.getValue() - 1;
            }
            n[level] = n[level] == Integer.MIN_VALUE ? number(attr(child(lvl, "start"), "val"), 1) : n[level] + 1;
            for (int k = level + 1; k < 9; k++) n[k] = Integer.MIN_VALUE;
            String format = attr(child(lvl, "numFmt"), "val"), text = attr(child(lvl, "lvlText"), "val");
            if (format.equals("bullet")) {
                para.bullet = bulletChar(text);
            } else if (!format.equals("none")) {
                for (int k = 0; k <= level; k++) {
                    Element l = levels.get(k);
                    String f = attr(child(l, "numFmt"), "val");
                    int v = n[k] == Integer.MIN_VALUE ? number(attr(child(l, "start"), "val"), 1) : n[k];
                    String shown = f.equals("lowerLetter") ? letters(v) : f.equals("upperLetter") ? letters(v).toUpperCase(Locale.ROOT)
                            : f.equals("lowerRoman") ? roman(v) : f.equals("upperRoman") ? roman(v).toUpperCase(Locale.ROOT) : String.valueOf(v);
                    text = text.replace("%" + (k + 1), shown);
                }
                para.bullet = text;
            }
            Run m = copy(mark);
            m.u = false;
            para.mark = m;
        }
        return para;
    }

    private void wordPara(Para para, Element pr) {
        if (pr == null) return;
        for (Element e = first(pr); e != null; e = next(e)) {
            String v = attr(e, "val");
            switch (name(e)) {
                case "jc": para.align = v.equals("center") ? 1 : v.equals("right") || v.equals("end") ? 2 : v.equals("both") || v.equals("distribute") ? 3 : 0; break;
                case "ind": {
                    String l = attr(e, "left").isEmpty() ? attr(e, "start") : attr(e, "left");
                    String r = attr(e, "right").isEmpty() ? attr(e, "end") : attr(e, "right");
                    para.left = twips(l, para.left);
                    para.right = twips(r, para.right);
                    if (!attr(e, "hanging").isEmpty()) para.first = -twips(attr(e, "hanging"), 0);
                    else if (!attr(e, "firstLine").isEmpty()) para.first = twips(attr(e, "firstLine"), 0);
                    break;
                }
                case "spacing": {
                    para.before = twips(attr(e, "before"), para.before);
                    para.after = twips(attr(e, "after"), para.after);
                    if (attr(e, "beforeAutospacing").equals("1")) para.before = 14;
                    if (attr(e, "afterAutospacing").equals("1")) para.after = 14;
                    String line = attr(e, "line");
                    if (!line.isEmpty()) {
                        String rule = attr(e, "lineRule");
                        para.exact = rule.equals("exact") ? twips(line, 0) : 0;
                        para.atLeast = rule.equals("atLeast") ? twips(line, 0) : 0;
                        para.line = rule.equals("exact") || rule.equals("atLeast") ? 1 : decimal(line, 240) / 240;
                    }
                    break;
                }
                case "shd": {
                    Integer c = hex(attr(e, "fill"));
                    para.shade = c == null ? 0 : c;
                    break;
                }
                case "pBdr":
                    if (child(e, "top") != null) para.top = border(child(e, "top"));
                    if (child(e, "bottom") != null) para.bottom = border(child(e, "bottom"));
                    break;
                case "pageBreakBefore": para.pageBreak = yes(v); break;
                case "keepNext": para.keepNext = yes(v); break;
                case "contextualSpacing": para.contextual = yes(v); break;
                case "tabs":
                    for (Element t = first(e); t != null; t = next(t)) {
                        float pos = twips(attr(t, "pos"), 0);
                        for (int k = para.tabs.size() - 1; k >= 0; k--) if (Math.abs(para.tabs.get(k)[0] - pos) < 0.5f) para.tabs.remove(k);
                        String type = attr(t, "val");
                        if (!type.equals("clear")) para.tabs.add(new float[] {pos, type.equals("right") || type.equals("end") ? 2 : type.equals("center") ? 1 : 0});
                    }
                    break;
                default: break;
            }
        }
    }

    private Line border(Element e) {
        String v = attr(e, "val");
        if (v.isEmpty() || v.equals("nil") || v.equals("none")) return null;
        Line l = new Line();
        l.width = Math.max(0.25f, decimal(attr(e, "sz"), 4) / 8);
        Integer c = hex(attr(e, "color"));
        if (c != null) l.color = c;
        l.dashed = v.startsWith("dash") || v.startsWith("dot");
        return l;
    }

    private void wordRun(Run run, Element pr) {
        if (pr == null) return;
        for (Element e = first(pr); e != null; e = next(e)) {
            String v = attr(e, "val");
            switch (name(e)) {
                case "sz": run.size = decimal(v, run.size * 2) / 2; break;
                case "b": run.b = yes(v); break;
                case "i": run.i = yes(v); break;
                case "u": run.u = yes(v); break;
                case "strike": case "dstrike": run.strike = yes(v); break;
                case "caps": case "smallCaps": run.caps = yes(v); break;
                case "vanish": run.hidden = yes(v); break;
                case "vertAlign": run.vert = v.equals("superscript") ? 1 : v.equals("subscript") ? -1 : 0; break;
                case "color": {
                    Integer c = hex(v);
                    run.color = c == null ? 0xFF000000 : c;
                    break;
                }
                case "highlight": run.highlight = highlight(v); break;
                case "shd": {
                    Integer c = hex(attr(e, "fill"));
                    if (c != null) run.highlight = c;
                    break;
                }
                case "position": run.shift = decimal(v, 0) / 2; break;
                case "rFonts": {
                    String f = attr(e, "ascii");
                    String t = attr(e, "asciiTheme");
                    if (!t.isEmpty()) f = t.startsWith("major") ? majorFont : minorFont;
                    if (!f.isEmpty()) run.font = f;
                    break;
                }
                default: break;
            }
        }
    }

    private static int highlight(String v) {
        String[] names = {"yellow", "green", "cyan", "magenta", "blue", "red", "darkBlue", "darkCyan", "darkGreen", "darkMagenta", "darkRed", "darkYellow", "darkGray", "lightGray", "black"};
        int[] rgb = {0xFFFF00, 0x00FF00, 0x00FFFF, 0xFF00FF, 0x0000FF, 0xFF0000, 0x000080, 0x008080, 0x008000, 0x800080, 0x800000, 0x808000, 0x808080, 0xC0C0C0, 0x000000};
        for (int k = 0; k < names.length; k++) if (names[k].equals(v)) return 0xFF000000 | rgb[k];
        return 0;
    }

    private void runs(Element parent, Para para, Run base) throws IOException {
        for (Element e = first(parent); e != null; e = next(e)) {
            switch (name(e)) {
                case "r": wordText(e, para, base); break;
                case "hyperlink": case "ins": case "moveTo": case "smartTag": case "customXml": runs(e, para, base); break;
                case "fldSimple": {
                    String code = attr(e, "instr").trim();
                    if (code.startsWith("PAGE ") || code.equals("PAGE") || code.startsWith("NUMPAGES")) {
                        Run r = copy(base);
                        r.field = code.startsWith("NUMPAGES") ? 'n' : 'p';
                        r.text = "1";
                        para.runs.add(r);
                    } else {
                        runs(e, para, base);
                    }
                    break;
                }
                case "sdt": runs(child(e, "sdtContent"), para, base); break;
                default: break; // deleted and moved-away text is left out
            }
        }
    }

    private void wordText(Element r, Para para, Run base) throws IOException {
        Element rPr = child(r, "rPr");
        Run style = copy(base);
        for (Element s : chain(attr(child(rPr, "rStyle"), "val"))) wordRun(style, child(s, "rPr"));
        wordRun(style, rPr);
        StringBuilder t = new StringBuilder();
        for (Element e = first(r); e != null; e = next(e)) {
            switch (name(e)) {
                case "fldChar": {
                    String type = attr(e, "fldCharType");
                    if (type.equals("begin")) { fieldState = 1; field = ""; fieldUsed = false; }
                    else fieldState = type.equals("separate") ? 2 : 0;
                    break;
                }
                case "instrText": field += e.getTextContent(); break;
                case "t": {
                    String code = field.trim();
                    if (fieldState == 2 && (code.equals("PAGE") || code.startsWith("PAGE ") || code.startsWith("NUMPAGES"))) {
                        if (!fieldUsed) {
                            Run n = copy(style);
                            n.field = code.startsWith("NUMPAGES") ? 'n' : 'p';
                            n.text = "1";
                            para.runs.add(n);
                            fieldUsed = true;
                        }
                    } else {
                        t.append(e.getTextContent());
                    }
                    break;
                }
                case "tab": case "ptab": t.append('\t'); break;
                case "noBreakHyphen": t.append('-'); break;
                case "sym": t.append(bulletChar(String.valueOf((char) hexInt(attr(e, "char"))))); break;
                case "footnoteReference": case "endnoteReference": doc.skipped++; break;
                case "cr": t.append('\n'); break;
                case "br":
                    if ("page".equals(attr(e, "type"))) {
                        // the rest of the paragraph goes to a new page; a break in the middle of a line stays in place
                        add(para, style, t);
                        Run br = copy(style);
                        br.text = "\f";
                        para.runs.add(br);
                    } else {
                        t.append('\n');
                    }
                    break;
                case "drawing": add(para, style, t); drawing(e, para, style); break;
                case "pict": case "object": add(para, style, t); vml(e, para, style); break;
                case "AlternateContent": {
                    add(para, style, t);
                    Element choice = child(e, "Choice"), fall = child(e, "Fallback");
                    Element from = choice != null ? choice : fall;
                    for (Element c = first(from); c != null; c = next(c)) {
                        if (name(c).equals("drawing")) drawing(c, para, style);
                        else if (name(c).equals("pict")) vml(c, para, style);
                    }
                    break;
                }
                default: break;
            }
        }
        add(para, style, t);
    }

    private static int hexInt(String s) {
        try { return Integer.parseInt(s, 16); } catch (NumberFormatException e) { return 0; }
    }

    private static void add(Para para, Run style, StringBuilder t) {
        if (t.length() == 0 || style.hidden) { t.setLength(0); return; }
        Run r = copy(style);
        r.text = t.toString();
        t.setLength(0);
        para.runs.add(r);
    }

    private void drawing(Element d, Para para, Run style) throws IOException {
        Element at = first(d);
        if (at == null) return;
        Element extent = child(at, "extent"), data = find(at, "graphicData");
        float w = emu(attr(extent, "cx")), h = emu(attr(extent, "cy"));
        boolean inline = name(at).equals("inline");
        Element shape = first(data);
        if (shape == null) return;
        if (inline && name(shape).equals("pic")) {
            Pic p = pic(child(shape, "blipFill"));
            if (p == null) return;
            Run r = copy(style);
            r.pic = p;
            r.picW = w;
            r.picH = h;
            r.text = "￼";
            para.runs.add(r);
            return;
        }
        List<Box> boxes = new ArrayList<>();
        wordShapes(shape, null, w, h, boxes);
        if (boxes.isEmpty()) { doc.skipped++; return; }
        Box first = boxes.get(0);
        // one anchor box carries the position; a group's members sit inside it
        Box holder = new Box();
        holder.w = w;
        holder.h = h;
        holder.li = holder.ti = holder.ri = holder.bi = 0;
        holder.geom = "group";
        if (boxes.size() == 1) {
            holder = first;
            holder.w = w;
            holder.h = h;
        } else {
            holder.blocks.addAll(boxes);
        }
        holder.x = holder.y = 0;
        if (inline) {
            holder.takesSpace = true;
        } else {
            Element ph = child(at, "positionH"), pv = child(at, "positionV");
            holder.hRel = attr(ph, "relativeFrom");
            holder.vRel = attr(pv, "relativeFrom");
            Element off = child(ph, "posOffset"), al = child(ph, "align");
            if (off != null) holder.x = emu(off.getTextContent());
            if (al != null) holder.hAlign = al.getTextContent();
            off = child(pv, "posOffset");
            al = child(pv, "align");
            if (off != null) holder.y = emu(off.getTextContent());
            if (al != null) holder.vAlign = al.getTextContent();
            holder.behind = attr(at, "behindDoc").equals("1");
            holder.takesSpace = !holder.behind && child(at, "wrapNone") == null && !holder.vRel.equals("page") && !holder.vRel.equals("margin");
        }
        para.floats.add(holder);
    }

    /** A picture, text box, drawn shape or group of them inside a Word drawing; positions are within the whole drawing. */
    private void wordShapes(Element e, Move move, float w, float h, List<Box> out) throws IOException {
        String kind = name(e);
        if (kind.equals("wgp") || kind.equals("grpSp")) {
            Element xfrm = path(e, "grpSpPr", "xfrm");
            Move m = move;
            if (xfrm != null) {
                if (move == null) { // the outermost group fills the drawing
                    Move zero = new Move();
                    zero.dx = -emu(attr(child(xfrm, "off"), "x"));
                    zero.dy = -emu(attr(child(xfrm, "off"), "y"));
                    m = zero.inside(xfrm);
                } else {
                    m = move.inside(xfrm);
                }
            }
            if (m == null) m = new Move();
            for (Element c = first(e); c != null; c = next(c)) wordShapes(c, m, w, h, out);
            return;
        }
        if (!kind.equals("wsp") && !kind.equals("pic")) return;
        Box box = new Box();
        box.w = w;
        box.h = h;
        Element spPr = child(e, "spPr");
        if (move != null) place(box, child(spPr, "xfrm"));
        else {
            box.rot = decimal(attr(child(spPr, "xfrm"), "rot"), 0) / 60000;
            box.flipH = attr(child(spPr, "xfrm"), "flipH").equals("1");
            box.flipV = attr(child(spPr, "xfrm"), "flipV").equals("1");
        }
        look(box, spPr, child(e, "style"));
        if (kind.equals("pic")) box.pic = pic(child(e, "blipFill"));
        insets(box, child(e, "bodyPr"));
        Element text = path(e, "txbx", "txbxContent");
        if (text != null) for (Element c = first(text); c != null; c = next(c)) block(c, box.blocks, null);
        if (move != null) move.apply(box);
        out.add(box);
    }

    /** The older way Word stores pictures and text boxes. */
    private void vml(Element e, Para para, Run style) throws IOException {
        Element data = find(e, "imagedata");
        Element text = find(e, "txbxContent");
        if (data == null && text == null) return;
        float w = 0, h = 0;
        Element shape = first(e);
        while (shape != null && attr(shape, "style").isEmpty()) shape = next(shape);
        for (String s : attr(shape, "style").split(";")) {
            String[] kv = s.split(":");
            if (kv.length != 2) continue;
            String v = kv[1].trim();
            float n = decimal(v.replaceAll("[a-z%]+$", ""), 0) * (v.endsWith("in") ? 72 : v.endsWith("cm") ? 28.35f : v.endsWith("mm") ? 2.835f : v.endsWith("px") ? 0.75f : 1);
            if (kv[0].trim().equals("width")) w = n;
            if (kv[0].trim().equals("height")) h = n;
        }
        if (text != null) {
            Box box = new Box();
            box.w = w > 0 ? w : 300;
            box.h = h > 0 ? h : 40;
            box.takesSpace = true;
            for (Element c = first(text); c != null; c = next(c)) block(c, box.blocks, null);
            para.floats.add(box);
            return;
        }
        String[] rel = rels.get(attr(data, "id", true));
        if (rel == null || !rel[0].toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g|gif|bmp)") || w <= 0 || h <= 0) { doc.skipped++; return; }
        Run r = copy(style);
        r.pic = new Pic();
        r.pic.data = rd.bytes(rel[0]);
        if (r.pic.data == null) return;
        r.picW = w;
        r.picH = h;
        r.text = "￼";
        para.runs.add(r);
    }

    private Table table(Element tbl) throws IOException {
        Table t = new Table();
        Element tblPr = child(tbl, "tblPr");
        List<Element> chain = chain(attr(child(tblPr, "tblStyle"), "val"));
        Map<String, Line> borders = new HashMap<>();
        InTable base = new InTable(), head = null;
        int headFill = 0, bandFill = 0, firstColFill = 0;
        InTable headText = new InTable();
        List<Element> prs = new ArrayList<>();
        for (Element s : chain) {
            prs.add(child(s, "tblPr"));
            if (child(s, "pPr") != null) base.pPr.add(child(s, "pPr"));
            if (child(s, "rPr") != null) base.rPr.add(child(s, "rPr"));
            for (Element c = first(s); c != null; c = next(c)) {
                if (!name(c).equals("tblStylePr")) continue;
                Integer fill = hex(attr(path(c, "tcPr", "shd"), "fill"));
                String type = attr(c, "type");
                if (type.equals("firstRow")) {
                    if (fill != null) headFill = fill;
                    if (child(c, "rPr") != null) headText.rPr.add(child(c, "rPr"));
                } else if (type.equals("band1Horz") && fill != null) bandFill = fill;
                else if (type.equals("firstCol") && fill != null) firstColFill = fill;
            }
        }
        prs.add(tblPr);
        float ml = 5.4f, mr = 5.4f, mt = 0, mb = 0;
        for (Element pr : prs) {
            Element b = child(pr, "tblBorders");
            for (Element c = first(b); c != null; c = next(c)) {
                String side = name(c).equals("start") ? "left" : name(c).equals("end") ? "right" : name(c);
                borders.put(side, border(c));
            }
            Element mar = child(pr, "tblCellMar");
            if (mar != null) {
                ml = twips(attr(child(mar, "left") != null ? child(mar, "left") : child(mar, "start"), "w"), ml);
                mr = twips(attr(child(mar, "right") != null ? child(mar, "right") : child(mar, "end"), "w"), mr);
                mt = twips(attr(child(mar, "top"), "w"), mt);
                mb = twips(attr(child(mar, "bottom"), "w"), mb);
            }
        }
        Element look = child(tblPr, "tblLook");
        int bits = hexInt(attr(look, "val"));
        boolean firstRow = attr(look, "firstRow").isEmpty() ? (bits & 0x20) != 0 : attr(look, "firstRow").equals("1");
        boolean firstCol = attr(look, "firstColumn").isEmpty() ? (bits & 0x80) != 0 : attr(look, "firstColumn").equals("1");
        boolean banded = attr(look, "noHBand").isEmpty() ? (bits & 0x200) == 0 : !attr(look, "noHBand").equals("1");
        if (firstRow) {
            head = new InTable();
            head.pPr.addAll(base.pPr);
            head.rPr.addAll(base.rPr);
            head.rPr.addAll(headText.rPr);
        }
        String jc = attr(child(tblPr, "jc"), "val");
        t.align = jc.equals("center") ? 1 : jc.equals("right") || jc.equals("end") ? 2 : 0;
        t.indent = twips(attr(child(tblPr, "tblInd"), "w"), 0) - ml;

        List<Float> cols = new ArrayList<>();
        for (Element g = first(child(tbl, "tblGrid")); g != null; g = next(g)) if (name(g).equals("gridCol")) cols.add(twips(attr(g, "w"), 0));
        List<Element> trs = new ArrayList<>();
        for (Element tr = first(tbl); tr != null; tr = next(tr)) {
            if (name(tr).equals("tr")) trs.add(tr);
            else if (name(tr).equals("sdt")) for (Element c = first(child(tr, "sdtContent")); c != null; c = next(c)) if (name(c).equals("tr")) trs.add(c);
        }
        int columns = cols.size();
        for (int ri = 0; ri < trs.size(); ri++) {
            Element tr = trs.get(ri), trPr = child(tr, "trPr");
            Row row = new Row();
            row.height = twips(attr(child(trPr, "trHeight"), "val"), 0);
            row.exact = attr(child(trPr, "trHeight"), "hRule").equals("exact");
            row.header = child(trPr, "tblHeader") != null;
            int col = number(attr(child(trPr, "gridBefore"), "val"), 0);
            for (Element tc = first(tr); tc != null; tc = next(tc)) {
                if (!name(tc).equals("tc")) continue;
                Element tcPr = child(tc, "tcPr");
                Cell c = new Cell();
                c.col = col;
                c.span = Math.max(1, number(attr(child(tcPr, "gridSpan"), "val"), 1));
                col += c.span;
                columns = Math.max(columns, col);
                Element vm = child(tcPr, "vMerge");
                c.covered = vm != null && !attr(vm, "val").equals("restart");
                c.mergeDown = vm != null;
                c.ml = ml; c.mr = mr; c.mt = mt; c.mb = mb;
                Element mar = child(tcPr, "tcMar");
                if (mar != null) {
                    c.ml = twips(attr(child(mar, "left") != null ? child(mar, "left") : child(mar, "start"), "w"), c.ml);
                    c.mr = twips(attr(child(mar, "right") != null ? child(mar, "right") : child(mar, "end"), "w"), c.mr);
                }
                String v = attr(child(tcPr, "vAlign"), "val");
                c.anchor = v.equals("center") ? 1 : v.equals("bottom") ? 2 : 0;
                boolean isHead = firstRow && ri == 0;
                if (isHead && headFill != 0) c.fill = headFill;
                else if (firstCol && c.col == 0 && firstColFill != 0) c.fill = firstColFill;
                else if (banded && bandFill != 0 && (ri - (firstRow ? 1 : 0)) % 2 == 0 && !isHead) c.fill = bandFill;
                Element shd = child(tcPr, "shd");
                if (shd != null) {
                    Integer f = hex(attr(shd, "fill"));
                    if (f != null) c.fill = f;
                }
                Element own = child(tcPr, "tcBorders");
                c.t = side(own, "top", null, borders.get(ri == 0 ? "top" : "insideH"));
                c.b = side(own, "bottom", null, borders.get(ri == trs.size() - 1 ? "bottom" : "insideH"));
                c.l = side(own, "left", "start", borders.get(c.col == 0 ? "left" : "insideV"));
                c.r = side(own, "right", "end", borders.get(col >= cols.size() ? "right" : "insideV"));
                for (Element e = first(tc); e != null; e = next(e)) block(e, c.blocks, isHead && head != null ? head : base);
                row.cells.add(c);
            }
            t.rows.add(row);
        }
        while (cols.size() < columns) cols.add(72f);
        t.cols = floats(cols);
        // how far down each merged cell reaches
        for (int ri = 0; ri < t.rows.size(); ri++) {
            for (Cell c : t.rows.get(ri).cells) {
                if (!c.mergeDown || c.covered) continue;
                for (int k = ri + 1; k < t.rows.size(); k++) {
                    boolean goesOn = false;
                    for (Cell below : t.rows.get(k).cells) goesOn |= below.col == c.col && below.covered;
                    if (!goesOn) break;
                    c.rows++;
                }
            }
        }
        return t;
    }

    private Line side(Element own, String name, String other, Line fallback) {
        Element e = child(own, name);
        if (e == null && other != null) e = child(own, other);
        return e == null ? fallback : border(e);
    }
}
