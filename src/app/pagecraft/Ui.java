package app.pagecraft;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.animation.DecelerateInterpolator;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.pagecraft.pdf.PasswordException;

/** Colours, small view builders, and running slow work with a progress dialog. */
final class Ui {
    private Ui() {}

    // Set by applyTheme() before any screen builds its views.
    static int BG = 0xFFF4F6FA, CARD = 0xFFFFFFFF, PRIMARY = 0xFF3D5AFE, PRIMARY_SOFT = 0xFFE8EDFF,
            TEXT = 0xFF1B1F2A, MUTED = 0xFF6B7280, LINE = 0xFFE3E7EF, DANGER = 0xFFD32F2F, RIPPLE = 0x22000000;
    /** Always white: behind PDF pages, photos and signatures, which are drawn for paper. */
    static final int PAPER = 0xFFFFFFFF;
    static boolean dark;

    /** Whether the screens should be dark right now (setting, or the phone's own mode). */
    static boolean wantsDark(Context c) {
        int t = Prefs.theme(c);
        if (t == Prefs.THEME_DARK) return true;
        if (t == Prefs.THEME_LIGHT) return false;
        int night = c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return night == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    /** Picks the light or dark colours and window theme. Call before super.onCreate(). */
    static void applyTheme(Activity a) {
        palette(wantsDark(a));
        a.setTheme(dark ? R.style.AppThemeDark : R.style.AppTheme);
    }

    /** Sets the shared colours (several screens share them, so each sets its own on resume). */
    static void palette(boolean isDark) {
        dark = isDark;
        if (dark) {
            BG = 0xFF121418; CARD = 0xFF1D2028; PRIMARY = 0xFF5B78FF; PRIMARY_SOFT = 0xFF252D4A;
            TEXT = 0xFFE9ECF2; MUTED = 0xFF9BA3B1; LINE = 0xFF30353F; DANGER = 0xFFFF6B6B; RIPPLE = 0x33FFFFFF;
        } else {
            BG = 0xFFF4F6FA; CARD = 0xFFFFFFFF; PRIMARY = 0xFF3D5AFE; PRIMARY_SOFT = 0xFFE8EDFF;
            TEXT = 0xFF1B1F2A; MUTED = 0xFF6B7280; LINE = 0xFFE3E7EF; DANGER = 0xFFD32F2F; RIPPLE = 0x22000000;
        }
    }

    /** Status and navigation bars in the page colour, with icons that stay visible. */
    @SuppressWarnings("deprecation")
    static void bars(Activity a) {
        android.view.Window w = a.getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);
        View d = w.getDecorView();
        int f = d.getSystemUiVisibility();
        int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        d.setSystemUiVisibility(dark ? (f & ~light) : (f | light));
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            // recreate() keeps the old icon colour, so set it again once the new screen is attached
            boolean isDark = dark;
            d.post(() -> {
                int m = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                android.view.WindowInsetsController c = d.getWindowInsetsController();
                if (c != null) c.setSystemBarsAppearance(isDark ? 0 : m, m);
            });
        }
    }

    /** One worker thread for all PDF work: Android's PDF renderer must not be used from two threads. */
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    static final Handler MAIN = new Handler(Looper.getMainLooper());

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    static GradientDrawable round(Context c, int fill, float radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radius));
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        return g;
    }

    /** A tappable surface: ripple, plus a sheet of "glass" and a slight press-down while touched. */
    static View clickable(View v, int fill, float radius, int stroke) {
        Context c = v.getContext();
        boolean motion = ValueAnimator.areAnimatorsEnabled(); // off when the phone's "remove animations" is on
        StateListDrawable glass = new StateListDrawable();
        glass.addState(new int[] {android.R.attr.state_pressed, android.R.attr.state_enabled}, sheen(c, fill, radius));
        glass.addState(new int[0], new ColorDrawable(0));
        if (motion) glass.setExitFadeDuration(220);
        Drawable content = new LayerDrawable(new Drawable[] {round(c, fill, radius, stroke), glass});
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE), content, null));
        v.setStateListAnimator(motion ? pressDown() : null);
        v.setClickable(true);
        return v;
    }

    /** See-through highlight: brightest at the top, with a thin bright rim. Tinted blue on white, where white wouldn't show. */
    private static GradientDrawable sheen(Context c, int fill, float radius) {
        boolean pale = Color.red(fill) + Color.green(fill) + Color.blue(fill) > 600;
        int[] colors = pale ? new int[] {0x083D5AFE, 0x1F3D5AFE, 0x333D5AFE} : new int[] {0x59FFFFFF, 0x0DFFFFFF, 0x26FFFFFF};
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors);
        g.setCornerRadius(dp(c, radius));
        g.setStroke(dp(c, 1.5f), pale ? 0x663D5AFE : 0x99FFFFFF);
        return g;
    }

    private static StateListAnimator pressDown() {
        StateListAnimator a = new StateListAnimator();
        a.addState(new int[] {android.R.attr.state_pressed, android.R.attr.state_enabled}, scale(0.96f, 90));
        a.addState(new int[0], scale(1f, 220));
        return a;
    }

    private static ObjectAnimator scale(float to, int ms) {
        ObjectAnimator o = ObjectAnimator.ofPropertyValuesHolder((Object) null,
                PropertyValuesHolder.ofFloat(View.SCALE_X, to), PropertyValuesHolder.ofFloat(View.SCALE_Y, to));
        o.setDuration(ms);
        o.setInterpolator(new DecelerateInterpolator());
        return o;
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static Button button(Context c, String label, boolean primary, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? 0xFFFFFFFF : PRIMARY);
        clickable(b, primary ? PRIMARY : CARD, 14, primary ? 0 : PRIMARY);
        b.setMinHeight(dp(c, 52));
        b.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        b.setOnClickListener(l);
        return b;
    }

    static LinearLayout box(Context c, boolean vertical) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        return l;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = box(c, true);
        l.setBackground(round(c, CARD, 16, LINE));
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        return l;
    }

    static LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    static LinearLayout.LayoutParams margins(Context c, int w, int h, float weight, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        return p;
    }

    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    /** Top bar with a back arrow and a title. */
    static LinearLayout header(Activity a, String title) {
        LinearLayout bar = box(a, false);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(a, 4), dp(a, 8), dp(a, 16), dp(a, 8));
        TextView back = text(a, "←", 24, TEXT, false);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Back");
        clickable(back, BG, 24, 0);
        back.setOnClickListener(v -> a.onBackPressed());
        bar.addView(back, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48)));
        TextView t = text(a, title, 21, TEXT, true);
        t.setPadding(dp(a, 6), 0, 0, 0);
        bar.addView(t);
        return bar;
    }

    /** Two or three choices side by side; returns the views so callers can read the selection. */
    static TextView[] segmented(Context c, LinearLayout into, String[] labels, int selected, java.util.function.IntConsumer onPick) {
        LinearLayout row = box(c, false);
        TextView[] out = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            TextView t = text(c, labels[i], 15, TEXT, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(c, 8), dp(c, 12), dp(c, 8), dp(c, 12));
            out[i] = t;
            final int k = i;
            t.setOnClickListener(v -> {
                for (int j = 0; j < out.length; j++) style(out[j], j == k);
                onPick.accept(k);
            });
            style(t, i == selected);
            row.addView(t, margins(c, 0, WRAP, 1, i == 0 ? 0 : 4, 0, i == labels.length - 1 ? 0 : 4, 0));
        }
        into.addView(row, lp(MATCH, WRAP, 0));
        return out;
    }

    private static void style(TextView t, boolean on) {
        clickable(t, on ? PRIMARY : CARD, 12, on ? 0 : LINE);
        t.setTextColor(on ? 0xFFFFFFFF : TEXT);
    }

    static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_LONG).show(); }

    static void alert(Activity a, String title, String msg) {
        if (a.isFinishing() || a.isDestroyed()) return;
        new AlertDialog.Builder(a).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show();
    }

    static EditText passwordField(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    static CheckBox showPassword(Context c, EditText... fields) {
        CheckBox cb = new CheckBox(c);
        cb.setText("Show password");
        cb.setOnCheckedChangeListener((v, on) -> {
            for (EditText e : fields) {
                int sel = e.getSelectionEnd();
                e.setInputType(InputType.TYPE_CLASS_TEXT | (on ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                e.setSelection(Math.max(0, sel));
            }
        });
        return cb;
    }

    // ---------------- slow work ----------------

    static final class Cancelled extends RuntimeException {
        Cancelled() { super("Cancelled"); }
    }

    /** Lets slow work report progress and notice the Cancel button. */
    static final class Progress {
        volatile boolean cancelled;
        private TextView label;

        void set(String s) {
            check();
            TextView l = label;
            if (l != null) MAIN.post(() -> l.setText(s));
        }

        void check() { if (cancelled) throw new Cancelled(); }
    }

    interface Job<T> { T run(Progress p) throws Exception; }

    interface Done<T> { void ok(T t); }

    /** Runs job on the worker thread with a progress dialog, then done on the main thread. */
    static <T> void work(Activity a, String title, Job<T> job, Done<T> done) {
        work(a, title, job, done, null);
    }

    static <T> void work(Activity a, String title, Job<T> job, Done<T> done, Runnable failed) {
        Progress p = new Progress();
        LinearLayout box = box(a, false);
        box.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(a, 22);
        box.setPadding(pad, pad, pad, pad / 2);
        box.addView(new ProgressBar(a), new LinearLayout.LayoutParams(dp(a, 40), dp(a, 40)));
        TextView label = text(a, "Please wait…", 15, TEXT, false);
        label.setPadding(dp(a, 16), 0, 0, 0);
        box.addView(label, lp(0, WRAP, 1));
        p.label = label;
        AlertDialog dlg = new AlertDialog.Builder(a).setTitle(title).setView(box).setCancelable(false)
                .setNegativeButton("Cancel", (d, w) -> p.cancelled = true).create();
        dlg.show();
        WORKER.execute(() -> {
            T result = null;
            Throwable err = null;
            try {
                result = job.run(p);
            } catch (Throwable t) {
                err = t;
            }
            final T r = result;
            final Throwable e = err;
            MAIN.post(() -> {
                if (a.isDestroyed()) return;
                try { dlg.dismiss(); } catch (RuntimeException ignored) { /* window already gone */ }
                if (e == null && !p.cancelled) done.ok(r);
                else {
                    if (e != null && !(e instanceof Cancelled) && !p.cancelled) alert(a, "Something went wrong", friendly(e));
                    if (failed != null) failed.run();
                }
            });
        });
    }

    /** Plain-language text for an error. */
    static String friendly(Throwable e) {
        if (e instanceof OutOfMemoryError) return "This file is too big for this phone's memory. Try a smaller file or fewer pages.";
        if (e instanceof PasswordException) return "This PDF is locked with a password.";
        if (e instanceof FileNotFoundException) return "The file couldn't be opened. It may have been moved or deleted.";
        if (e instanceof SecurityException) return "This PDF is locked or protected and can't be opened.";
        String m = e.getMessage();
        if (e instanceof IOException && m != null && !m.isEmpty() && Character.isUpperCase(m.charAt(0)) && !m.contains("Exception"))
            return m;
        if (e.getCause() != null && e.getCause() != e) {
            String inner = friendly(e.getCause());
            if (!inner.startsWith("Something")) return inner;
        }
        return "Something unexpected happened" + (m != null ? " (" + m + ")" : "") + ". The file may be damaged.";
    }
}
