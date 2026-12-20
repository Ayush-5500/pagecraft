package app.pagecraft;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.pagecraft.pdf.PdfText;
import app.pagecraft.pdf.Tools;

/** One job for many files: compress, lock, pictures, Word or PDF. One bad file doesn't stop the rest. */
public final class BatchActivity extends BaseActivity {
    private static final int ALL = TAKE_PDF | TAKE_PHOTO | TAKE_OFFICE | TAKE_SHEET;
    private List<Item> items = new ArrayList<>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        List<Item> given = Item.get(getIntent());
        if (given != null) items = given;
        show();
        if (items.isEmpty()) choose();
    }

    @Override boolean canRebuild() { return items.isEmpty(); }

    private void choose() {
        pickKinds(ALL, true, uris -> {
            if (uris != null) load(uris, ALL, got -> {
                if (got.isEmpty()) return;
                items = got;
                show();
            });
        });
    }

    private void show() {
        LinearLayout body = column("Many at once");
        if (items.isEmpty()) {
            note(body, "Choose as many files as you like: PDFs, photos, Word, PowerPoint or Excel. Then do one job on all of them.");
            button(body, "Choose files", true, this::choose);
            return;
        }
        long size = 0;
        int pdfs = 0;
        for (Item it : items) { size += it.file.length(); if (it.pdf) pdfs++; }
        int others = items.size() - pdfs;
        info(body, count(items.size(), "file"), Tools.size(size) + " · " + count(pdfs, "PDF") + (others > 0 ? " · " + others + " other" : ""));
        if (pdfs > 0) {
            if (others > 0) note(body, "These work on the " + count(pdfs, "PDF") + ":");
            button(body, "🗜️  Compress", false, () -> new AlertDialog.Builder(this).setTitle("How much?")
                    .setItems(new String[] {"Tidy: text stays sharp", "Small: looks almost the same", "Medium: good for sharing", "Strong: smallest file"}, (d, k) -> compress(k)).show());
            button(body, "🔒  Lock with a password", false, this::askPassword);
            button(body, "🖼️  Turn into pictures", false, () -> each(true, "Making pictures", (it, p) -> {
                List<Integer> all = new ArrayList<>();
                for (int i = 0; i < it.pages; i++) all.add(i);
                List<Store.Saved> out = new ArrayList<>();
                File from = Jobs.shown(this, it.file);
                if (from != it.file) own(from);
                List<File> made = Jobs.toJpegs(this, from, all, 150, p);
                for (int i = 0; i < made.size(); i++) out.add(Store.save(this, made.get(i), it.baseName() + " page " + (i + 1) + ".jpg", "image/jpeg"));
                return out;
            }));
            button(body, "📝  Turn into Word", false, () -> each(true, "Making Word files", (it, p) -> {
                File f = Store.temp(this, "office.docx");
                if (PdfText.convert(it.file, f, false) >= it.pages) ConvertActivity.pictures(this, it.file, f, false, p); // a scan: no text to take over
                return one(Store.save(this, f, it.baseName() + ".docx", Store.mimeFor("x.docx")));
            }));
        }
        if (others > 0) {
            if (pdfs > 0) note(body, "\nThis works on the " + count(others, "other file") + ":");
            button(body, "📄  Turn into PDF", false, () -> each(false, "Making PDFs", (it, p) ->
                    one(Store.save(this, Jobs.toPdf(this, it, new int[1], p), it.baseName() + ".pdf", "application/pdf"))));
        }
        note(body, "\nNew files are made. Your originals are not changed.");
        button(body, "Choose other files", false, this::choose);
    }

    private static List<Store.Saved> one(Store.Saved s) { return new ArrayList<>(Arrays.asList(s)); }

    private interface Work { List<Store.Saved> make(Item it, Ui.Progress p) throws Exception; }

    private void each(boolean pdfs, String title, Work work) {
        List<Item> todo = new ArrayList<>();
        for (Item it : items) if (it.pdf == pdfs) todo.add(it);
        List<String> failed = new ArrayList<>();
        withStorage(() -> Ui.work(this, title, p -> {
            List<Store.Saved> out = new ArrayList<>();
            for (int k = 0; k < todo.size(); k++) {
                Item it = todo.get(k);
                p.set("File " + (k + 1) + " of " + todo.size());
                try {
                    out.addAll(work.make(it, p));
                } catch (Ui.Cancelled e) {
                    if (out.isEmpty()) throw e;
                    failed.add("Stopped. " + count(todo.size() - k, "file") + " not done.");
                    break;
                } catch (Exception | OutOfMemoryError e) {
                    failed.add(it.name + ": " + Ui.friendly(e));
                }
            }
            if (out.isEmpty()) throw new IOException("Not done:\n" + TextUtils.join("\n", failed)); // starts with a capital so it is shown as written
            return out;
        }, s -> showSaved(s, failed.isEmpty() ? null : "Not done:\n" + TextUtils.join("\n", failed))));
    }

    private void compress(int level) {
        each(true, "Compressing", (it, p) -> {
            File f = Store.temp(this, "small.pdf");
            if (level == 0) Jobs.tidy(it.file, f, it.pages);
            else {
                File from = Jobs.shown(this, it.file);
                if (from != it.file) own(from);
                Jobs.rasterize(from, f, CompressActivity.DPI[level], CompressActivity.QUALITY[level], p);
            }
            if (f.length() == 0 || f.length() >= it.file.length()) throw new IOException("It is already compact and didn't get smaller");
            return one(Store.save(this, f, it.baseName() + " (compressed).pdf", "application/pdf"));
        });
    }

    private void askPassword() {
        EditText a = Ui.passwordField(this, "Password"), b = Ui.passwordField(this, "Type it again");
        LinearLayout box = Ui.box(this, true);
        int p = Ui.dp(this, 20);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        box.addView(Ui.text(this, "All of them get this password. Nobody can open the new files without it, and it can't be recovered.", 15, Ui.TEXT, false));
        box.addView(a);
        box.addView(b);
        box.addView(Ui.showPassword(this, a, b));
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Lock the PDFs").setView(box).setNegativeButton("Cancel", null).setPositiveButton("Lock", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> { // stays open until both are right
            String s = a.getText().toString();
            if (s.isEmpty()) { a.setError("Type a password"); return; }
            if (!s.equals(b.getText().toString())) { b.setError("The two are not the same"); return; }
            d.dismiss();
            each(true, "Locking", (it, q) -> one(Store.save(this, Jobs.writePdf(this, new ArrayList<>(Arrays.asList(it.file)), Jobs::allPages, s, it.pages, q).file,
                    it.baseName() + " (locked).pdf", "application/pdf")));
        });
    }
}
