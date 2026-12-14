package app.pagecraft;

import android.app.AlertDialog;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Date;
import java.util.UUID;

/** Files Pagecraft has saved: open or share them again, or clear the list. */
public final class HistoryActivity extends BaseActivity {
    private LinearLayout list;

    @Override boolean canRebuild() { return true; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, "History"));
        ScrollView sv = new ScrollView(this);
        list = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        list.setPadding(p, 0, p, p);
        sv.addView(list);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));
        col.addView(Ui.button(this, "Clear history", false, v -> new AlertDialog.Builder(this).setTitle("Clear history?")
                .setMessage("This empties the list. Your files stay where they are.")
                .setPositiveButton("Clear", (d, w) -> {
                    History.clear(this);
                    refresh();
                }).setNegativeButton("Cancel", null).show()), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 16, 8, 16, 16));
        setContentView(col);
    }

    @Override protected void onResume() {
        super.onResume();
        if (list != null && !isFinishing()) refresh(); // a file may have been deleted meanwhile
    }

    private void refresh() {
        list.removeAllViews();
        JSONArray all = History.all(this);
        if (all.length() == 0) list.addView(Ui.text(this, "Nothing yet. Files you make from now on are listed here.", 15, Ui.MUTED, false));
        for (int i = 0; i < all.length(); i++) {
            JSONObject e = all.optJSONObject(i);
            if (e == null) continue;
            boolean there = exists(e.optString("at"));
            Date when = new Date(e.optLong("time"));
            LinearLayout card = Ui.card(this);
            card.addView(Ui.text(this, e.optString("name"), 16, there ? Ui.TEXT : Ui.MUTED, true));
            card.addView(Ui.text(this, DateFormat.getMediumDateFormat(this).format(when) + ", " + DateFormat.getTimeFormat(this).format(when)
                    + " · " + e.optString("where"), 13, Ui.MUTED, false));
            if (there) {
                Ui.clickable(card, Ui.CARD, 16, Ui.LINE);
                card.setOnClickListener(v -> choose(e));
            } else {
                TextView gone = Ui.text(this, "Missing: moved or deleted", 13, Ui.DANGER, false);
                card.addView(gone);
            }
            list.addView(card, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 4, 0, 4));
        }
    }

    private boolean exists(String at) {
        if (!at.startsWith("content:")) return new File(at).exists();
        try (Cursor c = getContentResolver().query(Uri.parse(at), new String[]{"_id"}, null, null, null)) {
            return c != null && c.moveToFirst();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void choose(JSONObject e) {
        new AlertDialog.Builder(this).setTitle(e.optString("name"))
                .setPositiveButton("Open", (d, w) -> use(e, false))
                .setNeutralButton("Share", (d, w) -> use(e, true))
                .setNegativeButton("Cancel", null).show();
    }

    /** Other apps get a fresh copy from our own folder, the same way as right after saving. */
    private void use(JSONObject e, boolean share) {
        String at = e.optString("at");
        if (!exists(at)) { refresh(); return; }
        Ui.work(this, "Opening", p -> {
            Store.Saved s = new Store.Saved();
            s.mime = e.optString("mime");
            s.where = e.optString("where");
            s.copy = new File(new File(Store.dir(this, "out"), UUID.randomUUID().toString().substring(0, 8)), e.optString("name"));
            s.copy.getParentFile().mkdirs();
            Uri from = at.startsWith("content:") ? Uri.parse(at) : Uri.fromFile(new File(at));
            try (InputStream in = getContentResolver().openInputStream(from); OutputStream out = new FileOutputStream(s.copy)) { Store.copy(in, out); }
            return s;
        }, s -> {
            if (share) Store.share(this, java.util.Collections.singletonList(s));
            else Store.open(this, s);
        });
    }
}
