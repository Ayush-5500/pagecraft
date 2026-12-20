package app.pagecraft.pdf;

import static app.pagecraft.pdf.Office.attr;
import static app.pagecraft.pdf.Office.child;
import static app.pagecraft.pdf.Office.first;
import static app.pagecraft.pdf.Office.name;
import static app.pagecraft.pdf.Office.next;
import static app.pagecraft.pdf.Office.number;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.zip.ZipFile;

import org.w3c.dom.Element;

/**
 * Reads Excel files (.xlsx, and .xls from Excel 97 on) into pages of tables that OfficeDraw can put on paper.
 * shortcut: charts, pictures and conditional colours are left out; formulas show the result Excel last saved.
 */
public final class Excel {
    private static final int MAX_ROWS = 10000;

    private static final class Style {
        String format = "General";
        boolean bold, italic, wrap;
        float size = 11;
        int color = 0xFF000000, fill, across = -1, down = 2; // across: -1 by kind of value, 0 left, 1 centre, 2 right; down: 0 top, 1 middle, 2 bottom
        boolean l, t, r, b;
    }

    private static final class Value {
        String text = "";
        int side; // where it sits when the style doesn't say: 0 text, 1 true/false and errors, 2 numbers
        Style style;
    }

    private static final class Sheet {
        String name = "";
        final TreeMap<Integer, TreeMap<Integer, Value>> rows = new TreeMap<>();
        final Map<Integer, Float> width = new HashMap<>(), height = new HashMap<>();
        final Set<Integer> hiddenRows = new HashSet<>();
        final List<int[]> merged = new ArrayList<>(); // first row, last row, first column, last column
        float usual = points(8.43f);
        boolean landscape;
    }

    private final List<Sheet> sheets = new ArrayList<>();
    private final List<Style> styles = new ArrayList<>();
    private boolean from1904;
    private int skipped;

    private Excel() {}

    public static OfficeLayout.Doc read(File f) throws IOException {
        Excel x = new Excel();
        try {
            if (Cfb.is(f)) x.old(new Cfb(f));
            else try (ZipFile z = new ZipFile(f)) {
                x.modern(new Office.Reader(z));
            } catch (java.util.zip.ZipException e) {
                throw new IOException("This isn't a real Excel file. Some websites save a web page with an Excel name.");
            }
            return x.pages();
        } catch (RuntimeException | StackOverflowError e) {
            throw new IOException("This file is damaged and couldn't be read", e);
        }
    }

    private static float points(float characters) { return (characters * 7 + 5) * 0.75f; }

    private Style style(int i) { return i >= 0 && i < styles.size() ? styles.get(i) : new Style(); }

    private static Value at(Sheet s, int row, int col) {
        TreeMap<Integer, Value> r = s.rows.get(row);
        return r == null ? null : r.get(col);
    }

    private void put(Sheet s, int row, int col, int xf, String text, int side) {
        Value v = new Value();
        v.text = text;
        v.side = side;
        v.style = style(xf);
        TreeMap<Integer, Value> r = s.rows.get(row);
        if (r == null) s.rows.put(row, r = new TreeMap<>());
        r.put(col, v);
    }

    private void put(Sheet s, int row, int col, int xf, double d) { put(s, row, col, xf, format(d, style(xf).format, from1904), 2); }

    // ---------------- .xlsx ----------------

    private void modern(Office.Reader rd) throws IOException {
        String main = Office.mainPart(rd);
        Element book = main.isEmpty() ? null : rd.xmlPart(main);
        if (book == null || !name(book).equals("workbook")) throw new IOException("This file isn't an Excel workbook Pagecraft can read");
        Map<String, String[]> rels = rd.rels(main);
        String v = attr(child(book, "workbookPr"), "date1904");
        from1904 = v.equals("1") || v.equals("true");
        List<String> shared = new ArrayList<>();
        for (String[] r : rels.values()) {
            if (r[1].endsWith("/styles")) styles(rd.xmlPart(r[0]));
            if (r[1].endsWith("/sharedStrings")) for (Element si = first(rd.xmlPart(r[0])); si != null; si = next(si)) shared.add(text(si));
        }
        for (Element e = first(child(book, "sheets")); e != null; e = next(e)) {
            String[] part = rels.get(attr(e, "id", true));
            if (part == null || !attr(e, "state").isEmpty() && !attr(e, "state").equals("visible")) continue;
            Element root = rd.xmlPart(part[0]);
            if (root == null || !name(root).equals("worksheet")) { skipped++; continue; } // a chart on a page of its own
            sheets.add(sheet(root, attr(e, "name"), shared));
        }
    }

    private static String text(Element si) {
        StringBuilder b = new StringBuilder();
        for (Element e = first(si); e != null; e = next(e)) {
            if (name(e).equals("t")) b.append(e.getTextContent());
            else if (name(e).equals("r") && child(e, "t") != null) b.append(child(e, "t").getTextContent());
        }
        return b.toString().replaceAll("_x000[dD]_", "").replace("\r", "");
    }

