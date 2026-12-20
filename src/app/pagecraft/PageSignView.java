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

/** Shows one page; signatures on it can be dragged, resized (corner or two fingers) and removed. */
final class PageSignView extends View {
    /** A signature on a page; x, y, w, h are fractions of the page (top-left origin). */
    static final class Placed {
        final String signId;
        final Bitmap bmp;
        float x, y, w, h;
        Placed(String signId, Bitmap bmp) { this.signId = signId; this.bmp = bmp; }
    }

    private Bitmap page;
    private float pageAspect = 1.414f; // height / width
    private final RectF pr = new RectF();
    private List<Placed> items = new ArrayList<>();
    private Placed sel;
    private int mode; // 0 none, 1 drag, 2 resize
    private float lastX, lastY;
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG), border = new Paint(Paint.ANTI_ALIAS_FLAG),
            del = new Paint(Paint.ANTI_ALIAS_FLAG), res = new Paint(Paint.ANTI_ALIAS_FLAG), white = new Paint(Paint.ANTI_ALIAS_FLAG),
            shadow = new Paint();
    private final float hr;
    private final ScaleGestureDetector pinch;
    Runnable onChange;

    PageSignView(Context c) {
        super(c);
        hr = Ui.dp(c, 14);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Ui.dp(c, 1.5f));
        border.setColor(Ui.PRIMARY);
        border.setPathEffect(new DashPathEffect(new float[]{Ui.dp(c, 6), Ui.dp(c, 4)}, 0));
        del.setColor(Ui.DANGER);
        res.setColor(Ui.PRIMARY);
        white.setColor(0xFFFFFFFF);
        white.setStrokeWidth(Ui.dp(c, 2));
        white.setStrokeCap(Paint.Cap.ROUND);
        shadow.setColor(0x33000000);
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                if (sel == null) return false;
                float cx = sel.x + sel.w / 2, cy = sel.y + sel.h / 2;
                setWidth(sel, sel.w * d.getScaleFactor());
                sel.x = cx - sel.w / 2;
                sel.y = cy - sel.h / 2;
                clamp(sel);
                mode = 0;
                invalidate();
                return true;
            }
        });
    }

    /** Page size in points (width, height) decides the shape even before the picture is ready. */
    void setPage(Bitmap b, float aspect, List<Placed> placed) {
        page = b;
        pageAspect = aspect;
        items = placed;
        sel = null;
        layoutPage();
        invalidate();
    }

    void select(Placed p) {
        sel = p;
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { layoutPage(); }

    private void layoutPage() {
        float m = Ui.dp(getContext(), 12);
        float w = getWidth() - 2 * m, h = getHeight() - 2 * m;
        if (w <= 0 || h <= 0) return;
        float pw = w, ph = w * pageAspect;
        if (ph > h) { ph = h; pw = h / pageAspect; }
        float l = (getWidth() - pw) / 2, t = (getHeight() - ph) / 2;
        pr.set(l, t, l + pw, t + ph);
    }

    /** Sets width (fraction of page) and keeps the signature's shape. */
    void setWidth(Placed p, float w) {
        w = Math.max(0.05f, Math.min(1f, w));
        float hPx = w * pr.width() * p.bmp.getHeight() / (float) p.bmp.getWidth();
        float h = pr.height() > 0 ? hPx / pr.height() : w;
        if (h > 1f) { w = w / h; h = 1f; }
        p.w = w;
        p.h = h;
    }

    private void clamp(Placed p) {
        p.x = Math.max(0, Math.min(1 - p.w, p.x));
        p.y = Math.max(0, Math.min(1 - p.h, p.y));
    }

    private RectF rectOf(Placed p) {
        return new RectF(pr.left + p.x * pr.width(), pr.top + p.y * pr.height(),
                pr.left + (p.x + p.w) * pr.width(), pr.top + (p.y + p.h) * pr.height());
    }

    /** On a short signature the delete button moves up, clear of the resize button. */
    private float deleteY(RectF r) { return Math.min(r.top, r.bottom - hr * 2.5f); }

    @Override protected void onDraw(Canvas c) {
        if (pr.isEmpty()) return;
        c.drawRect(pr.left + 4, pr.top + 6, pr.right + 4, pr.bottom + 6, shadow);
        if (page != null) c.drawBitmap(page, null, pr, bmpPaint);
        else c.drawRect(pr, white);
        for (Placed p : items) c.drawBitmap(p.bmp, null, rectOf(p), bmpPaint);
        if (sel != null && items.contains(sel)) {
            RectF r = rectOf(sel);
            c.drawRect(r, border);
            float ty = deleteY(r);
            c.drawCircle(r.right, ty, hr, del);
            float k = hr * 0.4f;
            c.drawLine(r.right - k, ty - k, r.right + k, ty + k, white);
            c.drawLine(r.right - k, ty + k, r.right + k, ty - k, white);
            c.drawCircle(r.right, r.bottom, hr, res);
            c.drawLine(r.right - k, r.bottom - k, r.right + k, r.bottom + k, white);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        pinch.onTouchEvent(e);
        if (e.getPointerCount() > 1) return true;
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                mode = 0;
                float touch = hr * 1.8f;
                if (sel != null && items.contains(sel)) {
                    RectF r = rectOf(sel);
                    if (Math.hypot(x - r.right, y - deleteY(r)) < touch) {
                        items.remove(sel);
                        sel = null;
                        invalidate();
                        if (onChange != null) onChange.run();
                        return true;
                    }
                    if (Math.hypot(x - r.right, y - r.bottom) < touch) mode = 2;
                }
                if (mode == 0) {
                    Placed hit = null;
                    for (int i = items.size() - 1; i >= 0 && hit == null; i--) {
                        RectF r = rectOf(items.get(i));
                        r.inset(-hr / 2, -hr / 2);
                        if (r.contains(x, y)) hit = items.get(i);
                    }
                    sel = hit;
                    mode = hit != null ? 1 : 0;
                }
                if (mode != 0) getParent().requestDisallowInterceptTouchEvent(true);
                lastX = x;
                lastY = y;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (sel == null || pr.isEmpty()) break;
                if (mode == 1) {
                    sel.x += (x - lastX) / pr.width();
                    sel.y += (y - lastY) / pr.height();
                    clamp(sel);
                } else if (mode == 2) {
                    float right = Math.min(pr.right, Math.max(x, pr.left));
                    setWidth(sel, (right - pr.left) / pr.width() - sel.x);
                    clamp(sel);
                }
                lastX = x;
                lastY = y;
                invalidate();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mode = 0;
                break;
            default:
        }
        return true;
    }
}
