package app.pagecraft;

import android.app.AlertDialog;
import android.media.MediaScannerConnection;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import app.pagecraft.pdf.Bin;
import app.pagecraft.pdf.Tools;

import java.io.File;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** Deleted and replaced files: put them back, or remove them for good. Nothing leaves on its own. */
public final class BinActivity extends BaseActivity {
    private LinearLayout list;

    @Override boolean canRebuild() { return true; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, "Recycle bin"));
        ScrollView sv = new ScrollView(this);
        list = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        list.setPadding(p, 0, p, p);
        sv.addView(list);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));
        setContentView(col);
    }

    @Override protected void onResume() {
        super.onResume();
        if (list != null && !isFinishing()) refresh();
    }

    private void refresh() {
        list.removeAllViews();
        if (!Files.allowed(this)) {
            note("The Recycle bin needs \"All files access\".");
            list.addView(Ui.button(this, "Allow file access", true, v -> Files.request(this)));
            return;
        }
        List<File> all = Bin.list(Files.root());
        if (all.isEmpty()) {
            note("Nothing here. Files you delete in Duplicates, and originals you replace, wait here until you remove them.");
            return;
        }
        long bytes = 0;
        for (File f : all) bytes += f.length();
        note(all.size() + (all.size() == 1 ? " file, " : " files, ") + Tools.size(bytes)
                + ". They still take up space until you delete them for good.");
        for (File f : all) {
            File was = Bin.original(Files.root(), f);
            Date when = new Date(Bin.when(Files.root(), f));
            LinearLayout card = Ui.card(this);
            card.addView(Ui.text(this, was.getName(), 16, Ui.TEXT, true));
            card.addView(Ui.text(this, Tools.size(f.length()) + " · " + DateFormat.getMediumDateFormat(this).format(when)
                    + ", " + DateFormat.getTimeFormat(this).format(when)
                    + " · was in " + was.getParent().replace(Files.root().getPath(), "Phone"), 13, Ui.MUTED, false));
            card.addView(Ui.button(this, "Restore", true, v -> restore(f)), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
            card.addView(Ui.button(this, "Delete for good", false, v -> ask(one(f), was.getName())),
                    Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
            list.addView(card, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 4, 0, 4));
        }
        list.addView(Ui.button(this, "Empty the bin", false, v -> ask(all, "everything (" + all.size() + (all.size() == 1 ? " file)" : " files)"))),
                Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 16, 0, 0));
    }

    private void note(String s) {
        list.addView(Ui.text(this, s, 14, Ui.MUTED, false), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 8));
    }

    private static List<File> one(File f) {
        List<File> l = new ArrayList<>();
        l.add(f);
        return l;
    }

    private void restore(File f) {
        try {
            File back = Bin.restore(Files.root(), f);
            MediaScannerConnection.scanFile(getApplicationContext(), new String[]{back.getPath()}, null, null);
            Ui.toast(this, "Restored " + back.getName());
        } catch (java.io.IOException e) {
            Ui.toast(this, e.getMessage());
        }
        refresh();
    }

    /** Two yeses, like every other way of losing a file. */
    private void ask(List<File> files, String what) {
        new AlertDialog.Builder(this).setTitle("Delete for good?")
                .setMessage("This removes " + what + " from the phone. It can't be undone.")
                .setPositiveButton("Delete", (d, w) -> Auth.confirm(this, "Confirm deleting for good", () -> {
                    int failed = 0;
                    for (File f : files) if (!Bin.destroy(Files.root(), f)) failed++;
                    if (failed > 0) Ui.toast(this, failed + " couldn't be deleted");
                    refresh();
                }))
                .setNegativeButton("Cancel", null).show();
    }
}