    private Sheet sheet(Element root, String title, List<String> shared) {
        Sheet s = new Sheet();
        s.name = title;
        s.landscape = attr(child(root, "pageSetup"), "orientation").equals("landscape");
        String w = attr(child(root, "sheetFormatPr"), "defaultColWidth");
        if (!w.isEmpty()) s.usual = Float.parseFloat(w) * 5.25f;
        for (Element c = first(child(root, "cols")); c != null; c = next(c)) {
            int to = Math.min(number(attr(c, "max"), 0), 1000);
            for (int k = number(attr(c, "min"), 1); k <= to; k++)
                s.width.put(k - 1, attr(c, "hidden").matches("1|true") ? 0 : attr(c, "width").isEmpty() ? s.usual : Float.parseFloat(attr(c, "width")) * 5.25f);
        }
        int row = -1;
        for (Element r = first(child(root, "sheetData")); r != null; r = next(r)) {
            row = number(attr(r, "r"), row + 2) - 1;
            if (attr(r, "hidden").matches("1|true")) s.hiddenRows.add(row);
            if (!attr(r, "ht").isEmpty()) s.height.put(row, Float.parseFloat(attr(r, "ht")));
            int col = -1;
            for (Element c = first(r); c != null; c = next(c)) {
                if (!name(c).equals("c")) continue;
                int[] ref = ref(attr(c, "r"));
                col = ref == null ? col + 1 : ref[1];
                int xf = number(attr(c, "s"), 0);
                Element ve = child(c, "v");
                String v = ve == null ? "" : ve.getTextContent();
                switch (attr(c, "t")) {
                    case "s": {
                        int i = number(v, -1);
                        put(s, row, col, xf, i >= 0 && i < shared.size() ? shared.get(i) : "", 0);
                        break;
                    }
                    case "inlineStr": put(s, row, col, xf, text(child(c, "is") == null ? c : child(c, "is")), 0); break;
                    case "str": put(s, row, col, xf, v, 0); break;
                    case "b": put(s, row, col, xf, v.trim().equals("1") ? "TRUE" : "FALSE", 1); break;
                    case "e": put(s, row, col, xf, v, 1); break;
                    default:
                        if (v.trim().isEmpty()) put(s, row, col, xf, "", 0);
                        else try { put(s, row, col, xf, Double.parseDouble(v.trim())); } catch (NumberFormatException e) { put(s, row, col, xf, v, 0); }
                }
            }
        }
        for (Element m = first(child(root, "mergeCells")); m != null; m = next(m)) {
            String[] ends = attr(m, "ref").split(":");
            int[] a = ref(ends[0]), b = ends.length > 1 ? ref(ends[1]) : null;
            if (a != null && b != null) s.merged.add(new int[] {a[0], b[0], a[1], b[1]});
        }
        if (child(root, "drawing") != null) skipped++;
        return s;
    }

    /** "B3" to {2, 1}. */
    private static int[] ref(String s) {
        int col = 0, i = 0;
        while (i < s.length() && Character.isLetter(s.charAt(i))) col = col * 26 + Character.toUpperCase(s.charAt(i++)) - 'A' + 1;
        int row = number(s.substring(i), 0);
        return col == 0 || row == 0 ? null : new int[] {row - 1, col - 1};
    }

    private void styles(Element root) {
        if (root == null) return;
        Map<Integer, String> codes = new HashMap<>();
        for (Element e = first(child(root, "numFmts")); e != null; e = next(e)) codes.put(number(attr(e, "numFmtId"), -1), attr(e, "formatCode"));
        List<Element> fonts = kids(child(root, "fonts")), fills = kids(child(root, "fills")), borders = kids(child(root, "borders"));
        for (Element e = first(child(root, "cellXfs")); e != null; e = next(e)) {
            Style s = new Style();
            int id = number(attr(e, "numFmtId"), 0);
            s.format = codes.containsKey(id) ? codes.get(id) : builtIn(id);
            Element font = pick(fonts, attr(e, "fontId")), fill = pick(fills, attr(e, "fillId")), border = pick(borders, attr(e, "borderId"));
            s.bold = on(child(font, "b"));
            s.italic = on(child(font, "i"));
            if (!attr(child(font, "sz"), "val").isEmpty()) s.size = Float.parseFloat(attr(child(font, "sz"), "val"));
            s.color = colour(child(font, "color"), 0xFF000000);
            Element pattern = child(fill, "patternFill");
            if (attr(pattern, "patternType").equals("solid")) s.fill = colour(child(pattern, "fgColor"), 0);
            s.l = line(border, "left"); s.t = line(border, "top"); s.r = line(border, "right"); s.b = line(border, "bottom");
            Element a = child(e, "alignment");
            switch (attr(a, "horizontal")) {
                case "left": case "justify": case "fill": s.across = 0; break;
                case "center": case "centerContinuous": case "distributed": s.across = 1; break;
                case "right": s.across = 2; break;
                default:
            }
            s.down = attr(a, "vertical").equals("top") ? 0 : attr(a, "vertical").equals("center") ? 1 : 2;
            s.wrap = attr(a, "wrapText").matches("1|true");
            styles.add(s);
        }
    }

    private static List<Element> kids(Element e) {
        List<Element> l = new ArrayList<>();
        for (Element c = first(e); c != null; c = next(c)) l.add(c);
        return l;
    }

