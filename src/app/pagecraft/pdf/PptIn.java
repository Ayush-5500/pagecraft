package app.pagecraft.pdf;

import static app.pagecraft.pdf.Cfb.s16;
import static app.pagecraft.pdf.Cfb.s32;
import static app.pagecraft.pdf.Cfb.u16;
import static app.pagecraft.pdf.Cfb.u8;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Reads a PowerPoint 97-2003 file and writes what it shows as a .pptx, so every PowerPoint tool works on it: slides
 * with their shapes, text and its looks, pictures, tables, backgrounds and the designs behind them.
 * shortcut: charts and other embedded objects, EMF/WMF drawings, WordArt, freehand shapes, footers and slide numbers
 * are not carried, and numbered lists show as bullets.
 */
final class PptIn {
    private static final int NONE = Integer.MIN_VALUE;
    private static final double EMU = 1587.5; // in one of the file's units, 576 to the inch

    private final byte[] doc, pictures;
    private final Map<Integer, Integer> persist = new HashMap<>(); // object number to place in the file
    private final Map<Integer, Sheet> masters = new HashMap<>();
    private final List<String> fonts = new ArrayList<>();
    private final Style[] otherStyles = new Style[5];
    private List<Cfb.Img> store = new ArrayList<>();
    private final Map<Integer, String> media = new HashMap<>(); // picture number to the name it was stored under
    private long width, height;
    private int skipped;
    private PptxOut out;

    // of the slide being written
    private Sheet slide, master;
    private int[] scheme;
    private int number, shapeId;
    private Map<String, String> images;

    /** A slide or a master. */
    private static final class Sheet {
        Cfb.Rec rec, drawing, background;
        int[] scheme;
        int flags = 7, masterId, type;
        final List<Text> outline = new ArrayList<>();
        final Map<Integer, Style[]> styles = new HashMap<>(); // by kind of text
        final Map<Integer, Cfb.Rec> bySpid = new HashMap<>(), byPlace = new HashMap<>();
    }

    /** One block of text with the records that say how it looks. */
    private static final class Text {
        int kind = 4;
        String chars = "";
        int styleAt = -1, styleEnd;
        final List<Integer> numberAt = new ArrayList<>(); // where the slide number goes
    }

    /** Paragraph and letter settings; a later record overrides only what it names. */
    private static final class Style {
        int bullet = NONE, mark = NONE, markFont = NONE, markSize = NONE, markColor = NONE, align = NONE, line = NONE,
                before = NONE, after = NONE, left = NONE, indent = NONE;
        int flags, flagged, font = NONE, size = NONE, color = NONE, raise = NONE;
    }

    private static final class Box {
        double x, y, w, h;
    }

    private PptIn(Cfb c) throws IOException {
        doc = c.stream("PowerPoint Document");
        pictures = c.stream("Pictures");
        byte[] user = c.stream("Current User");
        if (s32(user, 12) == 0xF3D1C4DF) throw locked();
        int edit = s32(user, 16), documentRef = -1;
        Set<Integer> seen = new HashSet<>();
        while (seen.add(edit)) { // newest save first
            Cfb.Rec e = Cfb.Rec.at(doc, edit, doc.length);
            if (e == null || e.type != 0x0FF5) break;
            if (documentRef < 0) {
                documentRef = s32(doc, e.body + 16);
                if (e.end - e.body >= 32 && s32(doc, e.body + 28) != 0) throw locked();
            }
            Cfb.Rec dir = Cfb.Rec.at(doc, s32(doc, e.body + 12), doc.length);
            for (int p = dir == null ? 0 : dir.body; dir != null && p + 4 <= dir.end; ) {
                int head = s32(doc, p), first = head & 0xFFFFF, n = head >>> 20;
                p += 4;
                for (int i = 0; i < n && p + 4 <= dir.end; i++, p += 4) persist.putIfAbsent(first + i, s32(doc, p));
            }
            edit = s32(doc, e.body + 8);
            if (edit == 0) break;
        }
        read(object(documentRef));
    }

    private static IOException locked() {
        return new IOException("This file has a password. Open it in PowerPoint, remove the password, and try again");
    }

    private Cfb.Rec object(int ref) {
        Integer at = persist.get(ref);
        return at == null ? null : Cfb.Rec.at(doc, at, doc.length);
    }

    private final List<Sheet> slides = new ArrayList<>();

    private void read(Cfb.Rec document) throws IOException {
        if (document == null || document.type != 1000) throw Cfb.damaged();
        for (Cfb.Rec r : document.kids(doc)) {
            if (r.type == 1001) {
                width = Math.max(914400, Math.min(51206400, Math.round(s32(doc, r.body) * EMU)));
                height = Math.max(914400, Math.min(51206400, Math.round(s32(doc, r.body + 4) * EMU)));
            } else if (r.type == 1010) {
                environment(r);
            } else if (r.type == 1035) {
                Cfb.Rec group = r.kid(doc, 0xF000);
                store = Cfb.store(doc, group, pictures);
            }
        }
        for (Cfb.Rec r : document.kids(doc)) {
            if (r.type != 4080 || r.inst > 1) continue;
            Sheet now = null;
            Text text = null;
            for (Cfb.Rec k : r.kids(doc)) {
                if (k.type == 1011) {
                    now = sheet(object(s32(doc, k.body)));
                    text = null;
                    if (now == null) continue;
                    if (r.inst == 1) masters.put(s32(doc, k.body + 12), now);
                    else if (slides.size() < 2000) slides.add(now);
                } else if (now != null) {
                    if (k.type == 3999) now.outline.add(text = new Text());
                    text(text, k);
                }
            }
        }
        if (width == 0 || slides.isEmpty()) throw new IOException("No slides were found in this file");
    }

