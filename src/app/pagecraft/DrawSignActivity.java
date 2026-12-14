package app.pagecraft;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;

/** Draw a signature (or initials) and save it on the phone. Also the first-run welcome. */
public final class DrawSignActivity extends BaseActivity {
    private SignPad pad;
    private boolean first, saved;
    private String label;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); // no screenshots of the signature
        first = getIntent().getBooleanExtra("first", false);
        label = getIntent().getStringExtra("label");
        if (label == null) label = "Signature";
        boolean initials = label.equals("Initials");

        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        int p = Ui.dp(this, 16);
        if (first) {
            col.setPadding(p, Ui.dp(this, 28), p, p);
            col.addView(Ui.text(this, "Welcome to Pagecraft", 26, Ui.TEXT, true));
            TextView t = Ui.text(this, "First, draw your signature. It stays only on this phone, and your fingerprint or PIN is needed to use it.", 15, Ui.MUTED, false);
            t.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 14));
            col.addView(t);
        } else {
            col.setPadding(0, 0, 0, p);
            col.addView(Ui.header(this, initials ? "Draw your initials" : "Draw your signature"));
            TextView t = Ui.text(this, initials ? "Write your initials (for example \"A.S.\") big and clear." : "Sign big and clear, using most of the box.", 15, Ui.MUTED, false);
            t.setPadding(p, 0, p, Ui.dp(this, 10));
            col.addView(t);
        }
        LinearLayout body = Ui.box(this, true);
        body.setPadding(first ? 0 : p, 0, first ? 0 : p, 0);
        col.addView(body, Ui.lp(Ui.MATCH, 0, 1));
        pad = new SignPad(this);
        body.addView(pad, Ui.lp(Ui.MATCH, 0, 1));

        LinearLayout inkRow = Ui.box(this, false);
        inkRow.setGravity(Gravity.CENTER_VERTICAL);
        inkRow.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        TextView inkLabel = Ui.text(this, "Ink:", 15, Ui.TEXT, true);
        inkLabel.setPadding(0, 0, Ui.dp(this, 10), 0);
        inkRow.addView(inkLabel);
        LinearLayout seg = Ui.box(this, false);
        inkRow.addView(seg, Ui.lp(0, Ui.WRAP, 1));
        Ui.segmented(this, seg, new String[]{"Black", "Blue"}, 0, k -> pad.setInk(k == 0 ? 0xFF111111 : 0xFF0D2A8A));
        body.addView(inkRow, Ui.lp(Ui.MATCH, Ui.WRAP, 0));

        LinearLayout buttons = Ui.box(this, false);
        buttons.addView(Ui.button(this, "Undo", false, v -> pad.undo()), Ui.margins(this, 0, Ui.WRAP, 1, 0, 8, 4, 0));
        buttons.addView(Ui.button(this, "Clear", false, v -> pad.clear()), Ui.margins(this, 0, Ui.WRAP, 1, 4, 8, 4, 0));
        buttons.addView(Ui.button(this, "Save", true, v -> save()), Ui.margins(this, 0, Ui.WRAP, 1.4f, 4, 8, 0, 0));
        body.addView(buttons, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        if (first) {
            TextView skip = Ui.text(this, "Skip for now", 15, Ui.MUTED, false);
            skip.setGravity(Gravity.CENTER);
            skip.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
            skip.setOnClickListener(v -> {
                Signs.markSetupDone(this);
                finish();
            });
            body.addView(skip, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        }
        setContentView(col);
    }

    private void save() {
        if (pad.isEmpty()) { Ui.toast(this, "Draw your " + label.toLowerCase() + " first"); return; }
        if (!saved) { // pressing Save again (e.g. after closing the PIN box) must not save a second copy
            Bitmap bmp = pad.export();
            try {
                Signs.add(this, bmp, label);
            } catch (IOException e) {
                Ui.alert(this, "Couldn't save", Ui.friendly(e));
                return;
            }
            saved = true;
        }
        setResult(RESULT_OK);
        if (!first) { finish(); return; }
        Signs.markSetupDone(this);
        Runnable next = () -> new AlertDialog.Builder(this).setTitle("Signature saved ✓")
                .setMessage("Do you also want to save your initials? They're handy for initialling every page.")
                .setCancelable(false)
                .setPositiveButton("Add initials", (d, w) -> {
                    Intent i = new Intent(this, DrawSignActivity.class);
                    i.putExtra("label", "Initials");
                    startActivity(i);
                    finish();
                })
                .setNegativeButton("Not now", (d, w) -> finish()).show();
        if (!Auth.phoneLocked(this) && !Auth.hasPin(this)) Auth.createPin(this, next);
        else next.run();
    }

    @Override public void onBackPressed() {
        if (first) Signs.markSetupDone(this);
        super.onBackPressed();
    }
}
