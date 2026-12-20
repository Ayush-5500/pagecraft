package app.pagecraft;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.Build;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import app.pagecraft.pdf.DocxOut;
import app.pagecraft.pdf.ImageOut;
import app.pagecraft.pdf.PageDoc;
import app.pagecraft.pdf.PdfText;
import app.pagecraft.pdf.PptxOut;
import app.pagecraft.pdf.RasterPdfWriter;

/** Changes files to another type: photos to other photo types, or (mode "word" or "slides") a PDF to Word or PowerPoint. */
public final class ConvertActivity extends BaseActivity {
    // shortcut: bigger photos are scaled down to this to stay within memory; stream in tiles if that matters
    private static final int MAX_SIDE = 6000;

    private boolean fromPdf, slides, editable;
    private final List<Item> items = new ArrayList<>();
    private LinearLayout body;
    private int format;
    private final List<String> formats = new ArrayList<>(java.util.Arrays.asList("JPEG", "PNG", "WebP", "BMP", "ICO", "PDF", "GIF", "TIFF"));

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String mode = getIntent().getStringExtra("mode");
        slides = "slides".equals(mode);
        fromPdf = slides || "word".equals(mode);
        if (!fromPdf && Heic.supported()) formats.add(3, "HEIC");
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, slides ? "PDF to PowerPoint" : fromPdf ? "PDF to Word" : "Convert photos"));
        ScrollView sv = new ScrollView(this);
        body = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        body.setPadding(p, 0, p, p);
        sv.addView(body);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));
        setContentView(col);
        List<Item> given = Item.get(getIntent());
        if (given != null) items.addAll(given);
        show();
        if (items.isEmpty()) choose();
    }

    private void choose() {
        if (fromPdf) {
            pickOnePdf(it -> {
                items.clear();
                items.add(it);
                show();
            });
            return;
        }
        pick(PHOTOS, true, uris -> {
            if (uris == null) return;
            load(uris, TAKE_PHOTO, got -> {
                items.addAll(got);
                show();
            });
        });
    }

    private void show() {
        body.removeAllViews();
        if (items.isEmpty()) {
            body.addView(Ui.button(this, fromPdf ? "Choose a PDF" : "Choose photos", true, v -> choose()), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 24, 0, 0));
            return;
        }
        LinearLayout info = Ui.card(this);
        long size = 0;
        for (Item it : items) size += it.file.length();
        String title = items.size() == 1 ? items.get(0).name : items.size() + " photos";
        info.addView(Ui.text(this, title, 16, Ui.TEXT, true));
        info.addView(Ui.text(this, app.pagecraft.pdf.Tools.size(size)
                + (fromPdf ? " · " + items.get(0).pages + (items.get(0).pages == 1 ? " page" : " pages") : ""), 14, Ui.MUTED, false));
        body.addView(info, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 0, 0, 12));
        if (!fromPdf) {
            body.addView(Ui.text(this, "Convert to:", 15, Ui.TEXT, true));
            TextView[] all = new TextView[formats.size()];
            LinearLayout r = null;
            for (int k = 0; k < (all.length + 2) / 3 * 3; k++) {
                if (k % 3 == 0) {
                    r = Ui.box(this, false);
                    body.addView(r, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
                }
                TextView t = Ui.text(this, k < all.length ? formats.get(k) : "", 15, Ui.TEXT, true);
                if (k < all.length) {
                    int pick = k;
                    t.setGravity(android.view.Gravity.CENTER);
                    t.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
                    t.setOnClickListener(v -> { format = pick; mark(all); });
                    all[k] = t;
                } else {
                    t.setVisibility(android.view.View.INVISIBLE); // keeps the last row's buttons the same width
                }
                r.addView(t, Ui.margins(this, 0, Ui.WRAP, 1, k % 3 == 0 ? 0 : 4, 8, k % 3 == 2 ? 0 : 4, 0));
            }
            mark(all);
        }
        String app = slides ? "PowerPoint" : "Word";
        if (fromPdf) {
            Ui.segmented(this, body, new String[] {"Looks the same", "Editable text"}, editable ? 1 : 0, k -> {
                editable = k == 1;
                show();
            });
        }
        TextView note = Ui.text(this, fromPdf
                ? editable ? "You can change the text in " + app + ". The layout and fonts may shift, pictures are left out, and scanned pages have no text. Your PDF is not changed."
                        : "Each page goes into the " + app + " file as a picture, so it looks the same but the text can't be edited. Your PDF is not changed."
                : "Icons (ICO) are made at most 256 pixels. GIF keeps only 256 colours. Camera details and location are not copied. Your originals are not changed.", 13, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        body.addView(note);
        body.addView(Ui.button(this, fromPdf ? "Make " + app + " file" : "Convert", true, v -> withStorage(fromPdf ? this::toOffice : this::convert)), Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        body.addView(Ui.button(this, fromPdf ? "Choose another PDF" : "Choose other photos", false, v -> {
            if (!fromPdf) items.clear();
            show();
            choose();
        }), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
    }

    private void mark(TextView[] all) {
        for (int i = 0; i < all.length; i++) {
            boolean on = i == format;
            Ui.clickable(all[i], on ? Ui.PRIMARY : Ui.CARD, 12, on ? 0 : Ui.LINE);
            all[i].setTextColor(on ? 0xFFFFFFFF : Ui.TEXT);
        }
    }

    private void convert() {
        String f = formats.get(format);
        List<Item> todo = new ArrayList<>(items);
        List<String> failed = new ArrayList<>();
        Ui.work(this, "Converting", p -> {
            List<Store.Saved> out = new ArrayList<>();
            for (int k = 0; k < todo.size(); k++) {
                Item it = todo.get(k);
                p.set("Photo " + (k + 1) + " of " + todo.size());
                try {
                    out.add(one(it, f));
                } catch (IOException | RuntimeException | OutOfMemoryError e) {
                    failed.add(it.name); // keep going: the others are still wanted
                }
            }
            if (out.isEmpty()) throw new IOException("None of the photos could be converted");
            return out;
        }, out -> showSaved(out, failed.isEmpty() ? "" : "Couldn't convert: " + android.text.TextUtils.join(", ", failed)));
    }

    private Store.Saved one(Item it, String f) throws IOException {
        Bitmap b = Images.load(it.file, f.equals("ICO") ? 256 : f.equals("GIF") ? 3000 : MAX_SIDE);
        String ext = f.equals("JPEG") ? "jpg" : f.toLowerCase(java.util.Locale.ROOT);
        File tmp = Store.temp(this, "conv." + ext);
        try {
            if (f.equals("HEIC")) {
                Bitmap flat = onWhite(b);
                try { Heic.write(flat, tmp); } finally { flat.recycle(); }
            } else if (f.equals("PDF")) {
                double s = 842.0 / Math.max(b.getWidth(), b.getHeight()), w = b.getWidth() * s, h = b.getHeight() * s;
                try (RasterPdfWriter rw = new RasterPdfWriter(tmp)) { rw.addPage(Images.jpeg(b, 90), w, h, 0, 0, w, h); }
            } else {
                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(tmp))) { write(b, f, os); }
            }
        } finally {
            b.recycle();
        }
        String mime = Store.mimeFor("x." + ext);
        return Store.save(this, tmp, it.baseName() + "." + ext, mime);
    }

    @SuppressWarnings("deprecation")
    private static void write(Bitmap b, String f, OutputStream os) throws IOException {
        boolean ok = true;
        switch (f) {
            case "JPEG": os.write(Images.jpeg(b, 92)); break;
            case "PNG": ok = b.compress(Bitmap.CompressFormat.PNG, 100, os); break;
            case "WebP": ok = b.compress(Build.VERSION.SDK_INT >= 30 ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP, 90, os); break;
            case "ICO": {
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                ok = b.compress(Bitmap.CompressFormat.PNG, 100, png);
                ImageOut.ico(png.toByteArray(), b.getWidth(), b.getHeight(), os);
                break;
            }
            default: { // BMP, GIF and TIFF are written without transparency: put them on white
                int w = b.getWidth(), h = b.getHeight();
                Bitmap flat = onWhite(b);
                int[] px = new int[w * h];
                flat.getPixels(px, 0, w, 0, 0, w, h);
                flat.recycle();
                if (f.equals("GIF")) ImageOut.gif(px, w, h, os);
                else if (f.equals("TIFF")) ImageOut.tiff(px, w, h, os);
                else ImageOut.bmp(px, w, h, os);
            }
        }
        if (!ok) throw new IOException("Couldn't write the picture");
    }

    private static Bitmap onWhite(Bitmap b) {
        Bitmap flat = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
        flat.eraseColor(Color.WHITE);
        new Canvas(flat).drawBitmap(b, 0, 0, null);
        return flat;
    }

    /** A Word or PowerPoint file with each page as a picture. */
    static void pictures(android.content.Context c, File pdf, File out, boolean slides, Ui.Progress p) throws IOException {
        try (PdfRenderer r = Jobs.renderer(Jobs.shown(c, pdf)); PageDoc doc = slides ? new PptxOut(out) : new DocxOut(out)) {
            int n = r.getPageCount();
            for (int i = 0; i < n; i++) {
                p.set("Page " + (i + 1) + " of " + n);
                double[] size = Jobs.pageSize(r, i);
                Bitmap b = Jobs.render(r, i, 0, 150);
                doc.addPage(Images.jpeg(b, 85), size[0], size[1]);
                b.recycle();
            }
        }
    }

    private void toOffice() {
        Item it = items.get(0);
        String ext = slides ? "pptx" : "docx";
        boolean text = editable;
        int[] left = {0}; // pages with no readable text
        Ui.work(this, "Making the file", p -> {
            File tmp = Store.temp(this, "office." + ext);
            if (text) left[0] = PdfText.convert(it.file, tmp, slides);
            else pictures(this, it.file, tmp, slides, p);
            return Store.save(this, tmp, it.baseName() + "." + ext, Store.mimeFor("x." + ext));
        }, s -> {
            List<Store.Saved> l = new ArrayList<>();
            l.add(s);
            showSaved(l, left[0] == 0 ? "" : left[0] + (left[0] == 1 ? " page had" : " pages had")
                    + " no readable text (a scan or only pictures) and " + (left[0] == 1 ? "was" : "were") + " left out.");
        });
    }
}