    private void environment(Cfb.Rec env) {
        for (Cfb.Rec r : env.kids(doc)) {
            if (r.type == 2005) {
                for (Cfb.Rec f : r.kids(doc)) {
                    if (f.type != 4023) continue;
                    StringBuilder name = new StringBuilder();
                    for (int i = f.body; i + 1 < f.body + 64 && u16(doc, i) != 0; i += 2) name.append((char) u16(doc, i));
                    fonts.add(name.toString());
                }
            } else if (r.type == 4003 && r.inst == 4) {
                masterStyle(r, otherStyles);
            }
        }
    }

    private Sheet sheet(Cfb.Rec rec) {
        if (rec == null || (rec.type != 1006 && rec.type != 1016)) return null;
        Sheet s = new Sheet();
        s.rec = rec;
        s.type = rec.type;
        for (Cfb.Rec r : rec.kids(doc)) {
            if (r.type == 1007) {
                s.masterId = s32(doc, r.body + 12);
                s.flags = u16(doc, r.body + 20);
            } else if (r.type == 2032 && r.inst == 1) {
                s.scheme = new int[8];
                for (int i = 0; i < 8; i++) s.scheme[i] = rgb(s32(doc, r.body + 4 * i));
            } else if (r.type == 4003 && r.inst < 9) {
                Style[] levels = new Style[5];
                masterStyle(r, levels);
                s.styles.put(r.inst, levels);
            } else if (r.type == 1036) {
                Cfb.Rec dg = r.kid(doc, 0xF002);
                if (dg == null) continue;
                for (Cfb.Rec k : dg.kids(doc)) {
                    if (k.type == 0xF003) s.drawing = k;
                    else if (k.type == 0xF004 && (flagsOf(k) & 0x400) != 0) s.background = k;
                }
                if (s.drawing != null) index(s, s.drawing, 0);
            }
        }
        return s;
    }

    private void index(Sheet s, Cfb.Rec group, int depth) {
        if (depth > 20) return;
        for (Cfb.Rec k : group.kids(doc)) {
            if (k.type == 0xF003) {
                index(s, k, depth + 1);
            } else if (k.type == 0xF004) {
                Cfb.Rec sp = k.kid(doc, 0xF00A);
                if (sp != null) s.bySpid.put(s32(doc, sp.body), k);
                int place = placeholder(k);
                if (place > 0) s.byPlace.putIfAbsent(place, k);
            }
        }
    }

    private int flagsOf(Cfb.Rec shape) {
        Cfb.Rec sp = shape.kid(doc, 0xF00A);
        return sp == null ? 0 : s32(doc, sp.body + 4);
    }

    /** What the shape stands in for: a title, a body and so on; 0 for an ordinary shape. */
    private int placeholder(Cfb.Rec shape) {
        Cfb.Rec data = shape.kid(doc, 0xF011);
        Cfb.Rec ph = data == null ? null : data.kid(doc, 3011);
        return ph == null ? 0 : u8(doc, ph.body + 4);
    }

    // ---------------- text ----------------

    private void text(Text t, Cfb.Rec r) {
        if (t == null) return;
        if (r.type == 3999) {
            t.kind = s32(doc, r.body);
        } else if (r.type == 4000) {
            t.chars = new String(doc, r.body, Math.max(0, r.end - r.body), StandardCharsets.UTF_16LE);
        } else if (r.type == 4008) {
            t.chars = new String(doc, r.body, Math.max(0, r.end - r.body), StandardCharsets.ISO_8859_1);
        } else if (r.type == 4001) {
            t.styleAt = r.body;
            t.styleEnd = r.end;
        } else if (r.type == 4056) {
            t.numberAt.add(s32(doc, r.body));
        }
    }

    /** Reads the paragraph settings at p into s and returns where they end. */
    private int paragraphStyle(int p, Style s) {
        int m = s32(doc, p);
        p += 4;
        if ((m & 0xF) != 0) { s.bullet = u16(doc, p) & 1; p += 2; }
        if ((m & 0x80) != 0) { s.mark = u16(doc, p); p += 2; }
        if ((m & 0x10) != 0) { s.markFont = u16(doc, p); p += 2; }
        if ((m & 0x40) != 0) { s.markSize = s16(doc, p); p += 2; }
        if ((m & 0x20) != 0) { s.markColor = s32(doc, p); p += 4; }
        if ((m & 0x800) != 0) { s.align = u16(doc, p); p += 2; }
        if ((m & 0x1000) != 0) { s.line = s16(doc, p); p += 2; }
        if ((m & 0x2000) != 0) { s.before = s16(doc, p); p += 2; }
        if ((m & 0x4000) != 0) { s.after = s16(doc, p); p += 2; }
        if ((m & 0x100) != 0) { s.left = s16(doc, p); p += 2; }
        if ((m & 0x400) != 0) { s.indent = s16(doc, p); p += 2; }
        if ((m & 0x8000) != 0) p += 2;
        if ((m & 0x100000) != 0) p += 2 + 4 * u16(doc, p);
        if ((m & 0x10000) != 0) p += 2;
        if ((m & 0xE0000) != 0) p += 2;
        if ((m & 0x200000) != 0) p += 2;
        return p;
    }

