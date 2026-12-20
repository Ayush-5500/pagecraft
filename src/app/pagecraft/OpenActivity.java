package app.pagecraft;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Where files opened with, or shared to, Pagecraft arrive. A PDF opens in the reader; for anything else it asks what to do.
 * Stays underneath the tool it starts and closes when the person comes back.
 */
public final class OpenActivity extends BaseActivity {
    private boolean launched;

    @Override boolean openToOthers() { return true; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, "Pagecraft"));
        setContentView(col);
        List<Uri> uris = b == null ? given(getIntent()) : new ArrayList<>(); // rebuilt after the phone closed it: its files are gone
        if (uris.isEmpty()) { finish(); return; }
        boolean view = Intent.ACTION_VIEW.equals(getIntent().getAction());
        load(uris, TAKE_PDF | TAKE_PHOTO | TAKE_OFFICE | TAKE_SHEET | TAKE_ZIP | TAKE_ANY, items -> {
            if (items.isEmpty()) {
                Ui.MAIN.postDelayed(() -> { // an error message may be showing: leave once it is closed
                    if (hasWindowFocus()) finish();
                    else leaveOnFocus = true;
                }, 500);
                return;
            }
            List<ToolList.Tool> fit = ToolList.fitting(this, items);
            if (view && items.get(0).pdf) start("read", items);
            else if (fit.size() == 1) start(fit.get(0).id, items);
            else choose(fit, items, false, this::finish);
        });
    }

    private boolean leaveOnFocus;

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has && leaveOnFocus) finish();
    }

    private void start(String id, List<Item> items) { startActivity(toolIntent(ToolList.byId(id), items)); }

    @Override public void startActivity(Intent i) {
        launched = true;
        super.startActivity(i);
    }

    @Override protected void onResume() {
        super.onResume();
        if (launched) finish();
    }

    private List<Uri> given(Intent in) {
        List<Uri> l = new ArrayList<>();
        String act = in.getAction();
        if (Intent.ACTION_SEND.equals(act)) {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) l.add(u);
            else Ui.toast(this, "Pagecraft works with files. There was no file in what you shared.");
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(act)) {
            ArrayList<Uri> all = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (all != null) l.addAll(all);
        } else if (Intent.ACTION_VIEW.equals(act) && in.getData() != null) {
            l.add(in.getData());
        }
        l.removeIf(u -> u == null || !mayOpen(u));
        return l;
    }

    /** Another app may point only to shared files, never into Pagecraft's own private folders. */
    private static boolean mayOpen(Uri u) {
        if ("content".equals(u.getScheme())) return true;
        if (!"file".equals(u.getScheme()) || u.getPath() == null) return false;
        try {
            return new File(u.getPath()).getCanonicalPath().startsWith(Files.root().getCanonicalPath() + File.separator);
        } catch (IOException e) {
            return false;
        }
    }
}
