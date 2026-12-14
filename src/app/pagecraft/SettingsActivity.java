package app.pagecraft;

import android.os.Bundle;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Theme, defaults, signature lock, file access, and the home screen layout. */
public final class SettingsActivity extends BaseActivity {
    private static final int[] UNLOCK = {0, 120, 600};
    private LinearLayout body;
    private LinearLayout toolsBox;

    @Override boolean canRebuild() { return true; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, "Settings"));
        ScrollView sv = new ScrollView(this);
        body = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        body.setPadding(p, 0, p, p);
        sv.addView(body);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));
        setContentView(col);
        build();
    }

    @Override protected void onResume() {
        super.onResume();
        if (body != null && !isFinishing()) build(); // file access may have just been allowed
    }

    private void build() {
        body.removeAllViews();

        LinearLayout look = section("Look");
        look.addView(label("Theme"));
        Ui.segmented(this, look, new String[]{"Like phone", "Light", "Dark"}, Prefs.theme(this), k -> {
            Prefs.setTheme(this, k);
            if (Ui.wantsDark(this) != Ui.dark) recreate();
        });

        LinearLayout defs = section("Starting choices");
        defs.addView(label("Compress level picked first"));
        Ui.segmented(this, defs, new String[]{"Tidy", "Small", "Medium", "Strong"}, Prefs.compressLevel(this), k -> Prefs.setCompressLevel(this, k));
        defs.addView(label("Photos to PDF page size"));
        Ui.segmented(this, defs, new String[]{"A4 with border", "Same as photo"}, Prefs.photoPage(this), k -> Prefs.setPhotoPage(this, k));

        LinearLayout lock = section("Signature lock");
        lock.addView(label("After unlocking, keep signatures open for"));
        int cur = 1;
        for (int k = 0; k < UNLOCK.length; k++) if (UNLOCK[k] == Prefs.unlockSeconds(this)) cur = k;
        Ui.segmented(this, lock, new String[]{"Ask every time", "2 minutes", "10 minutes"}, cur, k -> Prefs.setUnlockSeconds(this, UNLOCK[k]));
        if (!Auth.phoneLocked(this) && Auth.hasPin(this)) {
            lock.addView(Ui.button(this, "Change app PIN", false, v -> Auth.unlock(this, () -> Auth.createPin(this, () -> Ui.toast(this, "PIN changed")))),
                    Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 12, 0, 0));
        } else if (Auth.phoneLocked(this)) {
            lock.addView(note("Signatures unlock with your phone's fingerprint, face or screen lock."));
        }

        LinearLayout files = section("Files on this phone");
        boolean ok = Files.allowed(this);
        files.addView(note(ok
                ? "✓ Pagecraft can see your files, so you can tick many files at once."
                : "Allow \"All files access\" so you can tick many files at once. Pagecraft has no internet permission, so your files can't leave the phone."));
        if (!ok) files.addView(Ui.button(this, "Allow file access", true, v -> Files.request(this)), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 12, 0, 0));
        files.addView(note("Your files are safe: nothing is changed or removed unless you choose it, and it asks twice. "
                + "Deleted and replaced files go to the Recycle bin."));
        files.addView(note("New files are saved in Download/Pagecraft (documents) and Pictures/Pagecraft (pictures)."));

        LinearLayout home = section("Home screen");
        home.addView(note("Use ▲ ▼ to move tools. Untick a tool to hide it."));
        toolsBox = Ui.box(this, true);
        home.addView(toolsBox);
        buildTools();
        home.addView(Ui.button(this, "Reset to normal", false, v -> {
            Prefs.setToolOrder(this, new ArrayList<>());
            Prefs.setHiddenTools(this, new ArrayList<>());
            buildTools();
        }), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));

        TextView about = Ui.text(this, "Pagecraft works without internet. Nothing you open here is uploaded anywhere.", 13, Ui.MUTED, false);
        about.setGravity(Gravity.CENTER);
        about.setPadding(0, Ui.dp(this, 20), 0, 0);
        body.addView(about);
    }

    private void buildTools() {
        toolsBox.removeAllViews();
        List<ToolList.Tool> order = ToolList.ordered(this);
        List<String> hidden = ToolList.hidden(this);
        for (int k = 0; k < order.size(); k++) {
            ToolList.Tool t = order.get(k);
            final int idx = k;
            boolean first = k == 0 || order.get(k - 1).section != t.section;
            boolean last = k == order.size() - 1 || order.get(k + 1).section != t.section;
            if (first) toolsBox.addView(label(ToolList.SECTIONS[t.section]));
            LinearLayout r = Ui.box(this, false);
            r.setGravity(Gravity.CENTER_VERTICAL);
            CheckBox cb = new CheckBox(this);
            cb.setChecked(!hidden.contains(t.id));
            cb.setText(t.icon + "  " + t.title);
            cb.setTextColor(Ui.TEXT);
            cb.setTextSize(15);
            cb.setOnCheckedChangeListener((v, on) -> {
                List<String> h = ToolList.hidden(this);
                h.remove(t.id);
                if (!on) h.add(t.id);
                if (h.size() >= ToolList.ALL.size()) { // keep at least one tool
                    v.setChecked(true);
                    Ui.toast(this, "At least one tool stays on the home screen");
                    return;
                }
                Prefs.setHiddenTools(this, h);
            });
            r.addView(cb, Ui.lp(0, Ui.WRAP, 1));
            r.addView(arrow("▲", !first, () -> move(order, idx, -1)));
            r.addView(arrow("▼", !last, () -> move(order, idx, 1)));
            toolsBox.addView(r);
        }
    }

    private void move(List<ToolList.Tool> order, int i, int d) {
        List<String> ids = new ArrayList<>();
        for (ToolList.Tool t : order) ids.add(t.id);
        String x = ids.remove(i);
        ids.add(i + d, x);
        Prefs.setToolOrder(this, ids);
        buildTools();
    }

    private TextView arrow(String s, boolean enabled, Runnable r) {
        TextView t = Ui.text(this, s, 16, enabled ? Ui.PRIMARY : Ui.LINE, true);
        t.setGravity(Gravity.CENTER);
        Ui.clickable(t, Ui.PRIMARY_SOFT, 10, 0);
        t.setEnabled(enabled);
        if (enabled) t.setOnClickListener(v -> r.run());
        t.setContentDescription(s.equals("▲") ? "Move up" : "Move down");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 40));
        lp.setMargins(Ui.dp(this, 4), Ui.dp(this, 3), 0, Ui.dp(this, 3));
        t.setLayoutParams(lp);
        return t;
    }

    private LinearLayout section(String title) {
        TextView h = Ui.text(this, title, 15, Ui.MUTED, true);
        h.setPadding(Ui.dp(this, 4), Ui.dp(this, 18), 0, Ui.dp(this, 8));
        body.addView(h);
        LinearLayout c = Ui.card(this);
        body.addView(c, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        return c;
    }

    private TextView label(String s) {
        TextView t = Ui.text(this, s, 15, Ui.TEXT, true);
        t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        return t;
    }

    private TextView note(String s) {
        TextView t = Ui.text(this, s, 14, Ui.MUTED, false);
        t.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        return t;
    }
}
