package app.pagecraft.pdf;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Word to PowerPoint and back, with editable text. Carries titles, paragraphs, bullets, numbering,
 * bold/italic/underline, pictures and tables (cell text only).
 * shortcut: charts, SmartArt, drawn shapes, speaker notes, headers, footnotes, colours and fonts are not carried.
 */
public final class Office {
    private Office() {}

    interface Block {}

    static final class Run {
        final String text;
        final boolean b, i, u;

        Run(String text, boolean b, boolean i, boolean u) {
            this.text = text; this.b = b; this.i = i; this.u = u;
        }
    }

    static final class Para implements Block {
        final List<Run> runs = new ArrayList<>();
        int level, list, number; // list: 0 none, 1 bullet, 2 numbered

        String text() {
            StringBuilder s = new StringBuilder();
            for (Run r : runs) s.append(r.text);
            return s.toString();
        }
    }

    static final class Pic implements Block {
        byte[] data;
        String ext;
        long cx, cy; // EMU
    }

    static final class Table implements Block {
        final List<List<String>> rows = new ArrayList<>();
    }

    static final class Section {
        String title = "";
        boolean main; // the document's own title
        final List<Block> blocks = new ArrayList<>();

        boolean empty() { return title.isEmpty() && blocks.isEmpty(); }
    }

    public static final class Result {
        public boolean toSlides;
        public int slides, skipped; // skipped: charts, SmartArt and the like
    }

    private static final String LOCKED = "This file has a password. Open it in Word or PowerPoint, remove the password, and try again";

    /** True for an old .doc, false for an old .ppt. */
    private static boolean oldWord(Cfb c) throws IOException {
        if (c.has("WordDocument")) return true;
        if (c.has("PowerPoint Document")) return false;
        throw new IOException(c.has("EncryptedPackage") ? LOCKED : "This is not a Word or PowerPoint file");
    }

    /**
     * The file itself, or a temporary .docx/.pptx rebuilt from an old .doc/.ppt, which the caller deletes.
     * forDrawing keeps the decorations a slide design draws; skipped[0] gets what could not be carried.
     */
    static File modern(File f, boolean forDrawing, int[] skipped) throws IOException {
        if (!Cfb.is(f)) return f;
        Cfb c = new Cfb(f);
        boolean word = oldWord(c);
        File t = File.createTempFile("old", word ? ".docx" : ".pptx");
        boolean done = false;
        try {
            skipped[0] += word ? DocIn.write(c, t) : PptIn.write(c, t, forDrawing);
            done = true;
        } finally {
            if (!done) t.delete();
        }
        return t;
    }

    /** True for a Word file, false for a PowerPoint file; says why when it is neither. */
    public static boolean isWord(File f) throws IOException {
        if (Cfb.is(f)) return oldWord(new Cfb(f));
        try (ZipFile z = new ZipFile(f)) {
            String main = mainPart(new Reader(z));
            if (main.startsWith("word/")) return true;
            if (main.startsWith("ppt/")) return false;
        } catch (java.util.zip.ZipException e) {
            // falls through to the message below
        }
        throw new IOException("This is not a Word or PowerPoint file");
    }

    /** Writes a .pptx from a Word file, or a .docx from a PowerPoint file. */
    public static Result convert(File in, File out) throws IOException {
        Result r = new Result();
        r.toSlides = isWord(in);
        int[] lost = {0};
        File use = modern(in, false, lost);
        try (ZipFile z = new ZipFile(use)) {
            Reader rd = new Reader(z);
            List<Section> sections = r.toSlides ? rd.word() : rd.slides();
            r.skipped = rd.skipped + lost[0];
            boolean any = false;
            for (Section s : sections) any |= !s.empty();
            if (!any) throw new IOException("No text or pictures were found in this file");
            if (r.toSlides) r.slides = toSlides(sections, out);
            else DocxText.write(out, sections);
        } finally {
            if (use != in) use.delete();
        }
        return r;
    }

