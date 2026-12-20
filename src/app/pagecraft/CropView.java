package app.pagecraft;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** Shows a photo with a crop frame; drag the corners or move the frame. */
final class CropView extends View {
    private final Bitmap bmp;
    private final float[] c; // left, top, right, bottom fractions
    private final RectF ir = new RectF();
    private final Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG), dim = new Paint(), knob = new Paint(Paint.ANTI_ALIAS_FLAG), img = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final float ratio; // of the frame, width to height in pixels; 0 = any
    private int grab = -1; // 0..3 corners, 4 = whole frame
    private float lastX, lastY;

    CropView(Context ctx, Bitmap bmp, float[] crop) { this(ctx, bmp, crop, 0); }

    /** With a ratio the frame always keeps that shape. */
    CropView(Context ctx, Bitmap bmp, float[] crop, float ratio) {
        super(ctx);
        this.bmp = bmp;
        this.ratio = ratio;
        c = crop == null ? new float[]{0, 0, 1, 1} : crop.clone();
        if (ratio > 0) { // the biggest frame of that shape, in the middle
            float w = Math.min(1, ratio * bmp.getHeight() / bmp.getWidth()), h = Math.min(1, bmp.getWidth() / ratio / bmp.getHeight());
            c[0] = (1 - w) / 2;
            c[1] = (1 - h) / 2;
            c[2] = c[0] + w;
            c[3] = c[1] + h;
        }
        frame.setStyle(Paint.Style.STROKE);
        frame.setStrokeWidth(Ui.dp(ctx, 2));
        frame.setColor(0xFFFFFFFF);
        dim.setColor(0x99000000);
        knob.setColor(Ui.PRIMARY);
        setBackgroundColor(0xFF20232B);
    }

    float[] crop() {
        boolean whole = c[0] < 0.005f && c[1] < 0.005f && c[2] > 0.995f && c[3] > 0.995f;
        return whole ? null : c.clone();
    }

    void reset() {
        c[0] = c[1] = 0;
        c[2] = c[3] = 1;
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        float m = Ui.dp(getContext(), 24);
        float aw = w - 2 * m, ah = h - 2 * m;
        float s = Math.min(aw / bmp.getWidth(), ah / bmp.getHeight());
        float iw = bmp.getWidth() * s, ih = bmp.getHeight() * s;
        ir.set((w - iw) / 2, (h - ih) / 2, (w + iw) / 2, (h + ih) / 2);
    }

    private float px(float f) { return ir.left + f * ir.width(); }

    private float py(float f) { return ir.top + f * ir.height(); }

    @Override protected void onDraw(Canvas cv) {
        cv.drawBitmap(bmp, null, ir, img);
        RectF r = new RectF(px(c[0]), py(c[1]), px(c[2]), py(c[3]));
        Path p = new Path();
        p.setFillType(Path.FillType.EVEN_ODD);
        p.addRect(ir, Path.Direction.CW);
        p.addRect(r, Path.Direction.CW);
        cv.drawPath(p, dim);
        cv.drawRect(r, frame);
        float k = Ui.dp(getContext(), 10);
        for (float[] pt : new float[][]{{r.left, r.top}, {r.right, r.top}, {r.left, r.bottom}, {r.right, r.bottom}})
            cv.drawCircle(pt[0], pt[1], k, knob);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float best = Ui.dp(getContext(), 40);
                grab = -1;
                float[][] corners = {{px(c[0]), py(c[1])}, {px(c[2]), py(c[1])}, {px(c[0]), py(c[3])}, {px(c[2]), py(c[3])}};
                for (int i = 0; i < 4; i++) {
                    float d = (float) Math.hypot(x - corners[i][0], y - corners[i][1]);
                    if (d < best) { best = d; grab = i; }
                }
                if (grab < 0 && x > px(c[0]) && x < px(c[2]) && y > py(c[1]) && y < py(c[3])) grab = 4;
                lastX = x;
                lastY = y;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (grab < 0 || ir.isEmpty()) break;
                float fx = (x - ir.left) / ir.width(), fy = (y - ir.top) / ir.height(), min = 0.1f;
                fx = Math.max(0, Math.min(1, fx));
                fy = Math.max(0, Math.min(1, fy));
                if (grab == 4) {
                    float dx = (x - lastX) / ir.width(), dy = (y - lastY) / ir.height();
                    dx = Math.max(-c[0], Math.min(1 - c[2], dx));
                    dy = Math.max(-c[1], Math.min(1 - c[3], dy));
                    c[0] += dx; c[2] += dx; c[1] += dy; c[3] += dy;
                } else if (ratio > 0) {
                    boolean left = grab == 0 || grab == 2, up = grab < 2;
                    float ax = left ? c[2] : c[0], ay = up ? c[3] : c[1], shape = ratio * bmp.getHeight() / bmp.getWidth(); // as fractions
                    float w = Math.max(left ? ax - fx : fx - ax, (up ? ay - fy : fy - ay) * shape);
                    w = Math.max(Math.min(0.1f, shape * 0.1f), Math.min(w, Math.min(left ? ax : 1 - ax, (up ? ay : 1 - ay) * shape)));
                    if (left) c[0] = ax - w; else c[2] = ax + w;
                    if (up) c[1] = ay - w / shape; else c[3] = ay + w / shape;
                } else {
                    if (grab == 0 || grab == 2) c[0] = Math.min(fx, c[2] - min); else c[2] = Math.max(fx, c[0] + min);
                    if (grab == 0 || grab == 1) c[1] = Math.min(fy, c[3] - min); else c[3] = Math.max(fy, c[1] + min);
                }
                lastX = x;
                lastY = y;
                invalidate();
                break;
            }
            default:
                grab = -1;
        }
        return true;
    }
}