    private int letterStyle(int p, Style s) {
        int m = s32(doc, p);
        p += 4;
        if ((m & 0x3EB7) != 0) {
            int value = u16(doc, p);
            s.flags = s.flags & ~(m & 7) | value & m & 7;
            s.flagged |= m & 7;
            p += 2;
        }
        if ((m & 0x10000) != 0) { s.font = u16(doc, p); p += 2; }
        if ((m & 0x200000) != 0) p += 2;
        if ((m & 0x400000) != 0) p += 2;
        if ((m & 0x800000) != 0) p += 2;
        if ((m & 0x20000) != 0) { s.size = u16(doc, p); p += 2; }
        if ((m & 0x40000) != 0) { s.color = s32(doc, p); p += 4; }
        if ((m & 0x80000) != 0) { s.raise = s16(doc, p); p += 2; }
        return p;
    }

    /** The master's settings for each level of one kind of text, kept as where they are. */
    private void masterStyle(Cfb.Rec r, Style[] levels) {
        int p = r.body + 2, n = u16(doc, r.body);
        for (int i = 0; i < Math.min(n, 5) && p < r.end; i++) {
            if (r.inst >= 5) p += 2;
            Style s = new Style();
            p = paragraphStyle(p, s);
            p = letterStyle(p, s);
            levels[i] = s;
        }
    }

    private static void over(Style to, Style from) {
        if (from == null) return;
        if (from.bullet != NONE) to.bullet = from.bullet;
        if (from.mark != NONE) to.mark = from.mark;
        if (from.markFont != NONE) to.markFont = from.markFont;
        if (from.markSize != NONE) to.markSize = from.markSize;
        if (from.markColor != NONE) to.markColor = from.markColor;
        if (from.align != NONE) to.align = from.align;
        if (from.line != NONE) to.line = from.line;
        if (from.before != NONE) to.before = from.before;
        if (from.after != NONE) to.after = from.after;
        if (from.left != NONE) to.left = from.left;
        if (from.indent != NONE) to.indent = from.indent;
        to.flags = to.flags & ~from.flagged | from.flags & from.flagged;
        to.flagged |= from.flagged;
        if (from.font != NONE) to.font = from.font;
        if (from.size != NONE) to.size = from.size;
        if (from.color != NONE) to.color = from.color;
        if (from.raise != NONE) to.raise = from.raise;
    }

    private Style inherited(int kind, int level) {
        Style s = new Style();
        int base = kind == 5 || kind == 7 || kind == 8 ? 1 : kind == 6 ? 0 : kind;
        for (int k : base == kind ? new int[] {kind} : new int[] {base, kind}) {
            Style[] levels = master == null ? null : master.styles.get(k);
            if (k == 4 && (levels == null || levels[0] == null)) levels = otherStyles;
            for (int i = 0; levels != null && i <= level; i++) over(s, levels[i]);
        }
        return s;
    }

    private static int rgb(int v) { return (v & 255) << 16 | v & 0xFF00 | v >> 16 & 255; }

    private static String hex(int rgb) { return String.format(Locale.ROOT, "%06X", rgb & 0xFFFFFF); }

    /** A text colour: either its own, or a place in the slide's colour set. */
    private int textColor(int v, int otherwise) {
        if (v == NONE) return scheme[otherwise];
        int k = v >>> 24;
        return k == 0xFE ? rgb(v) : k < 8 ? scheme[k] : scheme[otherwise];
    }

    private String font(int k) { return k >= 0 && k < fonts.size() ? Office.xml(fonts.get(k)) : ""; }

