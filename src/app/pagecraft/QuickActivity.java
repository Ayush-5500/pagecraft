package app.pagecraft;

import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.widget.LinearLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.pagecraft.pdf.PdfOps;
import app.pagecraft.pdf.PdfReader;
import app.pagecraft.pdf.Pictures;
import app.pagecraft.pdf.Tools;

/** One file in, one tap: "nup" (pages per sheet), "print", "excel" (to PDF) and "pics" (photos out of a PDF). */
public final class QuickActivity extends BaseActivity {
    private String mode;
    private Item item;
    private int perSheet = 2;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        mode = getIntent().getStringExtra("mode");
        List<Item> given = Item.get(getIntent());
        if (given != null && !given.isEmpty()) item = given.get(0);
        show();
        if (item == null) choose();
    }

    @Override boolean canRebuild() { return item == null; }

    private int take() {
        return mode.equals("print") ? TAKE_PDF | TAKE_PHOTO | TAKE_OFFICE | TAKE_SHEET : mode.equals("excel") ? TAKE_SHEET : TAKE_PDF;
    }

    private void choose() {
        pickKinds(take(), false, uris -> {
            if (uris != null) load(uris, take(), got -> {
                if (got.isEmpty()) return;
                item = got.get(0);
                show();
            });
        });
    }

    private void show() {
        LinearLayout body = column(mode.equals("nup") ? "Pages per sheet" : mode.equals("print") ? "Print" : mode.equals("excel") ? "Excel to PDF" : "Photos in a PDF");
        if (item == null) {
            button(body, mode.equals("print") ? "Choose a file" : mode.equals("excel") ? "Choose an Excel file" : "Choose a PDF", true, this::choose);
            return;
        }
        info(body, item.name, (item.pdf ? count(item.pages, "page") + " · " : "") + Tools.size(item.file.length()));
        switch (mode) {
            case "nup":
                body.addView(Ui.text(this, "On each sheet:", 15, Ui.TEXT, true));
                Ui.segmented(this, body, new String[] {"2 pages", "4 pages"}, perSheet == 2 ? 0 : 1, k -> { perSheet = k == 0 ? 2 : 4; show(); });
                note(body, "\n" + count(item.pages, "page") + " will fit on " + count((item.pages + perSheet - 1) / perSheet, "A4 sheet") + ". Text stays sharp.");
                button(body, "Make PDF", true, () -> withStorage(this::nup));
                break;
            case "print":
                note(body, "Your phone's own print screen opens next. Pick a printer there, or \"Save as PDF\"." + (item.pdf ? "" : " The file is turned into a PDF first."));
                button(body, "Print", true, this::print);
                break;
            case "excel":
                note(body, "Each sheet of the file is put on A4 pages with its cells, colours and borders. Wide sheets are shrunk to fit, then continue on more pages. Charts are left out. Your file is not changed.");
                button(body, "Make PDF", true, () -> withStorage(this::excel));
                break;
            default:
                note(body, "Every photo inside the PDF is saved on its own, in the quality it was put in.");
                button(body, "Take the photos out", true, () -> withStorage(this::pictures));
        }
        button(body, "Choose another file", false, this::choose);
    }

    private void nup() {
        Item it = item;
        int n = perSheet;
        Ui.work(this, "Making the sheets", p -> {
            File from = Jobs.shown(this, it.file);
            if (from != it.file) own(from);
            int sheets = (it.pages + n - 1) / n;
            Jobs.Out out = Jobs.writePdf(this, new ArrayList<>(Arrays.asList(from)), docs -> {
                PdfReader d = docs.get(0);
                double[] first = PdfOps.shownSize(d.pages.get(0));
                boolean tall = first[1] >= first[0], sheetTall = (n == 4) == tall; // two tall pages go side by side on a wide sheet
                double W = sheetTall ? 595 : 842, H = sheetTall ? 842 : 595, edge = 16, gap = 10;
                int cols = n == 4 || tall ? 2 : 1, rows = n / cols;
                double cw = (W - 2 * edge - (cols - 1) * gap) / cols, ch = (H - 2 * edge - (rows - 1) * gap) / rows;
                List<PdfOps.PageSpec> specs = new ArrayList<>();
                for (int s = 0; s < sheets; s++) {
                    PdfOps.PageSpec sheet = new PdfOps.PageSpec(W, H);
                    for (int k = 0; k < n && s * n + k < d.pages.size(); k++) {
                        PdfReader.Page page = d.pages.get(s * n + k);
                        double[] size = PdfOps.shownSize(page);
                        double f = Math.min(cw / size[0], ch / size[1]), w = size[0] * f, h = size[1] * f;
                        double x = edge + k % cols * (cw + gap) + (cw - w) / 2, y = edge + k / cols * (ch + gap) + (ch - h) / 2;
                        sheet.overlays.add(new PdfOps.Overlay(page, x / W, y / H, w / W, h / H));
                    }
                    specs.add(sheet);
                }
                return specs;
            }, null, sheets, p);
            return Store.save(this, out.file, it.baseName() + " (" + n + " per sheet).pdf", "application/pdf");
        }, s -> showSaved(s, null));
    }

    private void print() {
        Item it = item;
        int[] pages = {it.pages};
        Ui.work(this, "Getting it ready", p -> {
            File pdf = Jobs.toPdf(this, it, new int[1], p);
            try (PdfRenderer r = Jobs.renderer(pdf)) { pages[0] = r.getPageCount(); }
            File keep = Store.shareable(this, pdf, it.baseName() + ".pdf").copy; // stays after this screen closes
            if (pdf != it.file) own(pdf);
            return keep;
        }, f -> Jobs.print(this, f, it.name, pages[0]));
    }

    private void excel() {
        Item it = item;
        int[] left = new int[1];
        Ui.work(this, "Making the PDF", p -> Store.save(this, Jobs.toPdf(this, it, left, p), it.baseName() + ".pdf", "application/pdf"),
                s -> showSaved(s, left[0] == 0 ? null : count(left[0], "chart or picture") + " couldn't be shown and " + (left[0] == 1 ? "was" : "were") + " left out."));
    }

    private void pictures() {
        Item it = item;
        int[] bad = new int[1];
        Ui.work(this, "Taking the photos out", p -> {
            List<Store.Saved> out = new ArrayList<>();
            try (PdfReader r = PdfReader.open(it.file, null)) {
                bad[0] = Pictures.each(r, new Pictures.Sink() {
                    private void keep(byte[] d, String ext) throws IOException {
                        p.set("Photo " + (out.size() + 1));
                        File f = Store.temp(QuickActivity.this, "photo." + ext);
                        try (OutputStream o = new FileOutputStream(f)) { o.write(d); }
                        out.add(Store.save(QuickActivity.this, f, it.baseName() + " photo " + (out.size() + 1) + "." + ext, Store.mimeFor("x." + ext)));
                    }

                    @Override public void jpeg(byte[] d) throws IOException { keep(d, "jpg"); }

                    @Override public void pixels(int[] px, int w, int h) throws IOException {
                        Bitmap b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
                        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                        b.compress(Bitmap.CompressFormat.PNG, 100, o);
                        b.recycle();
                        keep(o.toByteArray(), "png");
                    }
                });
            }
            if (out.isEmpty()) throw new IOException(bad[0] > 0 ? "The pictures in this PDF are of a kind Pagecraft can't take out" : "There are no photos in this PDF");
            return out;
        }, s -> showSaved(s, bad[0] == 0 ? null : count(bad[0], "picture") + " couldn't be read and " + (bad[0] == 1 ? "was" : "were") + " left out."));
    }
}
