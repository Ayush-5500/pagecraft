package app.pagecraft.pdf;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Turns a PDF's text into an editable Word or PowerPoint file: each page's letters are put back into
 * lines and paragraphs. Pictures and the exact layout are not carried, and scanned pages have no text.
 * shortcut: two-byte fonts are assumed to use Identity encoding (what Word, Chrome and others write);
 * text in other East Asian encodings comes out unreadable and the page is left out.
 */
public final class PdfText {
    private PdfText() {}

    private static final int MAX_CHARS = 2_000_000, MAX_FORMS = 2000, MAX_DEPTH = 8, MAX_MAP = 70000;

    /** Writes out as .pptx (slides) or .docx. Returns how many pages had no readable text. */
    public static int convert(File pdf, File out, boolean slides) throws IOException {
        List<Office.Section> sections = new ArrayList<>();
        int empty = 0;
        try (PdfReader r = PdfReader.open(pdf, null)) {
            Reading rd = new Reading(r);
            for (PdfReader.Page page : r.pages) {
                Office.Section s = null;
                try {
                    s = rd.page(page);
                } catch (IOException | RuntimeException | StackOverflowError e) {
                    // a page we can't read is counted, not fatal
                }
                if (s == null) empty++;
                else {
                    s.main = sections.isEmpty();
                    sections.add(s);
                }
            }
        }
        if (sections.isEmpty()) {
            throw new IOException("No text could be read from this PDF. It may be a scan (pictures of pages). Use \"Looks the same\" instead");
        }
        if (slides) Office.toSlides(sections, out);
        else DocxText.write(out, sections);
        return empty;
    }

    // ---------------- reading a page ----------------

    private static final class Line {
        final StringBuilder text = new StringBuilder();
        final List<Integer> style = new ArrayList<>(); // per char: 1 bold, 2 italic
        final List<double[]> at = new ArrayList<>();   // per char: left, bottom, right, top on the page
        double start, end, across, size, lastAt;
    }

    private static final class State {
        double[] ctm = {1, 0, 0, 1, 0, 0};
        Font font;
        double size = 1, tc, tw, th = 1, tl, rise;

        State copy() {
            State s = new State();
            s.ctm = ctm; s.font = font; s.size = size; s.tc = tc; s.tw = tw; s.th = th; s.tl = tl; s.rise = rise;
            return s;
        }
    }

    private static final class Reading {
        final PdfReader r;
        final Map<Object, Font> fonts = new HashMap<>();
        List<Line> lines;
        Line line;
        int chars, forms;

        Reading(PdfReader r) { this.r = r; }

        Office.Section page(PdfReader.Page page) throws IOException { return section(lines(page)); }

        List<Line> lines(PdfReader.Page page) throws IOException {
            lines = new ArrayList<>();
            line = null;
            forms = 0;
            Object res = page.dict.containsKey("Resources") ? page.dict.get("Resources") : page.inherited.get("Resources");
            run(PdfOps.contents(page.dict), Pdf.dict(res), new State(), 0);
            return lines;
        }