    private String paragraphs(Text t) {
        String chars = t.chars;
        int n = chars.length();
        // the runs of paragraph settings, then of letter settings, each with the characters they cover
        List<int[]> paraRuns = new ArrayList<>(), letterRuns = new ArrayList<>(); // {end, level, place}
        int p = t.styleAt;
        for (int covered = 0; t.styleAt >= 0 && covered <= n && p + 10 <= t.styleEnd; ) {
            covered += Math.max(1, s32(doc, p));
            int level = u16(doc, p + 4);
            paraRuns.add(new int[] {covered, Math.min(4, level), p + 6});
            p = paragraphStyle(p + 6, new Style());
        }
        for (int covered = 0; t.styleAt >= 0 && covered <= n && p + 8 <= t.styleEnd; ) {
            covered += Math.max(1, s32(doc, p));
            letterRuns.add(new int[] {covered, 0, p + 4});
            p = letterStyle(p + 4, new Style());
        }
        StringBuilder xml = new StringBuilder();
        int start = 0, pr = 0, lr = 0;
        boolean title = t.kind == 0 || t.kind == 6;
        while (start <= n) {
            int end = chars.indexOf('\r', start);
            if (end < 0) end = n;
            while (pr < paraRuns.size() - 1 && paraRuns.get(pr)[0] <= start) pr++;
            int level = paraRuns.isEmpty() ? 0 : paraRuns.get(pr)[1];
            Style s = inherited(t.kind, level);
            if (!paraRuns.isEmpty()) paragraphStyle(paraRuns.get(pr)[2], s);

            StringBuilder runs = new StringBuilder();
            String lastProps = null;
            int from = start;
            do {
                while (lr < letterRuns.size() - 1 && letterRuns.get(lr)[0] <= from) lr++;
                Style l = new Style();
                over(l, s);
                if (!letterRuns.isEmpty()) letterStyle(letterRuns.get(lr)[2], l);
                int to = letterRuns.isEmpty() ? end : Math.min(end, Math.max(from + 1, letterRuns.get(lr)[0]));
                String props = letters(l, title);
                StringBuilder piece = new StringBuilder();
                for (int i = from; i <= to; i++) {
                    char c = i < to ? chars.charAt(i) : 0;
                    if (c >= 32 || c == '\t') {
                        if (t.numberAt.contains(i)) piece.append(number);
                        else if (Character.isSurrogate(c)) {
                            if (i + 1 < to && Character.isSurrogatePair(c, chars.charAt(i + 1))) piece.append(chars, i, ++i + 1);
                        } else piece.append(c);
                        continue;
                    }
                    if (piece.length() > 0) {
                        runs.append("<a:r>").append(props).append("<a:t>").append(Office.xml(piece.toString())).append("</a:t></a:r>");
                        piece.setLength(0);
                    }
                    if (c == 11 && i < to) runs.append("<a:br>").append(props).append("</a:br>");
                }
                lastProps = props;
                from = to;
            } while (from < end);

            xml.append("<a:p><a:pPr lvl=\"").append(level).append('"');
            int left = s.left == NONE ? 0 : s.left, first = s.indent == NONE ? left : s.indent;
            xml.append(" marL=\"").append(Math.round(left * EMU)).append("\" indent=\"").append(Math.round((first - left) * EMU)).append('"');
            int align = s.align == NONE ? 0 : s.align;
            xml.append(" algn=\"").append(align == 1 ? "ctr" : align == 2 ? "r" : align >= 3 ? "just" : "l").append("\">");
            xml.append(spacing("lnSpc", s.line == NONE ? 100 : s.line)).append(spacing("spcBef", s.before == NONE ? 0 : s.before))
                    .append(spacing("spcAft", s.after == NONE ? 0 : s.after));
            if (s.bullet == 1 && end > start && s.mark != NONE && s.mark > 32) {
                if (s.markColor != NONE && s.markColor >>> 24 != 0xFF) xml.append("<a:buClr><a:srgbClr val=\"").append(hex(textColor(s.markColor, 1))).append("\"/></a:buClr>");
                if (s.markSize != NONE && s.markSize >= 25 && s.markSize <= 400) xml.append("<a:buSzPct val=\"").append(s.markSize * 1000).append("\"/>");
                if (!font(s.markFont).isEmpty()) xml.append("<a:buFont typeface=\"").append(font(s.markFont)).append("\"/>");
                xml.append("<a:buChar char=\"").append(Office.xml(String.valueOf((char) s.mark))).append("\"/>");
            } else {
                xml.append("<a:buNone/>");
            }
            xml.append("</a:pPr>").append(runs);
            if (lastProps != null) xml.append(lastProps.replace("a:rPr", "a:endParaRPr"));
            xml.append("</a:p>");
            start = end + 1;
        }
        return xml.toString();
    }

    private static String spacing(String tag, int v) {
        return "<a:" + tag + ">" + (v >= 0 ? "<a:spcPct val=\"" + Math.min(1000, v) * 1000 + "\"/>"
                : "<a:spcPts val=\"" + Math.min(158400, -v * 100 / 8) + "\"/>") + "</a:" + tag + ">";
    }

    private String letters(Style s, boolean title) {
        int size = s.size == NONE || s.size < 1 || s.size > 4000 ? (title ? 44 : 18) : s.size;
        StringBuilder r = new StringBuilder("<a:rPr lang=\"en-US\" sz=\"").append(size * 100).append('"');
        r.append((s.flags & 1) != 0 ? " b=\"1\"" : " b=\"0\"").append((s.flags & 2) != 0 ? " i=\"1\"" : "").append((s.flags & 4) != 0 ? " u=\"sng\"" : "");
        if (s.raise != NONE && s.raise != 0) r.append(" baseline=\"").append(s.raise * 1000).append('"');
        r.append("><a:solidFill><a:srgbClr val=\"").append(hex(textColor(s.color, title ? 3 : 1))).append("\"/></a:solidFill>");
        String f = font(s.font);
        if (!f.isEmpty()) r.append("<a:latin typeface=\"").append(f).append("\"/>");
        return r.append("</a:rPr>").toString();
    }

    // ---------------- shapes ----------------

    /** Writes the presentation; returns how many things could not be carried. */
    static int write(Cfb c, File file, boolean drawing) throws IOException {
        try {
            PptIn p = new PptIn(c);
            try (PptxOut out = new PptxOut(file)) {
                p.out = out;
                for (Sheet s : p.slides) p.slide(s, drawing);
            }
            return p.skipped;
        } catch (RuntimeException | StackOverflowError e) {
            throw Cfb.damaged();
        }
    }

