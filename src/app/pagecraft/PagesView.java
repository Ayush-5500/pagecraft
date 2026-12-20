package app.pagecraft;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** All pages of a PDF one below the other: scroll, pinch or double tap to zoom, page number on the right while scrolling. */
final class PagesView extends View {
    /** A found word: one box for each line it touches, as fractions of the page. */
    static final class Hit {
        final int page;
        final List<float[]> boxes;
        Hit(int page, List<float[]> boxes) { this.page = page; this.boxes = boxes; }
    }

    private static final float MAX_ZOOM = 8;

    /** Used on Ui.WORKER only. */
    volatile PdfRenderer renderer;
    Runnable onTap;
    private final float[][] sizes;
    private final float[] top, high; // of each page, in pixels before zooming
    private float all; // height of everything, before zooming
    private float zoom = 1, sx, sy;
    private float start = -1; // where to open, until the size is known
    private final LruCache<Integer, Bitmap> pages = new LruCache<Integer, Bitmap>((int) Math.min(96L << 20, Runtime.getRuntime().maxMemory() / 5)) {
        @Override protected int sizeOf(Integer k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<Integer> asked = new HashSet<>(), broken = new HashSet<>();
    private volatile int seeFrom, seeTo;
    // the part on screen, drawn sharply once a zoomed page stands still
    private Bitmap sharp;
    private float sharpX, sharpY, sharpZoom;
    private volatile int sharpToken;
    private final Runnable sharpen = this::sharpen;

    private final Paint paper = new Paint(), img = new Paint(Paint.FILTER_BITMAP_FLAG), mark = new Paint(), pill = new Paint(Paint.ANTI_ALIAS_FLAG), num = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean night;
    private List<Hit> hits = new ArrayList<>();
    private Hit current;

    private final OverScroller fling;
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private ValueAnimator zooming;
    private long moved; // when the page last moved, for the page number
    private final RectF bubble = new RectF();
    private boolean dragging;
    private int told = -1;

    PagesView(Context c, float[][] sizes) {
        super(c);
        this.sizes = sizes;
        top = new float[sizes.length];
        high = new float[sizes.length];
        fling = new OverScroller(c);
        num.setColor(0xFFFFFFFF);
        num.setTextSize(Ui.dp(c, 15));
        num.setFakeBoldText(true);
        num.setTextAlign(Paint.Align.CENTER);
        setNight(false);
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { fling.forceFinished(true); return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { if (onTap != null) onTap.run(); return true; }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) { move(dx, dy); return true; }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                fling.fling((int) sx, (int) sy, (int) -vx, (int) -vy, 0, (int) maxX(), 0, (int) maxY());
                postInvalidateOnAnimation();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                float x = e.getX(), y = e.getY();
                if (zooming != null) zooming.cancel();
                zooming = ValueAnimator.ofFloat(zoom, zoom > 1.3f ? 1 : 2.5f).setDuration(200);
                zooming.addUpdateListener(a -> zoomTo((Float) a.getAnimatedValue(), x, y));
                zooming.start();
                return true;
            }
        });
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) { zoomTo(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY()); return true; }
        });
        pinch.setQuickScaleEnabled(false); // it would get in the way of a double tap
    }

    void setNight(boolean on) {
        night = on;
        paper.setColor(on ? 0xFF0A0A0A : 0xFFFFFFFF);
        // dark paper with light print; a little softer than plain inverting
        img.setColorFilter(!on ? null : new ColorMatrixColorFilter(new ColorMatrix(new float[] {-0.87f, 0, 0, 0, 232, 0, -0.87f, 0, 0, 232, 0, 0, -0.87f, 0, 232, 0, 0, 0, 1, 0})));
        setBackgroundColor(on ? 0xFF000000 : 0xFF8A909C);
        invalidate();
    }

    // ---------------- where things are ----------------

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        float at = start >= 0 ? start : ow > 0 ? place() : 0;
        if (w != ow) {
            float m = Ui.dp(getContext(), 8), y = m;
            for (int i = 0; i < sizes.length; i++) {
                top[i] = y;
                high[i] = (w - 2 * m) * sizes[i][1] / sizes[i][0];
                y += high[i] + m;
            }
            all = y;
            pages.evictAll();
            sharp = null;
        }
        start = -1;
        goTo(at);
    }

    private float maxX() { return getWidth() * (zoom - 1); }

    private float maxY() { return Math.max(0, all * zoom - getHeight()); }

    /** Left and top of what is on screen, in zoomed pixels; a short file sits in the middle. */
    private float viewY() { return sy - Math.max(0, (getHeight() - all * zoom) / 2); }

    private int pageAt(float y) {
        int lo = 0, hi = sizes.length - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (top[mid] <= y) lo = mid; else hi = mid - 1;
        }
        return lo;
    }

    /** The page a reader would say they are on. */
    int page() { return sy >= maxY() - 1 && maxY() > 0 ? sizes.length - 1 : pageAt((viewY() + getHeight() * 0.4f) / zoom); }

    /** Page number plus how far down it the screen starts. */
    float place() {
        if (start >= 0 || all == 0) return Math.max(0, start);
        int i = pageAt(viewY() / zoom);
        return i + Math.max(0, Math.min(0.999f, (viewY() / zoom - top[i]) / high[i]));
    }

    void goTo(float place) {
        if (getWidth() == 0) { start = place; return; }
        int i = Math.max(0, Math.min(sizes.length - 1, (int) place));
        fling.forceFinished(true);
        sy = (top[i] + (place - i) * high[i] - (place == i ? Ui.dp(getContext(), 8) : 0)) * zoom;
        clamp();
        moved();
    }

    private void move(float dx, float dy) {
        sx += dx;
        sy += dy;
        clamp();
        moved();
    }

    private void clamp() {
        sx = Math.max(0, Math.min(maxX(), sx));
        sy = Math.max(0, Math.min(maxY(), sy));
    }

    private void zoomTo(float z, float x, float y) {
        z = Math.max(1, Math.min(MAX_ZOOM, z));
        sx = (sx + x) * z / zoom - x;
        sy = (sy + y) * z / zoom - y;
        zoom = z;
        clamp();
        moved();
    }

    private void moved() {
        moved = android.os.SystemClock.uptimeMillis();
        sharpToken++; // whatever is being sharpened is for the wrong place
        removeCallbacks(sharpen);
        postDelayed(sharpen, 160);
        int p = page();
        if (p != told) {
            told = p;
            setContentDescription("Page " + (p + 1) + " of " + sizes.length);
        }
        invalidate();
    }

    @Override public void computeScroll() {
        if (!fling.computeScrollOffset()) return;
        sx = fling.getCurrX();
        sy = fling.getCurrY();
        clamp();
        moved();
        postInvalidateOnAnimation();
    }

    // ---------------- found words ----------------

    void setHits(List<Hit> l, Hit now) {
        hits = l;
        boolean go = now != null && now != current;
        current = now;
        if (go && getWidth() > 0) {
            float[] b = now.boxes.get(0);
            fling.forceFinished(true);
            float m = Ui.dp(getContext(), 8);
            sy = (top[now.page] + b[1] * high[now.page]) * zoom - getHeight() * 0.35f;
            sx = (m + (b[0] + b[2]) / 2 * (getWidth() - 2 * m)) * zoom - getWidth() / 2f;
            clamp();
            moved();
        }
        invalidate();
    }

    // ---------------- drawing ----------------

    private RectF rect(int i) {
        float m = Ui.dp(getContext(), 8), y = viewY();
        return new RectF(m * zoom - sx, top[i] * zoom - y, (getWidth() - m) * zoom - sx, (top[i] + high[i]) * zoom - y);
    }

    @Override protected void onDraw(Canvas c) {
        if (all == 0) return;
        int from = pageAt(viewY() / zoom), to = pageAt((viewY() + getHeight()) / zoom);
        seeFrom = from;
        seeTo = to;
        for (int i = from; i <= to; i++) {
            RectF r = rect(i);
            c.drawRect(r, paper);
            Bitmap b = pages.get(i);
            if (b != null) c.drawBitmap(b, null, r, img);
            else ask(i);
        }
        if (to + 1 < sizes.length && pages.get(to + 1) == null) ask(to + 1);
        if (from > 0 && pages.get(from - 1) == null) ask(from - 1);
        if (sharp != null) {
            float k = zoom / sharpZoom, l = sharpX * k - sx, t = sharpY * k - viewY();
            c.drawBitmap(sharp, null, new RectF(l, t, l + sharp.getWidth() * k, t + sharp.getHeight() * k), img);
        }
        for (Hit h : hits) {
            if (h.page < from || h.page > to) continue;
            RectF r = rect(h.page);
            mark.setColor(h == current ? 0x99FF8A00 : 0x66FFD600);
            for (float[] b : h.boxes) c.drawRect(r.left + b[0] * r.width() - 2, r.top + b[1] * r.height() - 2, r.left + b[2] * r.width() + 2, r.top + b[3] * r.height() + 2, mark);
        }
        bubble(c);
    }

    private void bubble(Canvas c) {
        long since = android.os.SystemClock.uptimeMillis() - moved;
        float seen = dragging || since < 1200 ? 1 : 1 - (since - 1200) / 300f;
        bubble.setEmpty();
        if (seen <= 0 || sizes.length < 2) return;
        String s = (page() + 1) + " / " + sizes.length;
        float h = Ui.dp(getContext(), 40), w = num.measureText(s) + Ui.dp(getContext(), 28), m = Ui.dp(getContext(), 10);
        float y = m + (getHeight() - h - 2 * m) * (maxY() > 0 ? sy / maxY() : 0);
        bubble.set(getWidth() - w - m, y, getWidth() - m, y + h);
        pill.setColor(Ui.PRIMARY);
        pill.setAlpha((int) (235 * seen));
        num.setAlpha((int) (255 * seen));
        c.drawRoundRect(bubble, h / 2, h / 2, pill);
        c.drawText(s, bubble.centerX(), bubble.centerY() + num.getTextSize() * 0.35f, num);
        postInvalidateDelayed(since < 1200 && !dragging ? 1210 - since : 30);
    }

    private void ask(int i) {
        if (broken.contains(i) || !asked.add(i)) return;
        float longest = Math.max(sizes[i][0], sizes[i][1]);
        int px = Math.round(Math.min(1400, getWidth()) * longest / sizes[i][0]);
        Ui.WORKER.execute(() -> {
            Bitmap b = null;
            boolean gone = renderer == null || i < seeFrom - 2 || i > seeTo + 2; // scrolled past already
            if (!gone) try { b = Jobs.render(renderer, i, px, 0); } catch (RuntimeException | OutOfMemoryError e) { /* stays white */ }
            Bitmap done = b;
            Ui.MAIN.post(() -> {
                asked.remove(i);
                if (done != null) pages.put(i, done);
                else if (!gone) broken.add(i);
                invalidate();
            });
        });
    }

    private void sharpen() {
        if (getWidth() == 0 || getWidth() * zoom < 1500 && zoom < 1.15f) { sharp = null; return; }
        int token = ++sharpToken, w = getWidth(), h = getHeight(), from = seeFrom, to = Math.min(seeTo, seeFrom + 6);
        float x = sx, y = viewY(), z = zoom;
        RectF[] at = new RectF[to - from + 1];
        for (int i = from; i <= to; i++) at[i - from] = rect(i);
        Ui.WORKER.execute(() -> {
            if (token != sharpToken || renderer == null) return;
            Bitmap b;
            try {
                b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(b);
                Paint white = new Paint();
                white.setColor(0xFFFFFFFF);
                for (int i = from; i <= to; i++) {
                    RectF r = at[i - from];
                    android.graphics.Rect clip = new android.graphics.Rect(Math.max(0, Math.round(r.left)), Math.max(0, Math.round(r.top)), Math.min(w, Math.round(r.right)), Math.min(h, Math.round(r.bottom)));
                    if (clip.isEmpty()) continue;
                    c.drawRect(clip, white);
                    try (PdfRenderer.Page p = renderer.openPage(i)) {
                        Matrix m = new Matrix();
                        m.setScale(r.width() / p.getWidth(), r.height() / p.getHeight());
                        m.postTranslate(r.left, r.top);
                        p.render(b, clip, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    }
                }
            } catch (RuntimeException | OutOfMemoryError e) {
                return; // the softer picture stays
            }
            Ui.MAIN.post(() -> {
                if (token != sharpToken) return;
                sharp = b;
                sharpX = x;
                sharpY = y;
                sharpZoom = z;
                invalidate();
            });
        });
    }

    // ---------------- fingers ----------------

    @Override public boolean onTouchEvent(MotionEvent e) {
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN && !bubble.isEmpty() && e.getX() > bubble.left - 20 && e.getY() > bubble.top - 20 && e.getY() < bubble.bottom + 20) {
            fling.forceFinished(true);
            dragging = true;
        }
        if (dragging) { // the page number works as a handle for long files
            float m = Ui.dp(getContext(), 30);
            sy = maxY() * Math.max(0, Math.min(1, (e.getY() - m) / Math.max(1, getHeight() - 2 * m)));
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) dragging = false;
            moved();
            return true;
        }
        pinch.onTouchEvent(e);
        if (!pinch.isInProgress()) gestures.onTouchEvent(e);
        return true;
    }
}
