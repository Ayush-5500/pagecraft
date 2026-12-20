package app.pagecraft;

import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pagecraft's own file list: tap as many files as you like, then Add.
 * Needs "All files access". Returns "uris" (file:// or content://) or RESULT_CANCELED.
 */
public final class PickerActivity extends BaseActivity {
    private static final ExecutorService THUMBS = Executors.newFixedThreadPool(2);
    private static final int MAX_RECENT = 600;

    private int take;
    private boolean multi;
    private boolean recentMode = true;
    private File folder;
    private final Map<String, File> chosen = new LinkedHashMap<>();
    private final List<File> rows = new ArrayList<>(); // what the list shows (folders first in folder mode)
    private List<File> recent;
    private String filter = "";
    private final LruCache<String, Bitmap> thumbs = new LruCache<String, Bitmap>((int) Math.min(64L << 20, Runtime.getRuntime().maxMemory() / 8)) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final java.util.Set<String> loading = new java.util.HashSet<>(); // main thread only
    private ListView list;
    private BaseAdapter adapter;
    private TextView where, empty;
    private android.widget.Button add;
    private EditText search;

    @Override boolean canRebuild() { return true; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        take = getIntent().getIntExtra("take", TAKE_PDF);
        multi = getIntent().getBooleanExtra("multi", true);
        folder = Files.root();

        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, multi ? "Choose files" : "Choose a file"));
        LinearLayout top = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        top.setPadding(p, 0, p, Ui.dp(this, 6));
        col.addView(top);
        Ui.segmented(this, top, new String[]{"Recent", "Folders"}, 0, k -> {
            recentMode = k == 0;
            reload();
        });
        search = new EditText(this);
        search.setHint("Search by name");
        search.setSingleLine(true);
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.MUTED);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void afterTextChanged(Editable e) {
                filter = e.toString().trim().toLowerCase(Locale.ROOT);
                reload();
            }
        });
        top.addView(search, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        where = Ui.text(this, "", 13, Ui.MUTED, false);
        where.setPadding(0, Ui.dp(this, 4), 0, 0);
        top.addView(where);

        list = new ListView(this);
        list.setDivider(null);
        list.setPadding(p, 0, p, 0);
        list.setClipToPadding(false);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int i) { return rows.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View cv, ViewGroup parent) { return row(i, cv); }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, v, i, id) -> tap(rows.get(i)));
        if ((take & TAKE_ANY) != 0 && multi) list.setOnItemLongClickListener((parent, v, i, id) -> {
            File f = rows.get(i);
            if (f == null || !f.isDirectory()) return false;
            toggle(f); // the whole folder
            return true;
        });
        empty = Ui.text(this, "", 15, Ui.MUTED, false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(p, Ui.dp(this, 40), p, 0);
        android.widget.FrameLayout mid = new android.widget.FrameLayout(this);
        mid.addView(list);
        mid.addView(empty, new android.widget.FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        col.addView(mid, Ui.lp(Ui.MATCH, 0, 1));

        LinearLayout bar = Ui.box(this, false);
        bar.setPadding(p, Ui.dp(this, 8), p, p);
        bar.addView(Ui.button(this, "Other places", false, v -> otherPlaces()), Ui.margins(this, 0, Ui.WRAP, 2, 0, 0, 4, 0));
        add = Ui.button(this, "Add", true, v -> done());
        bar.addView(add, Ui.margins(this, 0, Ui.WRAP, 3, 4, 0, 0, 0));
        col.addView(bar);
        setContentView(col);
        updateAdd();
        loadRecent();
    }

    @Override public void onBackPressed() {
        if (!recentMode && !folder.equals(Files.root()) && folder.getParentFile() != null) {
            folder = folder.getParentFile();
            reload();
        } else {
            super.onBackPressed();
        }
    }

    // ---------------- data ----------------

    private boolean wanted(String name) { return takes(take, Store.kind(name, null)); }

    private List<String> extensions() {
        List<String> l = new ArrayList<>();
        if ((take & TAKE_ANY) != 0) return l;
        if ((take & TAKE_PDF) != 0) l.add("pdf");
        if ((take & TAKE_PHOTO) != 0) l.addAll(Arrays.asList(Store.PHOTO_EXT.split("\\|")));
        if ((take & TAKE_OFFICE) != 0) l.addAll(Arrays.asList(Store.OFFICE_EXT.split("\\|")));
        if ((take & TAKE_SHEET) != 0) l.addAll(Arrays.asList(Store.SHEET_EXT.split("\\|")));
        if ((take & TAKE_ZIP) != 0) l.add("zip");
        return l;
    }

    /** Newest matching files on the phone, from Android's file index. */
    @SuppressWarnings("deprecation")
    private void loadRecent() {
        empty.setText("Looking for files…");
        List<String> exts = extensions();
        new Thread(() -> {
            List<File> found = new ArrayList<>();
            StringBuilder sel = new StringBuilder();
            List<String> args = new ArrayList<>();
            for (String e : exts) {
                if (sel.length() > 0) sel.append(" OR ");
                sel.append("LOWER(").append(MediaStore.MediaColumns.DATA).append(") LIKE ?");
                args.add("%." + e);
            }
            Uri files = MediaStore.Files.getContentUri("external");
            try (Cursor c = getContentResolver().query(files, new String[]{MediaStore.MediaColumns.DATA}, sel.length() == 0 ? null : sel.toString(),
                    args.toArray(new String[0]), MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
                while (c != null && c.moveToNext() && found.size() < MAX_RECENT) {
                    String path = c.getString(0);
                    if (path == null || path.contains("/Android/data/") || path.contains("/.")) continue;
                    File f = new File(path);
                    if (f.isFile() && f.length() > 0) found.add(f);
                }
            } catch (RuntimeException e) { /* index unavailable: the Folders tab still works */ }
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                recent = found;
                reload();
            });
        }).start();
    }

    private void reload() {
        rows.clear();
        if (recentMode) {
            where.setText("Newest first");
            if (recent != null) for (File f : recent) if (matches(f)) rows.add(f);
            empty.setText(recent == null ? "Looking for files…" : "No matching files found.\nTry the Folders tab or Other places.");
        } else {
            String path = folder.getPath().replace(Files.root().getPath(), "Phone");
            where.setText("📁 " + path + (folder.equals(Files.root()) ? "" : "   (back goes up)")
                    + ((take & TAKE_ANY) != 0 && multi ? "\nPress and hold a folder to add all of it" : ""));
            File[] all = folder.listFiles();
            List<File> dirs = new ArrayList<>(), fs = new ArrayList<>();
            if (all != null) for (File f : all) {
                if (f.getName().startsWith(".")) continue;
                if (f.isDirectory()) {
                    if (!(folder.equals(Files.root()) && f.getName().equals("Android"))) dirs.add(f);
                } else if (wanted(f.getName()) && matches(f)) fs.add(f);
            }
            dirs.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            fs.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            if (!folder.equals(Files.root())) rows.add(null); // "up" row
            if (filter.isEmpty()) rows.addAll(dirs);
            rows.addAll(fs);
            empty.setText(dirs.isEmpty() && fs.isEmpty() ? "Nothing here that this tool can use." : "");
        }
        empty.setVisibility(rows.isEmpty() || (rows.size() == 1 && rows.get(0) == null) ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    private boolean matches(File f) {
        return filter.isEmpty() || f.getName().toLowerCase(Locale.ROOT).contains(filter);
    }

    // ---------------- taps ----------------

    private void tap(File f) {
        if (f == null) { folder = folder.getParentFile(); reload(); return; }
        if (f.isDirectory()) { folder = f; reload(); return; }
        toggle(f);
        if (!multi && !chosen.isEmpty()) done();
    }

    private void toggle(File f) {
        String k = f.getPath();
        if (chosen.containsKey(k)) chosen.remove(k);
        else {
            if (!multi) chosen.clear();
            chosen.put(k, f);
        }
        adapter.notifyDataSetChanged();
        updateAdd();
    }

    private void updateAdd() {
        add.setEnabled(!chosen.isEmpty());
        add.setAlpha(chosen.isEmpty() ? 0.5f : 1f);
        add.setText(chosen.isEmpty() ? (multi ? "Tap files to choose" : "Tap a file") : "Add " + chosen.size() + (chosen.size() == 1 ? " file" : " files"));
    }

    private void done() {
        ArrayList<Uri> uris = new ArrayList<>();
        for (File f : chosen.values()) uris.add(Uri.fromFile(f));
        Intent r = new Intent();
        r.putParcelableArrayListExtra("uris", uris);
        setResult(RESULT_OK, r);
        finish();
    }

    /** The phone's own picker, for Google Drive and other apps. */
    private void otherPlaces() {
        systemPick(take, multi, uris -> {
            if (uris == null) return;
            Intent r = new Intent();
            r.putParcelableArrayListExtra("uris", new ArrayList<>(uris));
            setResult(RESULT_OK, r);
            finish();
        });
    }

    // ---------------- rows ----------------

    private View row(int i, View cv) {
        File f = rows.get(i);
        LinearLayout r = Ui.box(this, false);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(this, 10);
        r.setPadding(p, p, p, p);
        boolean on = f != null && chosen.containsKey(f.getPath());
        r.setBackground(Ui.round(this, on ? Ui.PRIMARY_SOFT : Ui.CARD, 12, on ? Ui.PRIMARY : Ui.LINE));
        android.widget.AbsListView.LayoutParams lp = new android.widget.AbsListView.LayoutParams(Ui.MATCH, Ui.WRAP);
        r.setLayoutParams(lp);

        View icon;
        if (f != null && f.isFile() && Store.kind(f.getName(), null) == Store.KIND_PHOTO) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(Ui.round(this, Ui.LINE, 8, 0));
            iv.setTag(f.getPath());
            Bitmap t = thumbs.get(f.getPath());
            if (t != null) iv.setImageBitmap(t);
            else loadThumb(f);
            icon = iv;
        } else {
            String e = f == null ? "⬆️" : f.isDirectory() ? "📁" : iconFor(f.getName());
            TextView t = Ui.text(this, e, 24, Ui.TEXT, false);
            t.setGravity(Gravity.CENTER);
            icon = t;
        }
        r.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));

        LinearLayout txt = Ui.box(this, true);
        txt.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        TextView name = Ui.text(this, f == null ? "Up one folder" : f.getName(), 15, Ui.TEXT, true);
        name.setMaxLines(2);
        txt.addView(name);
        if (f != null && f.isFile()) {
            String sub = app.pagecraft.pdf.Tools.size(f.length()) + " · " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(f.lastModified()));
            if (recentMode && f.getParentFile() != null) sub += " · " + f.getParentFile().getName();
            txt.addView(Ui.text(this, sub, 12, Ui.MUTED, false));
        }
        r.addView(txt, Ui.lp(0, Ui.WRAP, 1));
        if (f != null && (f.isFile() || on)) {
            TextView tick = Ui.text(this, on ? "✓" : "", 16, 0xFFFFFFFF, true);
            tick.setGravity(Gravity.CENTER);
            tick.setBackground(on ? Ui.round(this, Ui.PRIMARY, 14, 0) : Ui.round(this, Ui.CARD, 14, Ui.MUTED));
            r.addView(tick, new LinearLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28)));
        }
        LinearLayout wrap = Ui.box(this, true);
        wrap.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
        wrap.addView(r, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        return wrap;
    }

    private static String iconFor(String name) {
        switch (Store.kind(name, null)) {
            case Store.KIND_PDF: return "📕";
            case Store.KIND_OFFICE: return Store.isWord(name) ? "📘" : "📙";
            case Store.KIND_SHEET: return "📗";
            case Store.KIND_ZIP: return "🤐";
            default: return "📄";
        }
    }

    /** Fills in just this photo's own row when it is ready: redrawing the whole list for each photo made it flicker. */
    private void loadThumb(File f) {
        String key = f.getPath();
        if (!loading.add(key)) return; // already on its way, or this phone can't read it
        THUMBS.execute(() -> {
            if (isDestroyed()) return;
            Bitmap b;
            try { b = Images.thumb(f, Ui.dp(this, 56)); } catch (RuntimeException | OutOfMemoryError e) { return; /* no thumbnail */ }
            if (b == null) return;
            runOnUiThread(() -> {
                loading.remove(key);
                thumbs.put(key, b);
                ImageView iv = list.findViewWithTag(key);
                if (iv != null) iv.setImageBitmap(b);
            });
        });
    }
}
