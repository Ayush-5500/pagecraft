package app.pagecraft;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.os.Bundle;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.pagecraft.pdf.RasterPdfWriter;
import app.pagecraft.pdf.Scan;

/** Turns paper, or an open book two pages at a time, into a PDF with the camera. Each photo is straightened and cleaned while the next is taken. */
public final class ScanActivity extends BaseActivity implements ScanCamera.Events {
    private static final int CAMERA = 0, REVIEW = 1, PAGE = 2, EDGES = 3, ASK = 79;
    private static final int COLOUR = 0, BLACK_WHITE = 1, AS_IS = 2;
    private static final int SIDE = 3200; // longest side a photo is worked on at
    // how calm the live picture must be before a photo is taken by itself (average change of brightness, 0 to 255), and what counts as turning a page
    private static final int STILL = 5, MOVING = 14, STEADY = 3;

    private static final class Page {
        File photo, done;
        int turn; // of the photo, before straightening: a book seen from its side or top
        int rotate; // of the finished page
        int look = COLOUR;
        float[] q; // the page's corners in the turned photo
        int fold; // a book page: -1 when the fold is at its left, 1 at its right
        Bitmap thumb;
        boolean working;
    }

    private final List<Page> pages = new ArrayList<>();
    private final ExecutorService cleaner = Executors.newSingleThreadExecutor(), looker = Executors.newSingleThreadExecutor();
    private volatile int waiting; // changed on the main thread only: photos and pages still being worked on
    private boolean unsaved;
    private int screen = CAMERA, open;