        private void run(byte[] data, Pdf.Dict res, State st, int depth) throws IOException {
            Parser ps = new Parser(r, ByteBuffer.wrap(data));
            List<Object> a = new ArrayList<>();
            Deque<State> saved = new ArrayDeque<>();
            double[] tm = {1, 0, 0, 1, 0, 0}, lm = tm;
            while (true) {
                ps.skipWs();
                if (ps.p >= ps.len || chars > MAX_CHARS) return;
                Object o = ps.parseAny();
                if (!(o instanceof Parser.Kw)) {
                    if (a.size() < 64) a.add(o);
                    continue;
                }
                switch (((Parser.Kw) o).t) {
                    case "q": if (saved.size() < 1000) saved.push(st.copy()); break;
                    case "Q": if (!saved.isEmpty()) st = saved.pop(); break;
                    case "cm": if (a.size() >= 6) st.ctm = times(six(a), st.ctm); break;
                    case "BT": tm = lm = new double[] {1, 0, 0, 1, 0, 0}; break;
                    case "Tc": st.tc = num(a, 1); break;
                    case "Tw": st.tw = num(a, 1); break;
                    case "Tz": st.th = num(a, 1) / 100; break;
                    case "TL": st.tl = num(a, 1); break;
                    case "Ts": st.rise = num(a, 1); break;
                    case "Tf":
                        if (a.size() >= 2 && a.get(a.size() - 2) instanceof Pdf.Name) {
                            st.font = font(res, ((Pdf.Name) a.get(a.size() - 2)).v);
                            st.size = num(a, 1);
                        }
                        break;
                    case "Td": tm = lm = move(lm, num(a, 2), num(a, 1)); break;
                    case "TD": st.tl = -num(a, 1); tm = lm = move(lm, num(a, 2), num(a, 1)); break;
                    case "Tm": if (a.size() >= 6) tm = lm = six(a); break;
                    case "T*": tm = lm = move(lm, 0, -st.tl); break;
                    case "Tj": case "TJ": case "'": case "\"": {
                        String op = ((Parser.Kw) o).t;
                        if (a.isEmpty()) break;
                        if (op.equals("\"") && a.size() >= 3) { st.tw = num(a, 3); st.tc = num(a, 2); }
                        if (op.equals("'") || op.equals("\"")) tm = lm = move(lm, 0, -st.tl);
                        Object s = a.get(a.size() - 1);
                        for (Object part : s instanceof List ? (List<?>) s : Collections.singletonList(s)) {
                            if (part instanceof Pdf.Str) tm = show(((Pdf.Str) part).b, st, tm);
                            else if (part instanceof Number) tm = move(tm, -((Number) part).doubleValue() / 1000 * st.size * st.th, 0);
                        }
                        break;
                    }
                    case "Do":
                        if (!a.isEmpty() && a.get(a.size() - 1) instanceof Pdf.Name) form(res, ((Pdf.Name) a.get(a.size() - 1)).v, st, depth);
                        break;
                    case "ID": { // an inline picture: its bytes are not operators
                        int e = ps.indexOf("EI", ps.p + 1);
                        while (e >= 0 && !(Pdf.isWs(ps.b(e - 1)) && (ps.b(e + 2) < 0 || Pdf.isWs(ps.b(e + 2))))) e = ps.indexOf("EI", e + 1);
                        ps.p = e < 0 ? ps.len : e + 2;
                        break;
                    }
                    default:
                }
                a.clear();
            }
        }

        private void form(Pdf.Dict res, String name, State st, int depth) throws IOException {
            if (depth >= MAX_DEPTH || ++forms > MAX_FORMS || res == null) return;
            Pdf.Dict xobjects = Pdf.dict(res.get("XObject"));
            Object o = xobjects == null ? null : Pdf.resolve(xobjects.get(name));
            if (!(o instanceof Pdf.Stream) || !"Form".equals(((Pdf.Stream) o).dict.name("Subtype"))) return;
            Pdf.Stream f = (Pdf.Stream) o;
            State inner = st.copy();
            Object m = Pdf.resolve(f.dict.get("Matrix"));
            if (m instanceof List && ((List<?>) m).size() >= 6) inner.ctm = times(six(new ArrayList<Object>((List<?>) m)), st.ctm);
            Pdf.Dict own = Pdf.dict(f.dict.get("Resources"));
            run(Pdf.decode(f), own != null ? own : res, inner, depth + 1);
        }

        private Font font(Pdf.Dict res, String name) throws IOException {
            Pdf.Dict all = res == null ? null : Pdf.dict(res.get("Font"));
            Object ref = all == null ? null : all.get(name);
            Object key = ref instanceof Pdf.Ref ? (Object) ((Pdf.Ref) ref).num : ref;
            if (ref == null) return null;
            Font f = fonts.get(key);
            if (f == null) {
                Pdf.Dict d = Pdf.dict(ref);
                if (d == null) return null;
                fonts.put(key, f = new Font(d));
            }
            return f;
        }

