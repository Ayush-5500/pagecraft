package app.pagecraft;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** A white pad to draw a signature with a finger. */
final class SignPad extends View {
    private final List<Path> paths = new ArrayList<>();
    private Path cur;
    private float lastX, lastY;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), hint = new Paint(Paint.ANTI_ALIAS_FLAG);
    Runnable onChange;

    SignPad(Context c) {
        super(c);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        ink.setStrokeWidth(Ui.dp(c, 3.2f));
        ink.setColor(0xFF111111);
        line.setColor(0xFFB8BFCC);
        line.setStrokeWidth(Ui.dp(c, 1.5f));
        hint.setColor(0xFF9AA3B2);
        hint.setTextSize(Ui.dp(c, 14));
        setBackground(Ui.round(c, 0xFFFFFFFF, 16, Ui.LINE));
    }

    void setInk(int color) {
        ink.setColor(color);
        invalidate();
    }

    int inkColor() { return ink.getColor(); }

    boolean isEmpty() { return paths.isEmpty(); }

    void clear() {
        paths.clear();
        invalidate();
        if (onChange != null) onChange.run();
    }

    void undo() {
        if (!paths.isEmpty()) paths.remove(paths.size() - 1);
        invalidate();
        if (onChange != null) onChange.run();
    }

    @Override protected void onDraw(Canvas c) {
        float y = getHeight() * 0.75f, m = Ui.dp(getContext(), 24);
        c.drawLine(m, y, getWidth() - m, y, line);
        if (paths.isEmpty()) c.drawText("Sign here with your finger", m, y - Ui.dp(getContext(), 10), hint);
        for (Path p : paths) c.drawPath(p, ink);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                cur = new Path();
                cur.moveTo(x, y);
                cur.lineTo(x + 0.1f, y + 0.1f); // a tap leaves a dot
                paths.add(cur);
                lastX = x;
                lastY = y;
                break;
            case MotionEvent.ACTION_MOVE:
                if (cur == null) break;
                for (int h = 0; h < e.getHistorySize(); h++) add(e.getHistoricalX(h), e.getHistoricalY(h));
                add(x, y);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (cur != null) cur.lineTo(x, y);
                cur = null;
                if (onChange != null) onChange.run();
                break;
            default:
        }
        invalidate();
        return true;
    }

    private void add(float x, float y) {
        cur.quadTo(lastX, lastY, (x + lastX) / 2, (y + lastY) / 2);
        lastX = x;
        lastY = y;
    }

    /** The drawing on a transparent background, cropped to the ink. */
    Bitmap export() {
        RectF all = null;
        for (Path p : paths) {
            RectF r = new RectF();
            p.computeBounds(r, true);
            if (all == null) all = r;
            else all.union(r);
        }
        if (all == null) return null;
        float pad = ink.getStrokeWidth() * 2;
        all.inset(-pad, -pad);
        int w = Math.max(1, (int) Math.ceil(all.width())), h = Math.max(1, (int) Math.ceil(all.height()));
        float scale = Math.min(2f, 1400f / Math.max(w, h)); // sharp when printed, but not huge
        Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(scale, scale);
        c.translate(-all.left, -all.top);
        for (Path p : paths) c.drawPath(p, ink);
        return b;
    }
}