    // ---- splitting long sections over several slides ----

    private static final int LINES = 12, LINES_NO_TITLE = 16, CHARS = 85, CHARS_BESIDE_PICTURE = 45;

    static int toSlides(List<Section> sections, File out) throws IOException {
        int count = 0;
        try (PptxOut pptx = new PptxOut(out)) {
            for (Section s : sections) {
                if (s.empty()) continue;
                List<Para> paras = new ArrayList<>();
                List<Pic> pics = new ArrayList<>();
                boolean hasPics = false;
                for (Block b : s.blocks) hasPics |= b instanceof Pic;
                int max = s.title.isEmpty() ? LINES_NO_TITLE : LINES, wide = hasPics ? CHARS_BESIDE_PICTURE : CHARS;
                int lines = 0, before = count;
                for (Block b : s.blocks) {
                    if (b instanceof Para) {
                        for (Para p : cut((Para) b, wide * (max - 2))) {
                            int need = Math.max(1, (p.text().length() + wide - 1) / wide);
                            for (char c : p.text().toCharArray()) if (c == '\n') need++;
                            if (lines + need > max && !paras.isEmpty()) {
                                pptx.addSlide(s.title, s.main, paras, pics, null);
                                count++;
                                paras.clear(); pics.clear(); lines = 0;
                            }
                            paras.add(p);
                            lines += need;
                        }
                    } else if (b instanceof Pic) {
                        if (pics.size() == 3) {
                            pptx.addSlide(s.title, s.main, paras, pics, null);
                            count++;
                            paras.clear(); pics.clear(); lines = 0;
                        }
                        pics.add((Pic) b);
                    } else { // a table gets a slide (or several) to itself, after the text before it
                        if (!paras.isEmpty() || !pics.isEmpty()) {
                            pptx.addSlide(s.title, s.main, paras, pics, null);
                            count++;
                            paras.clear(); pics.clear(); lines = 0;
                        }
                        List<List<String>> rows = ((Table) b).rows;
                        for (int i = 0; i < rows.size(); i += 12) {
                            Table part = new Table();
                            part.rows.addAll(rows.subList(i, Math.min(i + 12, rows.size())));
                            pptx.addSlide(s.title, s.main, paras, pics, part);
                            count++;
                        }
                    }
                }
                if (!paras.isEmpty() || !pics.isEmpty() || count == before) {
                    pptx.addSlide(s.title, s.main, paras, pics, null);
                    count++;
                }
            }
        }
        return count;
    }

    /** Breaks a very long paragraph at word ends; only the first piece keeps its bullet. */
    private static List<Para> cut(Para p, int size) {
        List<Para> out = new ArrayList<>();
        Para cur = new Para();
        cur.level = p.level; cur.list = p.list; cur.number = p.number;
        int len = 0;
        for (Run r : p.runs) {
            String t = r.text;
            while (len + t.length() > size) {
                int at = t.lastIndexOf(' ', size - len);
                if (at <= 0) at = len == 0 ? size : 0;
                if (at > 0) cur.runs.add(new Run(t.substring(0, at), r.b, r.i, r.u));
                out.add(cur);
                cur = new Para();
                cur.level = p.level;
                t = t.substring(at).trim();
                len = 0;
            }
            cur.runs.add(new Run(t, r.b, r.i, r.u));
            len += t.length();
        }
        out.add(cur);
        return out;
    }

    // ---- XML helpers ----