    private void slide(Sheet s, boolean drawing) throws IOException {
        slide = s;
        number++;
        shapeId = 1;
        images = new LinkedHashMap<>();
        Sheet look = masters.get(s.masterId);
        // a title master takes its text styles from the main master behind it
        master = look != null && look.type != 1016 && masters.get(look.masterId) != null ? masters.get(look.masterId) : look;
        scheme = (s.flags & 2) != 0 && look != null && look.scheme != null ? look.scheme : s.scheme;
        if (scheme == null) scheme = new int[] {0xFFFFFF, 0, 0x808080, 0, 0xBBE0E3, 0x333399, 0x009999, 0x99CC00};

        boolean hidden = false;
        for (Cfb.Rec r : s.rec.kids(doc)) if (r.type == 1017) hidden = (u16(doc, r.body + 10) & 4) != 0;
        Cfb.Rec back = (s.flags & 4) != 0 && look != null ? look.background : s.background;
        String background = back == null ? "" : background(back);
        StringBuilder shapes = new StringBuilder();
        // the design's own decorations matter only when the slide is going to be drawn
        if (drawing && (s.flags & 1) != 0 && look != null && look.drawing != null) group(shapes, look.drawing, null, null, true, 0);
        if (s.drawing != null) group(shapes, s.drawing, null, null, false, 0);
        out.addShapes(width, height, hidden, background, shapes.toString(), images);
    }

    private String image(int pib) throws IOException {
        Cfb.Img img = pib > 0 && pib <= store.size() ? store.get(pib - 1) : null;
        if (img == null) return null;
        String name = media.get(pib);
        if (name == null) media.put(pib, name = out.addMedia(img.data, img.ext));
        String id = "p" + pib;
        images.put(id, name);
        return id;
    }

    private String background(Cfb.Rec shape) throws IOException {
        String fill = fill(Cfb.options(doc, shape), scheme[0]);
        return fill.equals("<a:noFill/>") ? "" : "<p:bg><p:bgPr>" + fill + "<a:effectLst/></p:bgPr></p:bg>";
    }

    /** A colour in a shape's settings. */
    private int color(Map<Integer, Integer> o, int prop, int otherwise) {
        Integer v = o.get(prop);
        if (v == null) return otherwise;
        if ((v >>> 24 & 8) != 0) return scheme[v & 7];
        return v >>> 24 == 0x10 ? otherwise : rgb(v);
    }

    private static boolean on(Map<Integer, Integer> o, int prop, int bit) {
        int v = o.getOrDefault(prop, 0);
        return (v & bit << 16) == 0 || (v & bit) != 0;
    }

    private static String solid(int rgb, int alpha) {
        return "<a:solidFill><a:srgbClr val=\"" + hex(rgb) + "\">" + (alpha < 100000 ? "<a:alpha val=\"" + alpha + "\"/>" : "") + "</a:srgbClr></a:solidFill>";
    }

    private String fill(Map<Integer, Integer> o, int usual) throws IOException {
        if (!on(o, 0x1BF, 0x10)) return "<a:noFill/>";
        int type = o.getOrDefault(0x180, 0), front = color(o, 0x181, usual);
        int alpha = (int) Math.max(0, Math.min(100000, (o.getOrDefault(0x182, 0x10000) & 0xFFFFFFFFL) * 100000 / 0x10000));
        if (type == 2 || type == 3) {
            String id = image(o.getOrDefault(0x186, 0));
            if (id != null) return "<a:blipFill><a:blip r:embed=\"" + id + "\"/><a:stretch><a:fillRect/></a:stretch></a:blipFill>";
        }
        if (type >= 4 && type <= 8) {
            return "<a:gradFill><a:gsLst><a:gs pos=\"0\"><a:srgbClr val=\"" + hex(front) + "\"/></a:gs><a:gs pos=\"100000\"><a:srgbClr val=\""
                    + hex(color(o, 0x183, 0xFFFFFF)) + "\"/></a:gs></a:gsLst><a:lin ang=\"5400000\" scaled=\"0\"/></a:gradFill>";
        }
        return solid(front, alpha);
    }

    private String line(Map<Integer, Integer> o) {
        if (!on(o, 0x1FF, 8)) return "<a:ln><a:noFill/></a:ln>";
        int arrowFrom = o.getOrDefault(0x1D0, 0), arrowTo = o.getOrDefault(0x1D1, 0);
        return "<a:ln w=\"" + Math.max(0, o.getOrDefault(0x1CB, 9525)) + "\">" + solid(color(o, 0x1C0, 0), 100000)
                + (o.getOrDefault(0x1CE, 0) != 0 ? "<a:prstDash val=\"dash\"/>" : "")
                + (arrowFrom != 0 ? "<a:headEnd type=\"triangle\"/>" : "") + (arrowTo != 0 ? "<a:tailEnd type=\"triangle\"/>" : "") + "</a:ln>";
    }

    /** Where the shape says it is, in its group's own numbers. */
    private Box anchor(Cfb.Rec shape) {
        Box b = new Box();
        Cfb.Rec a = shape.kid(doc, 0xF00F);
        if (a != null) {
            b.x = s32(doc, a.body);
            b.y = s32(doc, a.body + 4);
            b.w = s32(doc, a.body + 8) - b.x;
            b.h = s32(doc, a.body + 12) - b.y;
            return b;
        }
        a = shape.kid(doc, 0xF010);
        if (a == null) return null;
        boolean wide = a.end - a.body >= 16;
        int top = wide ? s32(doc, a.body) : s16(doc, a.body), left = wide ? s32(doc, a.body + 4) : s16(doc, a.body + 2),
                right = wide ? s32(doc, a.body + 8) : s16(doc, a.body + 4), bottom = wide ? s32(doc, a.body + 12) : s16(doc, a.body + 6);
        b.x = left;
        b.y = top;
        b.w = right - left;
        b.h = bottom - top;
        return b;
    }

