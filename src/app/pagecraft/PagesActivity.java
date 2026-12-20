package app.pagecraft;

import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.text.InputType;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.pagecraft.pdf.PdfOps;
import app.pagecraft.pdf.Tools;

/** Page grid for three tools: organise (rotate/delete/reorder), split/extract, and PDF to JPEG. */
public final class PagesActivity extends BaseActivity {
    /** One page in the grid. */
    private static final class P {
        final int src;
        int rot;
        boolean sel;
        P(int src) { this.src = src; }
    }

    private String mode;
    private Item item;
    private PdfRenderer renderer;
    private final List<P> pages = new ArrayList<>();
    private final LruCache<Integer, Bitmap> thumbs = new LruCache<Integer, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(Integer k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<Integer> loading = new HashSet<>();
    private LinearLayout root;
    private GridView grid;
    private BaseAdapter adapter;
    private TextView status;
    private int splitMode; // 0 pick pages, 1 every page, 2 ranges
    private EditText ranges;
    private boolean highQuality;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        mode = getIntent().getStringExtra("mode");
        if (mode == null) mode = "organise";
        root = Ui.box(this, true);
        root.setBackgroundColor(Ui.BG);
        setContentView(root);
        showEmpty();
        List<Item> given = Item.get(getIntent());
        if (given != null && !given.isEmpty()) open(given.get(0));
        else pickOnePdf(this::open);
    }

    private String title() {
        return mode.equals("split") ? "Split / extract" : mode.equals("jpg") ? "PDF to JPEG" : "Organise pages";
    }