        /** Places each letter of a string; returns the text matrix after it. */
        private double[] show(byte[] b, State st, double[] tm) {
            Font f = st.font;
            if (f == null) return tm;
            int step = f.two ? 2 : 1;
            for (int i = 0; i + step <= b.length; i += step) {
                int code = f.two ? (b[i] & 0xff) << 8 | b[i + 1] & 0xff : b[i] & 0xff;
                double[] m = times(tm, st.ctm);
                double advance = (f.width(code) * st.size + st.tc + (!f.two && code == 32 ? st.tw : 0)) * st.th;
                glyph(f.text(code), m, st, advance, f.style);
                tm = move(tm, advance, 0);
            }
            return tm;
        }

        private void glyph(String s, double[] m, State st, double advance, int style) {
            double along = Math.hypot(m[0], m[1]), size = Math.abs(st.size) * Math.hypot(m[2], m[3]);
            if (along == 0 || size == 0 || s.isEmpty()) return;
            // measure along and across the writing direction, so turned pages read the same way
            double dx = m[0] / along, dy = m[1] / along;
            double x = m[4] + st.rise * m[2], y = m[5] + st.rise * m[3];
            double at = x * dx + y * dy, across = y * dx - x * dy;
            double end = at + advance * along;
            double ax = dx * advance * along, ay = dy * advance * along, ux = m[2] * st.size, uy = m[3] * st.size; // along the letter, and up it
            double x0 = x - 0.2 * ux, y0 = y - 0.2 * uy, x1 = x + 0.85 * ux, y1 = y + 0.85 * uy;
            double[] box = {Math.min(x0, x1) + Math.min(0, ax), Math.min(y0, y1) + Math.min(0, ay),
                    Math.max(x0, x1) + Math.max(0, ax), Math.max(y0, y1) + Math.max(0, ay)};
            boolean blank = s.trim().isEmpty() || s.equals("\u00a0");
            if (line == null || Math.abs(across - line.across) > 0.5 * Math.max(size, line.size) || at < line.start - 2 * size) {
                if (blank) return;
                line = new Line();
                line.start = at;
                line.across = across;
                line.size = size;
                lines.add(line);
            } else {
                // the same letter drawn again on top of itself is a fake bold or a shadow
                if (Math.abs(at - line.lastAt) < 0.1 * size && line.text.toString().endsWith(s)) return;
                if (at - line.end > 0.2 * size && !blank) add(" ", style, box);
                if (size > line.size && line.text.length() < 3) line.size = size; // a small bullet before the text
            }
            add(blank ? " " : s, style, box);
            line.lastAt = at;
            line.end = end;
        }

