package app.pagecraft;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineHeightSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;
import android.text.style.TabStopSpan;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.pagecraft.pdf.OfficeLayout.Box;
import app.pagecraft.pdf.OfficeLayout.Cell;
import app.pagecraft.pdf.OfficeLayout.Doc;
import app.pagecraft.pdf.OfficeLayout.Line;
import app.pagecraft.pdf.OfficeLayout.Para;
import app.pagecraft.pdf.OfficeLayout.Pic;
import app.pagecraft.pdf.OfficeLayout.Row;
import app.pagecraft.pdf.OfficeLayout.Run;
import app.pagecraft.pdf.OfficeLayout.Section;
import app.pagecraft.pdf.OfficeLayout.Slide;
import app.pagecraft.pdf.OfficeLayout.Table;

/** Draws a parsed Word or PowerPoint file as a PDF or as pictures. All lengths are in points. */
final class OfficeDraw {
    private static final int MAX_PAGES = 1000;
    private static final float PIXELS_PER_POINT = 2.1f; // about 150 dots per inch

    private final Map<byte[], Bitmap> pictures = new HashMap<>();
    int skipped;

    // ---------------- the two outputs ----------------

    void pdf(Doc d, File out, Ui.Progress p) throws IOException {
        PdfDocument pdf = new PdfDocument();
        try {
            if (d.slides) {
                int w = Math.max(1, Math.round(d.width)), h = Math.max(1, Math.round(d.height));
                for (int i = 0; i < d.pages.size(); i++) {
                    p.set("Slide " + (i + 1) + " of " + d.pages.size());
                    PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(w, h, i + 1).create());
                    slide(page.getCanvas(), d, d.pages.get(i));
                    pdf.finishPage(page);
                }
            } else {
                p.set("Laying out the pages");
                List<Sheet> sheets = paginate(d);
                for (int i = 0; i < sheets.size(); i++) {
                    p.set("Page " + (i + 1) + " of " + sheets.size());
                    Sheet s = sheets.get(i);
                    PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(
                            Math.round(s.section.width), Math.round(s.section.height), i + 1).create());
                    draw(page.getCanvas(), s, i + 1, sheets.size());
                    pdf.finishPage(page);
                }
            }
            p.set("Saving");
            try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) { pdf.writeTo(os); }
        } finally {
            pdf.close();
            pictures.clear();
        }
    }

    /** One JPEG for each slide, about 1920 pixels on the longer side. */
    List<File> jpegs(Context c, Doc d, Ui.Progress p) throws IOException {
        List<File> out = new ArrayList<>();
        float scale = 1920 / Math.max(d.width, d.height);
        for (int i = 0; i < d.pages.size(); i++) {
            p.set("Picture " + (i + 1) + " of " + d.pages.size());
            Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(d.width * scale)), Math.max(1, Math.round(d.height * scale)), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(b);
            canvas.scale(scale, scale);
            slide(canvas, d, d.pages.get(i));
            File f = Store.temp(c, "slide.jpg");
            try (OutputStream os = new FileOutputStream(f)) { os.write(Images.jpeg(b, 92)); }
            b.recycle();
            pictures.clear();
            out.add(f);
        }
        return out;
    }

    private void slide(Canvas c, Doc d, Slide s) {
        RectF all = new RectF(0, 0, d.width, d.height);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(s.background);
        if (s.gradient != null) paint.setShader(gradient(all, s.gradient, s.stops, s.angle));
        c.drawRect(all, paint);
        if (s.picture != null) picture(c, s.picture, all);
        for (Box b : s.boxes) box(c, b, b.x, b.y);
    }

    // ---------------- text ----------------

    /** How one run of text looks. */
    private static final class Look extends MetricAffectingSpan {
        private final Run r;
        private final float scale;

        Look(Run r, float scale) { this.r = r; this.scale = scale; }

        @Override public void updateMeasureState(TextPaint p) { apply(p); }

        @Override public void updateDrawState(TextPaint p) {
            apply(p);
            p.setColor(r.color);
            p.setUnderlineText(r.u);
            p.setStrikeThruText(r.strike);
            p.bgColor = r.highlight;
        }

        private void apply(TextPaint p) {
            paintFor(p, r, scale);
            if (r.vert != 0) p.baselineShift += (int) (r.vert > 0 ? -r.size * scale * 0.35f : r.size * scale * 0.15f);
            p.baselineShift -= (int) (r.shift * scale);
        }
    }

    private static TextPaint newPaint() {
        return new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    }

    /**
     * The phone does not have the Office fonts. The nearest one it has is squeezed or widened so that lines
     * break in about the same places as they did on the computer.
     */
    private static void paintFor(TextPaint p, Run r, float scale) {
        String f = r.font.toLowerCase(Locale.ROOT);
        Typeface base = Typeface.SANS_SERIF;
        float wide = 1;
        if (f.startsWith("calibri")) wide = 0.89f;
        else if (f.startsWith("carlito")) wide = 0.89f;
        else if (f.startsWith("arial narrow")) wide = 0.83f;
        else if (f.startsWith("arial") || f.startsWith("helvetica") || f.startsWith("liberation sans")) wide = 1.02f;
        else if (f.startsWith("segoe")) wide = 1.0f;
        else if (f.startsWith("aptos display")) wide = 0.92f;
        else if (f.startsWith("aptos")) wide = 0.97f;
        else if (f.startsWith("verdana")) wide = 1.14f;
        else if (f.startsWith("tahoma")) wide = 0.99f;
        else if (f.startsWith("century gothic")) wide = 1.1f;
        else if (f.startsWith("impact")) { base = Typeface.create("sans-serif-condensed", Typeface.BOLD); }
        else if (f.startsWith("courier") || f.startsWith("consolas") || f.startsWith("lucida console")) {
            base = Typeface.MONOSPACE;
            wide = f.startsWith("consolas") ? 0.92f : 1;
        } else if (f.startsWith("times") || f.startsWith("liberation serif")) { base = Typeface.SERIF; wide = 0.86f; }
        else if (f.startsWith("cambria")) { base = Typeface.SERIF; wide = 0.91f; }
        else if (f.startsWith("garamond")) { base = Typeface.SERIF; wide = 0.83f; }
        else if (f.startsWith("georgia") || f.startsWith("book") || f.startsWith("palatino") || f.startsWith("constantia")) base = Typeface.SERIF;
        p.setTypeface(Typeface.create(base, (r.b ? Typeface.BOLD : 0) | (r.i ? Typeface.ITALIC : 0)));
        p.setTextScaleX(wide);
        p.setTextSize(Math.max(1, r.size * scale * (r.vert != 0 ? 0.65f : 1)));
    }

    private static float spacing(Run r) {
        String f = r.font.toLowerCase(Locale.ROOT);
        return f.startsWith("calibri") || f.startsWith("aptos") || f.startsWith("segoe") || f.startsWith("cambria") ? 1.22f : 1.16f;
    }

    /** A picture standing in a line of text. */
    private final class Inline extends ReplacementSpan {
        private final Pic pic;
        private final float w, h;

        Inline(Pic pic, float w, float h) { this.pic = pic; this.w = w; this.h = h; }

        @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) { return Math.round(w); }

        @Override public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            picture(c, pic, new RectF(x, y - h, x + w, y));
        }
    }

    /** Sets each line's height from the largest text or picture on it. */
    private static final class Lines implements LineHeightSpan {
        private final Para para;
        private final List<Run> runs;
        private final int[] ends;
        private final float scale, cut;

        Lines(Para para, List<Run> runs, int[] ends, float scale, float cut) {
            this.para = para;
            this.runs = runs;
            this.ends = ends;
            this.scale = scale;
            this.cut = cut;
        }

        @Override public void chooseHeight(CharSequence text, int start, int end, int spanstartv, int v, Paint.FontMetricsInt fm) {
            float size = 0, factor = 1.16f, pic = 0;
            int from = 0;
            for (int k = 0; k < runs.size(); k++) {
                Run r = runs.get(k);
                if (from < end && ends[k] > start) {
                    if (r.pic != null) pic = Math.max(pic, r.picH);
                    else if (r.size * scale > size) { size = r.size * scale; factor = spacing(r); }
                }
                from = ends[k];
            }
            if (size == 0) size = para.mark.size * scale;
            float height = para.exact > 0 ? para.exact : Math.max(para.atLeast, size * factor * Math.max(0.1f, para.line - cut));
            float ascent = para.exact > 0 ? height * 0.8f : height * 0.79f;
            if (pic > 0) {
                float above = Math.max(ascent, pic);
                height += above - ascent;
                ascent = above;
            }
            fm.ascent = fm.top = -Math.round(ascent);
            fm.descent = fm.bottom = Math.max(0, Math.round(height - ascent));
        }
    }

    // ---------------- blocks: paragraphs and tables ----------------

    private interface Ink { void draw(Canvas c); }

    /** Something with a height that can be put on a page: a paragraph, or a group of table rows. */
    private static final class Piece {
        float height, before, after;
        float[] breaks; // where it may be cut between two pages
        Ink ink;
        boolean newPage, keepNext, contextual;
        String style = "";
        Box placed;     // something positioned on the page itself
        float x;
        Piece header;   // repeated when a table runs on to another page
    }

    private float gap(Piece prev, Piece next) {
        if (prev == null) return next.before;
        float after = prev.after, before = next.before;
        if (prev.style.equals(next.style)) {
            if (prev.contextual) after = 0;
            if (next.contextual) before = 0;
        }
        return after + before;
    }

    private List<Piece> pieces(List<Object> blocks, float width, float scale, float cut, int page, int pageCount) {
        List<Piece> out = new ArrayList<>();
        for (Object o : blocks) {
            if (o instanceof Para) paragraph((Para) o, width, scale, cut, page, pageCount, out);
            else if (o instanceof Table) table((Table) o, width, scale, page, pageCount, out);
            else if (o instanceof Box) {
                Box b = (Box) o;
                out.add(boxPiece(b, b.x, b.h));
            }
        }
        return out;
    }

    private Piece boxPiece(Box b, float x, float height) {
        Piece p = new Piece();
        p.height = height;
        p.x = x;
        p.ink = c -> box(c, b, 0, 0);
        return p;
    }

    private void paragraph(Para para, float width, float scale, float cut, int page, int pageCount, List<Piece> out) {
        boolean breakNext = para.pageBreak;
        for (Box b : para.floats) {
            if (b.vRel.equals("page") || b.vRel.equals("margin") || !b.takesSpace) {
                Piece p = new Piece();
                p.placed = b;
                p.newPage = breakNext;
                breakNext = false;
                out.add(p);
            } else {
                float x = b.hAlign.equals("center") ? (width - b.w) / 2 : b.hAlign.equals("right") ? width - b.w : b.x;
                if (b.hAlign.isEmpty() && b.x == 0) x = para.align == 1 ? (width - b.w) / 2 : para.align == 2 ? width - b.w : para.left;
                Piece p = boxPiece(b, x, b.h);
                p.newPage = breakNext;
                breakNext = false;
                out.add(p);
            }
        }
        // split at page breaks
        List<List<Run>> parts = new ArrayList<>();
        parts.add(new ArrayList<>());
        for (Run r : para.runs) {
            if (r.text.equals("\f")) parts.add(new ArrayList<>());
            else parts.get(parts.size() - 1).add(r);
        }
        boolean emptyIsALine = parts.size() == 1 && (para.floats.isEmpty() || !para.bullet.isEmpty());
        for (int k = 0; k < parts.size(); k++) {
            if (k > 0) breakNext = true;
            if (parts.get(k).isEmpty() && !emptyIsALine) continue;
            Piece p = text(para, parts.get(k), width, scale, cut, k == 0, page, pageCount);
            p.newPage = breakNext;
            breakNext = false;
            out.add(p);
        }
        if (breakNext) { // the break was the last thing in the paragraph
            Piece p = new Piece();
            p.newPage = true;
            out.add(p);
        }
    }

    private static void bulletMark(Canvas c, String bullet, float x, float base, Paint paint) {
        if (!bullet.equals("\u25ba")) {
            c.drawText(bullet, x, base, paint);
            return;
        }
        // drawn, not typed: the phone's symbol font adds 350 KB to the PDF
        float size = paint.getTextSize() * 0.66f;
        Path p = new Path();
        p.moveTo(x, base);
        p.lineTo(x + size * 0.9f, base - size / 2);
        p.lineTo(x, base - size);
        p.close();
        c.drawPath(p, paint);
    }

    private Piece text(Para para, List<Run> runs, float width, float scale, float cut, boolean firstPart, int page, int pageCount) {
        Piece piece = new Piece();
        piece.before = para.before;
        piece.after = para.after;
        piece.style = para.style;
        piece.keepNext = para.keepNext;
        piece.contextual = para.contextual;

        float hang = firstPart ? para.first : 0;
        float base = Math.min(para.left, para.left + hang);
        float inner = Math.max(20, width - base - para.right);
        float firstMargin = para.left + hang - base, restMargin = para.left - base;
        String bullet = firstPart ? para.bullet : "";
        TextPaint bulletPaint = null;
        if (!bullet.isEmpty()) {
            bulletPaint = newPaint();
            paintFor(bulletPaint, para.mark, scale);
            bulletPaint.setColor(para.mark.color);
            float end = para.left + hang - base + bulletPaint.measureText(bullet);
            firstMargin = Math.max(restMargin, end + para.mark.size * scale * 0.25f);
        }

        boolean stops = false;
        for (float[] t : para.tabs) stops |= t[1] != 0;
        StringBuilder all = new StringBuilder();
        for (Run r : runs) all.append(shown(r, page, pageCount));
        if (stops && all.indexOf("\t") >= 0 && all.indexOf("\n") < 0) return tabbed(piece, para, runs, width, scale, page, pageCount);

        int[] ends = new int[runs.size()];
        for (int k = 0, at = 0; k < runs.size(); k++) ends[k] = at += shown(runs.get(k), page, pageCount).length();
        // the zero-width space gives an empty line its height
        SpannableString s = new SpannableString(all.length() == 0 ? "​" : all.toString());
        for (int k = 0, from = 0; k < runs.size(); from = ends[k], k++) {
            Run r = runs.get(k);
            if (ends[k] == from) continue;
            s.setSpan(r.pic != null ? new Inline(r.pic, r.picW, r.picH) : new Look(r, scale), from, ends[k], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (all.length() == 0) s.setSpan(new Look(para.mark, scale), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        s.setSpan(new Lines(para, runs, ends, scale, cut), 0, s.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        s.setSpan(new LeadingMarginSpan.Standard(Math.round(firstMargin), Math.round(restMargin)), 0, s.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        for (float[] t : para.tabs) {
            if (t[0] > base) s.setSpan(new TabStopSpan.Standard(Math.round(t[0] - base)), 0, s.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        }
        for (int at = 36; at < inner; at += 36) s.setSpan(new TabStopSpan.Standard(at), 0, s.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);

        TextPaint paint = newPaint();
        paintFor(paint, para.mark, scale);
        StaticLayout.Builder b = StaticLayout.Builder.obtain(s, 0, s.length(), paint, (int) Math.ceil(inner))
                .setAlignment(para.align == 1 ? Layout.Alignment.ALIGN_CENTER : para.align == 2 ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        if (para.align == 3) b.setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD);
        StaticLayout layout = b.build();

        float pad = para.top != null ? para.top.width + 1 : 0, below = para.bottom != null ? para.bottom.width + 2 : 0;
        float h = layout.getHeight();
        piece.height = pad + h + below;
        piece.breaks = new float[layout.getLineCount()];
        for (int k = 0; k < piece.breaks.length; k++) piece.breaks[k] = pad + layout.getLineBottom(k);
        TextPaint bp = bulletPaint;
        float bulletX = para.left + hang;
        piece.ink = c -> {
            Paint fill = new Paint();
            if (para.shade != 0) {
                fill.setColor(para.shade);
                c.drawRect(base, 0, base + inner, piece.height, fill);
            }
            if (para.top != null) rule(c, para.top, base, 0.5f, base + inner, 0.5f);
            if (para.bottom != null) rule(c, para.bottom, base, piece.height - 0.5f, base + inner, piece.height - 0.5f);
            c.save();
            c.translate(base, pad);
            layout.draw(c);
            c.restore();
            if (bp != null) bulletMark(c, bullet, bulletX, pad + layout.getLineBaseline(0), bp);
        };
        return piece;
    }

    private static String shown(Run r, int page, int pageCount) {
        if (r.field == 'p') return String.valueOf(page);
        if (r.field == 'n') return String.valueOf(pageCount);
        return r.caps ? r.text.toUpperCase(Locale.getDefault()) : r.text;
    }

    /** One line with centred or right-hand tab stops, as in headers, footers and contents lists. */
    private Piece tabbed(Piece piece, Para para, List<Run> runs, float width, float scale, int page, int pageCount) {
        List<List<Object[]>> groups = new ArrayList<>(); // text and look, between tabs
        groups.add(new ArrayList<>());
        float size = para.mark.size;
        for (Run r : runs) {
            size = Math.max(size, r.size);
            String[] parts = shown(r, page, pageCount).split("\t", -1);
            for (int k = 0; k < parts.length; k++) {
                if (k > 0) groups.add(new ArrayList<>());
                if (parts[k].isEmpty() || r.pic != null) continue;
                TextPaint p = newPaint();
                paintFor(p, r, scale);
                p.setColor(r.color);
                p.setUnderlineText(r.u);
                groups.get(groups.size() - 1).add(new Object[] {parts[k], p});
            }
        }
        float height = size * scale * 1.2f;
        piece.height = height;
        piece.ink = c -> {
            float x = para.left + para.first;
            for (int g = 0; g < groups.size(); g++) {
                float w = 0;
                for (Object[] t : groups.get(g)) w += ((TextPaint) t[1]).measureText((String) t[0]);
                if (g > 0) {
                    float[] stop = null;
                    for (float[] t : para.tabs) if (t[0] > x + 0.5f && (stop == null || t[0] < stop[0])) stop = t;
                    if (stop == null) x += 36 - x % 36;
                    else x = Math.max(x, stop[0] - (stop[1] == 2 ? w : stop[1] == 1 ? w / 2 : 0));
                }
                for (Object[] t : groups.get(g)) {
                    c.drawText((String) t[0], x, height * 0.79f, (TextPaint) t[1]);
                    x += ((TextPaint) t[1]).measureText((String) t[0]);
                }
            }
        };
        return piece;
    }

    /** Pieces one under another, as inside a table cell or a text box. */
    private float stackHeight(List<Piece> pieces) {
        float h = 0;
        Piece prev = null;
        for (Piece p : pieces) {
            if (p.placed != null) continue;
            h += gap(prev, p) + p.height;
            prev = p;
        }
        return h + (prev == null ? 0 : prev.after);
    }

    private void stack(Canvas c, List<Piece> pieces, float x, float y) {
        Piece prev = null;
        for (Piece p : pieces) {
            if (p.placed != null) {
                box(c, p.placed, x + p.placed.x, y + p.placed.y);
                continue;
            }
            y += gap(prev, p);
            if (p.ink != null) {
                c.save();
                c.translate(x + p.x, y);
                p.ink.draw(c);
                c.restore();
            }
            y += p.height;
            prev = p;
        }
    }

    // ---------------- tables ----------------

    private void table(Table t, float width, float scale, int page, int pageCount, List<Piece> out) {
        int rows = t.rows.size(), columns = t.cols.length;
        if (rows == 0 || columns == 0) return;
        float[] xs = new float[columns + 1];
        for (int k = 0; k < columns; k++) xs[k + 1] = xs[k] + t.cols[k];
        float total = xs[columns];
        float shrink = width > 0 && total > width * 1.15f ? width / total : 1;
        for (int k = 0; k <= columns; k++) xs[k] *= shrink;
        total *= shrink;
        float left = t.align == 1 ? (width - total) / 2 : t.align == 2 ? width - total : t.indent;

        float[] heights = new float[rows];
        List<List<List<Piece>>> content = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            Row row = t.rows.get(i);
            heights[i] = row.height;
            List<List<Piece>> cells = new ArrayList<>();
            content.add(cells);
            for (Cell cell : row.cells) {
                float w = xs[Math.min(columns, cell.col + cell.span)] - xs[Math.min(columns, cell.col)] - cell.ml - cell.mr;
                List<Piece> inside = cell.covered ? new ArrayList<>() : pieces(cell.blocks, Math.max(8, w), scale, 0, page, pageCount);
                cells.add(inside);
                if (!cell.covered && cell.rows == 1 && !row.exact) heights[i] = Math.max(heights[i], stackHeight(inside) + cell.mt + cell.mb);
            }
        }
        for (int i = 0; i < rows; i++) { // a merged cell that needs more room takes it in its last row
            for (int k = 0; k < t.rows.get(i).cells.size(); k++) {
                Cell cell = t.rows.get(i).cells.get(k);
                if (cell.covered || cell.rows == 1) continue;
                int last = Math.min(rows, i + cell.rows) - 1;
                float have = 0;
                for (int j = i; j <= last; j++) have += heights[j];
                float need = stackHeight(content.get(i).get(k)) + cell.mt + cell.mb;
                if (need > have) heights[last] += need - have;
            }
        }
        Piece header = null;
        for (int i = 0; i < rows;) {
            int end = i + 1; // rows joined by a merged cell stay together
            for (int j = i; j < end && j < rows; j++) for (Cell cell : t.rows.get(j).cells) if (!cell.covered) end = Math.max(end, j + cell.rows);
            end = Math.min(end, rows);
            float h = 0;
            for (int j = i; j < end; j++) h += heights[j];
            Piece p = new Piece();
            p.height = h;
            p.x = left;
            p.style = "table";
            int from = i, to = end;
            p.ink = c -> {
                float y = 0;
                for (int j = from; j < to; j++) {
                    List<Cell> cells = t.rows.get(j).cells;
                    for (int k = 0; k < cells.size(); k++) {
                        Cell cell = cells.get(k);
                        if (cell.covered) continue;
                        float x0 = xs[Math.min(columns, cell.col)], x1 = xs[Math.min(columns, cell.col + cell.span)], tall = 0;
                        for (int m = j; m < Math.min(rows, j + cell.rows); m++) tall += heights[m];
                        if (cell.fill != 0) {
                            Paint fill = new Paint();
                            fill.setColor(cell.fill);
                            c.drawRect(x0, y, x1, y + tall, fill);
                        }
                        List<Piece> inside = content.get(j).get(k);
                        float spare = Math.max(0, tall - cell.mt - cell.mb - stackHeight(inside));
                        c.save();
                        if (t.rows.get(j).exact) c.clipRect(x0, y, x1, y + tall);
                        stack(c, inside, x0 + cell.ml, y + cell.mt + (cell.anchor == 1 ? spare / 2 : cell.anchor == 2 ? spare : 0));
                        c.restore();
                        if (cell.t != null) rule(c, cell.t, x0, y, x1, y);
                        if (cell.b != null) rule(c, cell.b, x0, y + tall, x1, y + tall);
                        if (cell.l != null) rule(c, cell.l, x0, y, x0, y + tall);
                        if (cell.r != null) rule(c, cell.r, x1, y, x1, y + tall);
                    }
                    y += heights[j];
                }
            };
            if (t.rows.get(i).header && i == 0) header = p;
            else p.header = header;
            out.add(p);
            i = end;
        }
    }

    private static void rule(Canvas c, Line l, float x0, float y0, float x1, float y1) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(l.color);
        p.setStrokeWidth(l.width);
        c.drawLine(x0, y0, x1, y1, p);
    }

    // ---------------- Word pages ----------------

    private static final class Sheet {
        Section section;
        boolean first;
        final List<Ink> ink = new ArrayList<>();
        float top, bottom;
    }

    private Sheet newSheet(Section s, boolean first, List<Sheet> sheets) throws IOException {
        if (sheets.size() >= MAX_PAGES) throw new IOException("This document is too long to convert on a phone");
        Sheet sheet = new Sheet();
        sheet.section = s;
        sheet.first = first;
        float width = s.width - s.left - s.right;
        float head = stackHeight(pieces(header(sheet, true), width, 1, 0, 1, 1));
        float foot = stackHeight(pieces(header(sheet, false), width, 1, 0, 1, 1));
        sheet.top = head > 0 ? Math.max(s.top, s.headerAt + head) : s.top;
        sheet.bottom = s.height - (foot > 0 ? Math.max(s.bottom, s.footerAt + foot) : s.bottom);
        if (sheet.bottom - sheet.top < 72) { sheet.top = s.top; sheet.bottom = s.height - s.bottom; }
        sheets.add(sheet);
        return sheet;
    }

    private static List<Object> header(Sheet s, boolean head) {
        boolean first = s.first && s.section.titlePage;
        return head ? (first ? s.section.firstHeader : s.section.header) : (first ? s.section.firstFooter : s.section.footer);
    }

    private List<Sheet> paginate(Doc d) throws IOException {
        List<Sheet> sheets = new ArrayList<>();
        Sheet sheet = null;
        float y = 0;
        Piece prev = null;
        for (Section section : d.sections) {
            float width = section.width - section.left - section.right;
            if (sheet == null || !section.continuous || section.width != sheet.section.width || section.height != sheet.section.height) {
                sheet = newSheet(section, true, sheets);
                y = sheet.top;
                prev = null;
            }
            List<Piece> list = pieces(section.blocks, width, 1, 0, sheets.size(), 1);
            boolean forced = false;
            for (int i = 0; i < list.size(); i++) {
                Piece p = list.get(i);
                if (p.newPage) {
                    sheet = newSheet(section, false, sheets);
                    y = sheet.top;
                    prev = null;
                    forced = true;
                }
                if (p.placed != null) {
                    place(sheet, section, p.placed, y);
                    continue;
                }
                if (p.ink == null) continue;
                float gap = prev == null && !forced && y <= sheet.top + 0.5f && sheets.size() > 1 ? 0 : gap(prev, p);
                forced = false;
                // a heading does not stay alone at the foot of a page
                if (p.keepNext && i + 1 < list.size() && y > sheet.top + 1) {
                    Piece n = list.get(i + 1);
                    float needs = n.breaks != null && n.breaks.length > 0 ? n.breaks[0] : n.height;
                    if (y + gap + p.height + gap(p, n) + needs > sheet.bottom && p.height + needs < sheet.bottom - sheet.top) {
                        sheet = newSheet(section, false, sheets);
                        y = sheet.top;
                        gap = 0;
                    }
                }
                y += gap;
                float from = 0;
                while (true) {
                    float room = sheet.bottom - y, rest = p.height - from;
                    if (rest <= room + 0.5f) {
                        put(sheet, p, section.left + p.x, y - from, from, p.height);
                        y += rest;
                        break;
                    }
                    float cut = from;
                    if (p.breaks != null) for (float b : p.breaks) if (b - from <= room) cut = Math.max(cut, b);
                    boolean atTop = y <= sheet.top + 1;
                    if (cut <= from && atTop) cut = from + Math.max(1, room); // taller than a page: cut it anyway
                    if (cut > from) {
                        put(sheet, p, section.left + p.x, y - from, from, cut);
                        from = cut;
                    }
                    sheet = newSheet(section, false, sheets);
                    y = sheet.top;
                    if (p.header != null && from == 0) {
                        put(sheet, p.header, section.left + p.header.x, y, 0, p.header.height);
                        y += p.header.height;
                    }
                }
                prev = p;
            }
        }
        return sheets;
    }

    private static void put(Sheet sheet, Piece p, float x, float y, float from, float to) {
        sheet.ink.add(c -> {
            c.save();
            c.translate(x, y);
            if (from > 0 || to < p.height) c.clipRect(-2000, from, 4000, to);
            p.ink.draw(c);
            c.restore();
        });
    }

    private void place(Sheet sheet, Section s, Box b, float paragraphY) {
        float from = 0, room = s.width;
        if (!b.hRel.equals("page")) { from = s.left; room = s.width - s.left - s.right; }
        float x = b.hAlign.equals("center") ? from + (room - b.w) / 2 : b.hAlign.equals("right") || b.hAlign.equals("outside") ? from + room - b.w
                : b.hAlign.isEmpty() ? from + b.x : from;
        float y;
        if (b.vRel.equals("page")) {
            y = b.vAlign.equals("center") ? (s.height - b.h) / 2 : b.vAlign.equals("bottom") ? s.height - b.h : b.y;
        } else if (b.vRel.equals("margin")) {
            float tall = s.height - s.top - s.bottom;
            y = s.top + (b.vAlign.equals("center") ? (tall - b.h) / 2 : b.vAlign.equals("bottom") ? tall - b.h : b.y);
        } else {
            y = paragraphY + b.y;
        }
        float atX = x, atY = y;
        sheet.ink.add(c -> box(c, b, atX, atY));
    }

    private void draw(Canvas c, Sheet s, int number, int count) {
        c.drawColor(0xFFFFFFFF);
        Section sec = s.section;
        float width = sec.width - sec.left - sec.right;
        stack(c, pieces(header(s, true), width, 1, 0, number, count), sec.left, sec.headerAt);
        List<Piece> foot = pieces(header(s, false), width, 1, 0, number, count);
        stack(c, foot, sec.left, sec.height - sec.footerAt - stackHeight(foot));
        for (Ink i : s.ink) i.draw(c);
    }

    // ---------------- boxes and shapes ----------------

    private void box(Canvas c, Box b, float x, float y) {
        c.save();
        c.translate(x, y);
        if (b.rot != 0) c.rotate(b.rot, b.w / 2, b.h / 2);
        if (b.geom.equals("group")) {
            for (Object o : b.blocks) {
                Box child = (Box) o;
                box(c, child, child.x, child.y);
            }
            c.restore();
            return;
        }
        shape(c, b);
        if (b.table != null) {
            List<Piece> t = new ArrayList<>();
            table(b.table, 0, 1, 1, 1, t);
            float at = 0;
            for (Piece p : t) {
                c.save();
                c.translate(0, at);
                p.ink.draw(c);
                c.restore();
                at += p.height;
            }
        } else if (!b.blocks.isEmpty()) {
            words(c, b);
        }
        c.restore();
    }

    private void words(Canvas c, Box b) {
        boolean turned = b.vert != 0;
        float w = turned ? b.h : b.w, h = turned ? b.w : b.h;
        c.save();
        if (turned) {
            c.translate(b.w / 2, b.h / 2);
            c.rotate(b.vert);
            c.translate(-w / 2, -h / 2);
        }
        float inner = Math.max(8, w - b.li - b.ri), room = h - b.ti - b.bi;
        float shift = 0;
        if (!b.wrap) { // the box is only as wide as its text
            float want = inner;
            for (Object o : b.blocks) {
                if (!(o instanceof Para)) continue;
                Para para = (Para) o;
                float line = para.left + para.right + 2;
                for (Run r : para.runs) {
                    TextPaint p = newPaint();
                    paintFor(p, r, b.fontScale);
                    line += p.measureText(r.text);
                }
                want = Math.max(want, line);
            }
            int align = b.blocks.get(0) instanceof Para ? ((Para) b.blocks.get(0)).align : 0;
            shift = align == 1 ? (inner - want) / 2 : align == 2 ? inner - want : 0;
            inner = want;
        }
        float scale = b.fontScale;
        List<Piece> pieces = pieces(b.blocks, inner, scale, b.lineCut, 1, 1);
        float tall = stackHeight(pieces);
        // the phone's fonts run a little differently, so text PowerPoint shrank to fit may need shrinking again
        while (b.autofit && tall > room + 1 && scale > 0.4f) {
            scale *= 0.93f;
            pieces = pieces(b.blocks, inner, scale, b.lineCut, 1, 1);
            tall = stackHeight(pieces);
        }
        if (!pieces.isEmpty()) pieces.get(0).before = 0;
        tall = stackHeight(pieces);
        float top = b.ti + (b.anchor == 1 ? (room - tall) / 2 : b.anchor == 2 ? room - tall : 0);
        stack(c, pieces, b.li + shift, top);
        c.restore();
    }

    private static LinearGradient gradient(RectF r, int[] colours, float[] stops, float angle) {
        double a = Math.toRadians(angle);
        float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
        float half = (Math.abs(dx) * r.width() + Math.abs(dy) * r.height()) / 2;
        return new LinearGradient(r.centerX() - dx * half, r.centerY() - dy * half, r.centerX() + dx * half, r.centerY() + dy * half,
                colours, stops, Shader.TileMode.CLAMP);
    }

    private void shape(Canvas c, Box b) {
        if (b.fill == 0 && b.line == null && b.pic == null) return;
        RectF r = new RectF(0, 0, b.w, b.h);
        boolean open = b.geom.equals("line") || b.geom.startsWith("straightConnector") || b.geom.startsWith("bentConnector")
                || b.geom.startsWith("curvedConnector") || b.geom.equals("arc");
        Path path = outline(b);
        c.save();
        if (b.flipH || b.flipV) c.scale(b.flipH ? -1 : 1, b.flipV ? -1 : 1, b.w / 2, b.h / 2);
        if (!open && b.fill != 0) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(b.fill);
            if (b.gradient != null && b.w > 0 && b.h > 0) p.setShader(gradient(r, b.gradient, b.stops, b.angle));
            c.drawPath(path, p);
        }
        if (b.pic != null) {
            c.save();
            if (!b.geom.equals("rect")) c.clipPath(path);
            c.save();
            // a flipped shape's picture is flipped with it, as in PowerPoint
            picture(c, b.pic, r);
            c.restore();
            c.restore();
        }
        if (b.line != null) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(b.line.color);
            p.setStrokeWidth(b.line.width);
            if (b.line.dashed) p.setPathEffect(new android.graphics.DashPathEffect(new float[] {b.line.width * 4, b.line.width * 3}, 0));
            c.drawPath(path, p);
            if (open && (b.line.headArrow || b.line.tailArrow)) {
                if (b.line.tailArrow) arrow(c, b.line, 0, 0, b.w, b.h);
                if (b.line.headArrow) arrow(c, b.line, b.w, b.h, 0, 0);
            }
        }
        c.restore();
    }

    private static void arrow(Canvas c, Line l, float fromX, float fromY, float x, float y) {
        float len = Math.max(6, l.width * 4);
        double a = Math.atan2(y - fromY, x - fromX);
        Path p = new Path();
        p.moveTo(x, y);
        p.lineTo((float) (x - len * Math.cos(a - 0.45)), (float) (y - len * Math.sin(a - 0.45)));
        p.lineTo((float) (x - len * Math.cos(a + 0.45)), (float) (y - len * Math.sin(a + 0.45)));
        p.close();
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(l.color);
        c.drawPath(p, paint);
    }

    private static Path polygon(float w, float h, float... xy) {
        Path p = new Path();
        p.moveTo(xy[0] * w, xy[1] * h);
        for (int k = 2; k < xy.length; k += 2) p.lineTo(xy[k] * w, xy[k + 1] * h);
        p.close();
        return p;
    }

    private static Path outline(Box b) {
        float w = b.w, h = b.h, least = Math.min(w, h);
        Path p = new Path();
        String g = b.geom;
        if (b.custom != null) {
            for (float[] s : b.custom) {
                if (s[0] == 0) p.moveTo(s[1] * w, s[2] * h);
                else if (s[0] == 1) p.lineTo(s[1] * w, s[2] * h);
                else if (s[0] == 2) p.cubicTo(s[1] * w, s[2] * h, s[3] * w, s[4] * h, s[5] * w, s[6] * h);
                else if (s[0] == 3) p.quadTo(s[1] * w, s[2] * h, s[3] * w, s[4] * h);
                else p.close();
            }
            return p;
        }
        float notch = w > 0 ? least * (b.adj >= 0 ? b.adj : 0.5f) / w : 0;
        float slant = w > 0 ? least * (b.adj >= 0 ? b.adj : 0.25f) / w : 0;
        switch (g) {
            case "line": case "straightConnector1":
                p.moveTo(0, 0); p.lineTo(w, h); break;
            case "bentConnector2": p.moveTo(0, 0); p.lineTo(w, 0); p.lineTo(w, h); break;
            case "bentConnector3": case "curvedConnector3":
                p.moveTo(0, 0);
                if (g.startsWith("curved")) p.cubicTo(w / 2, 0, w / 2, h, w, h);
                else { p.lineTo(w / 2, 0); p.lineTo(w / 2, h); p.lineTo(w, h); }
                break;
            case "arc": p.addArc(new RectF(0, 0, w, h), 270, 90); break;
            case "ellipse": case "flowChartConnector": p.addOval(new RectF(0, 0, w, h), Path.Direction.CW); break;
            case "donut":
                p.setFillType(Path.FillType.EVEN_ODD);
                p.addOval(new RectF(0, 0, w, h), Path.Direction.CW);
                float ring = least * (b.adj >= 0 ? b.adj : 0.25f);
                p.addOval(new RectF(ring, ring, w - ring, h - ring), Path.Direction.CW);
                break;
            case "roundRect": case "flowChartAlternateProcess": case "flowChartTerminator": {
                float r = least * (g.equals("flowChartTerminator") ? 0.5f : b.adj >= 0 ? b.adj : 0.16667f);
                p.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
                break;
            }
            case "triangle": return polygon(w, h, b.adj >= 0 ? b.adj : 0.5f, 0, 1, 1, 0, 1);
            case "rtTriangle": return polygon(w, h, 0, 0, 1, 1, 0, 1);
            case "diamond": case "flowChartDecision": return polygon(w, h, 0.5f, 0, 1, 0.5f, 0.5f, 1, 0, 0.5f);
            case "parallelogram": case "flowChartInputOutput": return polygon(w, h, slant, 0, 1, 0, 1 - slant, 1, 0, 1);
            case "trapezoid": return polygon(w, h, 0, 1, slant, 0, 1 - slant, 0, 1, 1);
            case "pentagon": return polygon(w, h, 0.5f, 0, 1, 0.38f, 0.81f, 1, 0.19f, 1, 0, 0.38f);
            case "hexagon": return polygon(w, h, slant, 0, 1 - slant, 0, 1, 0.5f, 1 - slant, 1, slant, 1, 0, 0.5f);
            case "octagon": return polygon(w, h, 0.29f, 0, 0.71f, 0, 1, 0.29f, 1, 0.71f, 0.71f, 1, 0.29f, 1, 0, 0.71f, 0, 0.29f);
            case "chevron": return polygon(w, h, 0, 0, 1 - notch, 0, 1, 0.5f, 1 - notch, 1, 0, 1, notch, 0.5f);
            case "homePlate": return polygon(w, h, 0, 0, 1 - notch, 0, 1, 0.5f, 1 - notch, 1, 0, 1);
            case "rightArrow": return polygon(w, h, 0, 0.25f, 1 - notch, 0.25f, 1 - notch, 0, 1, 0.5f, 1 - notch, 1, 1 - notch, 0.75f, 0, 0.75f);
            case "leftArrow": return polygon(w, h, 1, 0.25f, notch, 0.25f, notch, 0, 0, 0.5f, notch, 1, notch, 0.75f, 1, 0.75f);
            case "downArrow": {
                float n = h > 0 ? least * 0.5f / h : 0;
                return polygon(w, h, 0.25f, 0, 0.75f, 0, 0.75f, 1 - n, 1, 1 - n, 0.5f, 1, 0, 1 - n, 0.25f, 1 - n);
            }
            case "upArrow": {
                float n = h > 0 ? least * 0.5f / h : 0;
                return polygon(w, h, 0.25f, 1, 0.75f, 1, 0.75f, n, 1, n, 0.5f, 0, 0, n, 0.25f, n);
            }
            case "plus": return polygon(w, h, 0.25f, 0, 0.75f, 0, 0.75f, 0.25f, 1, 0.25f, 1, 0.75f, 0.75f, 0.75f, 0.75f, 1, 0.25f, 1, 0.25f, 0.75f, 0, 0.75f, 0, 0.25f, 0.25f, 0.25f);
            case "star5": return polygon(w, h, 0.5f, 0, 0.62f, 0.38f, 1, 0.38f, 0.69f, 0.62f, 0.81f, 1, 0.5f, 0.77f, 0.19f, 1, 0.31f, 0.62f, 0, 0.38f, 0.38f, 0.38f);
            default: p.addRect(0, 0, w, h, Path.Direction.CW); break;
        }
        return p;
    }

    private void picture(Canvas c, Pic pic, RectF to) {
        if (to.width() <= 0 || to.height() <= 0) return;
        Bitmap b = pictures.get(pic.data);
        float want = Math.min(1600, Math.max(to.width(), to.height()) * PIXELS_PER_POINT);
        if (b == null || Math.max(b.getWidth(), b.getHeight()) < want * 0.6f) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(pic.data, 0, pic.data.length, o);
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= want) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            b = BitmapFactory.decodeByteArray(pic.data, 0, pic.data.length, o);
            if (b == null) { skipped++; return; }
            pictures.put(pic.data, b);
        }
        Rect from = new Rect(Math.round(b.getWidth() * pic.cropL), Math.round(b.getHeight() * pic.cropT),
                Math.round(b.getWidth() * (1 - pic.cropR)), Math.round(b.getHeight() * (1 - pic.cropB)));
        if (from.width() <= 0 || from.height() <= 0) from.set(0, 0, b.getWidth(), b.getHeight());
        c.drawBitmap(b, from, to, new Paint(Paint.FILTER_BITMAP_FLAG));
    }
}