    /** The anchor moved from the group's numbers (inner) onto the place the group takes (outer). */
    private static Box place(Box b, Box inner, Box outer) {
        if (b == null || inner == null || outer == null) return b;
        double sx = inner.w == 0 ? 1 : outer.w / inner.w, sy = inner.h == 0 ? 1 : outer.h / inner.h;
        Box r = new Box();
        r.x = outer.x + (b.x - inner.x) * sx;
        r.y = outer.y + (b.y - inner.y) * sy;
        r.w = b.w * sx;
        r.h = b.h * sy;
        return r;
    }

    private void group(StringBuilder xml, Cfb.Rec group, Box inner, Box outer, boolean fromMaster, int depth) throws IOException {
        if (depth > 20 || xml.length() > 8_000_000) return;
        boolean first = true;
        for (Cfb.Rec k : group.kids(doc)) {
            if (k.type == 0xF003) {
                Cfb.Rec own = k.kid(doc, 0xF004);
                if (own == null) continue;
                Cfb.Rec spgr = own.kid(doc, 0xF009);
                Box in = null, at = place(anchor(own), inner, outer);
                if (spgr != null) {
                    in = new Box();
                    in.x = s32(doc, spgr.body);
                    in.y = s32(doc, spgr.body + 4);
                    in.w = s32(doc, spgr.body + 8) - in.x;
                    in.h = s32(doc, spgr.body + 12) - in.y;
                }
                if ((Cfb.options(doc, own).getOrDefault(0x39F, 0) & 1) != 0 && at != null) table(xml, k, in, at);
                else group(xml, k, in, at, fromMaster, depth + 1);
            } else if (k.type == 0xF004) {
                boolean itself = first && (flagsOf(k) & 1) != 0;
                first = false;
                if (itself || (flagsOf(k) & 0x408) != 0 || fromMaster && placeholder(k) != 0) continue;
                shape(xml, k, inner, outer);
            }
        }
    }

    /** The design's shape behind a placeholder, which gives what the slide's own shape leaves unsaid. */
    private Cfb.Rec behind(Map<Integer, Integer> o, int place) {
        Sheet look = masters.get(slide.masterId);
        if (look == null) return null;
        Cfb.Rec r = o.containsKey(0x301) ? look.bySpid.get(o.get(0x301)) : null;
        if (r != null || place == 0) return r;
        for (int want : place == 13 || place == 17 ? new int[] {1, 3} : place == 15 ? new int[] {3, 1}
                : place == 16 ? new int[] {4, 2} : new int[] {2, 4}) {
            r = look.byPlace.get(want);
            if (r != null) return r;
        }
        return null;
    }

    private Text textOf(Cfb.Rec shape) {
        Cfb.Rec box = shape.kid(doc, 0xF00D);
        if (box == null) return null;
        Text t = new Text();
        for (Cfb.Rec r : box.kids(doc)) {
            if (r.type == 3998) {
                int i = s32(doc, r.body);
                return i >= 0 && i < slide.outline.size() ? slide.outline.get(i) : null;
            }
            text(t, r);
        }
        return t.chars.isEmpty() ? null : t;
    }

    private static Map<Integer, Integer> under(Map<Integer, Integer> behind, Map<Integer, Integer> own) {
        Map<Integer, Integer> m = new HashMap<>(behind);
        for (Map.Entry<Integer, Integer> e : own.entrySet()) {
            int prop = e.getKey(), v = e.getValue();
            if ((prop == 0x1BF || prop == 0x1FF || prop == 0xBF) && m.containsKey(prop)) {
                int named = v >>> 16;
                v |= m.get(prop) & ~(named | named << 16);
            }
            m.put(prop, v);
        }
        return m;
    }

