package app.pagecraft;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.pagecraft.pdf.Pdf;
import app.pagecraft.pdf.PdfOps;

/** Place saved signatures on pages, then save a signed copy. */
public final class SignActivity extends BaseActivity {
    private Item item;
    private PdfRenderer renderer;
    private float[][] sizes; // page width/height in points, as shown
    private int page;
    private final Map<Integer, List<PageSignView.Placed>> placed = new HashMap<>();
    private PageSignView view;
    private TextView pageLabel, help;
    private LinearLayout root;
    private int renderToken;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = Ui.box(this, true);
        root.setBackgroundColor(Ui.BG);
        setContentView(root);
        showEmpty();
        List<Item> given = Item.get(getIntent());
        if (given != null && !given.isEmpty()) open(given.get(0));
        else pickOnePdf(this::open);
    }

    private void showEmpty() {
        root.removeAllViews();
        root.addView(Ui.header(this, "Sign PDF"));
        LinearLayout pad = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        pad.setPadding(p, Ui.dp(this, 24), p, p);
        pad.addView(Ui.button(this, "Choose a PDF", true, v -> pickOnePdf(this::open)), Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        root.addView(pad);
    }

    private void open(Item it) {
        Ui.work(this, "Opening", p -> {
            closeRenderer();
            PdfRenderer r = Jobs.renderer(it.file);
            float[][] s = new float[r.getPageCount()][];
            for (int i = 0; i < s.length; i++) {
                double[] d = Jobs.pageSize(r, i);
                s[i] = new float[]{(float) d[0], (float) d[1]};
            }
            renderer = r;
            return s;
        }, s -> {
            item = it;
            sizes = s;
            page = 0;
            placed.clear();
            build();
        });
    }

    private void build() {
        root.removeAllViews();
        root.addView(Ui.header(this, "Sign PDF"));
        help = Ui.text(this, "Go to the page, then tap \"Add signature\".", 14, Ui.MUTED, false);
        help.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 4));
        root.addView(help);
        view = new PageSignView(this);
        view.onChange = this::updateHelp;
        root.addView(view, Ui.lp(Ui.MATCH, 0, 1));

        LinearLayout nav = Ui.box(this, false);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(this, 16);
        nav.setPadding(p, Ui.dp(this, 4), p, 0);
        nav.addView(Ui.button(this, "◀", false, v -> go(page - 1)), new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.WRAP));
        pageLabel = Ui.text(this, "", 15, Ui.TEXT, true);
        pageLabel.setGravity(Gravity.CENTER);
        nav.addView(pageLabel, Ui.lp(0, Ui.WRAP, 1));
        nav.addView(Ui.button(this, "▶", false, v -> go(page + 1)), new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.WRAP));
        root.addView(nav);

        LinearLayout bar = Ui.box(this, false);
        bar.setPadding(p, Ui.dp(this, 8), p, p);
        bar.addView(Ui.button(this, "✍ Add signature", false, v -> addSignature()), Ui.margins(this, 0, Ui.WRAP, 1, 0, 0, 4, 0));
        bar.addView(Ui.button(this, "Save", true, v -> save()), Ui.margins(this, 0, Ui.WRAP, 0.7f, 4, 0, 0, 0));
        root.addView(bar);
        go(0);
    }

    private List<PageSignView.Placed> on(int i) {
        List<PageSignView.Placed> l = placed.get(i);
        if (l == null) placed.put(i, l = new ArrayList<>());
        return l;
    }

    private void go(int i) {
        if (i < 0 || i >= sizes.length) return;
        page = i;
        pageLabel.setText("Page " + (i + 1) + " of " + sizes.length);
        view.setPage(null, sizes[i][1] / sizes[i][0], on(i));
        updateHelp();
        int token = ++renderToken;
        int px = Math.max(800, Math.min(2000, Math.max(view.getWidth(), view.getHeight()) * 2));
        Ui.WORKER.execute(() -> {
            Bitmap b = null;
            try {
                if (renderer != null && token == renderToken) b = Jobs.render(renderer, i, px, 0);
            } catch (RuntimeException | OutOfMemoryError e) { /* page stays white */ }
            Bitmap fb = b;
            Ui.MAIN.post(() -> {
                if (token == renderToken && !isDestroyed()) view.setPage(fb, sizes[i][1] / sizes[i][0], on(i));
                else if (fb != null) fb.recycle();
            });
        });
    }

    private void updateHelp() {
        int count = 0;
        for (List<PageSignView.Placed> l : placed.values()) count += l.size();
        help.setText(on(page).isEmpty()
                ? (count == 0 ? "Go to the page, then tap \"Add signature\"." : count + " signature" + (count == 1 ? "" : "s") + " placed in this PDF. Go to a page or tap Save.")
                : "Drag to move. Drag the blue corner (or pinch) to resize. Tap the red × to remove.");
    }

    private void addSignature() {
        Auth.unlock(this, () -> {
            List<Signs.Sign> all = Signs.all(this);
            if (all.isEmpty()) {
                Intent i = new Intent(this, DrawSignActivity.class);
                startFor(i, r -> { if (r != null) addSignature(); });
                return;
            }
            if (all.size() == 1) { place(all.get(0)); return; }
            ArrayAdapter<Signs.Sign> ad = new ArrayAdapter<Signs.Sign>(this, 0, all) {
                @Override public android.view.View getView(int pos, android.view.View cv, android.view.ViewGroup parent) {
                    LinearLayout row = Ui.box(getContext(), false);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    int p = Ui.dp(getContext(), 14);
                    row.setPadding(p * 2, p, p, p);
                    ImageView iv = new ImageView(getContext());
                    iv.setImageBitmap(Signs.load(getItem(pos)));
                    iv.setBackground(Ui.round(getContext(), Ui.PAPER, 8, 0));
                    iv.setAdjustViewBounds(true);
                    row.addView(iv, new LinearLayout.LayoutParams(Ui.dp(getContext(), 140), Ui.dp(getContext(), 56)));
                    TextView t = Ui.text(getContext(), getItem(pos).label, 15, Ui.MUTED, false);
                    t.setPadding(p, 0, 0, 0);
                    row.addView(t);
                    return row;
                }
            };
            new AlertDialog.Builder(this).setTitle("Which one?").setAdapter(ad, (d, w) -> place(all.get(w)))
                    .setNegativeButton("Cancel", null).show();
        });
    }

    private void place(Signs.Sign s) {
        Bitmap bmp = Signs.load(s);
        if (bmp == null) { Ui.toast(this, "That signature file is missing. Draw it again in My signatures."); return; }
        PageSignView.Placed pl = new PageSignView.Placed(s.id, bmp);
        boolean initials = "Initials".equals(s.label);
        view.setWidth(pl, initials ? 0.12f : 0.32f);
        int n = on(page).size();
        pl.x = Math.max(0, 0.62f - pl.w / 2 - 0.04f * n);
        pl.y = Math.max(0, Math.min(1 - pl.h, 0.78f - pl.h / 2 - 0.04f * n)); // near the bottom, where signatures usually go
        on(page).add(pl);
        view.select(pl);
        updateHelp();
    }

    private void save() {
        int count = 0;
        for (List<PageSignView.Placed> l : placed.values()) count += l.size();
        if (count == 0) { Ui.toast(this, "Add a signature to a page first"); return; }
        final Map<Integer, List<PageSignView.Placed>> snap = new HashMap<>();
        for (Map.Entry<Integer, List<PageSignView.Placed>> e : placed.entrySet()) snap.put(e.getKey(), new ArrayList<>(e.getValue()));
        final int pages = sizes.length;
        withStorage(() -> askHow(item, original -> Ui.work(this, "Signing", p -> {
            closeRenderer(); // the file is read again below
            Map<String, Pdf.Indirect> images = new HashMap<>();
            for (List<PageSignView.Placed> l : snap.values())
                for (PageSignView.Placed pl : l)
                    if (!images.containsKey(pl.signId)) {
                        int w = pl.bmp.getWidth(), h = pl.bmp.getHeight();
                        int[] px = new int[w * h];
                        pl.bmp.getPixels(px, 0, w, 0, 0, w, h);
                        images.put(pl.signId, PdfOps.image(px, w, h));
                    }
            List<java.io.File> in = new ArrayList<>();
            in.add(item.file);
            Jobs.Out out = Jobs.writePdf(this, in, docs -> {
                List<PdfOps.PageSpec> specs = new ArrayList<>();
                for (int i = 0; i < docs.get(0).pages.size(); i++) {
                    PdfOps.PageSpec s = new PdfOps.PageSpec(docs.get(0), i);
                    List<PageSignView.Placed> l = snap.get(i);
                    if (l != null) for (PageSignView.Placed pl : l)
                        s.overlays.add(new PdfOps.Overlay(images.get(pl.signId), pl.x, pl.y, pl.w, pl.h));
                    specs.add(s);
                }
                return specs;
            }, null, pages, p);
            p.set("Saving…");
            List<Store.Saved> s = new ArrayList<>();
            s.add(Store.save(this, out.file, item.baseName() + " (signed).pdf", "application/pdf", original));
            renderer = Jobs.renderer(item.file);
            return new Object[]{s, out.pictures};
        }, r -> {
            placed.clear();
            go(page);
            @SuppressWarnings("unchecked") List<Store.Saved> s = (List<Store.Saved>) ((Object[]) r)[0];
            showSaved(s, (Boolean) ((Object[]) r)[1] ? "This file was unusual, so its pages were saved as pictures." : null);
        }, () -> Ui.WORKER.execute(() -> {
            try { if (renderer == null) renderer = Jobs.renderer(item.file); } catch (IOException ignored) { /* stays closed */ }
        }))));
    }

    @Override public void onBackPressed() {
        boolean any = false;
        for (List<PageSignView.Placed> l : placed.values()) any |= !l.isEmpty();
        if (!any) { super.onBackPressed(); return; }
        new AlertDialog.Builder(this).setTitle("Leave without saving?").setMessage("The signatures you placed will be lost.")
                .setPositiveButton("Leave", (d, w) -> finish()).setNegativeButton("Stay", null).show();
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
