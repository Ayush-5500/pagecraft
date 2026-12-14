package app.pagecraft;

import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import app.pagecraft.pdf.Office;
import app.pagecraft.pdf.OfficeLayout;

/** Word to PowerPoint and back, or (mode "pdf") either of them to PDF; which one is decided by what the file holds. */
public final class OfficeActivity extends BaseActivity {
    private Item item;
    private LinearLayout body;
    private boolean toPdf, asPictures;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        toPdf = "pdf".equals(getIntent().getStringExtra("mode"));
        List<Item> given = Item.get(getIntent());
        if (given != null && !given.isEmpty()) item = given.get(0);
        build();
        if (item == null) choose();
    }

    private void build() {
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        String title = !toPdf ? "Word ↔ PowerPoint" : item == null ? "To PDF" : Store.isWord(item.name) ? "Word to PDF" : "PowerPoint to PDF";
        col.addView(Ui.header(this, title));
        ScrollView sv = new ScrollView(this);
        body = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        body.setPadding(p, 0, p, p);
        sv.addView(body);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));
        setContentView(col);
        show();
    }

    private void choose() {
        pickKinds(TAKE_OFFICE, false, uris -> {
            if (uris == null) return;
            load(uris, TAKE_OFFICE, got -> {
                if (got.isEmpty()) return;
                item = got.get(0);
                build();
            });
        });
    }

    private void show() {
        body.removeAllViews();
        if (item == null) {
            body.addView(Ui.button(this, "Choose a Word or PowerPoint file", true, v -> choose()), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 24, 0, 0));
            return;
        }
        boolean word = Store.isWord(item.name);
        String to = word ? "PowerPoint" : "Word";
        LinearLayout info = Ui.card(this);
        info.addView(Ui.text(this, item.name, 16, Ui.TEXT, true));
        info.addView(Ui.text(this, app.pagecraft.pdf.Tools.size(item.file.length()), 14, Ui.MUTED, false));
        body.addView(info, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 0, 0, 12));
        if (toPdf) {
            showToPdf(word);
            return;
        }
        TextView note = Ui.text(this, (word ? "Each heading starts a new slide." : "Each slide's title becomes a heading.")
                + " Text stays editable. Lists, bold, pictures and tables are copied; charts, drawings, colours and fonts are not."
                + " Old .doc and .ppt files work too. Your file is not changed.", 13, Ui.MUTED, false);
        note.setPadding(0, 0, 0, Ui.dp(this, 12));
        body.addView(note);
        body.addView(Ui.button(this, "Make " + to + " file", true, v -> withStorage(this::make)), Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        body.addView(Ui.button(this, "Choose another file", false, v -> choose()), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
    }

    private void showToPdf(boolean word) {
        if (!word) {
            body.addView(Ui.text(this, "Save as:", 15, Ui.TEXT, true));
            LinearLayout pick = Ui.box(this, false);
            Ui.segmented(this, pick, new String[] {"One PDF", "Pictures (JPEG)"}, asPictures ? 1 : 0, k -> {
                asPictures = k == 1;
                show();
            });
            body.addView(pick, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 4, 0, 12));
        }
        TextView note = Ui.text(this, "The pages will look close to the original, but not exactly the same: this phone's fonts stand in for the computer's, "
                + "so some lines can break differently. Charts, footnotes and special effects may be left out. "
                + "Old .doc and .ppt files work too. Your file is not changed.", 13, Ui.MUTED, false);
        note.setPadding(0, 0, 0, Ui.dp(this, 12));
        body.addView(note);
        boolean pictures = !word && asPictures;
        body.addView(Ui.button(this, pictures ? "Save as pictures" : "Make PDF", true, v -> withStorage(() -> render(pictures))), Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        body.addView(Ui.button(this, "Choose another file", false, v -> choose()), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
    }

    private void render(boolean pictures) {
        Item it = item;
        int[] skipped = new int[1];
        Ui.work(this, pictures ? "Making the pictures" : "Making the PDF", p -> {
            p.set("Reading the file");
            OfficeLayout.Doc doc = OfficeLayout.read(it.file);
            if (doc.slides && doc.pages.isEmpty()) throw new java.io.IOException("This presentation has no slides to show");
            OfficeDraw draw = new OfficeDraw();
            List<Store.Saved> out = new ArrayList<>();
            if (pictures) {
                List<File> files = draw.jpegs(this, doc, p);
                for (int k = 0; k < files.size(); k++) {
                    p.set("Saving " + (k + 1) + " of " + files.size());
                    out.add(Store.save(this, files.get(k), it.baseName() + " - slide " + (k + 1) + ".jpg", "image/jpeg"));
                }
            } else {
                File tmp = Store.temp(this, "office.pdf");
                draw.pdf(doc, tmp, p);
                out.add(Store.save(this, tmp, it.baseName() + ".pdf", "application/pdf"));
            }
            skipped[0] = doc.skipped + draw.skipped;
            return out;
        }, out -> showSaved(out, skipped[0] == 0 ? "" : "Some charts, footnotes or pictures in the file were left out."));
    }

    private void make() {
        Item it = item;
        int[] skipped = new int[1];
        Ui.work(this, "Making the file", p -> {
            boolean word = Office.isWord(it.file);
            String ext = word ? "pptx" : "docx";
            File tmp = Store.temp(this, "office." + ext);
            skipped[0] = Office.convert(it.file, tmp).skipped;
            return Store.save(this, tmp, it.baseName() + "." + ext, Store.mimeFor("x." + ext));
        }, s -> {
            List<Store.Saved> l = new ArrayList<>();
            l.add(s);
            showSaved(l, skipped[0] == 0 ? "" : "Some charts, drawings or pictures in the file were left out.");
        });
    }
}
