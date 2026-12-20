package app.pagecraft;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import app.pagecraft.pdf.Fields;

/** One page to write and draw on. One finger uses the chosen tool, two fingers zoom and move the page. */
final class EditPageView extends View {
    static final int MOVE = -1;

    interface Events {
        /** A tap with a tool that puts something down at this point of the page. */
        void place(int tool, float x, float y);
        /** A drawing or a box was finished. */
        void drew(Mark m);
        /** A tap on something already there. */
        void tapped(Mark m);
        void remove(Mark m);
    }

    private final Events events;
    private Bitmap page;
    private float pw = 595, ph = 842; // the page in points
    private List<Mark> marks = new ArrayList<>();
    int tool = MOVE, color = 0xFF111111;
    float thick = 1.8f;

    private float zoom = 1, ox, oy; // ox, oy: where the page's corner is on screen
    private Mark now, sel;
    private int mode; // 0 nothing, 1 drawing, 2 moving a thing, 3 resizing it, 4 moving the page
    private float downX, downY, lastX, lastY;
    private boolean wandered, two;
    private final float slop, hr;
    private final ScaleGestureDetector pinch;
    private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG), white = new Paint(), soft = new Paint(), line = new Paint(Paint.ANTI_ALIAS_FLAG), knob = new Paint(Paint.ANTI_ALIAS_FLAG), x = new Paint(Paint.ANTI_ALIAS_FLAG);

    EditPageView(Context c, Events events) {
        super(c);
        this.events = events;
        slop = Ui.dp(c, 8);
        hr = Ui.dp(c, 13);
        white.setColor(0xFFFFFFFF);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Ui.dp(c, 1.5f));
        line.setColor(Ui.PRIMARY);
        line.setPathEffect(new DashPathEffect(new float[] {Ui.dp(c, 6), Ui.dp(c, 4)}, 0));
        x.setColor(0xFFFFFFFF);
        x.setStrokeWidth(Ui.dp(c, 2));
        x.setStrokeCap(Paint.Cap.ROUND);
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private float fx, fy;
            @Override public boolean onScaleBegin(ScaleGestureDetector d) { fx = d.getFocusX(); fy = d.getFocusY(); return true; }
            @Override public boolean onScale(ScaleGestureDetector d) {
                float z = Math.max(1, Math.min(8, zoom * d.getScaleFactor()));
                ox = d.getFocusX() - (fx - ox) * z / zoom;
                oy = d.getFocusY() - (fy - oy) * z / zoom;
                fx = d.getFocusX();
                fy = d.getFocusY();
                zoom = z;
                settle();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        setBackgroundColor(0xFF8A909C);
    }

    void setPage(Bitmap b, float w, float h, List<Mark> on) {
        boolean other = on != marks;
        page = b;
        pw = w;
        ph = h;
        marks = on;
        if (other) { sel = null; now = null; mode = 0; zoom = 1; ox = oy = 0; }
        settle();
    }

    void select(Mark m) { sel = m; invalidate(); }

    /** Screen pixels for one point. */
    private float scale() {
        float m = Ui.dp(getContext(), 10);
        return Math.max(0.01f, Math.min((getWidth() - 2 * m) / pw, (getHeight() - 2 * m) / ph)) * zoom;
    }

    private void settle() {
        float s = scale(), w = pw * s, h = ph * s, m = Ui.dp(getContext(), 10);
        ox = w <= getWidth() - m ? (getWidth() - w) / 2 : Math.max(getWidth() - w - m, Math.min(m, ox));
        oy = h <= getHeight() - m ? (getHeight() - h) / 2 : Math.max(getHeight() - h - m, Math.min(m, oy));
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { settle(); }

    private RectF onScreen(Mark m) {
        RectF r = m.box();
        float s = scale();
        return new RectF(ox + r.left * s, oy + r.top * s, ox + r.right * s, oy + r.bottom * s);
    }

    @Override protected void onDraw(Canvas c) {
        float s = scale();
        c.save();
        c.translate(ox, oy);
        c.scale(s, s);
        RectF all = new RectF(0, 0, pw, ph);
        c.drawRect(all, white);
        if (page != null) c.drawBitmap(page, null, all, img);
        c.clipRect(all);
        for (Mark m : marks) {
            if (m.type == Mark.FIELD) { // a tint shows where a form can be filled in; it is not saved
                soft.setColor(0x333D5AFE);
                c.drawRect(m.box(), soft);
            }
            m.draw(c);
        }
        if (now != null) now.draw(c);
        c.restore();
        if (sel != null && marks.contains(sel)) {
            RectF r = onScreen(sel);
            c.drawRect(r, line);
            knob.setColor(Ui.DANGER);
            float ty = deleteY(r);
            c.drawCircle(r.right, ty, hr, knob);
            float k = hr * 0.4f;
            c.drawLine(r.right - k, ty - k, r.right + k, ty + k, x);
            c.drawLine(r.right - k, ty + k, r.right + k, ty - k, x);
            if (!sel.drawn()) {
                knob.setColor(Ui.PRIMARY);
                c.drawCircle(r.right, r.bottom, hr, knob);
                c.drawLine(r.right - k, r.bottom - k, r.right + k, r.bottom + k, x);
            }
        }
    }

    /** On a short item the delete button moves up, clear of the resize button. */
    private float deleteY(RectF r) { return sel.drawn() ? r.top : Math.min(r.top, r.bottom - hr * 2.5f); }

    /** The topmost thing under a finger; small ones get some room around them. */
    private Mark under(float px, float py, boolean fieldsOnly) {
        for (int i = marks.size() - 1; i >= 0; i--) {
            Mark m = marks.get(i);
            if (fieldsOnly && m.type != Mark.FIELD) continue;
            RectF r = onScreen(m);
            float room = m.type == Mark.FIELD ? slop / 2 : slop;
            r.inset(-room, -room);
            if (r.contains(px, py)) return m;
        }
        return null;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        pinch.onTouchEvent(e);
        float s = scale(), px = e.getX(), py = e.getY(), x = (px - ox) / s, y = (py - oy) / s;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                two = wandered = false;
                mode = 0;
                downX = lastX = px;
                downY = lastY = py;
                if (sel != null && marks.contains(sel)) {
                    RectF r = onScreen(sel);
                    if (Math.hypot(px - r.right, py - deleteY(r)) < hr * 1.8f) { events.remove(sel); sel = null; two = true; invalidate(); return true; }
                    if (!sel.drawn() && Math.hypot(px - r.right, py - r.bottom) < hr * 1.8f) { mode = 3; return true; }
                }
                if (draws() && under(px, py, true) == null) {
                    mode = 1;
                    sel = null;
                    begin(x, y);
                } else {
                    Mark hit = under(px, py, false);
                    if (hit != null && hit.type != Mark.FIELD) { sel = hit; mode = 2; }
                    else { if (hit == null) sel = null; mode = 4; }
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_POINTER_DOWN: // a second finger: this is zooming, not drawing
                two = true;
                mode = 0;
                now = null;
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (two) return true;
                if (!wandered && Math.hypot(px - downX, py - downY) < slop) { if (mode != 1) return true; }
                else wandered = true;
                if (mode == 1 && now != null) {
                    if (now.type == Mark.PEN) for (int k = 0; k < e.getHistorySize(); k++) now.points.add(new float[] {(e.getHistoricalX(k) - ox) / s, (e.getHistoricalY(k) - oy) / s});
                    stretch(x, y);
                } else if (mode == 2) sel.move(keep((px - lastX) / s, sel.box().left, sel.box().right, pw), keep((py - lastY) / s, sel.box().top, sel.box().bottom, ph));
                else if (mode == 3) resize(x, y);
                else if (mode == 4) { ox += px - lastX; oy += py - lastY; settle(); }
                lastX = px;
                lastY = py;
                invalidate();
                return true;
            case MotionEvent.ACTION_UP: {
                int was = mode;
                mode = 0;
                if (two) return true;
                if (was == 1) {
                    Mark m = now;
                    now = null;
                    if (m != null && (m.type == Mark.PEN || m.type == Mark.BLACK ? m.type == Mark.PEN || m.w > 2 && m.h > 2 : wandered)) events.drew(m);
                } else if (!wandered) {
                    Mark hit = was == 2 ? sel : under(px, py, false);
                    if (hit != null) events.tapped(hit);
                    else if (tool != MOVE && x >= 0 && y >= 0 && x <= pw && y <= ph) events.place(tool, x, y);
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                mode = 0;
                now = null;
                invalidate();
                return true;
            default: return true;
        }
    }

    private boolean draws() { return tool == Mark.PEN || tool == Mark.HIGHLIGHT || tool == Mark.UNDERLINE || tool == Mark.BLACK; }

    private static float keep(float by, float lo, float hi, float max) { return Math.max(-lo - 4, Math.min(max + 4 - hi, by)); }

    private void begin(float x, float y) {
        now = new Mark(tool);
        now.color = color;
        now.thick = thick;
        if (tool == Mark.BLACK) { now.x = x; now.y = y; } else now.points.add(new float[] {x, y});
    }

    private void stretch(float x, float y) {
        if (now.type == Mark.BLACK) {
            float s = scale(), x0 = (downX - ox) / s, y0 = (downY - oy) / s;
            now.x = Math.max(0, Math.min(x0, x));
            now.y = Math.max(0, Math.min(y0, y));
            now.w = Math.min(pw, Math.max(x0, x)) - now.x;
            now.h = Math.min(ph, Math.max(y0, y)) - now.y;
        } else if (now.type == Mark.PEN) now.points.add(new float[] {x, y});
        else { // a straight line; level when nearly level, as text lines are
            float[] a = now.points.get(0);
            if (Math.abs(y - a[1]) < Math.max(6, Math.abs(x - a[0]) * 0.15f)) y = a[1];
            while (now.points.size() > 1) now.points.remove(1);
            now.points.add(new float[] {x, y});
        }
    }

    private void resize(float x, float y) {
        if (sel.written()) {
            float k = Math.max(0.2f, (x - sel.x) / sel.w);
            sel.size = Math.max(5, Math.min(90, sel.size * k));
            sel.fit(pw);
        } else if (sel.type == Mark.BLACK) {
            sel.w = Math.max(3, Math.min(pw, x) - sel.x);
            sel.h = Math.max(3, Math.min(ph, y) - sel.y);
        } else sel.w = sel.h = Math.max(5, Math.min(200, Math.max(x - sel.x, y - sel.y)));
    }
}
