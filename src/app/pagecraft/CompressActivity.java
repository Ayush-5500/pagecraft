package app.pagecraft;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import app.pagecraft.pdf.Tools;

/** Makes a PDF smaller and shows how small before doing it. */
public final class CompressActivity extends BaseActivity {
    private static final String[] NAMES = {"Tidy", "Small", "Medium", "Strong"};
    private static final String[] DESC = {"Keeps text sharp and selectable", "Light squeeze, looks almost the same", "Good balance for sharing", "Smallest file, lower quality"};
    // level 0 (Tidy) rewrites the file without re-drawing pages; the others re-draw pages as pictures
    static final float[] DPI = {0, 150, 110, 75};
    static final int[] QUALITY = {0, 75, 60, 40};
    private static final int LIMIT = 4;
    /** At or below this many pages, all three levels are made for real so the sizes are exact. */
    private static final int EXACT_PAGES = 15;

    private Item item;
    private File drawn; // what the phone draws from: form values and notes made part of the pages
    private LinearLayout body;
    private final long[] sizes = new long[4];
    private final File[] ready = new File[4];
    private boolean exact;
    private int choice = -1; // 0..3 levels, LIMIT = size limit
    private final List<View> choiceViews = new ArrayList<>();
    private EditText limit;
    private boolean limitMb;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, "Compress PDF"));
        ScrollView sv = new ScrollView(this);
        body = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        body.setPadding(p, 0, p, p);
        sv.addView(body);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));
        setContentView(col);
        showEmpty();
        List<Item> given = Item.get(getIntent());
        if (given != null && !given.isEmpty()) start(given.get(0));
        else pickOnePdf(this::start);
    }

    private void showEmpty() {
        body.removeAllViews();
        body.addView(Ui.button(this, "Choose a PDF", true, v -> pickOnePdf(this::start)), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 24, 0, 0));
    }

    private void start(Item it) {
        item = it;
        for (int k = 0; k < 4; k++) {
            if (ready[k] != null) ready[k].delete();
            ready[k] = null;
        }
        int pages = it.pages;
        exact = pages <= EXACT_PAGES;
        Ui.work(this, "Working out sizes", p -> {
            drawn = Jobs.shown(this, it.file);
            if (drawn != it.file) own(drawn);
            for (int k = 0; k < 4; k++) {
                p.set((exact || k == 0 ? "Trying " : "Estimating ") + NAMES[k].toLowerCase() + "…");
                if (k == 0) {
                    File f = Store.temp(this, "tidy.pdf");
                    sizes[0] = Jobs.tidy(it.file, f, it.pages);
                    if (sizes[0] < it.file.length() * 0.97) ready[0] = f; else f.delete(); // not offered, so free the space now
                } else if (exact) {
                    File f = Store.temp(this, "level" + k + ".pdf");
                    sizes[k] = Jobs.rasterize(drawn, f, DPI[k], QUALITY[k], null);
                    ready[k] = f;
                } else {
                    sizes[k] = Jobs.estimate(drawn, DPI[k], QUALITY[k], 5, p);
                }
            }
            return true;
        }, ok -> showChoices(), this::showEmpty);
    }

    private void showChoices() {
        body.removeAllViews();
        choiceViews.clear();
        long orig = item.file.length();
        LinearLayout info = Ui.card(this);
        info.addView(Ui.text(this, item.name, 16, Ui.TEXT, true));
        info.addView(Ui.text(this, item.pages + " page" + (item.pages == 1 ? "" : "s") + " · now " + Tools.size(orig), 14, Ui.MUTED, false));
        body.addView(info, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 0, 0, 12));
        body.addView(Ui.text(this, "Choose how much to compress:", 15, Ui.TEXT, true));
        int firstGood = -1;
        for (int k = 0; k < 4; k++) {
            boolean smaller = sizes[k] < orig * 0.97;
            if (smaller && firstGood < 0) firstGood = k;
            String line = smaller
                    ? Tools.size(orig) + "  →  " + (exact || k == 0 ? "" : "about ") + Tools.size(sizes[k]) + "   (" + Math.round(100 - 100.0 * sizes[k] / orig) + "% smaller)"
                    : "Won't get smaller than it is now";
            body.addView(option(k, NAMES[k] + " — " + DESC[k], line, smaller), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
        }
        LinearLayout lim = option(LIMIT, "Under a size limit", "For upload limits, like \"under 200 KB\"", true);
        LinearLayout row = Ui.box(this, false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), 0, 0);
        limit = new EditText(this);
        limit.setHint("e.g. 500");
        limit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        limit.setOnFocusChangeListener((v, f) -> { if (f) choose(LIMIT); });
        row.addView(limit, Ui.lp(0, Ui.WRAP, 1));
        LinearLayout unit = Ui.box(this, false);
        Ui.segmented(this, unit, new String[]{"KB", "MB"}, 0, k -> { limitMb = k == 1; choose(LIMIT); });
        row.addView(unit, Ui.margins(this, Ui.dp(this, 130), Ui.WRAP, 0, 8, 0, 0, 0));
        lim.addView(row);
        body.addView(lim, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));

        TextView note = Ui.text(this, "Small, Medium and Strong save pages as pictures, so text can't be selected or searched afterwards. Tidy keeps the text. Your original changes only if you choose Replace when saving.", 13, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        body.addView(note);
        body.addView(Ui.button(this, "Compress", true, v -> go()), Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        body.addView(Ui.button(this, "Choose another PDF", false, v -> pickOnePdf(this::start)), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
        int pref = Prefs.compressLevel(this); // the level picked in Settings, if it makes the file smaller
        choose(sizes[pref] < orig * 0.97 ? pref : sizes[2] < orig * 0.97 ? 2 : firstGood >= 0 ? firstGood : LIMIT);
    }

    private LinearLayout option(int k, String title, String line, boolean enabled) {
        LinearLayout c = Ui.box(this, true);
        int p = Ui.dp(this, 14);
        c.setPadding(p, p, p, p);
        c.addView(Ui.text(this, title, 16, enabled ? Ui.TEXT : Ui.MUTED, true));
        c.addView(Ui.text(this, line, 14, enabled ? Ui.PRIMARY : Ui.MUTED, enabled));
        c.setTag(enabled);
        if (enabled) c.setOnClickListener(v -> choose(k));
        while (choiceViews.size() <= k) choiceViews.add(null);
        choiceViews.set(k, c);
        return c;
    }

    private void choose(int k) {
        choice = k;
        for (int i = 0; i < choiceViews.size(); i++) {
            View v = choiceViews.get(i);
            if (v == null) continue;
            boolean on = i == k, enabled = (Boolean) v.getTag();
            v.setBackground(Ui.round(this, on ? Ui.PRIMARY_SOFT : enabled ? Ui.CARD : Ui.BG, 14, on ? Ui.PRIMARY : Ui.LINE));
        }
    }

    private void go() {
        long orig = item.file.length();
        String outName = item.baseName() + " (compressed).pdf";
        if (choice >= 0 && choice < LIMIT) {
            int k = choice;
            withStorage(() -> askHow(item, original -> Ui.work(this, "Compressing", p -> {
                File f = ready[k];
                if (f == null || !f.exists()) {
                    f = Store.temp(this, "small.pdf");
                    if (k == 0) Jobs.tidy(item.file, f, item.pages);
                    else Jobs.rasterize(drawn, f, DPI[k], QUALITY[k], p);
                }
                ready[k] = null;
                if (f.length() >= orig) throw new java.io.IOException("This PDF didn't get any smaller, so nothing was saved. It's already compact.");
                p.set("Saving…");
                return Store.save(this, f, outName, "application/pdf", original);
            }, s -> done(s, orig))));
            return;
        }
        double v;
        try {
            v = Double.parseDouble(limit.getText().toString().trim());
        } catch (NumberFormatException e) {
            limit.setError("Type a number");
            limit.requestFocus();
            return;
        }
        long target = (long) (v * (limitMb ? 1048576 : 1024));
        if (target < 10 * 1024) { limit.setError("Too small. Try at least 10 KB"); return; }
        if (orig <= target) {
            Ui.alert(this, "Already small enough", "This PDF is " + Tools.size(orig) + ", which is already under " + Tools.size(target) + ".");
            return;
        }
        withStorage(() -> askHow(item, original -> Ui.work(this, "Compressing", p -> fitUnder(target, p), f -> {
            if (f.length() <= target) {
                saveFitted(f, outName, orig, original);
                return;
            }
            new AlertDialog.Builder(this).setTitle("Couldn't get that small")
                    .setMessage("The smallest this PDF can get is " + Tools.size(f.length()) + ". Save that anyway?")
                    .setPositiveButton("Save it", (d, w) -> saveFitted(f, outName, orig, original))
                    .setNegativeButton("Cancel", null).show();
        })));
    }

    /** Finds the best quality whose size is under the limit. Returns the closest result. */
    private File fitUnder(long target, Ui.Progress p) throws Exception {
        if (sizes[0] <= target) { // the text-keeping version is already small enough
            File tidy = Store.temp(this, "fit.pdf");
            if (Jobs.tidy(item.file, tidy, item.pages) <= target) return tidy;
        }
        // t = 1 is high quality, t = 0 is the smallest we allow
        double lo = 0, hi = 1, best = -1;
        for (int i = 0; i < 6; i++) {
            double t = (lo + hi) / 2;
            p.set("Searching for the right size (" + (i + 1) + " of 6)…");
            long est = Jobs.estimate(drawn, dpi(t), quality(t), 4, p);
            if (est <= target * 0.9) { best = t; lo = t; } else hi = t;
        }
        double t = best < 0 ? 0 : best;
        File f = null;
        for (int tries = 0; tries < 5; tries++) {
            p.set("Compressing (try " + (tries + 1) + ")…");
            File out = Store.temp(this, "fit.pdf");
            Jobs.rasterize(drawn, out, dpi(t), quality(t), p);
            if (f != null) f.delete();
            f = out;
            if (f.length() <= target || t <= 0) break;
            t = Math.max(0, t - 0.2);
        }
        return f;
    }

    private static float dpi(double t) { return (float) (45 + t * 115); }

    private static int quality(double t) { return (int) Math.round(25 + t * 55); }

    private void saveFitted(File f, String outName, long orig, File original) {
        Ui.work(this, "Saving", p -> Store.save(this, f, outName, "application/pdf", original), s -> done(s, orig));
    }

    private void done(Store.Saved s, long orig) {
        List<Store.Saved> l = new ArrayList<>();
        l.add(s);
        showSaved(l, "Was " + Tools.size(orig) + ", now " + Tools.size(s.size) + " (" + Math.round(100 - 100.0 * s.size / orig) + "% smaller).");
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        for (File f : ready) if (f != null) f.delete();
    }
}