    /** Text made safe to put inside XML. */
    static String xml(String s) {
        StringBuilder o = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (c == '&') o.append("&amp;");
            else if (c == '<') o.append("&lt;");
            else if (c == '>') o.append("&gt;");
            else if (c == '"') o.append("&quot;");
            else if (c == '\t' || c == '\n' || c >= 0x20 && c < 0xD800 || c >= 0xE000 && c <= 0xFFFD || c >= 0x10000) o.appendCodePoint(c);
        }
        return o.toString();
    }

    static Element first(Element e) { return element(e == null ? null : e.getFirstChild()); }

    static Element next(Element e) { return element(e.getNextSibling()); }

    static Element element(Node n) {
        while (n != null && !(n instanceof Element)) n = n.getNextSibling();
        return (Element) n;
    }

    static String name(Element e) { return e.getLocalName(); }

    static Element child(Element e, String name) {
        for (Element c = first(e); c != null; c = next(c)) if (name(c).equals(name)) return c;
        return null;
    }

    static Element path(Element e, String... names) {
        for (String n : names) e = child(e, n);
        return e;
    }

    /** First element of this name anywhere inside, or null. */
    static Element find(Element e, String name) {
        for (Element c = first(e); c != null; c = next(c)) {
            if (name(c).equals(name)) return c;
            Element deep = find(c, name);
            if (deep != null) return deep;
        }
        return null;
    }

    /** An attribute by its short name. relationship picks r:id over a plain id. */
    static String attr(Element e, String name, boolean relationship) {
        if (e == null) return "";
        NamedNodeMap m = e.getAttributes();
        for (int i = 0; i < m.getLength(); i++) {
            Node a = m.item(i);
            String ns = a.getNamespaceURI();
            if (name.equals(a.getLocalName()) && relationship == (ns != null && ns.endsWith("/relationships"))) return a.getNodeValue();
        }
        return "";
    }

    static String attr(Element e, String name) { return attr(e, name, false); }

    static int number(String s, int fallback) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    static long big(String s) {
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    // ---- reading ----

    static String mainPart(Reader rd) throws IOException {
        for (String[] rel : rd.rels("").values()) if (rel[1].endsWith("/officeDocument")) return rel[0];
        return "";
    }

    static final class Reader {
        private final ZipFile zip;
        // shortcut: all pictures are held in memory until writing; copy them from the zip at write time if big files run out
        private long total; // uncompressed bytes read, to stop a file that unpacks to something huge
        int skipped;
        private final Map<String, Integer> styleLevel = new HashMap<>(); // style id to heading level
        private final Map<String, String[]> styleList = new HashMap<>(); // style id to {numId, level}
        private final Map<String, String> numFormat = new HashMap<>(); // "numId:level" to format
        private final Map<String, Integer> counts = new HashMap<>();
        private Map<String, String[]> rels; // of the part being read
        private List<Section> out;

        Reader(ZipFile zip) { this.zip = zip; }

        byte[] bytes(String name) throws IOException {
            ZipEntry e = zip.getEntry(name);
            if (e == null) return null;
            try (InputStream in = zip.getInputStream(e)) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > 150L << 20) throw new IOException("This file is too big to convert on a phone");
                    o.write(buf, 0, n);
                }
                return o.toByteArray();
            }
        }

        Element xmlPart(String name) throws IOException {
            byte[] data = bytes(name);
            if (data == null) return null;
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            try {
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception e) {
                // Android's parser does not know this switch, and never loads outside entities anyway
            }
            try {
                return f.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(data)).getDocumentElement();
            } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException e) {
                throw new IOException("This file is damaged and couldn't be read");
            }
        }

        /** Relationship id to {path inside the zip, type} for one part. */
        Map<String, String[]> rels(String part) throws IOException {
            int cut = part.lastIndexOf('/') + 1;
            String dir = part.substring(0, cut);
            Map<String, String[]> m = new HashMap<>();
            Element root = xmlPart(dir + "_rels/" + part.substring(cut) + ".rels");
            for (Element r = first(root); r != null; r = next(r)) {
                if ("External".equals(attr(r, "TargetMode"))) continue;
                String t = attr(r, "Target");
                String full = t.startsWith("/") ? t.substring(1) : dir + t;
                List<String> seg = new ArrayList<>();
                for (String s : full.split("/")) {
                    if (s.equals("..")) { if (!seg.isEmpty()) seg.remove(seg.size() - 1); }
                    else if (!s.isEmpty() && !s.equals(".")) seg.add(s);
                }
                m.put(attr(r, "Id"), new String[] {String.join("/", seg), attr(r, "Type")});
            }
            return m;
        }

        private Pic picture(String relId, long cx, long cy) throws IOException {
            String[] rel = rels.get(relId);
            if (rel == null) return null;
            String ext = rel[0].substring(rel[0].lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT);
            if (!ext.matches("png|jpe?g|gif|bmp|tiff?|emf|wmf")) { skipped++; return null; }
            Pic p = new Pic();
            p.data = bytes(rel[0]);
            if (p.data == null) return null;
            p.ext = ext;
            p.cx = cx;
            p.cy = cy;
            if (cx <= 0 || cy <= 0) { // no size in the file: keep the picture's own shape
                int[] px = pixels(p.data);
                p.cx = 3600000;
                p.cy = px == null ? 2700000 : Math.max(1, 3600000L * px[1] / px[0]);
            }
            return p;
        }

        /** Width and height from a PNG, GIF or JPEG header, or null. */
        private static int[] pixels(byte[] d) {
            int w = 0, h = 0;
            if (d.length > 24 && d[1] == 'P' && d[2] == 'N') {
                w = be(d, 16, 4);
                h = be(d, 20, 4);
            } else if (d.length > 10 && d[0] == 'G' && d[1] == 'I') {
                w = (d[6] & 255) | (d[7] & 255) << 8;
                h = (d[8] & 255) | (d[9] & 255) << 8;
            } else if (d.length > 4 && d[0] == (byte) 0xFF && d[1] == (byte) 0xD8) {
                for (int i = 2; i + 9 < d.length && d[i] == (byte) 0xFF; i += 2 + be(d, i + 2, 2)) {
                    int m = d[i + 1] & 255;
                    if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
                        h = be(d, i + 5, 2);
                        w = be(d, i + 7, 2);
                        break;
                    }
                }
            }
            return w > 0 && h > 0 ? new int[] {w, h} : null;
        }

        private static int be(byte[] d, int at, int n) {
            int v = 0;
            for (int i = 0; i < n; i++) v = v << 8 | (d[at + i] & 255);
            return v;
        }

        // ---- Word ----

        List<Section> word() throws IOException {
            String main = mainPart(this);
            Map<String, String[]> own = rels(main);
            for (String[] r : own.values()) {
                if (r[1].endsWith("/styles")) styles(xmlPart(r[0]));
                if (r[1].endsWith("/numbering")) numbering(xmlPart(r[0]));
            }
            rels = own;
            out = new ArrayList<>();
            out.add(new Section());
            Element root = xmlPart(main);
            blocks(child(root, "body"));
            return out;
        }

        private void styles(Element root) {
            for (Element s = first(root); s != null; s = next(s)) {
                if (!name(s).equals("style")) continue;
                String id = attr(s, "styleId"), n = attr(child(s, "name"), "val").toLowerCase(java.util.Locale.ROOT);
                if (n.equals("title")) styleLevel.put(id, 0);
                else if (n.startsWith("heading ")) styleLevel.put(id, number(n.substring(8), 9));
                Element num = path(s, "pPr", "numPr");
                if (num != null) styleList.put(id, new String[] {attr(child(num, "numId"), "val"), attr(child(num, "ilvl"), "val")});
            }
        }

        private void numbering(Element root) {
            Map<String, Map<String, String>> abstracts = new HashMap<>();
            for (Element a = first(root); a != null; a = next(a)) {
                if (!name(a).equals("abstractNum")) continue;
                Map<String, String> levels = new HashMap<>();
                for (Element l = first(a); l != null; l = next(l)) {
                    if (name(l).equals("lvl")) levels.put(attr(l, "ilvl"), attr(child(l, "numFmt"), "val"));
                }
                abstracts.put(attr(a, "abstractNumId"), levels);
            }
            for (Element n = first(root); n != null; n = next(n)) {
                if (!name(n).equals("num")) continue;
                Map<String, String> levels = abstracts.get(attr(child(n, "abstractNumId"), "val"));
                if (levels == null) continue;
                for (Map.Entry<String, String> l : levels.entrySet()) numFormat.put(attr(n, "numId") + ":" + l.getKey(), l.getValue());
            }
        }

        private Section last() { return out.get(out.size() - 1); }

        private void newSection() {
            if (!last().empty()) out.add(new Section());
        }

        private void blocks(Element parent) throws IOException {
            for (Element e = first(parent); e != null; e = next(e)) {
                switch (name(e)) {
                    case "p": paragraph(e); break;
                    case "tbl": table(e); break;
                    case "sdt": blocks(child(e, "sdtContent")); break;
                    case "customXml": case "ins": case "moveTo": blocks(e); break;
                    default: break;
                }
            }
        }

        private void paragraph(Element p) throws IOException {
            Element pr = child(p, "pPr");
            String style = attr(child(pr, "pStyle"), "val");
            Integer heading = styleLevel.get(style);
            if (child(pr, "pageBreakBefore") != null) newSection();
            Para para = new Para();
            List<Block> after = new ArrayList<>(); // pictures and text boxes anchored in this paragraph
            boolean[] breaks = new boolean[1];
            runs(p, para, after, breaks);
            String text = para.text().trim();
            if (heading != null && heading <= 2 && !text.isEmpty()) {
                newSection();
                last().title = text.replace('\n', ' ');
                last().main = heading == 0;
                counts.clear();
            } else if (!text.isEmpty()) {
                if (heading != null) {
                    for (int i = 0; i < para.runs.size(); i++) {
                        Run r = para.runs.get(i);
                        para.runs.set(i, new Run(r.text, true, r.i, r.u));
                    }
                }
                Element num = child(pr, "numPr");
                String[] styled = styleList.get(style);
                String numId = num != null ? attr(child(num, "numId"), "val") : styled != null ? styled[0] : "";
                int level = number(num != null ? attr(child(num, "ilvl"), "val") : styled != null ? styled[1] : "", 0);
                String format = numFormat.get(numId + ":" + level);
                if (heading == null && format != null && !format.equals("none")) {
                    para.level = level;
                    para.list = format.equals("bullet") ? 1 : 2;
                    if (para.list == 2) para.number = count(numId, level);
                }
                last().blocks.add(para);
            }
            last().blocks.addAll(after);
            if (breaks[0]) newSection();
        }

        private int count(String list, int level) {
            int n = counts.merge(list + ":" + level, 1, Integer::sum);
            for (int l = level + 1; l < 9; l++) counts.remove(list + ":" + l);
            return n;
        }

        private void runs(Element parent, Para para, List<Block> after, boolean[] breaks) throws IOException {
            for (Element e = first(parent); e != null; e = next(e)) {
                switch (name(e)) {
                    case "r": run(e, para, after, breaks); break;
                    case "hyperlink": case "ins": case "moveTo": case "smartTag": case "fldSimple": case "customXml":
                        runs(e, para, after, breaks); break;
                    case "sdt": runs(child(e, "sdtContent"), para, after, breaks); break;
                    default: break; // deleted and moved-away text is left out
                }
            }
        }

        private void run(Element r, Para para, List<Block> after, boolean[] breaks) throws IOException {
            Element pr = child(r, "rPr");
            boolean b = on(pr, "b"), i = on(pr, "i"), u = on(pr, "u");
            StringBuilder t = new StringBuilder();
            for (Element e = first(r); e != null; e = next(e)) {
                switch (name(e)) {
                    case "t": t.append(e.getTextContent()); break;
                    case "tab": t.append('\t'); break;
                    case "noBreakHyphen": t.append('-'); break;
                    case "br":
                        if ("page".equals(attr(e, "type"))) breaks[0] = true;
                        else t.append('\n');
                        break;
                    case "drawing": case "pict": case "object": drawing(e, after); break;
                    case "AlternateContent": { // the same thing twice: read one copy
                        Element choice = child(e, "Choice");
                        drawing(choice != null ? choice : child(e, "Fallback"), after);
                        break;
                    }
                    default: break;
                }
            }
            if (t.length() > 0) para.runs.add(new Run(t.toString(), b, i, u));
        }

        private static boolean on(Element pr, String name) {
            Element e = child(pr, name);
            if (e == null) return false;
            String v = attr(e, "val");
            return !v.equals("0") && !v.equals("false") && !v.equals("none");
        }

        private void drawing(Element d, List<Block> after) throws IOException {
            if (d == null) return;
            Element box = find(d, "txbxContent");
            if (box != null) { // a text box: its paragraphs follow the one it hangs from
                for (Element p = first(box); p != null; p = next(p)) {
                    if (!name(p).equals("p")) continue;
                    Para para = new Para();
                    runs(p, para, after, new boolean[1]);
                    if (!para.text().trim().isEmpty()) after.add(para);
                }
                return;
            }
            Element blip = find(d, "blip"), old = find(d, "imagedata"), size = find(d, "extent");
            String id = blip != null ? attr(blip, "embed", true) : attr(old, "id", true);
            if (blip == null && old == null) {
                if (find(d, "chart") != null || find(d, "relIds") != null) skipped++;
                return;
            }
            Pic p = picture(id, big(attr(size, "cx")), big(attr(size, "cy")));
            if (p != null) after.add(p);
        }

        private void table(Element tbl) throws IOException {
            Table t = new Table();
            for (Element tr = first(tbl); tr != null; tr = next(tr)) {
                if (!name(tr).equals("tr")) continue;
                List<String> row = new ArrayList<>();
                for (Element tc = first(tr); tc != null; tc = next(tc)) {
                    if (name(tc).equals("tc")) row.add(cellText(tc));
                }
                if (!row.isEmpty()) t.rows.add(row);
            }
            if (!t.rows.isEmpty()) last().blocks.add(t);
        }

        private String cellText(Element cell) throws IOException {
            StringBuilder s = new StringBuilder();
            for (Element p = first(cell); p != null; p = next(p)) {
                String line = "";
                if (name(p).equals("p")) {
                    Para para = new Para();
                    List<Block> pictures = new ArrayList<>();
                    runs(p, para, pictures, new boolean[1]);
                    skipped += pictures.size(); // table cells carry text only
                    line = para.text();
                } else if (name(p).equals("tbl") || name(p).equals("tr") || name(p).equals("tc")) {
                    line = cellText(p);
                }
                if (!line.isEmpty()) s.append(s.length() > 0 ? "\n" : "").append(line);
            }
            return s.toString();
        }

        // ---- PowerPoint ----

        List<Section> slides() throws IOException {
            String main = mainPart(this);
            Map<String, String[]> own = rels(main);
            Element root = xmlPart(main);
            out = new ArrayList<>();
            // the order of this list is the order of the slides, whatever the files are called
            for (Element s = first(child(root, "sldIdLst")); s != null; s = next(s)) {
                String[] rel = own.get(attr(s, "id", true));
                if (rel == null) continue;
                rels = rels(rel[0]);
                out.add(new Section());
                shapes(path(xmlPart(rel[0]), "cSld", "spTree"));
            }
            return out;
        }

        // shortcut: shapes are read in the order they were added to the slide, not by where they sit on it
        private void shapes(Element tree) throws IOException {
            for (Element e = first(tree); e != null; e = next(e)) {
                switch (name(e)) {
                    case "sp": shape(e); break;
                    case "grpSp": shapes(e); break;
                    case "AlternateContent": {
                        Element choice = child(e, "Choice");
                        shapes(choice != null ? choice : child(e, "Fallback"));
                        break;
                    }
                    case "pic": {
                        Element size = path(e, "spPr", "xfrm", "ext");
                        Pic p = picture(attr(find(e, "blip"), "embed", true), big(attr(size, "cx")), big(attr(size, "cy")));
                        if (p != null) last().blocks.add(p);
                        break;
                    }
                    case "graphicFrame": {
                        Element tbl = find(e, "tbl");
                        if (tbl == null) { skipped++; break; }
                        Table t = new Table();
                        for (Element tr = first(tbl); tr != null; tr = next(tr)) {
                            if (!name(tr).equals("tr")) continue;
                            List<String> row = new ArrayList<>();
                            for (Element tc = first(tr); tc != null; tc = next(tc)) {
                                if (!name(tc).equals("tc")) continue;
                                StringBuilder cell = new StringBuilder();
                                for (Element p = first(child(tc, "txBody")); p != null; p = next(p)) {
                                    if (!name(p).equals("p")) continue;
                                    String line = text(p).text();
                                    if (!line.isEmpty()) cell.append(cell.length() > 0 ? "\n" : "").append(line);
                                }
                                row.add(cell.toString());
                            }
                            if (!row.isEmpty()) t.rows.add(row);
                        }
                        if (!t.rows.isEmpty()) last().blocks.add(t);
                        break;
                    }
                    default: break;
                }
            }
        }

        private void shape(Element sp) {
            Element ph = path(sp, "nvSpPr", "nvPr", "ph"), body = child(sp, "txBody");
            String type = attr(ph, "type");
            if (body == null || type.equals("dt") || type.equals("ftr") || type.equals("sldNum")) return;
            boolean title = type.equals("title") || type.equals("ctrTitle");
            boolean bulleted = ph != null && (type.isEmpty() || type.equals("body") || type.equals("obj"));
            Map<Integer, Integer> numbers = new HashMap<>();
            for (Element p = first(body); p != null; p = next(p)) {
                if (!name(p).equals("p")) continue;
                Para para = text(p);
                String text = para.text().trim();
                if (text.isEmpty()) continue;
                if (title) {
                    String had = last().title;
                    last().title = (had.isEmpty() ? "" : had + " ") + text.replace('\n', ' ');
                    last().main = type.equals("ctrTitle");
                    continue;
                }
                Element pr = child(p, "pPr");
                para.level = Math.max(0, Math.min(8, number(attr(pr, "lvl"), 0)));
                if (child(pr, "buNone") != null) para.list = 0;
                else if (child(pr, "buAutoNum") != null) para.list = 2;
                else para.list = child(pr, "buChar") != null || child(pr, "buBlip") != null || bulleted ? 1 : 0;
                if (para.list == 2) {
                    int start = number(attr(child(pr, "buAutoNum"), "startAt"), 1);
                    para.number = Math.max(start, numbers.getOrDefault(para.level, 0) + 1);
                    numbers.put(para.level, para.number);
                    for (int l = para.level + 1; l < 9; l++) numbers.remove(l);
                }
                last().blocks.add(para);
            }
        }

        private static Para text(Element p) {
            Para para = new Para();
            for (Element r = first(p); r != null; r = next(r)) {
                if (name(r).equals("br")) para.runs.add(new Run("\n", false, false, false));
                if (!name(r).equals("r") && !name(r).equals("fld")) continue;
                Element pr = child(r, "rPr"), t = child(r, "t");
                if (t == null) continue;
                String b = attr(pr, "b"), i = attr(pr, "i"), u = attr(pr, "u");
                para.runs.add(new Run(t.getTextContent(), b.equals("1") || b.equals("true"), i.equals("1") || i.equals("true"),
                        !u.isEmpty() && !u.equals("none")));
            }
            return para;
        }
    }
}