    private static Element pick(List<Element> l, String id) {
        int i = number(id, -1);
        return i >= 0 && i < l.size() ? l.get(i) : null;
    }

    private static boolean on(Element e) { return e != null && !attr(e, "val").matches("0|false"); }

    private static boolean line(Element border, String side) {
        String s = attr(child(border, side), "style");
        return !s.isEmpty() && !s.equals("none");
    }

    // shortcut: the colours of Office's own theme, read the file's theme part if odd colours are reported
    private static final int[] THEME = {0xFFFFFFFF, 0xFF000000, 0xFFE7E6E6, 0xFF44546A, 0xFF4472C4, 0xFFED7D31, 0xFFA5A5A5, 0xFFFFC000, 0xFF5B9BD5, 0xFF70AD47, 0xFF0563C1, 0xFF954F72};

    private static int colour(Element c, int fallback) {
        if (c == null) return fallback;
        int v = fallback;
        String rgb = attr(c, "rgb");
        int theme = number(attr(c, "theme"), -1), index = number(attr(c, "indexed"), -1);
        if (rgb.length() >= 6) v = 0xFF000000 | (int) Long.parseLong(rgb.substring(rgb.length() - 6), 16);
        else if (theme >= 0 && theme < THEME.length) v = THEME[theme];
        else if (index >= 0 && index < 64) v = palette(index, null, fallback);
        String t = attr(c, "tint");
        if (t.isEmpty()) return v;
        double tint = Double.parseDouble(t);
        int out = 0xFF;
        for (int k = 16; k >= 0; k -= 8) {
            int p = v >> k & 255;
            out = out << 8 | (int) Math.round(tint < 0 ? p * (1 + tint) : p + (255 - p) * tint);
        }
        return out;
    }

    private static final int[] COLOURS = {0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, 0x800000, 0x008000, 0x000080, 0x808000,
            0x800080, 0x008080, 0xC0C0C0, 0x808080, 0x9999FF, 0x993366, 0xFFFFCC, 0xCCFFFF, 0x660066, 0xFF8080, 0x0066CC, 0xCCCCFF, 0x000080, 0xFF00FF, 0xFFFF00,
            0x00FFFF, 0x800080, 0x800000, 0x008080, 0x0000FF, 0x00CCFF, 0xCCFFFF, 0xCCFFCC, 0xFFFF99, 0x99CCFF, 0xFF99CC, 0xCC99FF, 0xFFCC99, 0x3366FF, 0x33CCCC,
            0x99CC00, 0xFFCC00, 0xFF9900, 0xFF6600, 0x666699, 0x969696, 0x003366, 0x339966, 0x003300, 0x333300, 0x993300, 0x993366, 0x333399, 0x333333};

    private static int palette(int i, int[] own, int fallback) {
        int[] p = own == null ? COLOURS : own;
        int k = i >= 8 ? i - 8 : i;
        return i < 64 && k < p.length ? 0xFF000000 | p[k] : fallback;
    }

    // ---------------- .xls ----------------

    private void old(Cfb c) throws IOException {
        byte[] d = c.stream("Workbook");
        if (d.length == 0) throw new IOException(c.has("Book") ? "This Excel file is from before 1997, which Pagecraft can't read"
                : c.has("EncryptedPackage") ? "This Excel file is locked with a password. Remove it in Excel first." : "This file isn't an Excel workbook Pagecraft can read");
        List<String> shared = new ArrayList<>();
        Map<Integer, String> codes = new HashMap<>();
        List<Style> fonts = new ArrayList<>();
        List<int[]> xfs = new ArrayList<>(); // where each cell style starts
        List<Object[]> tabs = new ArrayList<>(); // {where it starts, name}
        int[] own = null;
        for (int at = 0; at + 4 <= d.length; ) {
            int id = Cfb.u16(d, at), len = Cfb.u16(d, at + 2), b = at + 4;
            if (b + len > d.length) break;
            switch (id) {
                case 0x0809: if (Cfb.u16(d, b) != 0x0600) throw new IOException("This Excel file is from before 1997, which Pagecraft can't read"); break;
                case 0x002F: throw new IOException("This Excel file is locked with a password. Remove it in Excel first.");
                case 0x0022: from1904 = Cfb.u16(d, b) == 1; break;
                case 0x0085: if (Cfb.u8(d, b + 4) == 0) {
                    if (Cfb.u8(d, b + 5) == 0) tabs.add(new Object[] {Cfb.s32(d, b), chars(d, b + 8, Cfb.u8(d, b + 6), Cfb.u8(d, b + 7))});
                    else skipped++;
                } break;
                case 0x00FC: strings(d, at, shared); break;
                case 0x041E: codes.put(Cfb.u16(d, b), chars(d, b + 5, Cfb.u16(d, b + 2), Cfb.u8(d, b + 4))); break;
                case 0x0031: {
                    if (fonts.size() == 4) fonts.add(new Style()); // number 4 is never used
                    Style f = new Style();
                    f.size = Cfb.u16(d, b) / 20f;
                    f.italic = (Cfb.u16(d, b + 2) & 2) != 0;
                    f.color = Cfb.u16(d, b + 4); // looked up once the palette is known
                    f.bold = Cfb.u16(d, b + 6) >= 600;
                    fonts.add(f);
                    break;
                }
                case 0x0092: {
                    own = new int[Cfb.u16(d, b)];
                    for (int k = 0; k < own.length; k++) own[k] = Cfb.u8(d, b + 2 + 4 * k) << 16 | Cfb.u8(d, b + 3 + 4 * k) << 8 | Cfb.u8(d, b + 4 + 4 * k);
                    break;
                }
                case 0x00E0: xfs.add(new int[] {b}); break;
                default:
            }
            at = b + len;
            if (id == 0x000A) break; // end of the workbook's own part
        }
        for (int[] x : xfs) {
            int b = x[0], font = Cfb.u16(d, b), fmt = Cfb.u16(d, b + 2), align = Cfb.u8(d, b + 6), lines = Cfb.u16(d, b + 10);
            Style s = new Style();
            if (font < fonts.size()) {
                Style f = fonts.get(font);
                s.size = f.size; s.italic = f.italic; s.bold = f.bold;
                s.color = palette(f.color, own, 0xFF000000);
            }
            s.format = codes.containsKey(fmt) ? codes.get(fmt) : builtIn(fmt);
            int h = align & 7, v = align >> 4 & 7;
            s.across = h == 1 || h == 5 || h == 4 ? 0 : h == 2 || h == 6 || h == 7 ? 1 : h == 3 ? 2 : -1;
            s.wrap = (align & 8) != 0;
            s.down = v > 2 ? 0 : v;
            s.l = (lines & 15) != 0; s.r = (lines >> 4 & 15) != 0; s.t = (lines >> 8 & 15) != 0; s.b = (lines >> 12 & 15) != 0;
            if ((Cfb.s32(d, b + 14) >>> 26) == 1) s.fill = palette(Cfb.u16(d, b + 18) & 127, own, 0);
            styles.add(s);
        }
        for (Object[] t : tabs) sheets.add(sheet(d, (Integer) t[0], (String) t[1], shared));
    }

