package app.pagecraft.pdf;

import static app.pagecraft.pdf.Cfb.s16;
import static app.pagecraft.pdf.Cfb.s32;
import static app.pagecraft.pdf.Cfb.u16;
import static app.pagecraft.pdf.Cfb.u8;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Reads a Word 97-2003 file and writes what it holds as a .docx, so every Word tool works on it: text with its
 * sizes and colours, headings, lists, tables, pictures, text boxes, page setup, headers and footers.
 * shortcut: footnotes, comments, WordArt, EMF/WMF drawings and tables inside tables (kept as plain lines) are
 * not carried, and changes saved by "fast save" keep the older formatting.
 */
final class DocIn {
    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.";
    private static final String NS = " xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"" + REL + "\""
            + " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
            + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
            + " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\""
            + " xmlns:wps=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\"";
    private static final String[] HIGHLIGHT = {"", "black", "blue", "cyan", "green", "magenta", "red", "yellow", "white", "darkBlue",
            "darkCyan", "darkGreen", "darkMagenta", "darkRed", "darkYellow", "darkGray", "lightGray"};
    private static final int[] ICO = {-1, 0, 0x0000FF, 0x00FFFF, 0x00FF00, 0xFF00FF, 0xFF0000, 0xFFFF00, 0xFFFFFF, 0x000080,
            0x008080, 0x008000, 0x800080, 0x800000, 0x808000, 0x808080, 0xC0C0C0};

    private final byte[] doc, table, data;
    int skipped;

    private char[] text;
    private int[] at; // where each character sits in the main stream
    private int[][] chpx, papx; // {from, to, offset of the settings, length}, sorted
    private final List<Style> styles = new ArrayList<>();
    private final List<String> fonts = new ArrayList<>();
    private int defaultFont;
    private final List<Lvl[]> lists = new ArrayList<>();
    private final List<Integer> overrides = new ArrayList<>(); // list number (from 1) to place in lists
    private final Map<Integer, int[]> anchors = new HashMap<>(); // character position to {shape id, left, top, right, bottom, flags}
    private final Map<Integer, Cfb.Rec> shapes = new HashMap<>();
    private List<Cfb.Img> pictures = new ArrayList<>();
    private int[] boxEnds = new int[0];
    private int boxStart;

    private ZipOutputStream zip;
    private int media, drawings;
    private final TreeSet<String> exts = new TreeSet<>();
    private final List<Character> fields = new ArrayList<>(); // one per open field: i instruction, r result, s skipped result
    private final StringBuilder instruction = new StringBuilder();

    /** One XML part being written, with the pictures it points at. */
    private static final class Part {
        final StringBuilder rels = new StringBuilder();
        int links;
    }

    private static final class Style {
        int sti = -1, type, base = 0xFFF;
        int papx, papxLen, chpx, chpxLen; // offsets in the table stream
    }

    private static final class Lvl {
        int start = 1, format;
        String text = "";
        int papx, papxLen, chpx, chpxLen;
    }

    private static final class Chp {
        boolean b, i, u, strike, caps, hidden, spec, data, ole;
        int size = 20, color = -1, highlight, font, vert, picture = -1, charStyle = -1;
    }

    private static final class Pap {
        int istd, jc, left, right, first, before, after, line, lineMultiple, ilvl, ilfo, itap, shade = -1;
        boolean inTable, ttp, innerTtp, keepNext, pageBreak, contextual;
        final List<int[]> tabs = new ArrayList<>();
        int[] edges;     // cell edges of a table row
        int[] cellFlags; // merge and alignment bits of each cell
        int[] cellFill;
        boolean borders;
        int height;
    }

    private DocIn(Cfb c) throws IOException {
        doc = c.stream("WordDocument");
        if (u16(doc, 0) != 0xA5EC || u16(doc, 2) < 0xC1) throw new IOException("This Word file is older than Word 97 and can't be read");
        int flags = u16(doc, 10);
        if ((flags & 0x100) != 0) throw new IOException("This file has a password. Open it in Word, remove the password, and try again");
        table = c.stream((flags & 0x200) != 0 ? "1Table" : "0Table");
        data = c.stream("Data");
        if (table.length == 0) throw Cfb.damaged();
    }

