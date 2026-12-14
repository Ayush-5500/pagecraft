package app.pagecraft;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaScannerConnection;
import android.os.Bundle;
import android.os.Environment;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.pagecraft.pdf.Bin;
import app.pagecraft.pdf.Dupes;
import app.pagecraft.pdf.Tools;

/** Finds copies of the same file, or look-alike photos, and deletes the ones the person ticks. */
public final class DupesActivity extends BaseActivity {
    private static final String[] PLACES = {"Documents", "Download", "Pictures", "Whole phone"};
    // shortcut: only this many groups are listed at once; rescanning after deleting shows the rest
    private static final int MAX_SHOWN = 100;
    private static final int LOOK_ALIKE_BITS = 8;

    private int place = 1;
    private boolean alike;
    private LinearLayout results;
    private List<List<File>> groups = new ArrayList<>();
    private final Set<File> ticked = new HashSet<>();
    private android.widget.Button delete;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, "Find duplicates"));
        ScrollView sv = new ScrollView(this);
        LinearLayout body = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        body.setPadding(p, 0, p, p);
        sv.addView(body);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));
        body.addView(Ui.text(this, "Where to look:", 15, Ui.TEXT, true));
        Ui.segmented(this, body, new String[]{"Docs", "Download", "Pictures", "All"}, place, k -> { place = k; clear(); });
        TextView what = Ui.text(this, "What to look for:", 15, Ui.TEXT, true);
        what.setPadding(0, Ui.dp(this, 12), 0, 0);
        body.addView(what);
        Ui.segmented(this, body, new String[]{"Exact copies", "Maybe duplicates"}, 0, k -> { alike = k == 1; clear(); });
        body.addView(Ui.button(this, "Search", true, v -> scan()), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 12, 0, 0));
        results = Ui.box(this, true);
        body.addView(results, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        delete = Ui.button(this, "", true, v -> confirm());
        col.addView(delete, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 16, 8, 16, 16));
        setContentView(col);
        updateDelete();
    }

    private void clear() {
        groups = new ArrayList<>();
        ticked.clear();
        results.removeAllViews();
        updateDelete();
    }

    private File folder() {
        return place == 3 ? Files.root() : new File(Files.root(),
                place == 0 ? Environment.DIRECTORY_DOCUMENTS : place == 1 ? Environment.DIRECTORY_DOWNLOADS : Environment.DIRECTORY_PICTURES);
    }

    private void scan() {
        if (!Files.allowed(this)) {
            new AlertDialog.Builder(this).setTitle("File access needed")
                    .setMessage("To look for duplicates, allow \"All files access\", then come back and tap Search again.")
                    .setPositiveButton("Allow", (d, w) -> Files.request(this))
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        clear();
        File from = folder();
        boolean photos = alike;
        Ui.work(this, "Searching", p -> {
            List<File> files = new ArrayList<>();
            walk(from, files, new HashSet<>(), p);
            if (!photos) {
                List<List<File>> g = Dupes.exact(files, (done, total) -> p.set("Comparing " + done + " of " + total));
                g.sort((a, b) -> Long.compare(b.get(0).length() * (b.size() - 1), a.get(0).length() * (a.size() - 1)));
                for (List<File> l : g) l.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
                return g;
            }
            List<File> pics = new ArrayList<>();
            List<Long> hashes = new ArrayList<>();
            List<File> candidates = new ArrayList<>();
            for (File f : files) if (Store.kind(f.getName(), null) == Store.KIND_PHOTO) candidates.add(f);
            for (int i = 0; i < candidates.size(); i++) {
                p.set("Looking at photo " + (i + 1) + " of " + candidates.size());
                Long h = hash(candidates.get(i));
                if (h != null) {
                    pics.add(candidates.get(i));
                    hashes.add(h);
                }
            }
            p.set("Comparing…");
            List<List<File>> g = new ArrayList<>();
            for (List<Integer> ix : Dupes.similar(hashes, LOOK_ALIKE_BITS)) {
                List<File> l = new ArrayList<>();
                for (int i : ix) l.add(pics.get(i));
                l.sort((a, b) -> Long.compare(b.length(), a.length())); // biggest (usually best) first
                g.add(l);
            }
            return g;
        }, g -> {
            groups = g; // nothing is ticked: only the person chooses what gets deleted
            show();
        });
    }

    /** Same rules as the file picker: no hidden files, not Android's own folder; each real file once. */
    private static void walk(File d, List<File> out, Set<String> seen, Ui.Progress p) {
        p.check();
        File[] all = d.listFiles();
        if (all == null) return;
        for (File f : all) {
            if (f.getName().startsWith(".")) continue;
            String real;
            try {
                real = f.getCanonicalPath();
            } catch (IOException e) {
                continue;
            }
            // a link would list one file twice, and deleting the "copy" would delete the file
            if (!real.equals(f.getAbsolutePath()) || !seen.add(real)) continue;
            if (f.isDirectory()) {
                if (!(d.equals(Files.root()) && f.getName().equals("Android"))) walk(f, out, seen, p);
            } else {
                out.add(f);
            }
        }
    }

    private static Long hash(File f) {
        try {
            Bitmap t = Images.thumb(f, 64);
            if (t == null) return null;
            Bitmap s = Bitmap.createScaledBitmap(t, 9, 8, true);
            int[] px = new int[72];
            s.getPixels(px, 0, 9, 0, 0, 9, 8);
            if (s != t) s.recycle();
            t.recycle();
            for (int i = 0; i < 72; i++) px[i] = (Color.red(px[i]) * 299 + Color.green(px[i]) * 587 + Color.blue(px[i]) * 114) / 1000;
            return Dupes.dhash(px);
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    private void show() {
        results.removeAllViews();
        if (groups.isEmpty()) {
            TextView none = Ui.text(this, "No duplicates found.", 15, Ui.MUTED, false);
            none.setPadding(0, Ui.dp(this, 16), 0, 0);
            results.addView(none);
        } else {
            TextView head = Ui.text(this, groups.size() + (groups.size() == 1 ? " group" : " groups")
                    + (groups.size() > MAX_SHOWN ? " (showing " + MAX_SHOWN + ")" : "")
                    + ". Only files you tick can be deleted" + (alike ? "; look before you tick." : "."), 14, Ui.MUTED, false);
            head.setPadding(0, Ui.dp(this, 12), 0, 0);
            results.addView(head);
            if (!alike) results.addView(Ui.button(this, "Tick all extra copies (keeps the oldest)", false, v -> tickExtras()),
                    Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
        }
        for (int i = 0; i < Math.min(groups.size(), MAX_SHOWN); i++) {
            LinearLayout card = Ui.card(this);
            for (File f : groups.get(i)) card.addView(row(f));
            results.addView(card, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
        }
        updateDelete();
    }

    private void tickExtras() {
        for (int i = 0; i < Math.min(groups.size(), MAX_SHOWN); i++) ticked.addAll(groups.get(i).subList(1, groups.get(i).size()));
        show();
    }

    private LinearLayout row(File f) {
        LinearLayout r = Ui.box(this, false);
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        CheckBox cb = new CheckBox(this);
        cb.setContentDescription("Delete " + f.getName());
        cb.setChecked(ticked.contains(f));
        cb.setOnCheckedChangeListener((v, on) -> {
            if (on) ticked.add(f);
            else ticked.remove(f);
            updateDelete();
        });
        r.addView(cb);
        if (alike) {
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            Ui.WORKER.execute(() -> {
                try {
                    Bitmap t = Images.thumb(f, Ui.dp(this, 64));
                    Ui.MAIN.post(() -> iv.setImageBitmap(t));
                } catch (RuntimeException | OutOfMemoryError ignored) { /* no preview */ }
            });
            r.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64)));
        }
        LinearLayout txt = Ui.box(this, true);
        txt.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), 0, Ui.dp(this, 4));
        txt.addView(Ui.text(this, f.getName(), 14, Ui.TEXT, true));
        String parent = f.getParent() == null ? "" : f.getParent().replace(Files.root().getPath(), "Phone");
        txt.addView(Ui.text(this, Tools.size(f.length()) + " · " + DateFormat.getDateInstance().format(new Date(f.lastModified())) + " · " + parent, 12, Ui.MUTED, false));
        r.addView(txt, Ui.lp(0, Ui.WRAP, 1));
        r.setOnClickListener(v -> open(f));
        return r;
    }

    /** Opens a private copy, so the person can check a file before ticking it. */
    private void open(File f) {
        Ui.work(this, "Opening", p -> {
            File d = new File(Store.dir(this, "out"), "peek");
            d.mkdirs();
            File copy = new File(d, f.getName());
            try (java.io.InputStream in = new java.io.FileInputStream(f); java.io.OutputStream out = new java.io.FileOutputStream(copy)) {
                Store.copy(in, out);
            }
            return copy;
        }, copy -> {
            Store.Saved s = new Store.Saved();
            s.copy = copy;
            s.mime = Store.mimeFor(f.getName()).isEmpty() ? "*/*" : Store.mimeFor(f.getName());
            s.where = f.getParent();
            Store.open(this, s);
        });
    }

    private void updateDelete() {
        long bytes = 0;
        for (File f : ticked) bytes += f.length();
        delete.setText("Delete " + ticked.size() + (ticked.size() == 1 ? " file" : " files") + " (" + Tools.size(bytes) + ")");
        delete.setVisibility(ticked.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
    }

    private void confirm() {
        List<File> go = Dupes.deletable(groups, ticked);
        int blocked = ticked.size() - go.size();
        if (blocked > 0) {
            Ui.alert(this, "Keep at least one copy", "In one or more groups every file is ticked. Untick one in each group, then delete.");
            return;
        }
        String what = go.size() + (go.size() == 1 ? " file" : " files");
        long bytes = 0;
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < go.size(); i++) {
            bytes += go.get(i).length();
            if (i < 8) names.append("\n• ").append(go.get(i).getName());
        }
        if (go.size() > 8) names.append("\n…and ").append(go.size() - 8).append(" more");
        new AlertDialog.Builder(this).setTitle("Delete " + what + "?")
                .setMessage("These move to the Recycle bin, where you can restore them (" + Tools.size(bytes) + "):\n" + names)
                // the second yes: fingerprint, face or PIN, every time
                .setPositiveButton("Delete", (d, w) -> Auth.confirm(this, "Confirm deleting " + what, () -> remove(go)))
                .setNegativeButton("Cancel", null).show();
    }

    /** Moves the ticked files to the Recycle bin. Reached only through confirm(). */
    private void remove(List<File> go) {
        Ui.work(this, "Deleting", p -> {
            int failed = 0;
            List<String> gone = new ArrayList<>();
            // checked again: files may have changed while the dialogs were open
            for (File f : Dupes.deletable(groups, new HashSet<>(go))) {
                try {
                    Bin.put(Files.root(), f);
                    gone.add(f.getPath());
                } catch (IOException e) {
                    failed++;
                }
            }
            if (!gone.isEmpty()) MediaScannerConnection.scanFile(getApplicationContext(), gone.toArray(new String[0]), null, null);
            return failed;
        }, failed -> {
            if (failed > 0) Ui.toast(this, failed + " couldn't be moved, so they were left alone");
            scan();
        });
    }
}