    private static String chars(byte[] d, int at, int count, int flags) {
        int bytes = Math.max(0, Math.min((flags & 1) != 0 ? count * 2 : count, d.length - at));
        return new String(d, at, bytes, (flags & 1) != 0 ? StandardCharsets.UTF_16LE : StandardCharsets.ISO_8859_1);
    }

    /** The list of all texts. It runs on over several records, and a text cut in two says again how its second half is stored. */
    private static void strings(byte[] d, int at, List<String> out) {
        int pos = at + 4, end = pos + Cfb.u16(d, at + 2), count = Cfb.s32(d, pos + 4);
        pos += 8;
        int[] p = {pos, end};
        for (int i = 0; i < count; i++) {
            if (p[0] >= p[1] && !more(d, p)) return;
            int left = Cfb.u16(d, p[0]), flags = Cfb.u8(d, p[0] + 2), extra = 0;
            p[0] += 3;
            if ((flags & 8) != 0) { extra = 4 * Cfb.u16(d, p[0]); p[0] += 2; }
            if ((flags & 4) != 0) { extra += Cfb.s32(d, p[0]); p[0] += 4; }
            StringBuilder b = new StringBuilder();
            while (left > 0) {
                if (p[0] >= p[1]) {
                    if (!more(d, p)) return;
                    flags = Cfb.u8(d, p[0]++);
                }
                int size = (flags & 1) != 0 ? 2 : 1, take = Math.min(left, (p[1] - p[0]) / size);
                if (take <= 0) return;
                b.append(chars(d, p[0], take, flags));
                p[0] += take * size;
                left -= take;
            }
            out.add(b.toString());
            while (extra > 0) { // how parts of the text look; not used
                if (p[0] >= p[1] && !more(d, p)) return;
                int take = Math.min(extra, p[1] - p[0]);
                p[0] += take;
                extra -= take;
            }
        }
    }

    private static boolean more(byte[] d, int[] p) {
        if (Cfb.u16(d, p[1]) != 0x003C) return false;
        p[0] = p[1] + 4;
        p[1] = p[0] + Cfb.u16(d, p[1] + 2);
        return p[1] <= d.length && p[0] < p[1];
    }

