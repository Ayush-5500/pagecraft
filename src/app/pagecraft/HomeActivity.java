package app.pagecraft;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** The start screen: a grid of tools. Also receives files shared from other apps. */
public final class HomeActivity extends BaseActivity {
    private String shownLayout = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.WORKER.execute(() -> Store.cleanup(getApplicationContext()));
        refresh();
        boolean shared = handleShared(getIntent());
        if (b == null && !shared && !Signs.setupDone(this)) {
            Intent i = new Intent(this, DrawSignActivity.class);
            i.putExtra("first", true);
            startActivity(i);
        }
    }

    @Override boolean canRebuild() { return true; }

    @Override protected void onResume() {
        super.onResume();
        if (!isFinishing() && !layoutKey().equals(shownLayout)) refresh(); // tools were reordered in Settings
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleShared(i);
    }

    private String layoutKey() {
        StringBuilder k = new StringBuilder();
        for (ToolList.Tool t : ToolList.visible(this)) k.append(t.id).append(',');
        return k.toString();
    }

    private void refresh() {
        shownLayout = layoutKey();
        setContentView(build());
    }

    private ScrollView build() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout col = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        col.setPadding(p, Ui.dp(this, 20), p, p);
        sv.addView(col);
        LinearLayout top = Ui.box(this, false);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Ui.text(this, "Pagecraft", 30, Ui.TEXT, true), Ui.lp(0, Ui.WRAP, 1));
        TextView folder = Ui.text(this, "📁", 24, Ui.TEXT, false);
        folder.setGravity(Gravity.CENTER);
        folder.setContentDescription("Open file manager");
        Ui.clickable(folder, Ui.CARD, 24, Ui.LINE);
        folder.setOnClickListener(v -> Files.openManager(this));
        top.addView(folder, Ui.margins(this, Ui.dp(this, 48), Ui.dp(this, 48), 0, 0, 0, 8, 0));
        TextView gear = Ui.text(this, "⚙️", 24, Ui.TEXT, false);
        gear.setGravity(Gravity.CENTER);
        gear.setContentDescription("Settings");
        Ui.clickable(gear, Ui.CARD, 24, Ui.LINE);
        gear.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        top.addView(gear, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        col.addView(top);
        TextView sub = Ui.text(this, "Document tools that work offline. Your files never leave this phone.", 15, Ui.MUTED, false);
        sub.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 16));
        col.addView(sub);
        List<ToolList.Tool> tools = ToolList.visible(this);
        // three across; two when the screen is narrow or the text is large
        android.content.res.Configuration cf = getResources().getConfiguration();
        int across = cf.screenWidthDp < 340 || cf.fontScale > 1.15f ? 2 : 3;
        for (int s = 0; s < ToolList.SECTIONS.length; s++) {
            List<ToolList.Tool> in = new ArrayList<>();
            for (ToolList.Tool t : tools) if (t.section == s) in.add(t);
            if (in.isEmpty()) continue;
            TextView h = Ui.text(this, ToolList.SECTIONS[s], 15, Ui.MUTED, true);
            h.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), 0, Ui.dp(this, 2));
            if (android.os.Build.VERSION.SDK_INT >= 28) h.setAccessibilityHeading(true);
            col.addView(h);
            LinearLayout row = null;
            for (int k = 0; k < in.size(); k++) {
                if (k % across == 0) {
                    row = Ui.box(this, false);
                    row.setBaselineAligned(false);
                    col.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
                }
                // a tile alone in its row has no neighbour to match, and MATCH would collapse it to nothing
                boolean alone = k % across == 0 && k == in.size() - 1;
                row.addView(tile(in.get(k)), Ui.margins(this, 0, alone ? Ui.WRAP : Ui.MATCH, 1, 4, 4, 4, 4));
            }
            for (int k = in.size(); k % across != 0; k++) row.addView(new View(this), Ui.margins(this, 0, Ui.MATCH, 1, 4, 0, 4, 0));
        }
        LinearLayout signs = Ui.box(this, false);
        signs.setGravity(Gravity.CENTER_VERTICAL);
        signs.setPadding(p, p, p, p);
        Ui.clickable(signs, Ui.CARD, 16, Ui.LINE);
        TextView ic = Ui.text(this, "🖊️", 26, Ui.TEXT, false);
        signs.addView(ic);
        LinearLayout t = Ui.box(this, true);
        t.setPadding(Ui.dp(this, 14), 0, 0, 0);
        t.addView(Ui.text(this, "My signatures", 17, Ui.TEXT, true));
        t.addView(Ui.text(this, "Draw, add initials, or delete. Protected by your fingerprint or PIN.", 13, Ui.MUTED, false));
        signs.addView(t, Ui.lp(0, Ui.WRAP, 1));
        signs.setOnClickListener(v -> startActivity(new Intent(this, SignaturesActivity.class)));
        col.addView(signs, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 12, 0, 0));
        TextView foot = Ui.text(this, "Works without internet · Version " + version(), 12, Ui.MUTED, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, Ui.dp(this, 20), 0, Ui.dp(this, 8));
        col.addView(foot, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        return sv;
    }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return ""; }
    }

    private LinearLayout tile(ToolList.Tool t) {
        LinearLayout c = Ui.box(this, true);
        int p = Ui.dp(this, 8);
        c.setPadding(p, p, p, p);
        c.setGravity(Gravity.CENTER);
        c.setMinimumHeight(Ui.dp(this, 92));
        Ui.clickable(c, Ui.CARD, 16, Ui.LINE);
        TextView icon = Ui.text(this, t.icon, 28, Ui.TEXT, false);
        icon.setGravity(Gravity.CENTER);
        c.addView(icon);
        TextView title = Ui.text(this, t.title, 14, Ui.TEXT, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, Ui.dp(this, 6), 0, 0);
        c.addView(title);
        c.setContentDescription(t.title + ". " + t.desc);
        c.setOnClickListener(v -> open(t));
        return c;
    }

    private void open(ToolList.Tool t) {
        if (t.parts == null) startActivity(toolIntent(t, null));
        else if (t.id.equals("pictures")) pickFor(t, TAKE_PHOTO);
        else if (t.id.equals("pdfword") || t.id.equals("pdfslides")) pickFor(t, TAKE_OFFICE);
        else choose(java.util.Arrays.asList(t.parts), null);
    }

    /** One tile both ways: the files picked decide between "from a PDF" (first part) and "to a PDF" (second). */
    private void pickFor(ToolList.Tool t, int other) {
        ToolList.Tool[] parts = t.parts;
        pickKinds(TAKE_PDF | other, other == TAKE_PHOTO, uris -> {
            if (uris == null) return;
            load(uris, TAKE_PDF | other, items -> {
                if (items.isEmpty()) return;
                int pdfs = 0;
                for (Item it : items) if (it.pdf) pdfs++;
                if (pdfs == 0) startActivity(toolIntent(parts[1], items));
                else if (items.size() == 1) startActivity(toolIntent(parts[0], items));
                else Ui.alert(this, "Photos, or one PDF", "Pick one PDF to turn into pictures, or only photos to turn into a PDF.");
            });
        });
    }

    private void choose(List<ToolList.Tool> options, List<Item> items) {
        String[] labels = new String[options.size()];
        for (int k = 0; k < labels.length; k++) labels[k] = options.get(k).icon + "  " + options.get(k).title;
        new AlertDialog.Builder(this).setTitle("What do you want to do?")
                .setItems(labels, (d, w) -> startActivity(toolIntent(options.get(w), items)))
                .setNegativeButton("Cancel", null).show();
    }

    private Intent toolIntent(ToolList.Tool t, List<Item> items) {
        Intent i = new Intent(this, t.screen);
        if (t.mode != null) i.putExtra("mode", t.mode);
        if (items != null) Item.put(i, items);
        return i;
    }

    // ---------------- files shared from other apps ----------------

    private boolean handleShared(Intent in) {
        if (in == null || in.getAction() == null) return false;
        List<Uri> uris = new ArrayList<>();
        String act = in.getAction();
        if (Intent.ACTION_SEND.equals(act)) {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(act)) {
            ArrayList<Uri> l = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) uris.addAll(l);
        } else if (Intent.ACTION_VIEW.equals(act) && in.getData() != null) {
            uris.add(in.getData());
        }
        in.setAction(null); // don't handle it again when the screen is rebuilt
        if (uris.isEmpty()) return false;
        load(uris, TAKE_PDF | TAKE_PHOTO | TAKE_OFFICE, items -> {
            if (!items.isEmpty()) chooseTool(items);
        });
        return true;
    }

    private void chooseTool(List<Item> items) {
        int pdfs = 0, photos = 0, office = 0;
        for (Item it : items) {
            if (it.pdf) pdfs++;
            else if (it.office) office++;
            else photos++;
        }
        int n = items.size();
        List<ToolList.Tool> options = new ArrayList<>();
        List<ToolList.Tool> all = new ArrayList<>();
        for (ToolList.Tool t : ToolList.ordered(this)) all.addAll(t.parts == null ? java.util.Collections.singletonList(t) : java.util.Arrays.asList(t.parts));
        for (ToolList.Tool t : all) {
            boolean fits;
            if (office > 0) fits = office == n && n == 1
                    && (t.takes & (Store.isWord(items.get(0).name) ? ToolList.TAKES_WORD : ToolList.TAKES_SLIDES)) != 0;
            else if (photos == n) fits = (t.takes & ToolList.TAKES_PHOTOS) != 0;
            else if (pdfs == n && n == 1) fits = (t.takes & (ToolList.TAKES_PDF | ToolList.TAKES_PDFS)) != 0;
            else fits = (t.takes & ToolList.TAKES_PDFS) != 0 && (photos == 0 || (t.takes & ToolList.TAKES_PHOTOS) != 0);
            if (fits) options.add(t);
        }
        if (options.isEmpty()) {
            Ui.alert(this, "Pick one file", office > 0
                    ? "Word and PowerPoint files are converted one at a time. Share just one."
                    : "Most tools work on one PDF at a time. To join several files, use Merge PDFs.");
            return;
        }
        choose(options, items);
    }
}