    private void shape(StringBuilder xml, Cfb.Rec k, Box inner, Box outer) throws IOException {
        Cfb.Rec sp = k.kid(doc, 0xF00A);
        if (sp == null) return;
        int kind = sp.inst, flags = s32(doc, sp.body + 4), place = placeholder(k);
        Map<Integer, Integer> o = Cfb.options(doc, k);
        Cfb.Rec back = place != 0 || o.containsKey(0x301) ? behind(o, place) : null;
        Box b = place(anchor(k), inner, outer);
        if (b == null && back != null) b = anchor(back);
        if (back != null) o = under(Cfb.options(doc, back), o);
        if (b == null) return;

        double turn = o.getOrDefault(4, 0) / 65536.0 % 360;
        if (turn < 0) turn += 360;
        // turned nearer to sideways than to upright, the file records the box already turned
        if (turn >= 45 && turn < 135 || turn >= 225 && turn < 315) {
            double cx = b.x + b.w / 2, cy = b.y + b.h / 2, w = b.w;
            b.w = b.h;
            b.h = w;
            b.x = cx - b.w / 2;
            b.y = cy - b.h / 2;
        }
        String xfrm = "<a:xfrm" + (turn != 0 ? " rot=\"" + Math.round(turn * 60000) + "\"" : "") + ((flags & 0x40) != 0 ? " flipH=\"1\"" : "")
                + ((flags & 0x80) != 0 ? " flipV=\"1\"" : "") + "><a:off x=\"" + Math.round(b.x * EMU) + "\" y=\"" + Math.round(b.y * EMU)
                + "\"/><a:ext cx=\"" + Math.max(0, Math.round(b.w * EMU)) + "\" cy=\"" + Math.max(0, Math.round(b.h * EMU)) + "\"/></a:xfrm>";
        int id = ++shapeId;

        int pib = o.getOrDefault(0x104, 0);
        if (pib > 0) {
            String rel = image(pib);
            if (rel == null) { skipped++; return; }
            int l = crop(o, 0x102), t = crop(o, 0x100), r = crop(o, 0x103), bottom = crop(o, 0x101);
            xml.append("<p:pic><p:nvPicPr><p:cNvPr id=\"").append(id).append("\" name=\"Picture ").append(id)
                    .append("\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"").append(rel).append("\"/>");
            if ((l | t | r | bottom) != 0) xml.append("<a:srcRect l=\"" + l + "\" t=\"" + t + "\" r=\"" + r + "\" b=\"" + bottom + "\"/>");
            xml.append("<a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr>").append(xfrm)
                    .append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>");
            return;
        }
        if (kind == 75) { skipped++; return; } // an object with no picture of itself

        Text text = textOf(k);
        if (place != 0 && text == null) return; // an empty "click to add text" box shows nothing
        if (kind == 20 || kind >= 32 && kind <= 40) {
            xml.append("<p:cxnSp><p:nvCxnSpPr><p:cNvPr id=\"").append(id).append("\" name=\"Line ").append(id)
                    .append("\"/><p:cNvCxnSpPr/><p:nvPr/></p:nvCxnSpPr><p:spPr>").append(xfrm)
                    .append("<a:prstGeom prst=\"line\"><a:avLst/></a:prstGeom>").append(line(o)).append("</p:spPr></p:cxnSp>");
            return;
        }
        boolean title = place == 13 || place == 15 || place == 17, body = place == 14 || place == 16 || place == 18 || place == 19;
        xml.append("<p:sp><p:nvSpPr><p:cNvPr id=\"").append(id).append("\" name=\"Shape ").append(id).append("\"/><p:cNvSpPr/><p:nvPr>");
        if (title) xml.append("<p:ph type=\"title\"/>");
        else if (body) xml.append("<p:ph type=\"body\" idx=\"").append(id).append("\"/>");
        boolean textBox = kind == 202 || place != 0;
        xml.append("</p:nvPr></p:nvSpPr><p:spPr>").append(xfrm).append("<a:prstGeom prst=\"").append(geometry(kind)).append("\"><a:avLst/></a:prstGeom>");
        // a text box or placeholder is see-through unless it says otherwise; other shapes start white with a black edge
        boolean filled = textBox ? (o.getOrDefault(0x1BF, 0) & 0x10) != 0 : true;
        boolean edged = textBox ? (o.getOrDefault(0x1FF, 0) & 8) != 0 : true;
        xml.append(filled ? fill(o, textBox ? scheme[4] : 0xFFFFFF) : "<a:noFill/>").append(edged ? line(o) : "<a:ln><a:noFill/></a:ln>");
        xml.append("</p:spPr>");
        if (text != null) {
            int anchor = o.getOrDefault(0x87, 0);
            anchor = anchor == 7 ? 2 : anchor > 5 ? 0 : anchor % 3;
            xml.append("<p:txBody><a:bodyPr wrap=\"").append(o.getOrDefault(0x85, 0) == 2 ? "none" : "square")
                    .append("\" lIns=\"").append(o.getOrDefault(0x81, 91440)).append("\" tIns=\"").append(o.getOrDefault(0x82, 45720))
                    .append("\" rIns=\"").append(o.getOrDefault(0x83, 91440)).append("\" bIns=\"").append(o.getOrDefault(0x84, 45720))
                    .append("\" anchor=\"").append(anchor == 1 ? "ctr" : anchor == 2 ? "b" : "t").append("\"/><a:lstStyle/>")
                    .append(paragraphs(text)).append("</p:txBody>");
        }
        xml.append("</p:sp>");
    }

    /** A cut from a side of a picture, as PowerPoint counts it. */
    private static int crop(Map<Integer, Integer> o, int prop) { return (int) (o.getOrDefault(prop, 0) * 100000L / 0x10000); }

    private static String geometry(int kind) {
        switch (kind) {
            case 2: return "roundRect";
            case 3: return "ellipse";
            case 4: return "diamond";
            case 5: return "triangle";
            case 6: return "rtTriangle";
            case 7: return "parallelogram";
            case 8: return "trapezoid";
            case 9: return "hexagon";
            case 10: return "octagon";
            case 11: return "plus";
            case 12: return "star5";
            case 13: return "rightArrow";
            case 15: return "homePlate";
            case 16: return "cube";
            case 22: return "can";
            case 23: return "donut";
            case 55: return "chevron";
            case 56: return "pentagon";
            case 61: return "wedgeRectCallout";
            case 62: return "wedgeRoundRectCallout";
            case 63: return "wedgeEllipseCallout";
            case 66: return "leftArrow";
            case 67: return "downArrow";
            case 68: return "upArrow";
            case 69: return "leftRightArrow";
            case 70: return "upDownArrow";
            case 109: return "flowChartProcess";
            case 110: return "flowChartDecision";
            case 116: return "flowChartTerminator";
            default: return "rect";
        }
    }

