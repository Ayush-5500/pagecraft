package app.pagecraft;

import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.pagecraft.pdf.PdfOps;
import app.pagecraft.pdf.PdfReader;
import app.pagecraft.pdf.Tools;

/** Merge PDFs (and photos) or turn photos into a PDF, in an order the person sets. */
public final class CombineActivity extends BaseActivity {
    private final List<Item> items = new ArrayList<>();
    private boolean photosOnly, a4 = true, scan;
    private LinearLayout list, options;
    private TextView hint;
    private EditText name;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        photosOnly = "photos".equals(getIntent().getStringExtra("mode"));
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, photosOnly ? "Photos to PDF" : "Merge PDFs"));
        ScrollView sv = new ScrollView(this);
        LinearLayout body = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        body.setPadding(p, 0, p, p);
        sv.addView(body);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));

        hint = Ui.text(this, "", 14, Ui.MUTED, false);
        hint.setPadding(0, 0, 0, Ui.dp(this, 8));
        body.addView(hint);
        list = Ui.box(this, true);
        body.addView(list, Ui.lp(Ui.MATCH, Ui.WRAP, 0));

        options = Ui.card(this);
        options.addView(Ui.text(this, "Page size", 15, Ui.TEXT, true));
        a4 = Prefs.photoPage(this) == 0;
        Ui.segmented(this, options, new String[]{"A4 with border", "Same as photo"}, a4 ? 0 : 1, k -> a4 = k == 0);
        TextView look = Ui.text(this, "Look", 15, Ui.TEXT, true);
        look.setPadding(0, Ui.dp(this, 14), 0, 0);
        options.addView(look);
        Ui.segmented(this, options, new String[]{"Original colour", "Clean scan (B&W)"}, 0, k -> scan = k == 1);
        TextView sh = Ui.text(this, "Clean scan makes photos of paper look like a scanner copy: white page, dark text, no shadows.", 13, Ui.MUTED, false);
        sh.setPadding(0, Ui.dp(this, 6), 0, 0);
        options.addView(sh);
        body.addView(options, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 12, 0, 0));

        TextView nl = Ui.text(this, "File name", 15, Ui.TEXT, true);
        nl.setPadding(0, Ui.dp(this, 16), 0, 0);
        body.addView(nl);
        name = new EditText(this);
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT);
        name.setText((photosOnly ? "Photos " : "Merged ") + stamp());
        body.addView(name, Ui.lp(Ui.MATCH, Ui.WRAP, 0));

        LinearLayout bar = Ui.box(this, false);
        bar.setPadding(p, Ui.dp(this, 8), p, p);
        bar.addView(Ui.button(this, "+ Add", false, v -> add()), Ui.margins(this, 0, Ui.WRAP, 1, 0, 0, 4, 0));
        bar.addView(Ui.button(this, "Make PDF", true, v -> make()), Ui.margins(this, 0, Ui.WRAP, 1.6f, 4, 0, 0, 0));
        col.addView(bar);
        setContentView(col);

        List<Item> given = Item.get(getIntent());
        if (given != null) addItems(given);
        else {
            refresh();
            add();
        }
    }

    private void add() {
        pick(photosOnly ? PHOTOS : PDF_AND_PHOTOS, true, uris -> {
            if (uris == null) {
                if (items.isEmpty()) finish();
                return;
            }
            load(uris, true, this::addItems);
        });
    }

    private void addItems(List<Item> more) {
        items.addAll(more);
        refresh();
        // thumbnails in the background
        Ui.WORKER.execute(() -> {
            for (Item it : more) {
                if (it.thumbBase != null) continue;
                Bitmap t = null;
                try {
                    if (it.pdf) {
                        try (PdfRenderer r = Jobs.renderer(it.file)) { t = Jobs.render(r, 0, 220, 0); }
                    } else {
                        t = Images.load(it.file, 220);
                    }
                } catch (Exception | OutOfMemoryError e) { /* no thumbnail; the row still works */ }
                Bitmap ft = t;
                Ui.MAIN.post(() -> {
                    it.thumbBase = ft;
                    ImageView iv = list.findViewWithTag(it); // only this row: rebuilding the list for each photo flickers
                    if (iv != null && !isDestroyed()) showThumb(iv, it);
                });
            }
        });
    }

    private void refresh() {
        list.removeAllViews();
        boolean anyPhoto = false;
        int pages = 0;
        for (Item it : items) {
            anyPhoto |= !it.pdf;
            pages += it.pages;
        }
        options.setVisibility(anyPhoto ? android.view.View.VISIBLE : android.view.View.GONE);
        if (items.isEmpty()) {
            hint.setText(photosOnly ? "Tap \"+ Add\" to choose photos." : "Tap \"+ Add\" to choose PDFs or photos.");
            return;
        }
        hint.setText(items.size() + " file" + (items.size() == 1 ? "" : "s") + ", " + pages + " page" + (pages == 1 ? "" : "s")
                + ". Number 1 comes first. Use ▲ ▼ to change the order.");
        for (int k = 0; k < items.size(); k++) list.addView(row(k), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 4, 0, 4));
    }

    private LinearLayout row(int k) {
        Item it = items.get(k);
        LinearLayout r = Ui.box(this, false);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(this, 8);
        r.setPadding(p, p, p, p);
        r.setBackground(Ui.round(this, Ui.CARD, 14, Ui.LINE));

        TextView num = Ui.text(this, String.valueOf(k + 1), 16, 0xFFFFFFFF, true);
        num.setGravity(Gravity.CENTER);
        num.setBackground(Ui.round(this, Ui.PRIMARY, 14, 0));
        r.addView(num, new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30)));

        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setBackground(Ui.round(this, Ui.BG, 6, Ui.LINE));
        iv.setTag(it);
        showThumb(iv, it);
        r.addView(iv, Ui.margins(this, Ui.dp(this, 48), Ui.dp(this, 60), 0, 8, 0, 8, 0));

        LinearLayout t = Ui.box(this, true);
        TextView nm = Ui.text(this, it.name, 14, Ui.TEXT, true);
        nm.setMaxLines(2);
        t.addView(nm);
        t.addView(Ui.text(this, it.pdf ? "PDF · " + it.pages + " page" + (it.pages == 1 ? "" : "s") + " · " + Tools.size(it.file.length())
                : "Photo", 12, Ui.MUTED, false));
        r.addView(t, Ui.lp(0, Ui.WRAP, 1));

        LinearLayout btns = Ui.box(this, true);
        LinearLayout top = Ui.box(this, false), bottom = Ui.box(this, false);
        top.addView(small("▲", "Move up", () -> move(k, -1), k > 0));
        top.addView(small("▼", "Move down", () -> move(k, 1), k < items.size() - 1));
        if (!it.pdf) {
            bottom.addView(small("⟳", "Rotate", () -> {
                it.rotation = (it.rotation + 90) % 360;
                it.crop = Images.rotateCrop(it.crop);
                refresh();
            }, true));
            bottom.addView(small("✂", "Crop", () -> crop(it), true));
        }
        bottom.addView(small("✕", "Remove", () -> {
            items.remove(k);
            refresh();
        }, true));
        btns.addView(top);
        btns.addView(bottom);
        btns.setGravity(Gravity.END);
        top.setGravity(Gravity.END);
        bottom.setGravity(Gravity.END);
        r.addView(btns);
        return r;
    }

    private static void showThumb(ImageView iv, Item it) {
        if (it.thumbBase == null) return;
        iv.setImageBitmap(it.pdf ? it.thumbBase : Images.transform(it.thumbBase.copy(Bitmap.Config.ARGB_8888, false), it.rotation, it.crop));
    }

    private TextView small(String s, String desc, Runnable r, boolean enabled) {
        TextView t = Ui.text(this, s, 17, enabled ? Ui.PRIMARY : Ui.LINE, true);
        t.setGravity(Gravity.CENTER);
        t.setContentDescription(desc);
        Ui.clickable(t, Ui.PRIMARY_SOFT, 10, 0);
        t.setEnabled(enabled);
        if (enabled) t.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        lp.setMargins(Ui.dp(this, 3), Ui.dp(this, 2), 0, Ui.dp(this, 2));
        t.setLayoutParams(lp);
        return t;
    }

    private void move(int k, int d) {
        int j = k + d;
        if (j < 0 || j >= items.size()) return;
        Collections.swap(items, k, j);
        refresh();
    }

    private void crop(Item it) {
        Ui.work(this, "Opening photo", p -> Images.transform(Images.load(it.file, 1600), it.rotation, null), bmp -> {
            Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            LinearLayout col = Ui.box(this, true);
            col.setBackgroundColor(0xFF20232B);
            CropView cv = new CropView(this, bmp, it.crop);
            col.addView(cv, Ui.lp(Ui.MATCH, 0, 1));
            LinearLayout bar = Ui.box(this, false);
            int p = Ui.dp(this, 12);
            bar.setPadding(p, p, p, p);
            bar.addView(Ui.button(this, "Cancel", false, v -> d.dismiss()), Ui.margins(this, 0, Ui.WRAP, 1, 0, 0, 4, 0));
            bar.addView(Ui.button(this, "Full photo", false, v -> cv.reset()), Ui.margins(this, 0, Ui.WRAP, 1, 4, 0, 4, 0));
            bar.addView(Ui.button(this, "Done", true, v -> {
                it.crop = cv.crop();
                d.dismiss();
                refresh();
            }), Ui.margins(this, 0, Ui.WRAP, 1, 4, 0, 0, 0));
            col.addView(bar);
            d.setContentView(col);
            d.setOnDismissListener(x -> bmp.recycle());
            d.show();
        });
    }

    private void make() {
        if (items.isEmpty()) { Ui.toast(this, "Add some files first"); return; }
        boolean anyPhoto = false;
        for (Item it : items) anyPhoto |= !it.pdf;
        if (!photosOnly && items.size() < 2 && !anyPhoto) { Ui.toast(this, "Add at least two files to merge"); return; }
        String fileName = name.getText().toString().replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (fileName.isEmpty()) fileName = (photosOnly ? "Photos " : "Merged ") + stamp();
        if (!fileName.toLowerCase().endsWith(".pdf")) fileName += ".pdf";
        final String outName = fileName;
        final List<Item> snapshot = new ArrayList<>(items);
        final boolean useA4 = a4, useScan = scan;
        withStorage(() -> Ui.work(this, "Making your PDF", p -> {
            List<File> inputs = new ArrayList<>();
            int total = 0;
            for (int k = 0; k < snapshot.size(); k++) {
                Item it = snapshot.get(k);
                if (it.pdf) inputs.add(it.file);
                else {
                    p.set("Preparing photo " + (k + 1) + " of " + snapshot.size());
                    inputs.add(Jobs.photoPdf(this, it, useA4, useScan));
                }
                total += it.pdf ? it.pages : 1;
            }
            Jobs.Out out = Jobs.writePdf(this, inputs, Jobs::allPages, null, total, p);
            p.set("Saving…");
            List<Store.Saved> s = new ArrayList<>();
            s.add(Store.save(this, out.file, outName, "application/pdf"));
            return new Object[]{s, out.pictures};
        }, r -> {
            @SuppressWarnings("unchecked") List<Store.Saved> s = (List<Store.Saved>) ((Object[]) r)[0];
            boolean pictures = (Boolean) ((Object[]) r)[1];
            showSaved(s, pictures ? "One of the files was unusual, so its pages were saved as pictures." : null);
        }));
    }
}