    // camera screen
    private ScanCamera camera;
    private TextureView texture;
    private QuadView outline;
    private TextView status, autoChip, bookChip, topChip, lightChip, reviewButton;
    private View flash;
    private boolean book, light, shown, asked;
    private boolean armed = true, looking;
    private int steady;
    private float[] lastQuad;
    private int[] lastLook;
    private final Runnable watch = this::watch;
    // others
    private BaseAdapter grid;
    private TextView reviewTitle;
    private QuadView edges;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) restore(b);
        List<Item> given = b == null ? Item.get(getIntent()) : null;
        if (given != null && !given.isEmpty()) {
            for (Item it : given) photo(it.file, false, 0);
            review();
        } else if (b != null && !pages.isEmpty()) review();
        else camera();
    }

    // ---------------- camera screen ----------------

    private void camera() {
        screen = CAMERA;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(0xFF111318);
        LinearLayout top = Ui.box(this, false);
        top.setGravity(Gravity.CENTER);
        int m = Ui.dp(this, 6);
        top.setPadding(m, m, m, m);
        autoChip = chip(top, v -> { Prefs.setAutoSnap(this, !Prefs.autoSnap(this)); armed = true; chips(); });
        bookChip = chip(top, v -> { book = !book; chips(); });
        topChip = chip(top, v -> { Prefs.setBookTurn(this, (Prefs.bookTurn(this) + 90) % 360); chips(); });
        lightChip = chip(top, v -> { light = !light; camera.light(light); chips(); });
        col.addView(top);

        FrameLayout see = new FrameLayout(this) {
            @Override protected void onMeasure(int ws, int hs) { // the shape of the camera's picture
                int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
                if (w * 4 / 3 <= h) h = w * 4 / 3; else w = h * 3 / 4;
                super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            }
        };
        texture = new TextureView(this);
        see.addView(texture);
        outline = new QuadView(this, null, null);
        see.addView(outline);
        flash = new View(this);
        flash.setBackgroundColor(0xFFFFFFFF);
        flash.setAlpha(0);
        see.addView(flash);
        status = Ui.text(this, "", 15, 0xFFFFFFFF, true);
        status.setBackground(Ui.round(this, 0x99000000, 16, 0));
        status.setPadding(m * 3, m, m * 3, m);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sp.bottomMargin = m * 2;
        see.addView(status, sp);
        FrameLayout hold = new FrameLayout(this);
        hold.addView(see, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH, Gravity.CENTER));
        col.addView(hold, Ui.lp(Ui.MATCH, 0, 1));

        LinearLayout bar = Ui.box(this, false);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(m * 2, m * 2, m * 2, m * 3);
        bar.addView(Ui.button(this, "Add photos", false, v -> addPhotos()), Ui.lp(0, Ui.WRAP, 1));
        View shutter = new View(this);
        android.graphics.drawable.GradientDrawable ring = Ui.round(this, 0xFFFFFFFF, 40, 0);
        ring.setStroke(Ui.dp(this, 5), Ui.PRIMARY);
        shutter.setBackground(ring);
        shutter.setContentDescription("Take photo");
        shutter.setOnClickListener(v -> snap());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 76), Ui.dp(this, 76));
        lp.setMargins(m * 3, 0, m * 3, 0);
        bar.addView(shutter, lp);
        reviewButton = Ui.button(this, "", true, v -> { if (pages.isEmpty() && waiting == 0) Ui.toast(this, "Take a photo of a page first"); else review(); });
        bar.addView(reviewButton, Ui.lp(0, Ui.WRAP, 1));
        col.addView(bar);
        setContentView(col);

        camera = new ScanCamera(this, texture, this);
        chips();
        count();
        texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { start(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { if (camera != null) camera.close(); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });
    }

    private TextView chip(LinearLayout into, View.OnClickListener l) {
        TextView t = Ui.text(this, "", 14, 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 44));
        t.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        t.setOnClickListener(l);
        into.addView(t, Ui.margins(this, Ui.WRAP, Ui.WRAP, 0, 3, 0, 3, 0));
        return t;
    }

    private void chips() {
        set(autoChip, "⚡ Auto", Prefs.autoSnap(this));
        set(bookChip, "📖 Book", book);
        int t = Prefs.bookTurn(this);
        set(topChip, "Book top " + (t == 0 ? "↑" : t == 90 ? "←" : t == 180 ? "↓" : "→"), false);
        topChip.setVisibility(book ? View.VISIBLE : View.GONE);
        set(lightChip, "🔦", light);
        lightChip.setContentDescription("Light " + (light ? "on" : "off"));
        outline.middle(!book ? -1 : t % 180 == 0 ? 0 : 1);
        status.setText(book ? "Line up the middle of the book with the line" : "Point at a page");
    }

    private void set(TextView t, String s, boolean on) {
        t.setText(s);
        t.setBackground(Ui.round(this, on ? Ui.PRIMARY : 0xFF2B2F3A, 22, 0));
    }

    private void start() {
        if (screen != CAMERA || !shown || !texture.isAvailable()) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) { camera.open(); return; }
        status.setText("Pagecraft needs the camera to scan. Tap here to allow it.");
        status.setOnClickListener(v -> askCamera());
        if (!asked) askCamera();
    }

    private void askCamera() {
        if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) { // Android won't ask any more
            startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + getPackageName())));
            Ui.toast(this, "Open Permissions, then Camera, and choose Allow");
            return;
        }
        asked = true;
        requestPermissions(new String[] {Manifest.permission.CAMERA}, ASK);
    }

    @Override public void onRequestPermissionsResult(int rq, String[] perms, int[] res) {
        if (rq != ASK) super.onRequestPermissionsResult(rq, perms, res);
        // onResume follows and starts the camera
    }

    @Override protected void onResume() {
        super.onResume();
        shown = true;
        if (screen == CAMERA) start();
    }

    @Override protected void onPause() {
        shown = false;
        stopCamera();
        super.onPause();
    }

    private void stopCamera() {
        Ui.MAIN.removeCallbacks(watch);
        if (camera != null) camera.close();
        light = false;
    }

    @Override public void ready(boolean hasLight) {
        status.setOnClickListener(null);
        lightChip.setVisibility(hasLight ? View.VISIBLE : View.GONE);
        camera.light(light);
        chips();
        armed = true;
        steady = 0;
        lastQuad = null;
        lastLook = null;
        looking = false;
        Ui.MAIN.removeCallbacks(watch);
        Ui.MAIN.postDelayed(watch, 400);
    }

    @Override public void problem(String say) {
        Ui.MAIN.removeCallbacks(watch);
        status.setText(say);
        status.setOnClickListener(v -> start());
    }

    /** Looks at the live picture about five times a second: shows the page's edge, and snaps when it holds still. */
    private void watch() {
        if (screen != CAMERA || !shown) return;
        Ui.MAIN.postDelayed(watch, 180);
        if (looking || !texture.isAvailable()) return;
        Bitmap b = texture.getBitmap(180, 240);
        if (b == null) return;
        looking = true;
        looker.execute(() -> {
            int[] px = new int[180 * 240];
            b.getPixels(px, 0, 180, 0, 0, 180, 240);
            b.recycle();
            int[] small = new int[18 * 24];
            for (int i = 0; i < px.length; i++) small[i / 180 / 10 * 18 + i % 180 / 10] += (px[i] >> 8 & 255);
            float[] q;
            try { q = Scan.corners(px, 180, 240); } catch (RuntimeException e) { q = null; }
            float[] found = q;
            Ui.MAIN.post(() -> { looking = false; if (screen == CAMERA && shown) seen(found, small); });
        });
    }

    private void seen(float[] q, int[] small) {
        double change = 255;
        if (lastLook != null) {
            change = 0;
            for (int i = 0; i < small.length; i++) change += Math.abs(small[i] - lastLook[i]);
            change /= small.length * 100.0;
        }
        lastLook = small;
        float moved = 1;
        if (q != null && lastQuad != null) {
            moved = 0;
            for (int k = 0; k < 8; k++) moved = Math.max(moved, Math.abs(q[k] - lastQuad[k]));
        }
        lastQuad = q;
        outline.show(q);
        if (change > MOVING) armed = true; // a page is being turned, or the phone is on its way to the next one
        steady = q != null && moved < 0.025f && change < STILL ? steady + 1 : 0;
        if (!Prefs.autoSnap(this)) { status.setText(q == null ? book ? "Line up the middle of the book with the line" : "Point at a page" : "Tap the white button"); return; }
        status.setText(!armed ? "Got it ✓ Next page…" : q == null ? "Looking for the page…" : "Hold still…");
        if (armed && steady >= STEADY) snap();
    }

    private void snap() {
        if (camera == null || screen != CAMERA) return;
        armed = false;
        steady = 0;
        camera.snap();
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (screen == CAMERA && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP)) {
            if (e.getRepeatCount() == 0) snap();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override public void photo(byte[] jpeg) {
        File f = Store.temp(this, "shot.jpg");
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(jpeg);
        } catch (IOException e) {
            f.delete();
            Ui.MAIN.post(() -> Ui.alert(this, "Couldn't keep that photo", "The phone storage may be full."));
            return;
        }
        Ui.MAIN.post(() -> {
            if (isDestroyed()) { f.delete(); return; }
            own(f);
            if (flash != null) {
                flash.setAlpha(0.8f);
                flash.animate().alpha(0).setDuration(220);
                flash.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            }
            photo(f, book, book ? Prefs.bookTurn(this) : 0);
        });
    }

    private void count() {
        if (reviewButton != null) reviewButton.setText(pages.isEmpty() && waiting == 0 ? "Pages" : pages.size() + " page" + (pages.size() == 1 ? "" : "s") + (waiting > 0 ? " …" : "") + " ▶");
        if (reviewTitle != null) reviewTitle.setText(waiting > 0 ? "Cleaning " + waiting + " more…" : pages.size() + " page" + (pages.size() == 1 ? "" : "s") + ". Tap one to fix or move it.");
        if (grid != null) grid.notifyDataSetChanged();
    }

    private void addPhotos() {
        pick(PHOTOS, true, uris -> {
            if (uris == null) return;
            load(uris, TAKE_PHOTO, items -> {
                for (Item it : items) photo(it.file, book, book ? Prefs.bookTurn(this) : 0);
                if (!items.isEmpty()) review();
            });
        });
    }

    // ---------------- straightening and cleaning, one after the other in the background ----------------

    /** Finds the page (or both pages of a book) in a photo and adds it. */
    private void photo(File f, boolean two, int turn) {
        waiting++;
        unsaved = true;
        count();
        cleaner.execute(() -> {
            List<Page> got = new ArrayList<>();
            try {
                Bitmap b = Images.rotate(Images.load(f, SIDE), turn);
                float[] q = corners(b);
                if (q == null) q = new float[] {0, 0, 1, 0, 1, 1, 0, 1};
                for (float[] one : two ? halves(b, q) : new float[][] {q}) {
                    Page p = new Page();
                    p.photo = f;
                    p.turn = turn;
                    p.q = one;
                    p.fold = two ? got.isEmpty() ? 1 : -1 : 0;
                    finish(p, b);
                    got.add(p);
                }
                b.recycle();
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                Ui.MAIN.post(() -> Ui.toast(this, "One photo couldn't be used. Take it again."));
            }
            Ui.MAIN.post(() -> {
                waiting--;
                if (!isDestroyed()) { pages.addAll(got); count(); }
            });
        });
    }

    private static float[] corners(Bitmap b) {
        float s = 400f / Math.max(b.getWidth(), b.getHeight());
        Bitmap small = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * s)), Math.max(1, Math.round(b.getHeight() * s)), true);
        int w = small.getWidth(), h = small.getHeight();
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        if (small != b) small.recycle();
        return Scan.corners(px, w, h);
    }

    /** The left and the right page of an open book. */
    private static float[][] halves(Bitmap b, float[] q) {
        Bitmap flat = straight(b, q, 700);
        int w = flat.getWidth(), h = flat.getHeight();
        int[] px = new int[w * h];
        flat.getPixels(px, 0, w, 0, 0, w, h);
        flat.recycle();
        float f = Scan.fold(px, w, h);
        // where the fold is in the photo: undo the straightening for its two ends
        Matrix m = toUnit(q, 1, 1), back = new Matrix();
        m.invert(back);
        float[] e = {f, 0, f, 1};
        back.mapPoints(e);
        return new float[][] {{q[0], q[1], e[0], e[1], e[2], e[3], q[6], q[7]}, {e[0], e[1], q[2], q[3], q[4], q[5], e[2], e[3]}};
    }

    /** Maps the four corners (in units of w and h) to the corners of a 1 x 1 square. */
    private static Matrix toUnit(float[] q, float w, float h) {
        float[] from = new float[8];
        for (int k = 0; k < 8; k++) from[k] = q[k] * (k % 2 == 0 ? w : h);
        Matrix m = new Matrix();
        if (!m.setPolyToPoly(from, 0, new float[] {0, 0, 1, 0, 1, 1, 0, 1}, 0, 4)) m.setScale(1 / w, 1 / h);
        return m;
    }

    private static Bitmap straight(Bitmap b, float[] q, int side) {
        int w = b.getWidth(), h = b.getHeight();
        double[] len = new double[4];
        for (int k = 0; k < 4; k++) {
            int n = (k + 1) % 4;
            len[k] = Math.hypot((q[k * 2] - q[n * 2]) * w, (q[k * 2 + 1] - q[n * 2 + 1]) * h);
        }
        double ow = Math.max(len[0], len[2]), oh = Math.max(len[1], len[3]), s = Math.min(1, side / Math.max(ow, oh));
        int W = Math.max(8, (int) Math.round(ow * s)), H = Math.max(8, (int) Math.round(oh * s));
        Matrix m = toUnit(q, w, h);
        m.postScale(W, H);
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        out.eraseColor(0xFFFFFFFF);
        new Canvas(out).drawBitmap(b, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    private interface Change { void to(int[] px, int w, int h); }

    private static Bitmap pixels(Bitmap b, Change c) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        c.to(px, w, h);
        if (!b.isMutable()) b = b.copy(Bitmap.Config.ARGB_8888, true);
        b.setPixels(px, 0, w, 0, 0, w, h);
        return b;
    }

    /** Makes the finished page from the turned photo. */
    private void finish(Page p, Bitmap b) throws IOException {
        Bitmap out = straight(b, p.q, 2600);
        if (p.fold != 0 && p.look != AS_IS) out = pixels(out, (px, w, h) -> Scan.unfold(px, w, h, p.fold > 0));
        if (p.look == BLACK_WHITE) out = pixels(Images.cleanScan(out), Scan::edges);
        else if (p.look == COLOUR) out = pixels(out, (px, w, h) -> {
            Scan.colour(px, w, h);
            Scan.edges(px, w, h);
        });
        out = Images.rotate(out, p.rotate);
        File f = Store.temp(this, "page.jpg");
        own(f);
        try (OutputStream o = new FileOutputStream(f)) { o.write(Images.jpeg(out, p.look == AS_IS ? 86 : 80)); }
        float s = 300f / Math.max(out.getWidth(), out.getHeight());
        Bitmap t = Bitmap.createScaledBitmap(out, Math.max(1, Math.round(out.getWidth() * s)), Math.max(1, Math.round(out.getHeight() * s)), true);
        if (t != out) out.recycle();
        Bitmap thumb = t.copy(Bitmap.Config.RGB_565, false);
        t.recycle();
        File old = p.done;
        p.thumb = thumb;
        p.done = f;
        if (old != null) old.delete();
    }

    /** Makes pages again after a change to them. */
    private void again(List<Page> which) {
        unsaved = true;
        for (Page p : which) {
            p.working = true;
            waiting++;
            cleaner.execute(() -> {
                try {
                    Bitmap b = Images.rotate(Images.load(p.photo, SIDE), p.turn);
                    finish(p, b);
                    b.recycle();
                } catch (IOException | RuntimeException | OutOfMemoryError e) {
                    Ui.MAIN.post(() -> Ui.toast(this, "That page couldn't be changed"));
                }
                Ui.MAIN.post(() -> {
                    waiting--;
                    p.working = false;
                    if (isDestroyed()) return;
                    count();
                    if (screen == PAGE && open < pages.size() && pages.get(open) == p) page(open);
                });
            });
        }
        count();
    }

    // ---------------- review ----------------

    private LinearLayout screen(int which, String title) {
        screen = which;
        stopCamera();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        reviewButton = null;
        reviewTitle = null;
        grid = null;
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, title));
        setContentView(col);
        return col;
    }

    private void review() {
        LinearLayout col = screen(REVIEW, "Scan");
        int p = Ui.dp(this, 16);
        reviewTitle = Ui.text(this, "", 15, Ui.MUTED, false);
        reviewTitle.setPadding(p, 0, p, p / 2);
        col.addView(reviewTitle);
        GridView g = new GridView(this);
        g.setNumColumns(Math.max(2, getResources().getConfiguration().screenWidthDp / 160));
        g.setPadding(p, 0, p, p);
        g.setClipToPadding(false);
        g.setHorizontalSpacing(p / 2);
        g.setVerticalSpacing(p / 2);
        grid = new BaseAdapter() {
            @Override public int getCount() { return pages.size(); }
            @Override public Object getItem(int i) { return pages.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View old, ViewGroup parent) {
                LinearLayout card = old instanceof LinearLayout ? (LinearLayout) old : Ui.box(ScanActivity.this, true);
                if (card.getChildCount() == 0) {
                    card.setGravity(Gravity.CENTER);
                    int q = Ui.dp(ScanActivity.this, 8);
                    card.setPadding(q, q, q, q);
                    card.setBackground(Ui.round(ScanActivity.this, Ui.CARD, 12, Ui.LINE));
                    card.addView(new ImageView(ScanActivity.this), Ui.lp(Ui.MATCH, Ui.dp(ScanActivity.this, 190), 0));
                    TextView t = Ui.text(ScanActivity.this, "", 14, Ui.TEXT, true);
                    t.setGravity(Gravity.CENTER);
                    card.addView(t);
                }
                Page x = pages.get(i);
                ((ImageView) card.getChildAt(0)).setImageBitmap(x.thumb);
                card.getChildAt(0).setAlpha(x.working ? 0.4f : 1);
                ((TextView) card.getChildAt(1)).setText("Page " + (i + 1));
                return card;
            }
        };
        g.setAdapter(grid);
        g.setOnItemClickListener((a, v, i, id) -> page(i));
        col.addView(g, Ui.lp(Ui.MATCH, 0, 1));
        LinearLayout one = row(col), two = row(col);
        two.setPadding(p, 0, p, p);
        one.addView(Ui.button(this, "📷 Scan more", false, v -> camera()), Ui.margins(this, 0, Ui.WRAP, 1, 0, 0, 4, 0));
        one.addView(Ui.button(this, "Look of all pages", false, v -> looks(new ArrayList<>(pages))), Ui.margins(this, 0, Ui.WRAP, 1, 4, 0, 0, 0));
        two.addView(Ui.button(this, "Save as photos", false, v -> save(false)), Ui.margins(this, 0, Ui.WRAP, 1, 0, 0, 4, 0));
        two.addView(Ui.button(this, "Save PDF", true, v -> save(true)), Ui.margins(this, 0, Ui.WRAP, 1, 4, 0, 0, 0));
        count();
    }

    private LinearLayout row(LinearLayout col) {
        LinearLayout r = Ui.box(this, false);
        int p = Ui.dp(this, 16);
        r.setPadding(p, Ui.dp(this, 8), p, Ui.dp(this, 8));
        col.addView(r);
        return r;
    }

    private void looks(List<Page> which) {
        if (which.isEmpty()) return;
        new AlertDialog.Builder(this).setTitle(which.size() == 1 ? "Look of this page" : "Look of all pages")
                .setItems(new String[] {"Clean colour: white paper, colours kept", "Black and white: best for plain text", "Photo as it is: only straightened"}, (d, k) -> {
                    for (Page p : which) p.look = k;
                    again(which);
                }).show();
    }

    // ---------------- one page ----------------

    private void page(int i) {
        open = i;
        Page x = pages.get(i);
        LinearLayout col = screen(PAGE, "Page " + (i + 1) + " of " + pages.size());
        ImageView iv = new ImageView(this);
        int p = Ui.dp(this, 12);
        iv.setPadding(p, p, p, p);
        iv.setAlpha(x.working ? 0.4f : 1);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 2;
        iv.setImageBitmap(BitmapFactory.decodeFile(x.done.getPath(), o));
        iv.setContentDescription("Page " + (i + 1));
        col.addView(iv, Ui.lp(Ui.MATCH, 0, 1));
        LinearLayout a = row(col), b = row(col), c = row(col);
        c.setPadding(p, 0, p, p);
        button(a, "Edges", () -> edges(x));
        button(a, "Rotate", () -> { x.rotate = (x.rotate + 90) % 360; again(one(x)); page(open); });
        button(a, "Look", () -> looks(one(x)));
        button(b, "Move earlier", () -> move(-1));
        button(b, "Move later", () -> move(1));
        button(b, "Delete", () -> {
            pages.remove(x);
            unsaved = !pages.isEmpty();
            if (pages.isEmpty()) camera(); else if (open >= pages.size()) page(pages.size() - 1); else page(open);
        });
        button(c, "◀ Before", () -> { if (open > 0) page(open - 1); });
        button(c, "All pages", this::review);
        button(c, "Next ▶", () -> { if (open + 1 < pages.size()) page(open + 1); });
    }

    private static List<Page> one(Page p) {
        List<Page> l = new ArrayList<>();
        l.add(p);
        return l;
    }

    private void button(LinearLayout row, String s, Runnable r) {
        android.widget.Button b = Ui.button(this, s, false, v -> r.run());
        b.setTextSize(14);
        b.setPadding(0, b.getPaddingTop(), 0, b.getPaddingBottom());
        row.addView(b, Ui.margins(this, 0, Ui.WRAP, 1, 3, 0, 3, 0));
    }

    private void move(int by) {
        int to = open + by;
        if (to < 0 || to >= pages.size()) return;
        pages.add(to, pages.remove(open));
        unsaved = true;
        page(to);
    }

    private void edges(Page x) {
        if (x.working) return;
        Ui.work(this, "Opening", p -> Images.rotate(Images.load(x.photo, 1600), x.turn), b -> {
            LinearLayout col = screen(EDGES, "Page edges");
            TextView t = Ui.text(this, "Drag the dots to the corners of the page.", 14, Ui.MUTED, false);
            int p = Ui.dp(this, 16);
            t.setPadding(p, 0, p, p / 2);
            col.addView(t);
            edges = new QuadView(this, b, x.q);
            col.addView(edges, Ui.lp(Ui.MATCH, 0, 1));
            LinearLayout r = row(col);
            button(r, "Cancel", () -> page(open));
            button(r, "Whole photo", () -> cut(x, new float[] {0, 0, 1, 0, 1, 1, 0, 1}));
            r.addView(Ui.button(this, "Done", true, v -> cut(x, edges.corners())), Ui.margins(this, 0, Ui.WRAP, 1, 3, 0, 3, 0));
        });
    }

    private void cut(Page x, float[] q) {
        x.q = q;
        again(one(x));
        page(open);
    }

    // ---------------- saving ----------------

    private void save(boolean pdf) {
        if (pages.isEmpty() && waiting == 0) { Ui.toast(this, "There are no pages yet"); return; }
        withStorage(() -> Ui.work(this, "Finishing the last pages", p -> {
            while (waiting > 0) { // counted down on the main thread
                p.check();
                Thread.sleep(80);
            }
            return true;
        }, ok -> {
            if (pages.isEmpty()) { Ui.toast(this, "There are no pages to save"); return; }
            List<File> all = new ArrayList<>();
            for (Page x : pages) all.add(x.done);
            String name = "Scan " + stamp();
            Ui.work(this, "Saving", p -> {
                List<Store.Saved> out = new ArrayList<>();
                if (pdf) {
                    File f = Store.temp(this, "scan.pdf");
                    try (RasterPdfWriter w = new RasterPdfWriter(f)) {
                        for (File j : all) {
                            p.set("Page " + (w.pageCount() + 1) + " of " + all.size());
                            byte[] d = read(j);
                            BitmapFactory.Options o = new BitmapFactory.Options();
                            o.inJustDecodeBounds = true;
                            BitmapFactory.decodeByteArray(d, 0, d.length, o);
                            double s = 842.0 / Math.max(o.outWidth, o.outHeight); // as tall as A4
                            w.addPage(d, o.outWidth * s, o.outHeight * s, 0, 0, o.outWidth * s, o.outHeight * s);
                        }
                    }
                    if (!Jobs.verify(f, null, all.size())) throw new IOException("Couldn't build the PDF. Is the phone storage full?");
                    out.add(Store.save(this, f, name + ".pdf", "application/pdf"));
                } else for (int k = 0; k < all.size(); k++) {
                    p.set("Photo " + (k + 1) + " of " + all.size());
                    File f = Store.temp(this, "scan.jpg");
                    try (OutputStream o = new FileOutputStream(f)) { o.write(read(all.get(k))); }
                    out.add(Store.save(this, f, name + " " + (k + 1) + ".jpg", "image/jpeg"));
                }
                return out;
            }, s -> {
                unsaved = false;
                showSaved(s, null);
            });
        }));
    }

    private static byte[] read(File f) throws IOException {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream((int) f.length() + 1);
        try (InputStream in = new FileInputStream(f)) { Store.copy(in, o); }
        return o.toByteArray();
    }

    // ---------------- leaving and coming back ----------------

    @Override public void onBackPressed() {
        if (screen == EDGES) { page(open); return; }
        if (screen == PAGE || screen == CAMERA && (!pages.isEmpty() || waiting > 0)) { review(); return; }
        if (!unsaved) { super.onBackPressed(); return; }
        new AlertDialog.Builder(this).setTitle("Leave without saving?").setMessage("The scanned pages will be lost.")
                .setPositiveButton("Leave", (d, w) -> finish()).setNegativeButton("Stay", null).show();
    }

    /** Android may close the app behind another one, above all next to a camera: the pages are found again from here. */
    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        JSONArray l = new JSONArray();
        try {
            for (Page p : pages) {
                JSONArray q = new JSONArray();
                for (float f : p.q) q.put(f);
                l.put(new JSONObject().put("photo", p.photo.getPath()).put("done", p.done.getPath()).put("turn", p.turn).put("rotate", p.rotate).put("look", p.look).put("fold", p.fold).put("q", q));
            }
        } catch (JSONException e) { /* plain numbers and names can't fail */ }
        b.putString("pages", l.toString());
        b.putBoolean("book", book);
        b.putBoolean("unsaved", unsaved);
        b.putBoolean("asked", asked);
    }

    private void restore(Bundle b) {
        book = b.getBoolean("book");
        asked = b.getBoolean("asked");
        try {
            JSONArray l = new JSONArray(b.getString("pages", "[]"));
            for (int i = 0; i < l.length(); i++) {
                JSONObject o = l.getJSONObject(i);
                Page p = new Page();
                p.photo = new File(o.getString("photo"));
                p.done = new File(o.getString("done"));
                if (!p.photo.exists() || !p.done.exists()) continue;
                p.turn = o.getInt("turn");
                p.rotate = o.getInt("rotate");
                p.look = o.getInt("look");
                p.fold = o.getInt("fold");
                p.q = new float[8];
                for (int k = 0; k < 8; k++) p.q[k] = (float) o.getJSONArray("q").getDouble(k);
                p.thumb = Images.thumb(p.done, 200);
                own(p.photo);
                own(p.done);
                pages.add(p);
            }
        } catch (JSONException e) { /* start empty */ }
        unsaved = b.getBoolean("unsaved") && !pages.isEmpty();
    }

    @Override protected void onDestroy() {
        stopCamera();
        cleaner.shutdownNow();
        looker.shutdownNow();
        super.onDestroy();
    }
}