        private void add(String s, int style, double[] box) {
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c < 32 || c >= 0xfffe) continue;
                if (c == ' ' && (line.text.length() == 0 || line.text.charAt(line.text.length() - 1) == ' ')) continue;
                line.text.append(c);
                line.style.add(style);
                line.at.add(box);
                chars++;
            }
        }
    }

    // ---------------- finding text on the page ----------------

    /** A line of text and where each of its letters is: left, top, right, bottom as fractions of the page as shown. */
    public static final class Words {
        public final String text;
        public final float[][] at;

        private Words(Line l, double[] box, int rot) {
            text = l.text.toString();
            at = new float[l.at.size()][];
            for (int i = 0; i < at.length; i++) {
                double[] a = l.at.get(i), p = PdfOps.unmap(box, rot, a[0], a[1]), q = PdfOps.unmap(box, rot, a[2], a[3]);
                at[i] = new float[] {(float) Math.min(p[0], q[0]), (float) Math.min(p[1], q[1]), (float) Math.max(p[0], q[0]), (float) Math.max(p[1], q[1])};
            }
        }
    }

    /** The text of one page, line by line; empty for a scan or a page that can't be read. */
    public static List<Words> words(PdfReader r, int page) {
        List<Words> out = new ArrayList<>();
        try {
            PdfReader.Page p = r.pages.get(page);
            Pdf.Dict d = new Pdf.Dict(p.inherited);
            d.putAll(p.dict);
            double[] box = PdfOps.box(d);
            int rot = PdfOps.norm(Pdf.intOf(d.get("Rotate"), 0));
            for (Line l : new Reading(r).lines(p)) if (l.text.length() > 0) out.add(new Words(l, box, rot));
        } catch (IOException | RuntimeException | StackOverflowError e) {
            // nothing to find on this page
        }
        return out;
    }

    /** Where the words are found: one entry for each match, holding a box for each line it touches. Capitals and extra spaces don't matter. */
    public static List<List<float[]>> find(List<Words> page, String what) {
        StringBuilder all = new StringBuilder();
        List<float[]> at = new ArrayList<>(); // null between lines
        for (Words w : page) {
            for (int i = 0; i < w.text.length(); i++) {
                char c = Character.toLowerCase(w.text.charAt(i));
                all.append(c == '\u00a0' ? ' ' : c);
                at.add(w.at[i]);
            }
            if (all.charAt(all.length() - 1) != ' ') {
                all.append(' ');
                at.add(null);
            }
        }
        StringBuilder q = new StringBuilder();
        for (char c : what.trim().replaceAll("\\s+", " ").toCharArray()) q.append(Character.toLowerCase(c));
        List<List<float[]>> out = new ArrayList<>();
        if (q.length() == 0) return out;
        for (int i = all.indexOf(q.toString()); i >= 0; i = all.indexOf(q.toString(), i + q.length())) {
            List<float[]> boxes = new ArrayList<>();
            float[] box = null;
            for (int k = i; k < i + q.length(); k++) {
                float[] a = at.get(k);
                if (a == null) { box = null; continue; }
                if (box == null || a[1] >= box[3] || a[3] <= box[1]) boxes.add(box = a.clone());
                else {
                    box[0] = Math.min(box[0], a[0]); box[1] = Math.min(box[1], a[1]);
                    box[2] = Math.max(box[2], a[2]); box[3] = Math.max(box[3], a[3]);
                }
            }
            if (!boxes.isEmpty()) out.add(boxes);
        }
        return out;
    }

    // ---------------- lines into paragraphs ----------------

    private static final Pattern NUMBERED = Pattern.compile("^(\\d{1,3}|[a-z])[.)] ");

    private static boolean bullet(char c) { return "\u2022\uf0b7\uf0a7\u25aa\u25e6\u25cf\u2023\uf0d8".indexOf(c) >= 0; }

    /** A page's lines as headings and paragraphs; null when there is no readable text. */
    private static Office.Section section(List<Line> lines) {
        int total = 0, unknown = 0;
        List<double[]> sizes = new ArrayList<>();
        for (Line l : lines) {
            int n = 0;
            for (int i = 0; i < l.text.length(); i++) {
                char c = l.text.charAt(i);
                if (c == ' ') continue;
                n++;
                if (c == '\ufffd') unknown++;
            }
            total += n;
            sizes.add(new double[] {l.size, n});
        }
        if (total == 0 || unknown > 0.3 * total) return null;
        Collections.sort(sizes, (p, q) -> Double.compare(p[0], q[0]));
        double median = 0, seen = 0;
        for (double[] s : sizes) {
            median = s[0];
            seen += s[1];
            if (seen >= total / 2.0) break;
        }
        Office.Section out = new Office.Section();
        int from = 0;
        Line first = lines.get(0);
        if (first.size >= 1.25 * median && first.text.length() <= 150) {
            out.title = first.text.toString().trim();
            from = 1;
        }
        Office.Para para = null;
        Line prev = null;
        StringBuilder text = new StringBuilder();
        List<Integer> style = new ArrayList<>();
        for (int k = from; k < lines.size(); k++) {
            Line l = lines.get(k);
            String s = l.text.toString();
            if (s.trim().isEmpty()) continue;
            boolean dot = bullet(s.charAt(0));
            if (l.size >= 1.25 * median) Collections.fill(l.style, 1); // a heading further down the page
            boolean fresh = para == null || dot || NUMBERED.matcher(s).find();
            if (!fresh) {
                double gap = prev.across - l.across;
                // shortcut: double-spaced text gives one paragraph per line; compare with the page's usual spacing if that matters
                fresh = gap <= 0 || gap > 1.6 * l.size || Math.abs(l.size - prev.size) > 0.15 * prev.size
                        || roomFor(lines, prev, l);
            }
            if (fresh) {
                finish(out, para, text, style);
                para = new Office.Para();
                int skip = 0;
                if (dot) {
                    para.list = 1;
                    skip = 1;
                    while (skip < s.length() && s.charAt(skip) == ' ') skip++;
                }
                append(text, style, l, skip);
            } else {
                char end = text.charAt(text.length() - 1);
                if (end != ' ' && end != '-') {
                    text.append(' ');
                    style.add(style.get(style.size() - 1));
                }
                append(text, style, l, 0);
            }
            if (text.length() == 0) para = null; // a bullet on its own line: its text starts the next one
            prev = l;
        }
        finish(out, para, text, style);
        return out.empty() ? null : out;
    }

    /** True when next's first word would have fitted after prev, so the break between them was meant. */
    private static boolean roomFor(List<Line> lines, Line prev, Line next) {
        double edge = prev.end;
        for (Line l : lines) { // the right edge of this column: lines that start about where prev does
            if (Math.abs(l.start - prev.start) < 6 * prev.size) edge = Math.max(edge, l.end);
        }
        String s = next.text.toString();
        int space = s.indexOf(' ');
        double word = (next.end - next.start) * (space < 0 ? s.length() : space) / s.length();
        return prev.end + word + 1.5 * next.size < edge;
    }

    private static void append(StringBuilder text, List<Integer> style, Line l, int skip) {
        text.append(l.text, skip, l.text.length());
        style.addAll(l.style.subList(skip, l.style.size()));
    }

    private static void finish(Office.Section out, Office.Para para, StringBuilder text, List<Integer> style) {
        if (para != null && text.toString().trim().length() > 0) {
            int from = 0;
            for (int i = 1; i <= text.length(); i++) {
                if (i < text.length() && style.get(i).equals(style.get(from))) continue;
                int s = style.get(from);
                para.runs.add(new Office.Run(text.substring(from, i), (s & 1) != 0, (s & 2) != 0, false));
                from = i;
            }
            out.blocks.add(para);
        }
        text.setLength(0);
        style.clear();
    }

    // ---------------- fonts ----------------

    private static final String[] NAMES = ("space= |exclam=!|quotedbl=\"|numbersign=#|dollar=$|percent=%|ampersand=&|quotesingle='|parenleft=(|parenright=)|"
            + "asterisk=*|plus=+|comma=,|hyphen=-|period=.|slash=/|zero=0|one=1|two=2|three=3|four=4|five=5|six=6|seven=7|eight=8|nine=9|colon=:|"
            + "semicolon=;|less=<|equal==|greater=>|question=?|at=@|bracketleft=[|backslash=\\|bracketright=]|underscore=_|braceleft={|bar=\u007c|"
            + "braceright=}|bullet=\u2022|quoteleft=\u2018|quoteright=\u2019|quotedblleft=\u201c|quotedblright=\u201d|endash=\u2013|emdash=\u2014|"
            + "ellipsis=\u2026|fi=fi|fl=fl|ff=ff|ffi=ffi|ffl=ffl|degree=\u00b0|copyright=\u00a9|registered=\u00ae|trademark=\u2122|Euro=\u20ac|"
            + "sterling=\u00a3|yen=\u00a5|section=\u00a7|multiply=\u00d7|divide=\u00f7|minus=\u2212|nbspace= ").split("(?<!=)\\|");

    private static String glyphName(String n) {
        if (n.length() == 1) return n;
        for (String e : NAMES) {
            int eq = e.indexOf('=');
            if (eq == n.length() && e.startsWith(n)) return e.substring(eq + 1);
        }
        try {
            if (n.startsWith("uni") && n.length() >= 7) return String.valueOf((char) Integer.parseInt(n.substring(3, 7), 16));
            if (n.startsWith("u") && n.length() >= 5 && n.length() <= 7) return new String(Character.toChars(Integer.parseInt(n.substring(1), 16)));
        } catch (IllegalArgumentException e) {
            // not a code after all
        }
        return "\ufffd";
    }

    private static final class Font {
        boolean two;
        int style;
        final Map<Integer, String> uni = new HashMap<>();
        String[] simple;
        final Map<Integer, Double> widths = new HashMap<>();
        double missing = 0.5;

        Font(Pdf.Dict d) throws IOException {
            String base = d.name("BaseFont");
            if (base != null) {
                if (base.contains("Bold") || base.contains("Black") || base.contains("Heavy")) style |= 1;
                if (base.contains("Italic") || base.contains("Oblique")) style |= 2;
                if (base.contains("Courier")) missing = 0.6;
            }
            two = "Type0".equals(d.name("Subtype"));
            if (two) composite(d);
            else simple(d);
            Object tu = Pdf.resolve(d.get("ToUnicode"));
            if (tu instanceof Pdf.Stream) {
                try {
                    cmap(Pdf.decode((Pdf.Stream) tu));
                } catch (IOException | RuntimeException e) {
                    // fall back to the encoding
                }
            }
        }

        String text(int code) {
            String s = uni.get(code);
            if (s != null) return s;
            return simple != null && code < 256 ? simple[code] : "\ufffd";
        }

        double width(int code) {
            Double w = widths.get(code);
            return w != null ? w : missing;
        }

        private void composite(Pdf.Dict d) {
            Object kids = Pdf.resolve(d.get("DescendantFonts"));
            Pdf.Dict c = kids instanceof List && !((List<?>) kids).isEmpty() ? Pdf.dict(((List<?>) kids).get(0)) : null;
            missing = 1;
            if (c == null) return;
            missing = Pdf.intOf(c.get("DW"), 1000) / 1000.0;
            Object w = Pdf.resolve(c.get("W"));
            if (!(w instanceof List)) return;
            List<?> l = (List<?>) w;
            for (int i = 0; i + 1 < l.size() && widths.size() < MAX_MAP; ) {
                int first = Pdf.intOf(l.get(i), 0);
                Object next = Pdf.resolve(l.get(i + 1));
                if (next instanceof List) {
                    for (Object x : (List<?>) next) widths.put(first++, Pdf.intOf(x, 0) / 1000.0);
                    i += 2;
                } else {
                    if (i + 2 >= l.size()) return;
                    int last = Math.min(Pdf.intOf(next, 0), 0xffff);
                    double v = Pdf.intOf(l.get(i + 2), 0) / 1000.0;
                    for (int k = Math.max(0, first); k <= last && widths.size() < MAX_MAP; k++) widths.put(k, v);
                    i += 3;
                }
            }
        }

        private void simple(Pdf.Dict d) {
            Object enc = Pdf.resolve(d.get("Encoding"));
            Pdf.Dict ed = enc instanceof Pdf.Dict ? (Pdf.Dict) enc : null;
            String baseName = enc instanceof Pdf.Name ? ((Pdf.Name) enc).v : ed != null ? ed.name("BaseEncoding") : null;
            Charset cs = Charset.forName("windows-1252");
            if ("MacRomanEncoding".equals(baseName) && Charset.isSupported("x-MacRoman")) cs = Charset.forName("x-MacRoman");
            byte[] all = new byte[256];
            for (int i = 0; i < 256; i++) all[i] = (byte) i;
            String decoded = new String(all, cs);
            simple = new String[256];
            Arrays.fill(simple, "\ufffd");
            for (int i = 32; i < 256 && i < decoded.length(); i++) simple[i] = String.valueOf(decoded.charAt(i));
            Object diff = ed == null ? null : Pdf.resolve(ed.get("Differences"));
            if (diff instanceof List) {
                int code = 0;
                for (Object x : (List<?>) diff) {
                    Object v = Pdf.resolve(x);
                    if (v instanceof Number) code = ((Number) v).intValue();
                    else if (v instanceof Pdf.Name && code >= 0 && code < 256) simple[code++] = glyphName(((Pdf.Name) v).v);
                }
            }
            double scale = 0.001;
            Object fm = Pdf.resolve(d.get("FontMatrix")); // Type3 fonts have their own units
            if (fm instanceof List && !((List<?>) fm).isEmpty() && Pdf.resolve(((List<?>) fm).get(0)) instanceof Number) {
                scale = Math.abs(((Number) Pdf.resolve(((List<?>) fm).get(0))).doubleValue());
            }
            Pdf.Dict desc = Pdf.dict(d.get("FontDescriptor"));
            if (desc != null && Pdf.intOf(desc.get("MissingWidth"), 0) > 0) missing = Pdf.intOf(desc.get("MissingWidth"), 0) * scale;
            Object w = Pdf.resolve(d.get("Widths"));
            if (w instanceof List) {
                int code = Pdf.intOf(d.get("FirstChar"), 0);
                for (Object x : (List<?>) w) {
                    Object v = Pdf.resolve(x);
                    if (v instanceof Number && widths.size() < 512) widths.put(code, ((Number) v).doubleValue() * scale);
                    code++;
                }
            }
        }

        /** Reads a ToUnicode map: which letters each code stands for. */
        private void cmap(byte[] data) throws IOException {
            Parser ps = new Parser(null, ByteBuffer.wrap(data));
            List<Object> a = new ArrayList<>();
            while (uni.size() < MAX_MAP) {
                ps.skipWs();
                if (ps.p >= ps.len) return;
                Object o = ps.parseAny();
                if (!(o instanceof Parser.Kw)) {
                    if (a.size() < 1000) a.add(o);
                    continue;
                }
                String k = ((Parser.Kw) o).t;
                if (k.equals("endbfchar")) {
                    for (int i = 0; i + 1 < a.size(); i += 2) {
                        if (a.get(i) instanceof Pdf.Str && a.get(i + 1) instanceof Pdf.Str) {
                            uni.put(code((Pdf.Str) a.get(i)), utf16(((Pdf.Str) a.get(i + 1)).b, 0));
                        }
                    }
                } else if (k.equals("endbfrange")) {
                    for (int i = 0; i + 2 < a.size(); i += 3) {
                        if (!(a.get(i) instanceof Pdf.Str) || !(a.get(i + 1) instanceof Pdf.Str)) continue;
                        int lo = code((Pdf.Str) a.get(i)), hi = Math.min(code((Pdf.Str) a.get(i + 1)), lo + 0xffff);
                        Object to = a.get(i + 2);
                        for (int c = lo; c <= hi && uni.size() < MAX_MAP; c++) {
                            if (to instanceof Pdf.Str) uni.put(c, utf16(((Pdf.Str) to).b, c - lo));
                            else if (to instanceof List && c - lo < ((List<?>) to).size() && ((List<?>) to).get(c - lo) instanceof Pdf.Str) {
                                uni.put(c, utf16(((Pdf.Str) ((List<?>) to).get(c - lo)).b, 0));
                            }
                        }
                    }
                }
                a.clear();
            }
        }

        private static int code(Pdf.Str s) {
            int v = 0;
            for (byte x : s.b) v = v << 8 | x & 0xff;
            return v;
        }

        private static String utf16(byte[] b, int plus) {
            char[] c = new char[Math.min(b.length / 2, 32)];
            if (c.length == 0) return b.length == 1 ? String.valueOf((char) ((b[0] & 0xff) + plus)) : "";
            for (int i = 0; i < c.length; i++) c[i] = (char) ((b[2 * i] & 0xff) << 8 | b[2 * i + 1] & 0xff);
            c[c.length - 1] += plus;
            return new String(c);
        }
    }

    // ---------------- numbers ----------------

    /** The nth number from the end of the operands (1 = last). */
    private static double num(List<?> a, int back) {
        int i = a.size() - back;
        return i >= 0 && a.get(i) instanceof Number ? ((Number) a.get(i)).doubleValue() : 0;
    }

    private static double[] six(List<Object> a) {
        double[] m = new double[6];
        for (int i = 0; i < 6; i++) m[i] = num(a, 6 - i);
        return m;
    }

    static double[] times(double[] a, double[] b) {
        return new double[] {
                a[0] * b[0] + a[1] * b[2], a[0] * b[1] + a[1] * b[3],
                a[2] * b[0] + a[3] * b[2], a[2] * b[1] + a[3] * b[3],
                a[4] * b[0] + a[5] * b[2] + b[4], a[4] * b[1] + a[5] * b[3] + b[5]};
    }

    private static double[] move(double[] m, double x, double y) {
        return times(new double[] {1, 0, 0, 1, x, y}, m);
    }
}
