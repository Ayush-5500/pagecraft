package app.pagecraft;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;

import app.pagecraft.pdf.Bin;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Shared plumbing: picking files, results from other screens, permissions, opening inputs. */
public class BaseActivity extends Activity {
    static final String[] PDF = {"application/pdf"};
    static final String[] PHOTOS = {"image/*"};
    static final String[] PDF_AND_PHOTOS = {"application/pdf", "image/*"};

    private int nextReq = 1000;
    private final Map<Integer, Consumer<Intent>> results = new HashMap<>();
    private Runnable afterPermission;
    /** Working copies this screen made or was given; removed when the user leaves it. */
    private final List<File> owned = java.util.Collections.synchronizedList(new ArrayList<>());

    private boolean themeDark;

    @Override protected void onCreate(Bundle b) {
        Ui.applyTheme(this);
        themeDark = Ui.dark;
        super.onCreate(b);
        Ui.bars(this);
        // files named by another app must never be taken over: they would be deleted afterwards
        List<Item> given = openToOthers() || getIntent().getBooleanExtra("keep", false) ? null : Item.get(getIntent());
        if (given != null) for (Item it : given) owned.add(it.file);
    }

    /** True for the screens other apps can start. */
    boolean openToOthers() { return false; }

    /** A temporary file to delete when this screen closes. */
    void own(File f) { owned.add(f); }

    @Override protected void onResume() {
        super.onResume();
        if (pendingPick != null) {
            Runnable r = pendingPick;
            pendingPick = null;
            if (Files.allowed(this)) { r.run(); return; }
            pickFallback(r);
        }
        // the theme setting (or the phone's dark mode) may have changed while this screen was away
        if (Ui.wantsDark(this) != themeDark && canRebuild()) { recreate(); return; }
        Ui.palette(themeDark); // new rows and dialogs here keep matching this screen
    }

    /** Access wasn't given: use the phone's picker instead. */
    private void pickFallback(Runnable r) {
        Prefs.setAskedFiles(this);
        r.run(); // pickKinds sees no access and opens the phone's picker
    }