    private void showEmpty() {
        root.removeAllViews();
        root.addView(Ui.header(this, title()));
        LinearLayout pad = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        pad.setPadding(p, Ui.dp(this, 24), p, p);
        pad.addView(Ui.button(this, "Choose a PDF", true, v -> pickOnePdf(this::open)), Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        root.addView(pad);
    }

    private void open(Item it) {
        Ui.work(this, "Opening", p -> {
            closeRenderer();
            renderer = Jobs.renderer(it.file);
            return renderer.getPageCount();
        }, n -> {
            item = it;
            pages.clear();
            thumbs.evictAll();
            loading.clear();
            for (int i = 0; i < n; i++) {
                P pg = new P(i);
                pg.sel = mode.equals("jpg");
                pages.add(pg);
            }
            build();
        });
    }

    private void build() {
        root.removeAllViews();
        root.addView(Ui.header(this, title()));
        int p = Ui.dp(this, 16);
        LinearLayout top = Ui.box(this, true);
        top.setPadding(p, 0, p, Ui.dp(this, 4));
        root.addView(top);
        status = Ui.text(this, "", 14, Ui.MUTED, false);

        if (mode.equals("organise")) {
            LinearLayout row1 = Ui.box(this, false), row2 = Ui.box(this, false);
            row1.addView(chip("Select all", this::toggleAll), cellLp());
            row1.addView(chip("⟲ Left", () -> rotate(-90)), cellLp());
            row1.addView(chip("⟳ Right", () -> rotate(90)), cellLp());
            row2.addView(chip("◀ Earlier", () -> move(-1)), cellLp());
            row2.addView(chip("Later ▶", () -> move(1)), cellLp());
            row2.addView(chip("🗑 Delete", this::delete), cellLp());
            top.addView(row1);
            top.addView(row2);
        } else if (mode.equals("split")) {
            LinearLayout seg = Ui.box(this, false);
            top.addView(seg);
            Ui.segmented(this, seg, new String[]{"Pick pages", "Every page", "By ranges"}, splitMode, k -> {
                splitMode = k;
                ranges.setVisibility(k == 2 ? View.VISIBLE : View.GONE);
                updateStatus();
            });
            ranges = new EditText(this);
            ranges.setHint("Ranges, e.g. 1-3, 4-8, 9-");
            ranges.setSingleLine(true);
            ranges.setInputType(InputType.TYPE_CLASS_TEXT);
            ranges.setVisibility(splitMode == 2 ? View.VISIBLE : View.GONE);
            top.addView(ranges);
        } else {
            LinearLayout seg = Ui.box(this, false);
            top.addView(seg);
            Ui.segmented(this, seg, new String[]{"Normal quality", "High quality"}, highQuality ? 1 : 0, k -> highQuality = k == 1);
            LinearLayout tools = Ui.box(this, false);
            tools.addView(chip("Select all / none", this::toggleAll));
            top.addView(tools);
        }
        status.setPadding(0, Ui.dp(this, 6), 0, 0);
        top.addView(status);

        grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setVerticalSpacing(Ui.dp(this, 8));
        grid.setHorizontalSpacing(Ui.dp(this, 8));
        grid.setPadding(p, Ui.dp(this, 6), p, Ui.dp(this, 6));
        grid.setClipToPadding(false);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return pages.size(); }
            @Override public Object getItem(int i) { return pages.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View cv, ViewGroup parent) { return cell(i, cv); }
        };
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, v, i, id) -> {
            if (mode.equals("split") && splitMode != 0) return;
            pages.get(i).sel = !pages.get(i).sel;
            adapter.notifyDataSetChanged();
            updateStatus();
        });
        root.addView(grid, Ui.lp(Ui.MATCH, 0, 1));

        LinearLayout bar = Ui.box(this, false);
        bar.setPadding(p, Ui.dp(this, 8), p, p);
        String label = mode.equals("jpg") ? "Save pictures" : mode.equals("split") ? "Save" : "Save PDF";
        bar.addView(Ui.button(this, label, true, v -> save()), Ui.lp(Ui.MATCH, Ui.WRAP, 1));
        root.addView(bar);
        updateStatus();
    }

    private LinearLayout.LayoutParams cellLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        lp.setMargins(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
        return lp;
    }

    private TextView chip(String s, Runnable r) {
        TextView t = Ui.text(this, s, 14, Ui.PRIMARY, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        Ui.clickable(t, Ui.PRIMARY_SOFT, 18, 0);
        t.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        lp.setMargins(0, Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        t.setLayoutParams(lp);
        return t;
    }

    private View cell(int i, View cv) {
        FrameLayout f;
        ImageView iv;
        TextView num, check;
        if (cv instanceof FrameLayout) {
            f = (FrameLayout) cv;
            iv = (ImageView) f.getChildAt(0);
            num = (TextView) f.getChildAt(1);
            check = (TextView) f.getChildAt(2);
        } else {
            f = new FrameLayout(this);
            int pad = Ui.dp(this, 6);
            f.setPadding(pad, pad, pad, pad);
            iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            f.addView(iv, new FrameLayout.LayoutParams(Ui.MATCH, Ui.dp(this, 150)));
            num = Ui.text(this, "", 13, 0xFFFFFFFF, true);
            num.setPadding(Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2));
            num.setBackground(Ui.round(this, 0xCC1B1F2A, 10, 0));
            f.addView(num, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM | Gravity.START));
            check = Ui.text(this, "✓", 15, 0xFFFFFFFF, true);
            check.setGravity(Gravity.CENTER);
            check.setBackground(Ui.round(this, Ui.PRIMARY, 13, 0));
            f.addView(check, new FrameLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26), Gravity.TOP | Gravity.END));
        }
        P pg = pages.get(i);
        boolean showSel = pg.sel && !(mode.equals("split") && splitMode != 0);
        f.setBackground(Ui.round(this, showSel ? Ui.PRIMARY_SOFT : Ui.CARD, 12, showSel ? Ui.PRIMARY : Ui.LINE));
        check.setVisibility(showSel ? View.VISIBLE : View.GONE);
        num.setText(mode.equals("organise") && pg.src != i ? (i + 1) + " (was " + (pg.src + 1) + ")" : String.valueOf(i + 1));
        iv.setRotation(pg.rot);
        Bitmap t = thumbs.get(pg.src);
        iv.setImageBitmap(t);
        if (t == null) loadThumb(pg.src);
        iv.setScaleX(pg.rot % 180 != 0 ? 0.7f : 1f);
        iv.setScaleY(pg.rot % 180 != 0 ? 0.7f : 1f);
        return f;
    }

    private void loadThumb(int src) {
        if (!loading.add(src)) return;
        Ui.WORKER.execute(() -> {
            Bitmap b = null;
            try { if (renderer != null) b = Jobs.render(renderer, src, Ui.dp(this, 140), 0); } catch (RuntimeException | OutOfMemoryError e) { /* blank */ }
            Bitmap fb = b;
            Ui.MAIN.post(() -> {
                loading.remove(src);
                if (fb != null && !isDestroyed()) {
                    thumbs.put(src, fb);
                    adapter.notifyDataSetChanged();
                }
            });
        });
    }

    private int selected() {
        int n = 0;
        for (P p : pages) if (p.sel) n++;
        return n;
    }

    private void updateStatus() {
        int n = selected();
        if (mode.equals("organise"))
            status.setText(n == 0 ? "Tap pages to select them, then use the buttons above." : n + " selected");
        else if (mode.equals("jpg"))
            status.setText(n + " of " + pages.size() + " pages selected. Tap a page to add or remove it.");
        else if (splitMode == 0)
            status.setText(n == 0 ? "Tap the pages you want in the new PDF." : n + " page" + (n == 1 ? "" : "s") + " will go into one new PDF");
        else if (splitMode == 1)
            status.setText("Each of the " + pages.size() + " pages becomes its own PDF.");
        else
            status.setText("Each range becomes its own PDF. \"9-\" means page 9 to the end.");
    }

    private void toggleAll() {
        boolean all = selected() == pages.size();
        for (P p : pages) p.sel = !all;
        adapter.notifyDataSetChanged();
        updateStatus();
    }

    private void rotate(int d) {
        if (selected() == 0) { Ui.toast(this, "Tap pages to select them first"); return; }
        for (P p : pages) if (p.sel) p.rot = ((p.rot + d) % 360 + 360) % 360;
        adapter.notifyDataSetChanged();
    }

    private void move(int d) {
        if (selected() == 0) { Ui.toast(this, "Tap pages to select them first"); return; }
        if (d < 0) {
            for (int i = 1; i < pages.size(); i++)
                if (pages.get(i).sel && !pages.get(i - 1).sel) pages.add(i - 1, pages.remove(i));
        } else {
            for (int i = pages.size() - 2; i >= 0; i--)
                if (pages.get(i).sel && !pages.get(i + 1).sel) pages.add(i + 1, pages.remove(i));
        }
        adapter.notifyDataSetChanged();
    }

    private void delete() {
        int n = selected();
        if (n == 0) { Ui.toast(this, "Tap pages to select them first"); return; }
        if (n == pages.size()) { Ui.toast(this, "Keep at least one page"); return; }
        pages.removeIf(p -> p.sel);
        adapter.notifyDataSetChanged();
        updateStatus();
    }

    // ---------------- saving ----------------

    private void save() {
        String base = item.baseName();
        if (mode.equals("jpg")) {
            List<Integer> sel = new ArrayList<>();
            for (P p : pages) if (p.sel) sel.add(p.src);
            if (sel.isEmpty()) { Ui.toast(this, "Select at least one page"); return; }
            float dpi = highQuality ? 250 : 150;
            withStorage(() -> Ui.work(this, "Saving pictures", p -> {
                List<File> files = Jobs.toJpegs(this, Jobs.shown(this, item.file), sel, dpi, p);
                List<Store.Saved> out = new ArrayList<>();
                for (int k = 0; k < files.size(); k++) {
                    p.set("Saving " + (k + 1) + " of " + files.size());
                    out.add(Store.save(this, files.get(k), base + " - page " + (sel.get(k) + 1) + ".jpg", "image/jpeg"));
                }
                return out;
            }, out -> showSaved(out, null)));
            return;
        }
        // each output: list of {page, rotation}
        List<List<int[]>> outs = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (mode.equals("organise")) {
            List<int[]> l = new ArrayList<>();
            for (P p : pages) l.add(new int[]{p.src, p.rot});
            outs.add(l);
            names.add(base + " (edited).pdf");
        } else if (splitMode == 0) {
            List<int[]> l = new ArrayList<>();
            StringBuilder which = new StringBuilder();
            for (P p : pages) if (p.sel) {
                l.add(new int[]{p.src, 0});
                if (which.length() < 40) which.append(which.length() == 0 ? "" : ",").append(p.src + 1);
            }
            if (l.isEmpty()) { Ui.toast(this, "Tap the pages you want first"); return; }
            outs.add(l);
            names.add(base + (l.size() > 1 ? " (pages " : " (page ") + which + ").pdf");
        } else if (splitMode == 1) {
            for (P p : pages) {
                List<int[]> l = new ArrayList<>();
                l.add(new int[]{p.src, 0});
                outs.add(l);
                names.add(base + " - page " + (p.src + 1) + ".pdf");
            }
        } else {
            List<int[]> rs;
            try {
                rs = Tools.ranges(ranges.getText().toString(), pages.size());
            } catch (IllegalArgumentException e) {
                ranges.setError(e.getMessage());
                ranges.requestFocus();
                return;
            }
            for (int[] r : rs) {
                List<int[]> l = new ArrayList<>();
                for (int i = r[0]; i <= r[1]; i++) l.add(new int[]{i, 0});
                outs.add(l);
                names.add(base + (r[1] > r[0] ? " (pages " + (r[0] + 1) + "-" + (r[1] + 1) : " (page " + (r[0] + 1)) + ").pdf");
            }
        }
        java.util.function.Consumer<File> write = original -> Ui.work(this, "Saving", p -> {
            List<Store.Saved> saved = new ArrayList<>();
            boolean pictures = false;
            List<File> in = new ArrayList<>();
            in.add(item.file);
            for (int k = 0; k < outs.size(); k++) {
                List<int[]> l = outs.get(k);
                if (outs.size() > 1) p.set("File " + (k + 1) + " of " + outs.size());
                Jobs.Out o = Jobs.writePdf(this, in, docs -> {
                    List<PdfOps.PageSpec> specs = new ArrayList<>();
                    for (int[] e : l) {
                        PdfOps.PageSpec s = new PdfOps.PageSpec(docs.get(0), e[0]);
                        s.rotate = e[1];
                        specs.add(s);
                    }
                    return specs;
                }, null, l.size(), outs.size() > 1 ? null : p);
                pictures |= o.pictures;
                saved.add(Store.save(this, o.file, names.get(k), "application/pdf", original)); // original: organise only
            }
            return new Object[]{saved, pictures};
        }, r -> {
            @SuppressWarnings("unchecked") List<Store.Saved> s = (List<Store.Saved>) ((Object[]) r)[0];
            showSaved(s, (Boolean) ((Object[]) r)[1] ? "This file was unusual, so its pages were saved as pictures." : null);
        });
        // splitting makes new files by nature; only an edited copy can stand in for the original
        withStorage(() -> {
            if (mode.equals("organise")) askHow(item, write);
            else write.accept(null);
        });
    }

    private void closeRenderer() {
        PdfRenderer r = renderer;
        renderer = null;
        if (r != null) r.close();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        Ui.WORKER.execute(this::closeRenderer);
    }
}