    private Sheet sheet(byte[] d, int at, String title, List<String> shared) {
        Sheet s = new Sheet();
        s.name = title;
        int depth = 0, row = 0, col = 0, xf = 0;
        while (at + 4 <= d.length) {
            int id = Cfb.u16(d, at), len = Cfb.u16(d, at + 2), b = at + 4;
            at = b + len;
            if (id == 0x0809) depth++;
            if (id == 0x000A && --depth <= 0) break;
            if (depth != 1) continue; // inside a chart
            if (id != 0x0207) { row = Cfb.u16(d, b); col = Cfb.u16(d, b + 2); xf = Cfb.u16(d, b + 4); }
            switch (id) {
                case 0x0055: s.usual = points(Cfb.u16(d, b)); break;
                case 0x007D:
                    for (int k = row; k <= Math.min(col, 1000); k++) s.width.put(k, (Cfb.u16(d, b + 8) & 1) != 0 ? 0 : xf / 256f * 5.25f);
                    break;
                case 0x0208:
                    if ((Cfb.u16(d, b + 6) & 0x8000) == 0) s.height.put(row, (Cfb.u16(d, b + 6) & 0x7FFF) / 20f);
                    if ((Cfb.u16(d, b + 12) & 0x20) != 0) s.hiddenRows.add(row);
                    break;
                case 0x00FD: { int i = Cfb.s32(d, b + 6); put(s, row, col, xf, i >= 0 && i < shared.size() ? shared.get(i) : "", 0); break; }
                case 0x0204: put(s, row, col, xf, chars(d, b + 9, Cfb.u16(d, b + 6), Cfb.u8(d, b + 8)), 0); break;
                case 0x0203: put(s, row, col, xf, real(d, b + 6)); break;
                case 0x027E: put(s, row, col, xf, rk(Cfb.s32(d, b + 6))); break;
                case 0x00BD: for (int k = 0; 4 + 6 * k + 6 <= len - 2; k++) put(s, row, col + k, Cfb.u16(d, b + 4 + 6 * k), rk(Cfb.s32(d, b + 6 + 6 * k))); break;
                case 0x0201: put(s, row, col, xf, "", 0); break;
                case 0x00BE: for (int k = 0; 4 + 2 * k + 2 <= len - 2; k++) put(s, row, col + k, Cfb.u16(d, b + 4 + 2 * k), "", 0); break;
                case 0x0205: put(s, row, col, xf, Cfb.u8(d, b + 7) == 0 ? Cfb.u8(d, b + 6) == 0 ? "FALSE" : "TRUE" : error(Cfb.u8(d, b + 6)), 1); break;
                case 0x0006:
                    if (Cfb.u16(d, b + 12) != 0xFFFF) put(s, row, col, xf, real(d, b + 6));
                    else if (Cfb.u8(d, b + 6) == 1) put(s, row, col, xf, Cfb.u8(d, b + 8) == 0 ? "FALSE" : "TRUE", 1);
                    else if (Cfb.u8(d, b + 6) == 2) put(s, row, col, xf, error(Cfb.u8(d, b + 8)), 1);
                    else put(s, row, col, xf, "", 0); // its text comes in the next record
                    break;
                case 0x0207: put(s, row, col, xf, chars(d, b + 3, Cfb.u16(d, b), Cfb.u8(d, b + 2)), 0); break;
                case 0x00E5:
                    for (int k = 0; k < row; k++) s.merged.add(new int[] {Cfb.u16(d, b + 2 + 8 * k), Cfb.u16(d, b + 4 + 8 * k), Cfb.u16(d, b + 6 + 8 * k), Cfb.u16(d, b + 8 + 8 * k)});
                    break;
                case 0x00A1: s.landscape = (Cfb.u16(d, b + 10) & 6) == 0; break; // set up, and not upright
                case 0x005D: if (Cfb.u16(d, b + 4) == 5 || Cfb.u16(d, b + 4) == 8) skipped++; break;
                default:
            }
        }
        return s;
    }

    private static double real(byte[] d, int at) { return Double.longBitsToDouble(Cfb.s32(d, at) & 0xffffffffL | (long) Cfb.s32(d, at + 4) << 32); }

    private static double rk(int v) {
        double x = (v & 2) != 0 ? v >> 2 : Double.longBitsToDouble((long) (v & ~3) << 32);
        return (v & 1) != 0 ? x / 100 : x;
    }

    private static String error(int c) {
        switch (c) {
            case 0x00: return "#NULL!";
            case 0x07: return "#DIV/0!";
            case 0x0F: return "#VALUE!";
            case 0x17: return "#REF!";
            case 0x1D: return "#NAME?";
            case 0x24: return "#NUM!";
            default: return "#N/A";
        }
    }

    // ---------------- numbers, money and dates as Excel shows them ----------------

    private static String builtIn(int id) {
        switch (id) {
            case 1: return "0";
            case 2: return "0.00";
            case 3: case 37: case 38: case 41: case 42: return "#,##0";
            case 4: case 39: case 40: case 43: case 44: return "#,##0.00";
            case 5: case 6: return "$#,##0";
            case 7: case 8: return "$#,##0.00";
            case 9: return "0%";
            case 10: return "0.00%";
            case 11: case 48: return "0.00E+00";
            case 14: return "dd-mmm-yyyy"; // Excel uses the computer's own order here; the month's name can't be misread
            case 15: return "d-mmm-yy";
            case 16: return "d-mmm";
            case 17: return "mmm-yy";
            case 18: return "h:mm AM/PM";
            case 19: return "h:mm:ss AM/PM";
            case 20: return "h:mm";
            case 21: return "h:mm:ss";
            case 22: return "dd-mmm-yyyy h:mm";
            case 45: case 47: return "mm:ss";
            case 46: return "[h]:mm:ss";
            default: return "General";
        }
    }

