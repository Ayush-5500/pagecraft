package app.pagecraft;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.util.ArrayList;
import java.util.List;

import app.pagecraft.pdf.Fields;

/** Something put on a page: text, a tick, a drawing, or a form box. Places are in points (1/72 inch) of the page as shown. */
final class Mark {
    static final int TEXT = 0, TICK = 1, CROSS = 2, PEN = 3, HIGHLIGHT = 4, UNDERLINE = 5, NOTE = 6, BLACK = 7, FIELD = 8;

    final int type;
    int color = 0xFF111111;
    float x, y, w, h;
    float size = 12; // of the letters
    String text = "";
    final List<float[]> points = new ArrayList<>(); // drawings
    float thick = 1.8f;
    Fields.Field field;

    Mark(int type) { this.type = type; }

    boolean drawn() { return type == PEN || type == HIGHLIGHT || type == UNDERLINE; }

    boolean written() { return type == TEXT || type == NOTE; }

    RectF box() {
        if (!drawn()) return new RectF(x, y, x + w, y + h);
        RectF r = null;
        for (float[] p : points) {
            if (r == null) r = new RectF(p[0], p[1], p[0], p[1]);
            else r.union(p[0], p[1]);
        }
        if (r == null) return new RectF();
        r.inset(-thick / 2 - 1, -thick / 2 - 1);
        return r;
    }

    void move(float dx, float dy) {
        x += dx;
        y += dy;
        for (float[] p : points) { p[0] += dx; p[1] += dy; }
    }

    private TextPaint ink(float s) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setTextSize(s);
        return p;
    }

    private static StaticLayout lay(String t, TextPaint p, float width) {
        // laid out ten times bigger: Android rounds line heights to whole pixels, and a point is too coarse for that
        return StaticLayout.Builder.obtain(t, 0, t.length(), p, Math.max(1, (int) Math.ceil(width))).setIncludePad(false).setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
    }

    /** Makes the box fit the words, no wider than the page allows. */
    void fit(float pageW) {
        float pad = type == NOTE ? 5 : 0, widest = 0;
        TextPaint p = ink(size * 10);
        for (String l : text.split("\n", -1)) widest = Math.max(widest, p.measureText(l));
        w = Math.min(widest / 10 + 1, Math.max(40, pageW - Math.min(x, pageW - 60) - 2 * pad - 4)) + 2 * pad;
        h = lay(text, p, (w - 2 * pad) * 10).getHeight() / 10f + 2 * pad;
    }

    /** Draws it on a canvas measured in points. */
    void draw(Canvas c) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        switch (type) {
            case NOTE:
                p.setColor(0xFFFFF3A6);
                c.drawRect(x, y, x + w, y + h, p);
                p.setColor(0xFFE0C84A);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(0.7f);
                c.drawRect(x + 0.35f, y + 0.35f, x + w - 0.35f, y + h - 0.35f, p);
                words(c, text, size, x + 5, y + 5, w - 10);
                break;
            case TEXT: words(c, text, size, x, y, w); break;
            case BLACK:
                p.setColor(0xFF000000);
                c.drawRect(x, y, x + w, y + h, p);
                break;
            case TICK: case CROSS: sign(c, p, type == TICK, x, y, w, h); break;
            case FIELD: field(c, p); break;
            default: {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(thick);
                p.setStrokeJoin(Paint.Join.ROUND);
                p.setStrokeCap(type == HIGHLIGHT ? Paint.Cap.BUTT : Paint.Cap.ROUND);
                if (type == HIGHLIGHT) p.setAlpha(95);
                Path path = new Path();
                float lx = 0, ly = 0;
                for (int k = 0; k < points.size(); k++) {
                    float[] q = points.get(k);
                    if (k == 0) { path.moveTo(q[0], q[1]); if (points.size() == 1) path.lineTo(q[0] + 0.1f, q[1]); }
                    else path.quadTo(lx, ly, (lx + q[0]) / 2, (ly + q[1]) / 2);
                    lx = q[0];
                    ly = q[1];
                }
                path.lineTo(lx, ly);
                c.drawPath(path, p);
            }
        }
    }

    private void words(Canvas c, String t, float s, float left, float top, float width) {
        c.save();
        c.translate(left, top);
        c.scale(0.1f, 0.1f);
        lay(t, ink(s * 10), width * 10).draw(c);
        c.restore();
    }

    private static void sign(Canvas c, Paint p, boolean tick, float x, float y, float w, float h) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(Math.min(w, h) * 0.13f);
        Path k = new Path();
        if (tick) {
            k.moveTo(x + w * 0.14f, y + h * 0.55f);
            k.lineTo(x + w * 0.4f, y + h * 0.82f);
            k.lineTo(x + w * 0.88f, y + h * 0.18f);
        } else {
            k.moveTo(x + w * 0.18f, y + h * 0.18f);
            k.lineTo(x + w * 0.82f, y + h * 0.82f);
            k.moveTo(x + w * 0.82f, y + h * 0.18f);
            k.lineTo(x + w * 0.18f, y + h * 0.82f);
        }
        c.drawPath(k, p);
    }

    private void field(Canvas c, Paint p) {
        if (field.kind == Fields.TICK) {
            if (field.on && field.group.isEmpty()) sign(c, p, true, x, y, w, h);
            else if (field.on) c.drawCircle(x + w / 2, y + h / 2, Math.min(w, h) * 0.28f, p);
            return;
        }
        if (field.value.isEmpty()) return;
        c.save();
        c.clipRect(x, y, x + w, y + h);
        if (field.multiline) {
            float s = 11;
            while (s > 5 && lay(field.value, ink(s * 10), (w - 4) * 10).getHeight() / 10f > h - 3) s -= 0.5f;
            words(c, field.value, s, x + 2, y + 2, w - 4);
        } else { // one line: as big as the box allows, like other PDF apps do
            float s = Math.max(4, Math.min(12, h * 0.72f)), wide = ink(s * 10).measureText(field.value) / 10;
            if (wide > w - 4) s = Math.max(3.5f, s * (w - 4) / wide);
            TextPaint t = ink(s * 10);
            c.translate(x + 2, y + h / 2 + s * 0.35f);
            c.scale(0.1f, 0.1f);
            c.drawText(field.value.replace('\n', ' '), 0, 0, t);
        }
        c.restore();
    }

    boolean blank() {
        return type == FIELD ? field.kind == Fields.TICK ? !field.on : field.value.isEmpty() : drawn() ? points.isEmpty() : written() && text.trim().isEmpty();
    }

    /** A see-through picture of it for the saved PDF, and where it goes (cut to the page). */
    Bitmap picture(RectF where, float pageW, float pageH) {
        where.set(box());
        where.inset(-1, -1);
        if (!where.intersect(0, 0, pageW, pageH)) return null;
        float s = Math.min(4, 2600 / Math.max(where.width(), where.height())); // about 290 dots an inch
        Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(where.width() * s)), Math.max(1, Math.round(where.height() * s)), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(b.getWidth() / where.width(), b.getHeight() / where.height());
        c.translate(-where.left, -where.top);
        draw(c);
        return b;
    }
}
