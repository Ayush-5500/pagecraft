package app.pagecraft;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** The edge of a page as four corners. Over the camera it only shows them; over a photo they can be dragged. */
final class QuadView extends View {
    private final Bitmap photo; // null over the camera
    private float[] q; // x, y of top left, top right, bottom right, bottom left, as fractions
    private int middle = -1; // book line: 0 upright, 1 level, -1 none
    private final RectF at = new RectF();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(), knob = new Paint(Paint.ANTI_ALIAS_FLAG), img = new Paint(Paint.FILTER_BITMAP_FLAG);
    private int grab = -1; // 0..3 corners, 4..7 the side that starts at corner - 4
    private float lastX, lastY;

    QuadView(Context c, Bitmap photo, float[] q) {
        super(c);
        this.photo = photo;
        this.q = q;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Ui.dp(c, 3));
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(0xFF00D1A0);
        fill.setColor(0x2200D1A0);
        knob.setColor(0xFF00D1A0);
        if (photo != null) setBackgroundColor(0xFF20232B);
    }

    float[] corners() { return q.clone(); }

    void show(float[] corners) {
        q = corners == null || q == null ? corners : q;
        if (corners != null) { // glide instead of jumping about
            float[] n = new float[8];
            for (int k = 0; k < 8; k++) n[k] = q[k] + (corners[k] - q[k]) * 0.6f;
            q = n;
        }
        invalidate();
    }

    void middle(int how) { middle = how; invalidate(); }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (photo == null) { at.set(0, 0, w, h); return; }
        float m = Ui.dp(getContext(), 24), s = Math.min((w - 2 * m) / photo.getWidth(), (h - 2 * m) / photo.getHeight());
        float iw = photo.getWidth() * s, ih = photo.getHeight() * s;
        at.set((w - iw) / 2, (h - ih) / 2, (w + iw) / 2, (h + ih) / 2);
    }

    private float x(int k) { return at.left + q[k * 2] * at.width(); }

    private float y(int k) { return at.top + q[k * 2 + 1] * at.height(); }

    @Override protected void onDraw(Canvas c) {
        if (photo != null) c.drawBitmap(photo, null, at, img);
        if (middle >= 0) {
            Paint p = new Paint(line);
            p.setColor(0xCCFFFFFF);
            p.setStrokeWidth(Ui.dp(getContext(), 2));
            p.setPathEffect(new android.graphics.DashPathEffect(new float[] {Ui.dp(getContext(), 12), Ui.dp(getContext(), 8)}, 0));
            if (middle == 0) c.drawLine(at.centerX(), at.top, at.centerX(), at.bottom, p);
            else c.drawLine(at.left, at.centerY(), at.right, at.centerY(), p);
        }
        if (q == null) return;
        Path p = new Path();
        p.moveTo(x(0), y(0));
        for (int k = 1; k < 4; k++) p.lineTo(x(k), y(k));
        p.close();
        c.drawPath(p, fill);
        c.drawPath(p, line);
        if (photo == null) return;
        for (int k = 0; k < 4; k++) {
            c.drawCircle(x(k), y(k), Ui.dp(getContext(), 11), knob);
            c.drawCircle((x(k) + x((k + 1) % 4)) / 2, (y(k) + y((k + 1) % 4)) / 2, Ui.dp(getContext(), 7), knob);
        }
        if (grab >= 0 && grab < 4) glass(c);
    }

    /** A magnified look at the corner under the finger, in the far top corner. */
    private void glass(Canvas c) {
        float r = Ui.dp(getContext(), 58), m = Ui.dp(getContext(), 12), cx = x(grab) < getWidth() / 2f ? getWidth() - r - m : r + m, cy = r + m;
        c.save();
        Path round = new Path();
        round.addCircle(cx, cy, r, Path.Direction.CW);
        c.clipPath(round);
        c.drawColor(0xFF000000);
        Matrix mx = new Matrix();
        float s = at.width() / photo.getWidth() * 3;
        mx.setScale(s, s);
        mx.postTranslate(cx - q[grab * 2] * photo.getWidth() * s, cy - q[grab * 2 + 1] * photo.getHeight() * s);
        c.drawBitmap(photo, mx, img);
        Paint hair = new Paint(line);
        hair.setStrokeWidth(Ui.dp(getContext(), 1.5f));
        c.drawLine(cx - r, cy, cx + r, cy, hair);
        c.drawLine(cx, cy - r, cx, cy + r, hair);
        c.restore();
        c.drawCircle(cx, cy, r, line);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (photo == null) return false;
        float px = e.getX(), py = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float best = Ui.dp(getContext(), 44);
                grab = -1;
                for (int k = 0; k < 8; k++) {
                    int b = (k + 1) % 4;
                    double d = k < 4 ? Math.hypot(px - x(k), py - y(k)) : Math.hypot(px - (x(k - 4) + x(b)) / 2, py - (y(k - 4) + y(b)) / 2) * 1.3;
                    if (d < best) { best = (float) d; grab = k; }
                }
                lastX = px;
                lastY = py;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (grab < 0 || at.isEmpty()) return true;
                float dx = (px - lastX) / at.width(), dy = (py - lastY) / at.height();
                float[] n = q.clone();
                for (int k : grab < 4 ? new int[] {grab} : new int[] {grab - 4, (grab - 3) % 4}) {
                    n[k * 2] = Math.max(0, Math.min(1, n[k * 2] + dx));
                    n[k * 2 + 1] = Math.max(0, Math.min(1, n[k * 2 + 1] + dy));
                }
                if (fine(n)) q = n;
                lastX = px;
                lastY = py;
                invalidate();
                return true;
            }
            default:
                grab = -1;
                invalidate();
                return true;
        }
    }

    /** Corners must go round in order without crossing, or the page can't be straightened. */
    private static boolean fine(float[] n) {
        for (int k = 0; k < 4; k++) {
            int a = k * 2, b = (k + 1) % 4 * 2, d = (k + 2) % 4 * 2;
            if ((n[b] - n[a]) * (n[d + 1] - n[b + 1]) - (n[b + 1] - n[a + 1]) * (n[d] - n[b]) < 0.002f) return false;
        }
        return true;
    }
}