    /** Writes out as a .docx; returns how many things could not be carried. */
    static int write(Cfb c, File out) throws IOException {
        DocIn d = new DocIn(c);
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
            d.zip = z;
            d.read();
            d.build();
        } catch (RuntimeException | StackOverflowError e) {
            throw Cfb.damaged();
        }
        return d.skipped;
    }

    // ---------------- the parts of the binary file ----------------

    /** Offset in the table stream and length of the n-th entry of the file's index; length 0 when absent. */
    private int[] index(int n) {
        int fc = s32(doc, 154 + 8 * n), len = s32(doc, 158 + 8 * n);
        if (n >= u16(doc, 152) || fc < 0 || len <= 0 || (long) fc + len > table.length) return new int[] {0, 0};
        return new int[] {fc, len};
    }

    private void read() throws IOException {
        long total = 0;
        for (int i = 3; i <= 10; i++) total += Math.max(0, s32(doc, 64 + 4 * i)); // characters of every part
        if (total > 4_000_000) throw new IOException("This file is too big to convert on a phone");
        pieces((int) total + 1);
        chpx = pages(index(12), false);
        papx = pages(index(13), true);
        fonts();
        styleSheet();
        listTables();
        drawingData();
    }

    /** The text, which Word keeps in pieces that need not be in order. */
    private void pieces(int most) throws IOException {
        int[] clx = index(33);
        int p = clx[0], end = clx[0] + clx[1];
        while (p < end && u8(table, p) == 1) p += 3 + u16(table, p + 1);
        if (p >= end || u8(table, p) != 2) throw Cfb.damaged();
        int len = s32(table, p + 1), n = (len - 4) / 12;
        p += 5;
        if (n < 1 || (long) p + len > end) throw Cfb.damaged();
        text = new char[most];
        at = new int[most];
        Charset ansi = Charset.forName("windows-1252");
        int size = 0;
        for (int k = 0; k < n; k++) {
            int from = s32(table, p + 4 * k), to = s32(table, p + 4 * (k + 1));
            int fc = s32(table, p + 4 * (n + 1) + 8 * k + 2);
            boolean narrow = (fc & 0x40000000) != 0;
            fc &= 0x3FFFFFFF;
            if (narrow) fc /= 2;
            int count = Math.min(to - from, most - from), width = narrow ? 1 : 2;
            if (from < 0 || count <= 0) continue;
            if ((long) fc + (long) count * width > doc.length) throw Cfb.damaged();
            char[] piece = new String(doc, fc, count * width, narrow ? ansi : StandardCharsets.UTF_16LE).toCharArray();
            for (int i = 0; i < count && i < piece.length; i++) {
                text[from + i] = piece[i];
                at[from + i] = fc + i * width;
            }
            size = Math.max(size, from + count);
        }
        text = Arrays.copyOf(text, size);
        at = Arrays.copyOf(at, size);
    }

    /** The character or paragraph settings, kept in 512-byte pages that cover stretches of the main stream. */
    private int[][] pages(int[] plc, boolean paragraphs) {
        List<int[]> out = new ArrayList<>();
        int n = (plc[1] - 4) / 8;
        for (int k = 0; k < n; k++) {
            long page = (s32(table, plc[0] + 4 * (n + 1) + 4 * k) & 0x3FFFFF) * 512L;
            if (page + 512 > doc.length || out.size() > 400_000) continue;
            int p = (int) page, runs = u8(doc, p + 511);
            if (4 * (runs + 1) + runs * (paragraphs ? 13 : 1) > 511) continue;
            for (int i = 0; i < runs; i++) {
                int from = s32(doc, p + 4 * i), to = s32(doc, p + 4 * i + 4);
                int where = u8(doc, p + 4 * (runs + 1) + i * (paragraphs ? 13 : 1)) * 2;
                int start = 0, len = 0;
                if (where != 0 && paragraphs) {
                    int cb = u8(doc, p + where);
                    start = p + where + 1;
                    len = 2 * cb - 1;
                    if (cb == 0) {
                        len = 2 * u8(doc, p + where + 1);
                        start++;
                    }
                } else if (where != 0) {
                    len = u8(doc, p + where);
                    start = p + where + 1;
                }
                out.add(new int[] {from, to, start, Math.max(0, len)});
            }
        }
        Collections.sort(out, (a, b) -> Integer.compare(a[0], b[0]));
        return out.toArray(new int[0][]);
    }

    private static int find(int[][] runs, int fc) {
        int lo = 0, hi = runs.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (fc < runs[mid][0]) hi = mid - 1;
            else if (fc >= runs[mid][1]) lo = mid + 1;
            else return mid;
        }
        return -1;
    }

    private void fonts() {
        int[] f = index(15);
        int p = f[0] + 4;
        for (int k = 0; k < u16(table, f[0]) && p < f[0] + f[1]; k++) {
            int len = u8(table, p);
            StringBuilder name = new StringBuilder();
            for (int i = p + 40; i + 1 < p + 1 + len && u16(table, i) != 0; i += 2) name.append((char) u16(table, i));
            fonts.add(name.toString());
            p += 1 + len;
        }
    }

    private void styleSheet() {
        int[] s = index(1);
        if (s[1] == 0) return;
        int head = u16(table, s[0]), count = u16(table, s[0] + 2), baseSize = u16(table, s[0] + 4);
        defaultFont = u16(table, s[0] + 14);
        int p = s[0] + 2 + head;
        for (int k = 0; k < count && p + 2 <= s[0] + s[1]; k++) {
            int len = u16(table, p), std = p + 2;
            Style st = new Style();
            if (len >= baseSize && len > 8) {
                st.sti = u16(table, std) & 0xFFF;
                st.type = u16(table, std + 2) & 15;
                st.base = u16(table, std + 2) >> 4;
                int upx = u16(table, std + 4) & 15;
                int q = std + baseSize;
                q += 4 + 2 * u16(table, q); // the name
                for (int i = 0; i < upx && q + 2 <= std + len; i++) {
                    q += (q - std) & 1;
                    int cb = u16(table, q);
                    boolean paragraph = st.type == 1 && i == 0;
                    if (paragraph) {
                        st.papx = q + 4;
                        st.papxLen = Math.max(0, cb - 2);
                    } else if (st.type == 1 && i == 1 || st.type == 2 && i == 0) {
                        st.chpx = q + 2;
                        st.chpxLen = cb;
                    }
                    q += 2 + cb;
                }
            }
            styles.add(st);
            p = std + len + (len & 1);
        }
    }

    private void listTables() {
        int[] lst = index(73);
        if (lst[1] >= 2) {
            int n = u16(table, lst[0]);
            int p = lst[0] + 2 + 28 * n;
            for (int k = 0; k < n && p < table.length; k++) {
                Lvl[] levels = new Lvl[(u8(table, lst[0] + 2 + 28 * k + 26) & 1) != 0 ? 1 : 9];
                for (int l = 0; l < levels.length; l++) {
                    Lvl v = levels[l] = new Lvl();
                    v.start = s32(table, p);
                    v.format = u8(table, p + 4);
                    v.chpxLen = u8(table, p + 24);
                    v.papxLen = u8(table, p + 25);
                    v.papx = p + 28;
                    v.chpx = v.papx + v.papxLen;
                    p = v.chpx + v.chpxLen;
                    int len = u16(table, p);
                    StringBuilder t = new StringBuilder();
                    for (int i = 0; i < len && i < 64; i++) {
                        char c = (char) u16(table, p + 2 + 2 * i);
                        if (c < 9) t.append('%').append(c + 1);
                        else t.append(c);
                    }
                    v.text = t.toString();
                    p += 2 + 2 * len;
                }
                lists.add(levels);
            }
        }
        int[] lfo = index(74);
        int n = Math.min(s32(table, lfo[0]), (lfo[1] - 4) / 16);
        for (int k = 0; k < n; k++) {
            int id = s32(table, lfo[0] + 4 + 16 * k), found = -1;
            for (int i = 0; i < lists.size(); i++) if (s32(table, lst[0] + 2 + 28 * i) == id) found = i;
            overrides.add(found);
        }
    }

    private void drawingData() {
        int[] spa = index(40);
        int n = (spa[1] - 4) / 30;
        for (int k = 0; k < n; k++) {
            int p = spa[0] + 4 * (n + 1) + 26 * k;
            anchors.put(s32(table, spa[0] + 4 * k), new int[] {s32(table, p), s32(table, p + 4), s32(table, p + 8),
                    s32(table, p + 12), s32(table, p + 16), u16(table, p + 20)});
        }
        int[] dgg = index(50);
        if (dgg[1] > 0) {
            int end = dgg[0] + dgg[1];
            Cfb.Rec group = Cfb.Rec.at(table, dgg[0], end);
            pictures = Cfb.store(table, group, doc);
            // after the group: one byte saying main text or header, then that part's drawing, and so on
            for (int p = group == null ? end : group.end; p + 9 < end; ) {
                Cfb.Rec dg = Cfb.Rec.at(table, p + 1, end);
                if (dg == null) break;
                collect(dg, 0);
                p = dg.end;
            }
        }
        int[] txbx = index(56);
        boxStart = 0;
        for (int i = 3; i <= 7; i++) boxStart += Math.max(0, s32(doc, 64 + 4 * i)); // main, notes, headers, comments, endnotes
        int boxes = (txbx[1] - 4) / 26;
        if (boxes > 0) {
            boxEnds = new int[boxes + 1];
            for (int k = 0; k <= boxes; k++) boxEnds[k] = s32(table, txbx[0] + 4 * k);
        }
    }

    private void collect(Cfb.Rec r, int depth) {
        if (depth > 30) return;
        for (Cfb.Rec k : r.kids(table)) {
            if (k.type == 0xF004) {
                Cfb.Rec sp = k.kid(table, 0xF00A);
                if (sp != null) shapes.put(s32(table, sp.body), k);
            } else if (k.ver == 15) {
                collect(k, depth + 1);
            }
        }
    }

    // ---------------- settings ----------------

    /** Walks one list of settings (sprms), giving each its operand's place. */
    private interface Sprm { void apply(int code, byte[] d, int at, int len); }

    private static void sprms(byte[] d, int from, int len, Sprm s) {
        int p = from, end = Math.min(d.length, from + len);
        while (p + 2 < end) {
            int code = u16(d, p), size;
            p += 2;
            switch (code >> 13) {
                case 0: case 1: size = 1; break;
                case 2: case 4: case 5: size = 2; break;
                case 3: size = 4; break;
                case 7: size = 3; break;
                default:
                    if (code == 0xD608) size = u16(d, p) + 1;
                    else if (code == 0xC615 && u8(d, p) == 255) {
                        int del = u8(d, p + 1);
                        size = 3 + 4 * del + 3 * u8(d, p + 2 + 4 * del);
                    } else size = u8(d, p) + 1;
            }
            if (p + size > end) return;
            s.apply(code, d, p, size);
            p += size;
        }
    }

    private static boolean toggle(int v, boolean style) { return v == 128 ? style : v == 129 ? !style : v != 0; }

    private void chp(byte[] d, int from, int len, Chp c, Chp style) {
        sprms(d, from, len, (code, b, p, n) -> {
            int v = u8(b, p);
            switch (code) {
                case 0x0835: c.b = toggle(v, style.b); break;
                case 0x0836: c.i = toggle(v, style.i); break;
                case 0x0837: c.strike = toggle(v, style.strike); break;
                case 0x083A: case 0x083B: c.caps = toggle(v, style.caps); break;
                case 0x083C: c.hidden = toggle(v, style.hidden); break;
                case 0x0855: c.spec = v != 0; break;
                case 0x0806: c.data = v != 0; break;
                case 0x080A: c.ole = v != 0; break;
                case 0x0800: if (v == 1) c.hidden = true; break; // deleted while tracking changes
                case 0x2A3E: c.u = v != 0; break;
                case 0x4A43: c.size = Math.max(2, Math.min(3276, u16(b, p))); break;
                case 0x2A42: if (v < ICO.length) c.color = ICO[v]; break;
                case 0x6870: c.color = u8(b, p + 3) == 0xFF ? -1 : u8(b, p) << 16 | u8(b, p + 1) << 8 | u8(b, p + 2); break;
                case 0x2A0C: c.highlight = v < HIGHLIGHT.length ? v : 0; break;
                case 0x4A4F: c.font = u16(b, p); break;
                case 0x2A48: c.vert = v; break;
                case 0x6A03: c.picture = s32(b, p); break;
                case 0x4A30: c.charStyle = u16(b, p); break;
                default: break;
            }
        });
    }

    private void pap(byte[] d, int from, int len, Pap a) {
        sprms(d, from, len, (code, b, p, n) -> {
            int v = u8(b, p);
            switch (code) {
                case 0x2403: case 0x2461: a.jc = v; break;
                case 0x840F: case 0x845E: a.left = s16(b, p); break;
                case 0x840E: case 0x845D: a.right = s16(b, p); break;
                case 0x8411: case 0x8460: a.first = s16(b, p); break;
                case 0xA413: a.before = u16(b, p); break;
                case 0xA414: a.after = u16(b, p); break;
                case 0x6412: a.line = s16(b, p); a.lineMultiple = u16(b, p + 2); break;
                case 0x2416: a.inTable = v != 0; break;
                case 0x2417: a.ttp = v != 0; break;
                case 0x244C: a.innerTtp = v != 0; break;
                case 0x6649: a.itap = s32(b, p); break;
                case 0x260A: a.ilvl = v; break;
                case 0x460B: a.ilfo = u16(b, p); break;
                case 0x2406: a.keepNext = v != 0; break;
                case 0x2407: a.pageBreak = v != 0; break;
                case 0x246D: a.contextual = v != 0; break;
                case 0x442D: {
                    int back = u16(b, p) >> 5 & 31, pattern = u16(b, p) >> 10;
                    int ico = pattern == 1 ? u16(b, p) & 31 : back;
                    a.shade = ico > 0 && ico < ICO.length ? ICO[ico] : -1;
                    break;
                }
                case 0xC64D: a.shade = fill(b, p + 1); break;
                case 0xC60D: case 0xC615: tabs(a, b, p, code == 0xC615); break;
                case 0x9407: a.height = s16(b, p); break;
                case 0xD608: cells(a, b, p, n); break;
                case 0xD612: {
                    a.cellFill = new int[(n - 1) / 10];
                    for (int i = 0; i < a.cellFill.length; i++) a.cellFill[i] = fill(b, p + 1 + 10 * i);
                    break;
                }
                case 0xD605: case 0xD613: {
                    for (int i = p + 1; i < p + n; i++) a.borders |= b[i] != 0 && b[i] != -1;
                    break;
                }
                default: break;
            }
        });
    }

    /** The colour of a shading: the background, or the pattern colour when it is solid; -1 for none. */
    private static int fill(byte[] b, int p) {
        int pattern = u16(b, p + 8);
        int c = pattern == 1 ? p : p + 4;
        return u8(b, c + 3) == 0xFF ? -1 : u8(b, c) << 16 | u8(b, c + 1) << 8 | u8(b, c + 2);
    }

    private static void tabs(Pap a, byte[] b, int p, boolean close) {
        int q = p + 1, del = u8(b, q);
        for (int i = 0; i < del; i++) {
            int pos = s16(b, q + 1 + 2 * i);
            for (int k = a.tabs.size() - 1; k >= 0; k--) if (a.tabs.get(k)[0] == pos) a.tabs.remove(k);
        }
        q += 1 + del * (close ? 4 : 2);
        int add = u8(b, q);
        for (int i = 0; i < add; i++) a.tabs.add(new int[] {s16(b, q + 1 + 2 * i), u8(b, q + 1 + 2 * add + i) & 7});
    }

    private static void cells(Pap a, byte[] b, int p, int n) {
        int count = u8(b, p + 2), end = p + n;
        if (count < 1 || count > 64 || p + 3 + 2 * (count + 1) > end) return;
        a.edges = new int[count + 1];
        for (int i = 0; i <= count; i++) a.edges[i] = s16(b, p + 3 + 2 * i);
        a.cellFlags = new int[count];
        int q = p + 3 + 2 * (count + 1);
        for (int i = 0; i < count && q + 20 <= end; i++, q += 20) {
            a.cellFlags[i] = u16(b, q);
            for (int k = q + 4; k < q + 20; k += 4) a.borders |= u8(b, k) != 0 && u8(b, k + 1) != 0 && u8(b, k + 1) != 255;
        }
    }

    private List<Style> chain(int istd) {
        List<Style> out = new ArrayList<>();
        while (istd >= 0 && istd < styles.size() && out.size() < 12) {
            Style s = styles.get(istd);
            if (out.contains(s)) break;
            out.add(0, s);
            istd = s.base;
        }
        return out;
    }

    /** The settings of the paragraph that ends at this character. */
    private Pap paragraphSettings(int mark) {
        int k = find(papx, at[mark]);
        int[] run = k < 0 ? null : papx[k];
        int istd = run == null || run[3] < 2 ? 0 : u16(doc, run[2]);
        Pap a = settings(istd, run, null);
        if (a.ilfo > 0 && a.ilfo <= overrides.size()) {
            Lvl[] levels = overrides.get(a.ilfo - 1) < 0 ? null : lists.get(overrides.get(a.ilfo - 1));
            if (levels != null) a = settings(istd, run, levels[Math.min(a.ilvl, levels.length - 1)]);
        }
        return a;
    }

    /** Style first, then the list level's indents, then what was set on the paragraph itself. */
    private Pap settings(int istd, int[] run, Lvl level) {
        Pap a = new Pap();
        a.istd = istd;
        for (Style s : chain(istd)) pap(table, s.papx, s.papxLen, a);
        if (level != null) pap(table, level.papx, level.papxLen, a);
        if (run != null && run[3] > 2) pap(doc, run[2] + 2, run[3] - 2, a);
        return a;
    }

    private Chp styleChp(int istd) {
        Chp c = new Chp();
        c.font = defaultFont;
        for (Style s : chain(istd)) chp(table, s.chpx, s.chpxLen, c, new Chp());
        return c;
    }

    /** The look of the character in settings run k, inside a paragraph of the given style. */
    private Chp character(int k, Chp paragraph) {
        Chp c = copy(paragraph);
        if (k < 0) return c;
        int[] run = chpx[k];
        Chp probe = new Chp();
        chp(doc, run[2], run[3], probe, paragraph);
        Chp style = paragraph;
        if (probe.charStyle >= 0) {
            style = copy(paragraph);
            for (Style s : chain(probe.charStyle)) chp(table, s.chpx, s.chpxLen, style, paragraph);
            c = copy(style);
        }
        chp(doc, run[2], run[3], c, style);
        return c;
    }

    private static Chp copy(Chp c) {
        Chp n = new Chp();
        n.b = c.b; n.i = c.i; n.u = c.u; n.strike = c.strike; n.caps = c.caps; n.hidden = c.hidden;
        n.size = c.size; n.color = c.color; n.highlight = c.highlight; n.font = c.font; n.vert = c.vert;
        return n;
    }

    private String font(int k) { return k >= 0 && k < fonts.size() ? fonts.get(k) : ""; }

    private static String hex(int rgb) { return String.format(java.util.Locale.ROOT, "%06X", rgb & 0xFFFFFF); }

    private String rPr(Chp c) {
        StringBuilder s = new StringBuilder("<w:rPr>");
        String f = Office.xml(font(c.font));
        if (!f.isEmpty()) s.append("<w:rFonts w:ascii=\"").append(f).append("\" w:hAnsi=\"").append(f).append("\"/>");
        if (c.b) s.append("<w:b/>");
        if (c.i) s.append("<w:i/>");
        if (c.caps) s.append("<w:caps/>");
        if (c.strike) s.append("<w:strike/>");
        if (c.hidden) s.append("<w:vanish/>");
        if (c.color >= 0) s.append("<w:color w:val=\"").append(hex(c.color)).append("\"/>");
        s.append("<w:sz w:val=\"").append(c.size).append("\"/>");
        if (c.highlight > 0) s.append("<w:highlight w:val=\"").append(HIGHLIGHT[c.highlight]).append("\"/>");
        if (c.u) s.append("<w:u w:val=\"single\"/>");
        if (c.vert == 1 || c.vert == 2) s.append("<w:vertAlign w:val=\"").append(c.vert == 1 ? "superscript" : "subscript").append("\"/>");
        return s.append("</w:rPr>").toString();
    }

    // ---------------- writing ----------------

    private void build() throws IOException {
        int main = Math.max(0, Math.min(text.length, s32(doc, 76)));
        int[] sed = index(6);
        int n = Math.max(0, (sed[1] - 4) / 16);
        int[] ends = new int[n];
        for (int k = 0; k < n; k++) ends[k] = s32(table, sed[0] + 4 * (k + 1));

        Part body = new Part();
        StringBuilder types = new StringBuilder(), extra = new StringBuilder();
        String[] sections = new String[Math.max(1, n)];
        for (int k = 0; k < sections.length; k++) sections[k] = section(k, n == 0 ? -1 : sed[0] + 4 * (n + 1) + 12 * k, main, body, types, extra);

        String content = story(0, main, body, ends, sections, 0);
        text("word/document.xml", "<w:document" + NS + "><w:body>" + content + sections[sections.length - 1] + "</w:body></w:document>");

        body.rels.append(rel("st", "styles", "styles.xml")).append(rel("nu", "numbering", "numbering.xml")).append(extra);
        for (String e : exts) types.append("<Default Extension=\"").append(e).append("\" ContentType=\"image/")
                .append(e.equals("jpg") ? "jpeg" : e).append("\"/>");
        text("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" + types
                + "<Override PartName=\"/word/document.xml\" ContentType=\"" + TYPE + "document.main+xml\"/>"
                + "<Override PartName=\"/word/styles.xml\" ContentType=\"" + TYPE + "styles+xml\"/>"
                + "<Override PartName=\"/word/numbering.xml\" ContentType=\"" + TYPE + "numbering+xml\"/></Types>");
        rels("_rels/.rels", rel("d", "officeDocument", "word/document.xml"));
        rels("word/_rels/document.xml.rels", body.rels.toString());

        StringBuilder st = new StringBuilder("<w:styles" + NS + "><w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\">"
                + "<w:name w:val=\"Normal\"/></w:style><w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/></w:style>");
        for (int k = 1; k <= 9; k++) st.append("<w:style w:type=\"paragraph\" w:styleId=\"Heading").append(k)
                .append("\"><w:name w:val=\"heading ").append(k).append("\"/></w:style>");
        text("word/styles.xml", st + "</w:styles>");
        numberingPart();
    }

    private void numberingPart() throws IOException {
        StringBuilder s = new StringBuilder("<w:numbering" + NS + ">");
        for (int i = 0; i < lists.size(); i++) {
            s.append("<w:abstractNum w:abstractNumId=\"").append(i).append("\">");
            Lvl[] levels = lists.get(i);
            for (int l = 0; l < levels.length; l++) {
                Lvl v = levels[l];
                String format = v.format == 23 ? "bullet" : v.format == 1 ? "upperRoman" : v.format == 2 ? "lowerRoman"
                        : v.format == 3 ? "upperLetter" : v.format == 4 ? "lowerLetter" : v.format == 255 ? "none" : "decimal";
                Chp c = new Chp();
                c.font = defaultFont;
                chp(table, v.chpx, v.chpxLen, c, new Chp());
                String f = Office.xml(font(c.font));
                s.append("<w:lvl w:ilvl=\"").append(l).append("\"><w:start w:val=\"").append(Math.max(0, v.start))
                        .append("\"/><w:numFmt w:val=\"").append(format).append("\"/><w:lvlText w:val=\"").append(Office.xml(v.text)).append("\"/>");
                if (v.format == 23 && !f.isEmpty()) s.append("<w:rPr><w:rFonts w:ascii=\"").append(f).append("\" w:hAnsi=\"").append(f).append("\"/></w:rPr>");
                s.append("</w:lvl>");
            }
            s.append("</w:abstractNum>");
        }
        for (int i = 0; i < overrides.size(); i++) {
            if (overrides.get(i) >= 0) s.append("<w:num w:numId=\"").append(i + 1).append("\"><w:abstractNumId w:val=\"").append(overrides.get(i)).append("\"/></w:num>");
        }
        text("word/numbering.xml", s + "</w:numbering>");
    }

    /** Page size and margins of section k, with its headers and footers. */
    private String section(int k, int sed, int main, Part body, StringBuilder types, StringBuilder extra) throws IOException {
        int[] v = {12240, 15840, 1800, 1800, 1440, 1440, 720, 720}; // width, height, left, right, top, bottom, header, footer
        int[] type = {2, 0}; // how it starts, whether the first page differs
        int fc = sed < 0 ? -1 : s32(table, sed + 2);
        if (fc >= 0 && fc + 2 <= doc.length) {
            sprms(doc, fc + 2, u16(doc, fc), (code, b, p, n) -> {
                switch (code) {
                    case 0xB01F: v[0] = u16(b, p); break;
                    case 0xB020: v[1] = u16(b, p); break;
                    case 0xB021: v[2] = u16(b, p); break;
                    case 0xB022: v[3] = u16(b, p); break;
                    case 0x9023: v[4] = Math.abs(s16(b, p)); break;
                    case 0x9024: v[5] = Math.abs(s16(b, p)); break;
                    case 0xB017: v[6] = u16(b, p); break;
                    case 0xB018: v[7] = u16(b, p); break;
                    case 0x3009: type[0] = u8(b, p); break;
                    case 0x300A: type[1] = u8(b, p); break;
                    default: break;
                }
            });
        }
        StringBuilder refs = new StringBuilder();
        int[] hdd = index(11);
        int notes = main + Math.max(0, s32(doc, 80));
        for (int story : new int[] {1, 3, 4, 5}) { // odd-page header and footer, first-page header and footer
            int i = 6 + 6 * k + story;
            if ((i + 2) * 4 > hdd[1]) continue;
            int from = notes + s32(table, hdd[0] + 4 * i), to = notes + s32(table, hdd[0] + 4 * (i + 1));
            if (from < 0 || to <= from + 1 || to > text.length) continue; // empty: the one before carries on
            boolean header = story == 1 || story == 4;
            String kind = header ? "header" : "footer", file = kind + (k * 6 + story) + ".xml";
            Part part = new Part();
            String content = story(from, to - 1, part, null, null, 0);
            if (content.isEmpty()) content = "<w:p/>";
            String tag = header ? "w:hdr" : "w:ftr";
            text("word/" + file, "<" + tag + NS + ">" + content + "</" + tag + ">");
            if (part.links > 0) rels("word/_rels/" + file + ".rels", part.rels.toString());
            types.append("<Override PartName=\"/word/").append(file).append("\" ContentType=\"").append(TYPE).append(kind).append("+xml\"/>");
            extra.append(rel("h" + (k * 6 + story), kind, file));
            refs.append("<w:").append(kind).append("Reference w:type=\"").append(story >= 4 ? "first" : "default")
                    .append("\" r:id=\"h").append(k * 6 + story).append("\"/>");
        }
        return "<w:sectPr>" + refs + (type[0] == 0 ? "<w:type w:val=\"continuous\"/>" : "") + "<w:pgSz w:w=\"" + v[0] + "\" w:h=\"" + v[1]
                + "\"" + (v[0] > v[1] ? " w:orient=\"landscape\"" : "") + "/><w:pgMar w:top=\"" + v[4] + "\" w:right=\"" + v[3] + "\" w:bottom=\"" + v[5]
                + "\" w:left=\"" + v[2] + "\" w:header=\"" + v[6] + "\" w:footer=\"" + v[7] + "\" w:gutter=\"0\"/>"
                + (type[1] != 0 ? "<w:titlePg/>" : "") + "</w:sectPr>";
    }

    private static final class Row {
        final List<String> cells = new ArrayList<>();
        Pap pap;
    }

    /** The paragraphs and tables between two character positions. */
    private String story(int from, int to, Part part, int[] ends, String[] sections, int depth) throws IOException {
        StringBuilder out = new StringBuilder(), cell = new StringBuilder();
        List<Row> rows = new ArrayList<>();
        Row row = new Row();
        to = Math.min(to, text.length);
        int section = 0;
        for (int start = from; start < to; ) {
            if (out.length() > 30_000_000) throw new IOException("This file is too big to convert on a phone");
            int mark = start;
            boolean sectionEnd = false;
            for (; mark < to; mark++) {
                char c = text[mark];
                if (c == '\r' || c == 7) break;
                if (c == 12 && ends != null && section < ends.length - 1 && mark + 1 == ends[section]) {
                    sectionEnd = true;
                    break;
                }
            }
            int stop = Math.min(mark, to - 1);
            Pap a = paragraphSettings(stop);
            boolean inTable = (a.inTable || a.itap > 0) && depth == 0;
            if (inTable && a.ttp && a.itap <= 1) {
                row.pap = a;
                if (!row.cells.isEmpty()) rows.add(row);
                row = new Row();
                cell.setLength(0);
            } else if (inTable && a.innerTtp) {
                // the end of a row of a table inside a table: nothing to show
            } else {
                if (!inTable && !rows.isEmpty()) {
                    out.append(table(rows));
                    rows.clear();
                }
                String sect = null;
                if (sectionEnd) sect = sections[section++];
                String p = paragraph(start, mark, a, part, sect, depth);
                if (inTable) {
                    cell.append(p);
                    if (mark < to && text[mark] == 7 && a.itap <= 1) {
                        row.cells.add(cell.toString());
                        cell.setLength(0);
                    }
                } else {
                    out.append(p);
                }
            }
            start = mark + 1;
        }
        if (!rows.isEmpty()) out.append(table(rows));
        out.append(cell);
        return out.toString();
    }

    private String paragraph(int from, int mark, Pap a, Part part, String sect, int depth) throws IOException {
        Chp base = styleChp(a.istd);
        StringBuilder runs = new StringBuilder(), t = new StringBuilder();
        int last = Integer.MIN_VALUE;
        Chp now = base;
        for (int i = from; i < mark; i++) {
            int k = find(chpx, at[i]);
            if (k != last) {
                flush(runs, t, now);
                now = character(k, base);
                last = k;
            }
            char c = text[i];
            if (c == 19) { // a field: its instruction, then what it shows
                fields.add('i');
                instruction.setLength(0);
                continue;
            }
            if (c == 20 || c == 21) {
                if (fields.isEmpty()) continue;
                int top = fields.size() - 1;
                if (c == 21) {
                    fields.remove(top);
                } else {
                    String code = instruction.toString().trim();
                    boolean counts = code.startsWith("NUMPAGES"), page = code.equals("PAGE") || code.startsWith("PAGE ");
                    if (page || counts) {
                        flush(runs, t, now);
                        runs.append("<w:fldSimple w:instr=\"").append(counts ? "NUMPAGES" : "PAGE").append("\"><w:r>")
                                .append(rPr(now)).append("<w:t>1</w:t></w:r></w:fldSimple>");
                    }
                    fields.set(top, page || counts ? 's' : 'r');
                }
                continue;
            }
            if (!fields.isEmpty()) {
                char state = fields.get(fields.size() - 1);
                if (state == 'i' && instruction.length() < 200) instruction.append(c);
                if (state != 'r' || fields.contains('i') || fields.contains('s')) continue;
            }
            if (c == 1 || c == 8) {
                if (!now.spec) continue;
                flush(runs, t, now);
                if (c == 1) inline(runs, now, part);
                else floating(runs, i, part, depth);
            } else if (now.spec) {
                if (c == 2) skipped++; // a footnote
            } else if (c == '\t') {
                t.append("</w:t><w:tab/><w:t xml:space=\"preserve\">");
            } else if (c == 11) {
                t.append("</w:t><w:br/><w:t xml:space=\"preserve\">");
            } else if (c == 12 || c == 14) {
                t.append("</w:t><w:br w:type=\"page\"/><w:t xml:space=\"preserve\">");
            } else if (c == 30) {
                t.append('-');
            } else if (c >= 32) {
                t.append(Office.xml(Character.isSurrogate(c) && i + 1 < mark && Character.isSurrogatePair(c, text[i + 1])
                        ? new String(text, i++, 2) : String.valueOf(c)));
            }
        }
        flush(runs, t, now);

        StringBuilder p = new StringBuilder("<w:p><w:pPr>");
        int sti = a.istd < styles.size() ? styles.get(a.istd).sti : -1;
        if (sti >= 1 && sti <= 9) p.append("<w:pStyle w:val=\"Heading").append(sti).append("\"/>");
        else if (sti == 62) p.append("<w:pStyle w:val=\"Title\"/>");
        if (a.keepNext) p.append("<w:keepNext/>");
        if (a.contextual) p.append("<w:contextualSpacing/>");
        if (a.pageBreak) p.append("<w:pageBreakBefore/>");
        if (a.ilfo > 0 && a.ilfo <= overrides.size() && overrides.get(a.ilfo - 1) >= 0) {
            p.append("<w:numPr><w:ilvl w:val=\"").append(Math.min(8, a.ilvl)).append("\"/><w:numId w:val=\"").append(a.ilfo).append("\"/></w:numPr>");
        }
        if (a.shade >= 0) p.append("<w:shd w:val=\"clear\" w:fill=\"").append(hex(a.shade)).append("\"/>");
        if (!a.tabs.isEmpty()) {
            p.append("<w:tabs>");
            for (int[] tab : a.tabs) p.append("<w:tab w:val=\"").append(tab[1] == 1 ? "center" : tab[1] == 2 ? "right" : "left")
                    .append("\" w:pos=\"").append(tab[0]).append("\"/>");
            p.append("</w:tabs>");
        }
        p.append("<w:spacing w:before=\"").append(a.before).append("\" w:after=\"").append(a.after).append('"');
        if (a.line != 0) {
            p.append(" w:line=\"").append(Math.abs(a.line)).append("\" w:lineRule=\"")
                    .append(a.lineMultiple != 0 ? "auto" : a.line < 0 ? "exact" : "atLeast").append('"');
        }
        p.append("/><w:ind w:left=\"").append(a.left).append("\" w:right=\"").append(a.right).append('"');
        if (a.first < 0) p.append(" w:hanging=\"").append(-a.first).append('"');
        else p.append(" w:firstLine=\"").append(a.first).append('"');
        p.append("/>");
        int jc = a.jc;
        if (jc == 1 || jc == 2 || jc >= 3) p.append("<w:jc w:val=\"").append(jc == 1 ? "center" : jc == 2 ? "right" : "both").append("\"/>");
        int k = mark < text.length ? find(chpx, at[mark]) : -1;
        p.append(rPr(character(k, base)));
        if (sect != null) p.append(sect);
        return p.append("</w:pPr>").append(runs).append("</w:p>").toString();
    }

    private void flush(StringBuilder runs, StringBuilder t, Chp c) {
        if (t.length() > 0) runs.append("<w:r>").append(rPr(c)).append("<w:t xml:space=\"preserve\">").append(t).append("</w:t></w:r>");
        t.setLength(0);
    }

    private String table(List<Row> rows) {
        // one column grid for the whole table, from every row's cell edges
        TreeSet<Integer> edges = new TreeSet<>();
        for (Row r : rows) {
            if (r.pap.edges == null) {
                r.pap.edges = new int[r.cells.size() + 1];
                for (int i = 0; i <= r.cells.size(); i++) r.pap.edges[i] = 9000 * i / Math.max(1, r.cells.size());
            }
            for (int e : r.pap.edges) if (edges.floor(e + 20) == null || edges.floor(e + 20) < e - 20) edges.add(e);
        }
        List<Integer> grid = new ArrayList<>(edges);
        boolean borders = false;
        for (Row r : rows) borders |= r.pap.borders;
        StringBuilder s = new StringBuilder("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblInd w:w=\"")
                .append(grid.get(0) + 108).append("\" w:type=\"dxa\"/>");
        if (borders) {
            s.append("<w:tblBorders>");
            for (String side : new String[] {"top", "left", "bottom", "right", "insideH", "insideV"}) {
                s.append("<w:").append(side).append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"000000\"/>");
            }
            s.append("</w:tblBorders>");
        }
        s.append("<w:tblCellMar><w:left w:w=\"108\" w:type=\"dxa\"/><w:right w:w=\"108\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>");
        for (int i = 1; i < grid.size(); i++) s.append("<w:gridCol w:w=\"").append(grid.get(i) - grid.get(i - 1)).append("\"/>");
        s.append("</w:tblGrid>");
        for (Row r : rows) {
            s.append("<w:tr>");
            int h = r.pap.height;
            if (h != 0) s.append("<w:trPr><w:trHeight w:val=\"").append(Math.abs(h)).append(h < 0 ? "\" w:hRule=\"exact" : "").append("\"/></w:trPr>");
            int[] e = r.pap.edges;
            for (int i = 0; i + 1 < e.length && i < r.cells.size(); i++) {
                int flags = r.pap.cellFlags != null && i < r.pap.cellFlags.length ? r.pap.cellFlags[i] : 0;
                StringBuilder content = new StringBuilder(r.cells.get(i));
                int last = i;
                while (last + 2 < e.length && r.pap.cellFlags != null && last + 1 < r.pap.cellFlags.length && (r.pap.cellFlags[last + 1] & 3) == 1) {
                    last++;
                }
                int span = Math.max(1, near(grid, e[last + 1]) - near(grid, e[i]));
                s.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(Math.max(0, e[last + 1] - e[i])).append("\" w:type=\"dxa\"/>");
                if (span > 1) s.append("<w:gridSpan w:val=\"").append(span).append("\"/>");
                int vertical = flags >> 5 & 3;
                if (vertical != 0) s.append(vertical == 3 ? "<w:vMerge w:val=\"restart\"/>" : "<w:vMerge/>");
                int fill = r.pap.cellFill != null && i < r.pap.cellFill.length ? r.pap.cellFill[i] : -1;
                if (fill >= 0) s.append("<w:shd w:val=\"clear\" w:fill=\"").append(hex(fill)).append("\"/>");
                int anchor = flags >> 7 & 3;
                if (anchor == 1 || anchor == 2) s.append("<w:vAlign w:val=\"").append(anchor == 1 ? "center" : "bottom").append("\"/>");
                s.append("</w:tcPr>").append(content.length() == 0 ? "<w:p/>" : content).append("</w:tc>");
                i = last;
            }
            s.append("</w:tr>");
        }
        return s.append("</w:tbl>").toString();
    }

    private static int near(List<Integer> grid, int edge) {
        int best = 0;
        for (int i = 1; i < grid.size(); i++) if (Math.abs(grid.get(i) - edge) < Math.abs(grid.get(best) - edge)) best = i;
        return best;
    }

    // ---------------- pictures and shapes ----------------

    private String media(Cfb.Img img, Part part) throws IOException {
        String name = "image" + (++media) + "." + img.ext, id = "i" + media;
        entry("word/media/" + name, img.data);
        exts.add(img.ext);
        part.rels.append(rel(id, "image", "media/" + name));
        part.links++;
        return id;
    }

    private static String picture(int n, String id, long cx, long cy, String crop) {
        return "<pic:pic><pic:nvPicPr><pic:cNvPr id=\"" + n + "\" name=\"Picture " + n + "\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill>"
                + "<a:blip r:embed=\"" + id + "\"/>" + crop + "<a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/>"
                + "<a:ext cx=\"" + cx + "\" cy=\"" + cy + "\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>";
    }

    private void inline(StringBuilder runs, Chp c, Part part) throws IOException {
        int p = c.picture;
        if (c.data || p < 0 || p + 68 > data.length) return;
        int end = (int) Math.min(data.length, p + (s32(data, p) & 0xffffffffL)), head = u16(data, p + 4);
        int from = p + head;
        if (s16(data, p + 6) == 0x66) from += 1 + u8(data, from); // a linked picture's name comes first
        Cfb.Img img = null;
        for (Cfb.Rec r : Cfb.Rec.in(data, from, end)) {
            if (r.type == 0xF007) img = Cfb.blip(data, Cfb.Rec.at(data, r.body + 36 + u8(data, r.body + 33), r.end));
            else if (r.type >= 0xF01A && r.type <= 0xF117) img = Cfb.blip(data, r);
            if (img != null) break;
        }
        if (img == null) { skipped++; return; }
        int gw = s16(data, p + 28), gh = s16(data, p + 30), left = s16(data, p + 36), top = s16(data, p + 38),
                right = s16(data, p + 40), bottom = s16(data, p + 42);
        long cx = (long) (gw - left - right) * u16(data, p + 32) / 1000 * 635, cy = (long) (gh - top - bottom) * u16(data, p + 34) / 1000 * 635;
        if (cx <= 0 || cy <= 0 || gw <= 0 || gh <= 0) return;
        String crop = left == 0 && top == 0 && right == 0 && bottom == 0 ? "" : "<a:srcRect l=\"" + left * 100000L / gw + "\" t=\"" + top * 100000L / gh
                + "\" r=\"" + right * 100000L / gw + "\" b=\"" + bottom * 100000L / gh + "\"/>";
        int n = ++drawings;
        runs.append("<w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy)
                .append("\"/><wp:docPr id=\"").append(n).append("\" name=\"Picture ").append(n)
                .append("\"/><a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">")
                .append(picture(n, media(img, part), cx, cy, crop)).append("</a:graphicData></a:graphic></wp:inline></w:drawing></w:r>");
    }

    /** A picture, text box or plain shape that floats on the page, anchored at this character. */
    private void floating(StringBuilder runs, int cp, Part part, int depth) throws IOException {
        int[] a = anchors.get(cp);
        Cfb.Rec shape = a == null ? null : shapes.get(a[0]);
        if (shape == null) { skipped++; return; }
        Map<Integer, Integer> o = Cfb.options(table, shape);
        int pib = o.getOrDefault(0x104, 0), story = (o.getOrDefault(0x80, 0) >>> 16) - 1;
        long cx = Math.max(0, a[3] - a[1]) * 635L, cy = Math.max(0, a[4] - a[2]) * 635L;
        Cfb.Img img = pib > 0 && pib <= pictures.size() ? pictures.get(pib - 1) : null;
        boolean hasText = story >= 0 && story + 1 < boxEnds.length && depth == 0;
        if (img == null && pib > 0) { skipped++; return; }
        int fillBits = o.getOrDefault(0x1BF, 0), lineBits = o.getOrDefault(0x1FF, 0);
        boolean filled = (fillBits & 0x100000) == 0 || (fillBits & 0x10) != 0, lined = (lineBits & 0x80000) == 0 || (lineBits & 8) != 0;
        int n = ++drawings;
        String graphic, uri;
        if (img != null) {
            uri = "picture";
            graphic = picture(n, media(img, part), cx, cy, "");
        } else {
            uri = "wordprocessingShape";
            Cfb.Rec sp = shape.kid(table, 0xF00A);
            int kind = sp == null ? 1 : sp.inst;
            StringBuilder g = new StringBuilder("<wps:wsp><wps:cNvSpPr/><wps:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx)
                    .append("\" cy=\"").append(cy).append("\"/></a:xfrm><a:prstGeom prst=\"")
                    .append(kind == 3 ? "ellipse" : kind == 2 ? "roundRect" : kind == 20 ? "line" : "rect").append("\"><a:avLst/></a:prstGeom>");
            g.append(filled && kind != 20 ? "<a:solidFill><a:srgbClr val=\"" + hex(bgr(o.getOrDefault(0x181, 0xFFFFFF))) + "\"/></a:solidFill>" : "<a:noFill/>");
            if (lined) {
                g.append("<a:ln w=\"").append(o.getOrDefault(0x1CB, 9525)).append("\"><a:solidFill><a:srgbClr val=\"")
                        .append(hex(bgr(o.getOrDefault(0x1C0, 0)))).append("\"/></a:solidFill></a:ln>");
            }
            g.append("</wps:spPr>");
            if (hasText) {
                String content = story(boxStart + boxEnds[story], boxStart + boxEnds[story + 1] - 1, part, null, null, depth + 1);
                if (!content.isEmpty()) g.append("<wps:txbx><w:txbxContent>").append(content).append("</w:txbxContent></wps:txbx>");
            }
            graphic = g.append("<wps:bodyPr/></wps:wsp>").toString();
        }
        int flags = a[5], h = flags >> 1 & 3, v = flags >> 3 & 3, wrap = flags >> 5 & 15;
        runs.append("<w:r><w:drawing><wp:anchor distT=\"0\" distB=\"0\" distL=\"114300\" distR=\"114300\" simplePos=\"0\" relativeHeight=\"").append(n)
                .append("\" behindDoc=\"").append((flags & 0x4000) != 0 && wrap == 3 ? 1 : 0)
                .append("\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\"><wp:simplePos x=\"0\" y=\"0\"/><wp:positionH relativeFrom=\"")
                .append(h == 0 ? "margin" : h == 1 ? "page" : "column").append("\"><wp:posOffset>").append(a[1] * 635L)
                .append("</wp:posOffset></wp:positionH><wp:positionV relativeFrom=\"").append(v == 0 ? "margin" : v == 1 ? "page" : "paragraph")
                .append("\"><wp:posOffset>").append(a[2] * 635L).append("</wp:posOffset></wp:positionV><wp:extent cx=\"").append(cx)
                .append("\" cy=\"").append(cy).append("\"/>").append(wrap == 3 ? "<wp:wrapNone/>" : wrap == 1 ? "<wp:wrapTopAndBottom/>" : "<wp:wrapSquare wrapText=\"bothSides\"/>")
                .append("<wp:docPr id=\"").append(n).append("\" name=\"Shape ").append(n)
                .append("\"/><a:graphic><a:graphicData uri=\"http://schemas.")
                .append(uri.equals("picture") ? "openxmlformats.org/drawingml/2006/picture" : "microsoft.com/office/word/2010/wordprocessingShape")
                .append("\">").append(graphic).append("</a:graphicData></a:graphic></wp:anchor></w:drawing></w:r>");
    }

    /** Office 97 writes colours red first in the lowest byte. */
    private static int bgr(int v) { return (v & 255) << 16 | v & 0xFF00 | v >> 16 & 255; }

    // ---------------- the zip ----------------

    private static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + REL + "/" + type + "\" Target=\"" + target + "\"/>";
    }

    private void rels(String name, String body) throws IOException {
        text(name, "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + body + "</Relationships>");
    }

    private void text(String name, String xml) throws IOException { entry(name, (HEAD + xml).getBytes(StandardCharsets.UTF_8)); }

    private void entry(String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }
}