    /** Screens without unsaved work return true, so they can redraw in a new theme. */
    boolean canRebuild() { return false; }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (!isFinishing()) return; // just rotating, files still needed
        String cache = getCacheDir().getPath();
        synchronized (owned) {
            for (File f : owned) if (f.getPath().startsWith(cache)) f.delete();
        }
    }

    /** Starts another screen; cb gets its result, or null if it was cancelled. */
    void startFor(Intent i, Consumer<Intent> cb) {
        int rq = nextReq++;
        results.put(rq, cb);
        try {
            startActivityForResult(i, rq);
        } catch (ActivityNotFoundException e) {
            results.remove(rq);
            Ui.toast(this, "No app on this phone can do that");
            cb.accept(null);
        }
    }

    @Override protected void onActivityResult(int rq, int rc, Intent data) {
        Consumer<Intent> cb = results.remove(rq);
        if (cb != null) cb.accept(rc == RESULT_OK ? (data == null ? new Intent() : data) : null);
    }

    /** Lets the person choose files. cb gets them, or null if nothing was picked. */
    void pick(String[] mimes, boolean multi, Consumer<List<Uri>> cb) {
        int take = 0;
        for (String m : mimes) take |= m.equals("application/pdf") ? TAKE_PDF : m.startsWith("image/") ? TAKE_PHOTO : TAKE_OFFICE;
        pickKinds(take, multi, cb);
    }

    /** Pagecraft's own tick-box list when file access is allowed, otherwise the phone's picker. */
    void pickKinds(int take, boolean multi, Consumer<List<Uri>> cb) {
        if (Files.allowed(this)) {
            Intent i = new Intent(this, PickerActivity.class);
            i.putExtra("take", take);
            i.putExtra("multi", multi);
            startFor(i, data -> {
                List<Uri> l = data == null ? null : data.getParcelableArrayListExtra("uris");
                cb.accept(l == null || l.isEmpty() ? null : l);
            });
        } else if (!Prefs.askedFiles(this)) {
            new AlertDialog.Builder(this).setTitle("Choose many files at once?")
                    .setMessage("Allow \"All files access\" and Pagecraft shows its own list where you just tap each file you want, then Add.\n\nPagecraft has no internet permission, so your files can't leave this phone.")
                    .setCancelable(false)
                    .setPositiveButton("Allow", (d, w) -> {
                        pendingPick = () -> pickKinds(take, multi, cb);
                        Files.request(this);
                    })
                    .setNegativeButton("Not now", (d, w) -> {
                        Prefs.setAskedFiles(this);
                        systemPick(take, multi, cb);
                    }).show();
        } else {
            systemPick(take, multi, cb);
        }
    }

    private Runnable pendingPick;

    /** The phone's own file picker. */
    void systemPick(int take, boolean multi, Consumer<List<Uri>> cb) {
        List<String> mimes = new ArrayList<>();
        if ((take & TAKE_PDF) != 0) mimes.add("application/pdf");
        if ((take & TAKE_PHOTO) != 0) mimes.add("image/*");
        if ((take & TAKE_OFFICE) != 0) {
            mimes.add("application/msword");
            mimes.add("application/vnd.ms-powerpoint");
            mimes.add("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            mimes.add("application/vnd.openxmlformats-officedocument.presentationml.presentation");
        }
        if ((take & TAKE_SHEET) != 0) {
            mimes.add("application/vnd.ms-excel");
            mimes.add("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        }
        if ((take & TAKE_ZIP) != 0) {
            mimes.add("application/zip");
            mimes.add("application/x-zip-compressed");
        }
        if ((take & TAKE_ANY) != 0) {
            mimes.clear();
            mimes.add("*/*");
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(mimes.size() == 1 ? mimes.get(0) : "*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, mimes.toArray(new String[0]));
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multi);
        if (multi) Ui.toast(this, "Tip: press and hold the first file, then tap the others");
        startFor(i, data -> {
            if (data == null) { cb.accept(null); return; }
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) for (int k = 0; k < clip.getItemCount(); k++) if (clip.getItemAt(k).getUri() != null) uris.add(clip.getItemAt(k).getUri());
            if (uris.isEmpty() && data.getData() != null) uris.add(data.getData());
            cb.accept(uris.isEmpty() ? null : uris);
        });
    }

    /** Copies files in and makes every PDF usable (asks for passwords). cb gets the ready items. */
    static final int TAKE_PDF = 1, TAKE_PHOTO = 2, TAKE_OFFICE = 4, TAKE_SHEET = 8, TAKE_ZIP = 16, TAKE_ANY = 32;

    void load(List<Uri> uris, boolean allowPhotos, Consumer<List<Item>> cb) {
        load(uris, TAKE_PDF | (allowPhotos ? TAKE_PHOTO : 0), cb);
    }

    /** take: which kinds of file are welcome (TAKE_ flags). */
    void load(List<Uri> uris, int take, Consumer<List<Item>> cb) {
        Ui.work(this, "Opening", p -> {
            List<Item> items = new ArrayList<>();
            for (Uri u : uris) {
                String name = Store.displayName(this, u);
                p.set("Opening " + name);
                int kind = Store.kind(name, Store.mime(this, u, name));
                if (!takes(take, kind)) throw new java.io.IOException("The file " + name + " can't be used here. " + wanted(take));
                File f = Store.copyIn(this, u, name);
                owned.add(f);
                if (kind == Store.KIND_PHOTO && !Images.readable(f)) {
                    if ((take & TAKE_ANY) == 0) throw new java.io.IOException("The file " + name + " is a photo type this phone can't read");
                    kind = Store.KIND_OTHER;
                }
                Item it = new Item(f, name, kind == Store.KIND_PDF);
                it.kind = kind;
                if ("file".equals(u.getScheme())) it.source = u.getPath();
                items.add(it);
            }
            return items;
        }, items -> checkNext(items, 0, ready -> {
            for (Item it : ready) owned.add(it.file); // may be an unlocked or repaired copy
            cb.accept(ready);
        }), () -> cb.accept(new ArrayList<>()));
    }

    static boolean takes(int take, int kind) {
        return (take & TAKE_ANY) != 0 || (kind == Store.KIND_PDF && (take & TAKE_PDF) != 0)
                || (kind == Store.KIND_PHOTO && (take & TAKE_PHOTO) != 0)
                || (kind == Store.KIND_OFFICE && (take & TAKE_OFFICE) != 0)
                || (kind == Store.KIND_SHEET && (take & TAKE_SHEET) != 0)
                || (kind == Store.KIND_ZIP && (take & TAKE_ZIP) != 0);
    }

    /** Asks which of these tools to open. closed runs when the person backs out; may be null. */
    void choose(List<ToolList.Tool> options, List<Item> items, boolean keep, Runnable closed) {
        String[] labels = new String[options.size()];
        for (int k = 0; k < labels.length; k++) labels[k] = options.get(k).icon + "  " + options.get(k).title;
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("What do you want to do?")
                .setItems(labels, (d, w) -> startActivity(toolIntent(options.get(w), items).putExtra("keep", keep)))
                .setNegativeButton("Cancel", (d, w) -> { if (closed != null) closed.run(); });
        if (closed != null) b.setOnCancelListener(d -> closed.run());
        b.show();
    }

    Intent toolIntent(ToolList.Tool t, List<Item> items) {
        Intent i = new Intent(this, t.screen);
        if (t.mode != null) i.putExtra("mode", t.mode);
        if (items != null) Item.put(i, items);
        return i;
    }

    private static String wanted(int take) {
        List<String> l = new ArrayList<>();
        if ((take & TAKE_PDF) != 0) l.add("PDFs");
        if ((take & TAKE_PHOTO) != 0) l.add("photos");
        if ((take & TAKE_OFFICE) != 0) l.add("Word or PowerPoint files");
        if ((take & TAKE_SHEET) != 0) l.add("Excel files");
        if ((take & TAKE_ZIP) != 0) l.add("ZIP files");
        return "This tool takes " + TextUtils.join(" or ", l) + ".";
    }

    private void checkNext(List<Item> items, int k, Consumer<List<Item>> cb) {
        if (k >= items.size()) { cb.accept(items); return; }
        Item it = items.get(k);
        if (!it.pdf) { checkNext(items, k + 1, cb); return; }
        checkWith(items, k, null, cb);
    }

    private void checkWith(List<Item> items, int k, String pw, Consumer<List<Item>> cb) {
        Item it = items.get(k);
        Ui.work(this, "Opening", p -> {
            p.set("Checking " + it.name);
            return Jobs.check(this, it, pw);
        }, res -> {
            if (res == Jobs.Check.OK) checkNext(items, k + 1, cb);
            else askPassword(it.name, res == Jobs.Check.WRONG_PASSWORD, entered -> {
                if (entered == null) checkNext(removeAt(items, k), k, cb);
                else checkWith(items, k, entered, cb);
            });
        }, () -> checkNext(removeAt(items, k), k, cb));
    }

    private static List<Item> removeAt(List<Item> items, int k) {
        List<Item> l = new ArrayList<>(items);
        l.remove(k);
        return l;
    }

    private void askPassword(String name, boolean wrong, Consumer<String> cb) {
        EditText e = Ui.passwordField(this, "Password");
        LinearLayout box = Ui.box(this, true);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, Ui.dp(this, 8), pad, 0);
        box.addView(Ui.text(this, (wrong ? "That password is wrong. " : "") + name + " is locked. Type its password to open it.", 15, Ui.TEXT, false));
        box.addView(e);
        box.addView(Ui.showPassword(this, e));
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Password needed").setView(box).setCancelable(false)
                .setPositiveButton("Open", (x, w) -> cb.accept(e.getText().toString()))
                .setNegativeButton("Skip this file", (x, w) -> cb.accept(null)).create();
        d.show();
    }

    /** Picks one PDF and gets it ready; finishes the screen if the person backs out. */
    void pickOnePdf(Consumer<Item> cb) {
        pick(PDF, false, uris -> {
            if (uris == null) { finish(); return; }
            load(uris, false, items -> {
                if (!items.isEmpty()) cb.accept(items.get(0)); // otherwise the screen keeps its "Choose a PDF" button
            });
        });
    }

    /** Runs r once saving to Download/Pictures is allowed (only Android 9 and older ask). */
    void withStorage(Runnable r) {
        if (Build.VERSION.SDK_INT >= 29 || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            r.run();
            return;
        }
        afterPermission = r;
        requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 77);
    }

    @Override public void onRequestPermissionsResult(int rq, String[] perms, int[] res) {
        if (rq == Files.REQ) return; // onResume picks up the pending choice
        if (rq != 77) return;
        Runnable r = afterPermission;
        afterPermission = null;
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED && r != null) r.run();
        else Ui.alert(this, "Permission needed", "To save files on this phone, allow Pagecraft to access storage.");
    }

    /**
     * Asked before saving a changed version of one file. then gets null for a new file,
     * or the person's original to replace (it goes to the Recycle bin).
     */
    void askHow(Item it, Consumer<File> then) {
        File original = it.source == null ? null : new File(it.source);
        if (original == null || !Store.ext(original.getName()).equals("pdf") || !Files.allowed(this)
                || !Bin.movable(Files.root(), original)) {
            then.accept(null);
            return;
        }
        String name = original.getName();
        new AlertDialog.Builder(this).setTitle("How should it be saved?")
                .setMessage("New file: " + name + " stays as it is.\n\nReplace original: " + name
                        + " gets the new version. The old one goes to the Recycle bin."
                        + (it.wasLocked ? " The new version won't have the old password." : ""))
                .setPositiveButton("New file", (d, w) -> then.accept(null))
                .setNegativeButton("Replace original", (d, w) -> Auth.confirm(this, "Replace " + name, () -> then.accept(original)))
                .setNeutralButton("Cancel", null).show();
    }

    void showSaved(Store.Saved s, String note) { showSaved(java.util.Collections.singletonList(s), note); }

    /** "Saved" dialog with Open and Share. */
    void showSaved(List<Store.Saved> saved, String note) {
        if (isFinishing() || isDestroyed() || saved.isEmpty()) return;
        StringBuilder msg = new StringBuilder();
        if (saved.size() == 1) {
            Store.Saved s = saved.get(0);
            msg.append(s.name).append("  (").append(app.pagecraft.pdf.Tools.size(s.size)).append(")\n\nSaved in ").append(s.where);
        } else {
            msg.append(saved.size()).append(" files saved in ").append(saved.get(0).where);
        }
        if (!TextUtils.isEmpty(note)) msg.append("\n\n").append(note);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Saved ✓").setMessage(msg)
                .setPositiveButton(saved.size() == 1 ? "Open" : "Done", (d, w) -> { if (saved.size() == 1) Store.open(this, saved.get(0)); })
                .setNeutralButton(saved.size() == 1 ? "Share" : "Share all", (d, w) -> Store.share(this, saved));
        if (saved.size() == 1) b.setNegativeButton("Done", null);
        b.show();
    }

    /** The usual screen: a title and one scrolling column, which is returned. */
    LinearLayout column(String title) {
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, title));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        LinearLayout body = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        body.setPadding(p, 0, p, p);
        sv.addView(body);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));
        setContentView(col);
        return body;
    }

    void info(LinearLayout into, String name, String about) {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.text(this, name, 16, Ui.TEXT, true));
        c.addView(Ui.text(this, about, 14, Ui.MUTED, false));
        into.addView(c, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 0, 0, 12));
    }

    void note(LinearLayout into, String s) {
        android.widget.TextView t = Ui.text(this, s, 14, Ui.MUTED, false);
        t.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 12));
        into.addView(t);
    }

    void button(LinearLayout into, String s, boolean primary, Runnable r) {
        into.addView(Ui.button(this, s, primary, v -> r.run()), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
    }

    static String count(int n, String what) { return n + " " + what + (n == 1 ? "" : "s"); }

    static String stamp() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.US).format(new java.util.Date());
    }
}