    public static String format(double v, String code, boolean from1904) {
        List<String> parts = new ArrayList<>();
        boolean quoted = false;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"') quoted = !quoted;
            if (c == '\\' && !quoted && i + 1 < code.length()) { cur.append(c).append(code.charAt(++i)); continue; }
            if (c == ';' && !quoted) { parts.add(cur.toString()); cur.setLength(0); } else cur.append(c);
        }
        parts.add(cur.toString());
        String use = null;
        boolean minus = v < 0;
        if (code.matches("(?s).*\\[[<>=]+-?[0-9.]+\\].*")) { // "[>=100]..." picks by value
            java.util.regex.Pattern rule = java.util.regex.Pattern.compile("\\[([<>=]+)(-?[0-9.]+)\\]");
            for (String p : parts) {
                java.util.regex.Matcher m = rule.matcher(p);
                if (!m.find()) { use = p; break; }
                double n = Double.parseDouble(m.group(2));
                String op = m.group(1);
                if (op.equals(">") ? v > n : op.equals(">=") ? v >= n : op.equals("<") ? v < n : op.equals("<=") ? v <= n : op.equals("=") ? v == n : v != n) { use = p; break; }
            }
            if (use == null) use = "General";
        } else if (parts.size() > 1 && v < 0) {
            use = parts.get(1);
            minus = false; // that part shows the minus its own way
        } else {
            use = parts.size() > 2 && v == 0 ? parts.get(2) : parts.get(0);
        }
        return one(v, use, minus, from1904);
    }

    private static String one(double v, String code, boolean minus, boolean from1904) {
        // the code as plain characters, with \u0001 before each one to show as it is
        StringBuilder t = new StringBuilder();
        boolean elapsed = false, indian = code.contains("#\\,");
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"') { for (i++; i < code.length() && code.charAt(i) != '"'; i++) t.append('\u0001').append(code.charAt(i)); }
            else if (c == '\\') { if (++i < code.length() && !(indian && code.charAt(i) == ',')) t.append('\u0001').append(code.charAt(i)); }
            else if (c == '_') { i++; t.append('\u0001').append(' '); }
            else if (c == '*') i++;
            else if (c == '[') {
                int end = code.indexOf(']', i);
                if (end < 0) break;
                String in = code.substring(i + 1, end);
                if (in.startsWith("$")) { for (char x : in.substring(1).replaceAll("-[0-9A-Fa-f]*$", "").toCharArray()) t.append('\u0001').append(x); }
                else if (in.matches("[hH]+|[mM]+|[sS]+")) { elapsed = true; t.append(in.toLowerCase(Locale.ROOT)); }
                i = end;
            } else t.append(c);
        }
        String s = t.toString(), bare = s.replaceAll("(?s)\u0001.", "");
        if (bare.toLowerCase(Locale.ROOT).contains("general")) return lit(s.replaceAll("(?i)general", (minus ? "-" : "") + general(Math.abs(v))));
        if (bare.trim().equals("@")) return general(v);
        if (bare.replaceAll("E[+-]", "").matches("(?s).*[yYmMdDhHsS].*")) return date(v, s, elapsed, from1904);
        int from = -1, to = -1;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\u0001') { i++; continue; }
            if ("0#?.".indexOf(s.charAt(i)) >= 0) { if (from < 0) from = i; to = i; }
        }
        if (from < 0) return lit((minus && !bare.isEmpty() ? "-" : "") + s); // only words, or nothing at all
        int scale = 0, e = s.indexOf("E", from);
        while (to + 1 < s.length() && s.charAt(to + 1) == ',') { scale -= 3; to++; } // "in thousands"
        String digits = s.substring(from, to + 1).replaceAll("(?s)\u0001.", "");
        for (char c : bare.toCharArray()) if (c == '%') scale += 2;
        int dot = digits.indexOf('.');
        String whole = dot < 0 ? digits : digits.substring(0, dot), rest = dot < 0 ? "" : digits.substring(dot + 1).replaceAll("[^0#?]", "");
        String before = lit(s.substring(0, from)), after = lit(s.substring(to + 1));
        double a = Math.abs(v);
        if (e > 0 && bare.contains("E")) {
            int places = dot < 0 ? 0 : digits.replaceAll("E.*", "").length() - dot - 1;
            return (minus ? "-" : "") + String.format(Locale.US, "%." + places + "E", a);
        }
        if (a > 1e15 || Double.isNaN(a)) return general(v);
        String n = new BigDecimal(Double.toString(a)).movePointRight(scale).setScale(rest.length(), RoundingMode.HALF_UP).toPlainString();
        int p = n.indexOf('.');
        String i = p < 0 ? n : n.substring(0, p), f = p < 0 ? "" : n.substring(p + 1);
        int must = rest.lastIndexOf('0') + 1, least = whole.replaceAll("[^0]", "").length();
        while (f.length() > must && f.endsWith("0")) f = f.substring(0, f.length() - 1);
        if (i.equals("0") && least == 0 && !f.isEmpty()) i = "";
        StringBuilder w = new StringBuilder(i);
        while (w.length() < least) w.insert(0, '0');
        if (whole.contains(",") || indian) for (int k = w.length() - 3; k > 0; k -= indian ? 2 : 3) w.insert(k, ',');
        boolean zero = (w + f).matches("[0,]*");
        return (minus && !zero ? "-" : "") + before + w + (dot >= 0 && (!f.isEmpty() || must > 0) ? "." + f : "") + after;
    }

    private static String lit(String s) { return s.replace("\u0001", ""); }

    private static String general(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e11) return Long.toString((long) v);
        if (Math.abs(v) >= 1e11 || Math.abs(v) < 1e-9) return String.format(Locale.US, "%.5E", v).replaceAll("0+E", "E").replace(".E", "E");
        return new BigDecimal(v).round(new java.math.MathContext(10, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString();
    }

    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"},
            DAYS = {"Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"};

    private static String date(double v, String s, boolean elapsed, boolean from1904) {
        if (v < 0 || v > 2958466) return general(v);
        long secs = Math.round(v * 86400);
        Calendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        c.clear();
        if (from1904) c.set(1904, 0, 1);
        else c.set(1899, 11, secs / 86400 < 60 ? 31 : 30); // Excel counts a 29 February 1900 that never was
        c.add(Calendar.DATE, (int) (secs / 86400));
        int day = (int) (secs % 86400), h = day / 3600, min = day / 60 % 60, sec = day % 60;
        boolean half = s.replaceAll("(?s)\u0001.", "").toUpperCase(Locale.ROOT).matches("(?s).*(AM/PM|A/P).*");
        StringBuilder out = new StringBuilder();
        char last = 0;
        for (int i = 0; i < s.length(); ) {
            char ch = s.charAt(i);
            if (ch == '\u0001') { out.append(s.charAt(i + 1)); i += 2; continue; }
            if (s.regionMatches(true, i, "AM/PM", 0, 5)) { out.append(h < 12 ? "AM" : "PM"); i += 5; continue; }
            if (s.regionMatches(true, i, "A/P", 0, 3)) { out.append(h < 12 ? "A" : "P"); i += 3; continue; }
            char k = Character.toLowerCase(ch);
            int n = 1;
            while (i + n < s.length() && Character.toLowerCase(s.charAt(i + n)) == k) n++;
            if ("ymdhs".indexOf(k) < 0) { out.append(ch); i++; continue; }
            i += n;
            if (k == 'm' && n < 3) { // minutes when next to hours or seconds
                int j = i;
                while (j < s.length() && "ymdhsYMDHS".indexOf(s.charAt(j)) < 0) j += s.charAt(j) == '\u0001' ? 2 : 1;
                if (last == 'h' || j < s.length() && Character.toLowerCase(s.charAt(j)) == 's') k = 'n';
            }
            switch (k) {
                case 'y': out.append(n > 2 ? "" + c.get(Calendar.YEAR) : two(c.get(Calendar.YEAR) % 100, 2)); break;
                case 'm': {
                    int m = c.get(Calendar.MONTH);
                    out.append(n < 3 ? two(m + 1, n) : n == 3 ? MONTHS[m].substring(0, 3) : n == 5 ? MONTHS[m].substring(0, 1) : MONTHS[m]);
                    break;
                }
                case 'd': {
                    String name = DAYS[c.get(Calendar.DAY_OF_WEEK) - 1];
                    out.append(n < 3 ? two(c.get(Calendar.DATE), n) : n == 3 ? name.substring(0, 3) : name);
                    break;
                }
                case 'h': out.append(elapsed ? "" + secs / 3600 : two(half ? (h + 11) % 12 + 1 : h, n)); break;
                case 'n': out.append(elapsed && last != 'h' ? "" + secs / 60 : two(min, n)); break;
                default: out.append(two(sec, n));
            }
            last = k;
        }
        return out.toString().trim();
    }

    private static String two(int v, int digits) { return digits > 1 && v < 10 ? "0" + v : "" + v; }

    // ---------------- onto pages ----------------

    private OfficeLayout.Doc pages() throws IOException {
        OfficeLayout.Doc doc = new OfficeLayout.Doc();
        doc.skipped = skipped;
        for (Sheet s : sheets) lay(s, doc);
        if (doc.sections.isEmpty()) throw new IOException("This Excel file has nothing to show");
        return doc;
    }

    private void lay(Sheet s, OfficeLayout.Doc doc) throws IOException {
        int r0 = Integer.MAX_VALUE, r1 = -1, c0 = Integer.MAX_VALUE, c1 = -1;
        boolean lines = false;
        for (Map.Entry<Integer, TreeMap<Integer, Value>> r : s.rows.entrySet()) {
            if (s.hiddenRows.contains(r.getKey())) continue;
            for (Map.Entry<Integer, Value> c : r.getValue().entrySet()) {
                Value v = c.getValue();
                lines |= v.style.l || v.style.t || v.style.r || v.style.b;
                if (v.text.isEmpty()) continue;
                r0 = Math.min(r0, r.getKey()); r1 = Math.max(r1, r.getKey());
                c0 = Math.min(c0, c.getKey()); c1 = Math.max(c1, c.getKey());
                if (v.side == 2 && width(s, c.getKey()) > 0) // a number must not be cut in two
                    s.width.put(c.getKey(), Math.max(width(s, c.getKey()), v.text.length() * v.style.size * 0.56f + 5));
            }
        }
        if (r1 < 0) return;
        if (r1 - r0 >= MAX_ROWS) throw new IOException("The sheet \"" + s.name + "\" has more than " + MAX_ROWS + " rows, which is too many for a phone");
        Map<Long, int[]> merges = new HashMap<>(); // every cell of a merged block
        for (int[] m : s.merged) {
            if (m[0] > r1 || m[2] > c1) continue;
            for (int r = m[0]; r <= Math.min(m[1], r1); r++) for (int c = m[2]; c <= Math.min(m[3], c1); c++) merges.put((long) r << 20 | c, m);
        }
        float total = 0;
        for (int c = c0; c <= c1; c++) total += width(s, c);
        OfficeLayout.Section shape = new OfficeLayout.Section();
        boolean wide = s.landscape || total > 523;
        float room = (wide ? shape.height : shape.width) - 72, scale = Math.max(0.5f, Math.min(1, room / Math.max(1, total)));
        for (int from = c0; from <= c1; ) { // a sheet too wide even at half size goes on over more pages
            int to = from;
            float w = width(s, from) * scale;
            while (to < c1 && w + width(s, to + 1) * scale <= room + 1) w += width(s, ++to) * scale;
            OfficeLayout.Section sec = new OfficeLayout.Section();
            if (wide) { float t = sec.width; sec.width = sec.height; sec.height = t; }
            sec.left = sec.right = sec.bottom = 36;
            sec.top = sheets.size() > 1 ? 50 : 36;
            sec.headerAt = 26;
            if (sheets.size() > 1) sec.header.add(words(s.name, 9, 0xFF666666, true));
            sec.blocks.add(table(s, r0, r1, from, to, scale, merges, lines));
            doc.sections.add(sec);
            from = to + 1;
        }
    }

    private static float width(Sheet s, int col) {
        Float w = s.width.get(col);
        return w == null ? s.usual : w;
    }

    private static OfficeLayout.Para words(String text, float size, int color, boolean bold) {
        OfficeLayout.Para p = new OfficeLayout.Para();
        OfficeLayout.Run r = new OfficeLayout.Run();
        r.text = text;
        r.size = size;
        r.color = color;
        r.b = bold;
        p.runs.add(r);
        p.mark.size = size;
        return p;
    }

    private static OfficeLayout.Table table(Sheet s, int r0, int r1, int c0, int c1, float scale, Map<Long, int[]> merges, boolean lines) {
        OfficeLayout.Table t = new OfficeLayout.Table();
        t.cols = new float[c1 - c0 + 1];
        for (int c = c0; c <= c1; c++) t.cols[c - c0] = width(s, c) * scale;
        OfficeLayout.Line grid = new OfficeLayout.Line(), ink = new OfficeLayout.Line();
        grid.width = 0.4f;
        grid.color = 0xFFD0D0D0;
        ink.width = 0.6f;
        for (int r = r0; r <= r1; r++) {
            if (s.hiddenRows.contains(r)) continue;
            OfficeLayout.Row row = new OfficeLayout.Row();
            Float tall = s.height.get(r);
            row.height = Math.min(400, tall == null ? 15 : tall) * scale;
            for (int c = c0; c <= c1; c++) {
                if (t.cols[c - c0] <= 0) continue;
                int[] m = merges.get((long) r << 20 | c);
                int firstRow = m == null ? r : m[0], firstCol = m == null ? c : m[2];
                if (m != null && (r != Math.max(firstRow, r0) || c != Math.max(firstCol, c0))) continue;
                Value v = at(s, firstRow, firstCol);
                OfficeLayout.Cell cell = new OfficeLayout.Cell();
                cell.col = c - c0;
                Value right = v, bottom = v;
                if (m != null) {
                    cell.span = Math.min(m[3], c1) - c + 1;
                    for (int k = r + 1; k <= Math.min(m[1], r1); k++) if (!s.hiddenRows.contains(k)) cell.rows++;
                    right = at(s, firstRow, m[3]);
                    bottom = at(s, m[1], firstCol);
                }
                Style st = v == null ? new Style() : v.style;
                boolean free = v != null && m == null && !v.text.isEmpty() && v.side == 0 && st.across <= 0 && !st.wrap && v.text.indexOf('\n') < 0;
                float need = free ? v.text.length() * st.size * 0.55f * scale + 4 : 0, have = t.cols[c - c0];
                while (free && have < need && c < c1) { // long text runs on over the empty cells beside it
                    Value n = at(s, r, c + 1);
                    if (merges.containsKey((long) r << 20 | c + 1) || n != null && (!n.text.isEmpty() || n.style.fill != st.fill || n.style.l || n.style.r)) break;
                    have += t.cols[++c - c0];
                    cell.span++;
                }
                cell.fill = st.fill;
                cell.anchor = st.down;
                cell.ml = cell.mr = 2 * scale;
                cell.mt = cell.mb = 0.5f;
                OfficeLayout.Line none = lines ? null : grid;
                cell.l = st.l ? ink : none;
                cell.t = st.t ? ink : none;
                cell.r = right != null && right.style.r ? ink : none;
                cell.b = bottom != null && bottom.style.b ? ink : none;
                if (v != null && !v.text.isEmpty()) {
                    for (String part : v.text.split("\n")) {
                        OfficeLayout.Para p = words(part, st.size * scale, st.color, st.bold);
                        p.runs.get(0).i = st.italic;
                        p.align = st.across >= 0 ? st.across : v.side;
                        cell.blocks.add(p);
                    }
                }
                row.cells.add(cell);
            }
            t.rows.add(row);
        }
        return t;
    }
}