    /** PowerPoint 97 keeps a table as a group of boxes and lines; put a real table back together. */
    private void table(StringBuilder xml, Cfb.Rec group, Box inner, Box outer) throws IOException {
        List<Cfb.Rec> cells = new ArrayList<>();
        List<Box> boxes = new ArrayList<>();
        TreeSet<Long> xs = new TreeSet<>(), ys = new TreeSet<>();
        Map<Integer, Integer> ruled = null; // how the table's lines look
        boolean first = true;
        for (Cfb.Rec k : group.kids(doc)) {
            if (k.type != 0xF004) continue;
            if (first) { first = false; continue; } // the group itself
            Cfb.Rec sp = k.kid(doc, 0xF00A);
            Box b = place(anchor(k), inner, outer);
            if (sp == null || b == null) continue;
            if (sp.inst == 20 || sp.inst == 32) {
                if (ruled == null) ruled = Cfb.options(doc, k);
                continue;
            }
            cells.add(k);
            boxes.add(b);
            add(xs, Math.round(b.x * EMU));
            add(xs, Math.round((b.x + b.w) * EMU));
            add(ys, Math.round(b.y * EMU));
            add(ys, Math.round((b.y + b.h) * EMU));
        }
        List<Long> x = new ArrayList<>(xs), y = new ArrayList<>(ys);
        int cols = x.size() - 1, rows = y.size() - 1;
        if (cols < 1 || rows < 1 || cols * rows > 2000) {
            group(xml, group, inner, outer, false, 1);
            return;
        }
        int[][] at = new int[rows][cols]; // which cell covers each place, from 1
        for (int i = 0; i < cells.size(); i++) {
            Box b = boxes.get(i);
            int c0 = nearest(x, b.x * EMU), c1 = nearest(x, (b.x + b.w) * EMU), r0 = nearest(y, b.y * EMU), r1 = nearest(y, (b.y + b.h) * EMU);
            for (int r = r0; r < r1; r++) for (int c = c0; c < c1; c++) at[r][c] = i + 1;
        }
        int id = ++shapeId;
        xml.append("<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"").append(id).append("\" name=\"Table ").append(id)
                .append("\"/><p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr><p:xfrm><a:off x=\"").append(x.get(0)).append("\" y=\"").append(y.get(0))
                .append("\"/><a:ext cx=\"").append(x.get(cols) - x.get(0)).append("\" cy=\"").append(y.get(rows) - y.get(0))
                .append("\"/></p:xfrm><a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/table\"><a:tbl><a:tblPr/><a:tblGrid>");
        for (int c = 0; c < cols; c++) xml.append("<a:gridCol w=\"").append(x.get(c + 1) - x.get(c)).append("\"/>");
        xml.append("</a:tblGrid>");
        String edge = ruled == null || !on(ruled, 0x1FF, 8) ? "<a:noFill/>" : solid(color(ruled, 0x1C0, 0), 100000);
        String borders = "<a:lnL w=\"12700\">" + edge + "</a:lnL><a:lnR w=\"12700\">" + edge + "</a:lnR><a:lnT w=\"12700\">" + edge
                + "</a:lnT><a:lnB w=\"12700\">" + edge + "</a:lnB>";
        for (int r = 0; r < rows; r++) {
            xml.append("<a:tr h=\"").append(y.get(r + 1) - y.get(r)).append("\">");
            for (int c = 0; c < cols; c++) {
                int i = at[r][c] - 1;
                boolean acrossCovered = i >= 0 && c > 0 && at[r][c - 1] == i + 1, downCovered = i >= 0 && r > 0 && at[r - 1][c] == i + 1;
                int across = 1, down = 1;
                while (i >= 0 && c + across < cols && at[r][c + across] == i + 1) across++;
                while (i >= 0 && r + down < rows && at[r + down][c] == i + 1) down++;
                xml.append("<a:tc");
                if (acrossCovered) xml.append(" hMerge=\"1\"");
                else if (across > 1) xml.append(" gridSpan=\"").append(across).append('"');
                if (downCovered) xml.append(" vMerge=\"1\"");
                else if (down > 1) xml.append(" rowSpan=\"").append(down).append('"');
                xml.append("><a:txBody><a:bodyPr/><a:lstStyle/>");
                boolean own = i >= 0 && !acrossCovered && !downCovered;
                Map<Integer, Integer> o = own ? Cfb.options(doc, cells.get(i)) : new HashMap<>();
                Text text = own ? textOf(cells.get(i)) : null;
                xml.append(text == null ? "<a:p/>" : paragraphs(text));
                int anchor = o.getOrDefault(0x87, 0) % 3;
                xml.append("</a:txBody><a:tcPr anchor=\"").append(anchor == 1 ? "ctr" : anchor == 2 ? "b" : "t").append("\">").append(borders);
                if (own && (o.getOrDefault(0x1BF, 0) & 0x10) != 0) xml.append(fill(o, 0xFFFFFF));
                xml.append("</a:tcPr></a:tc>");
            }
            xml.append("</a:tr>");
        }
        xml.append("</a:tbl></a:graphicData></a:graphic></p:graphicFrame>");
    }

    private static void add(TreeSet<Long> set, long v) {
        Long low = set.floor(v + 20000);
        if (low == null || low < v - 20000) set.add(v);
    }

    private static int nearest(List<Long> list, double v) {
        int best = 0;
        for (int i = 1; i < list.size(); i++) if (Math.abs(list.get(i) - v) < Math.abs(list.get(best) - v)) best = i;
        return best;
    }
}
