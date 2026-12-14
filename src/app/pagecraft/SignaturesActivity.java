package app.pagecraft;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Lists saved signatures and initials; opening it needs the fingerprint / PIN. */
public final class SignaturesActivity extends BaseActivity {
    private LinearLayout list;
    private boolean unlocked;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, "My signatures"));
        ScrollView sv = new ScrollView(this);
        list = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        list.setPadding(p, 0, p, p);
        sv.addView(list);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));
        LinearLayout buttons = Ui.box(this, false);
        buttons.setPadding(p, Ui.dp(this, 8), p, p);
        buttons.addView(Ui.button(this, "+ Signature", true, v -> draw("Signature")), Ui.margins(this, 0, Ui.WRAP, 1, 0, 0, 4, 0));
        buttons.addView(Ui.button(this, "+ Initials", false, v -> draw("Initials")), Ui.margins(this, 0, Ui.WRAP, 1, 4, 0, 0, 0));
        col.addView(buttons);
        setContentView(col);
        list.addView(Ui.text(this, "Unlock with your fingerprint or PIN to see your signatures.", 15, Ui.MUTED, false));
        list.addView(Ui.button(this, "Unlock", true, v -> unlock()), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 16, 0, 0));
        unlock();
    }

    private void unlock() {
        Auth.unlock(this, () -> {
            unlocked = true;
            refresh();
        });
    }

    private void draw(String label) {
        Auth.unlock(this, () -> {
            Intent i = new Intent(this, DrawSignActivity.class);
            i.putExtra("label", label);
            startFor(i, r -> refresh());
        });
    }

    private void refresh() {
        if (!unlocked) return;
        list.removeAllViews();
        java.util.List<Signs.Sign> all = Signs.all(this);
        if (all.isEmpty()) {
            list.addView(Ui.text(this, "No signatures yet. Tap \"+ Signature\" to draw one.", 15, Ui.MUTED, false));
        }
        for (Signs.Sign s : all) {
            LinearLayout card = Ui.card(this);
            TextView name = Ui.text(this, s.label, 15, Ui.MUTED, true);
            card.addView(name);
            ImageView iv = new ImageView(this);
            Bitmap bmp = Signs.load(s);
            iv.setImageBitmap(bmp);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight(Ui.dp(this, 120));
            iv.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            iv.setBackground(Ui.round(this, Ui.PAPER, 10, 0)); // ink is drawn for white paper
            card.addView(iv, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
            TextView del = Ui.text(this, "Delete", 15, Ui.DANGER, true);
            del.setGravity(Gravity.END);
            del.setPadding(0, Ui.dp(this, 6), 0, 0);
            del.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Delete this " + s.label.toLowerCase() + "?")
                    .setMessage("It will be removed from this phone.")
                    .setPositiveButton("Delete", (d, w) -> {
                        Signs.delete(this, s);
                        refresh();
                    }).setNegativeButton("Cancel", null).show());
            card.addView(del, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
            list.addView(card, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 6, 0, 6));
        }
    }
}
