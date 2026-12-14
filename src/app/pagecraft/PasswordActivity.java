package app.pagecraft;

import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;


/** Lock a PDF with a password, or remove the password from a locked one. */
public final class PasswordActivity extends BaseActivity {
    private LinearLayout body;
    private Item item;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Ui.box(this, true);
        col.setBackgroundColor(Ui.BG);
        col.addView(Ui.header(this, "Password"));
        ScrollView sv = new ScrollView(this);
        body = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        body.setPadding(p, 0, p, p);
        sv.addView(body);
        col.addView(sv, Ui.lp(Ui.MATCH, 0, 1));
        setContentView(col);
        showEmpty();
        List<Item> given = Item.get(getIntent());
        if (given != null && !given.isEmpty()) show(given.get(0));
        else pickOnePdf(this::show);
    }

    private void showEmpty() {
        body.removeAllViews();
        TextView t = Ui.text(this, "Choose a PDF. If it has a password, you can remove it. If it doesn't, you can add one.", 15, Ui.MUTED, false);
        t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 16));
        body.addView(t);
        body.addView(Ui.button(this, "Choose a PDF", true, v -> pickOnePdf(this::show)), Ui.lp(Ui.MATCH, Ui.WRAP, 0));
    }

    private void show(Item it) {
        item = it;
        body.removeAllViews();
        LinearLayout info = Ui.card(this);
        info.addView(Ui.text(this, it.name, 16, Ui.TEXT, true));
        info.addView(Ui.text(this, it.pages + " page" + (it.pages == 1 ? "" : "s") + (it.wasLocked ? " · 🔒 has a password" : " · no password"), 14, Ui.MUTED, false));
        body.addView(info, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 0, 0, 16));
        if (it.wasLocked) {
            body.addView(Ui.text(this, "You typed the right password, so the lock can be removed. The new copy will open without a password.", 15, Ui.TEXT, false));
            body.addView(Ui.button(this, "Remove password", true, v -> unlock()), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 16, 0, 0));
        } else {
            body.addView(Ui.text(this, "Choose a password. Anyone opening the PDF will need it.", 15, Ui.TEXT, false));
            EditText p1 = Ui.passwordField(this, "Password"), p2 = Ui.passwordField(this, "Type it again");
            body.addView(p1);
            body.addView(p2);
            body.addView(Ui.showPassword(this, p1, p2));
            TextView warn = Ui.text(this, "Write the password down somewhere safe. If it's forgotten, the PDF can't be opened — not even by this app.", 13, Ui.DANGER, false);
            warn.setPadding(0, Ui.dp(this, 8), 0, 0);
            body.addView(warn);
            body.addView(Ui.button(this, "Lock PDF", true, v -> lock(p1, p2)), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 16, 0, 0));
        }
        body.addView(Ui.button(this, "Choose another PDF", false, v -> pickOnePdf(this::show)), Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 8, 0, 0));
    }

    private void unlock() {
        withStorage(() -> askHow(item, original -> Ui.work(this, "Removing password", p -> {
            // the file was already opened with the password and saved without it
            File copy = Store.temp(this, "unlocked.pdf");
            try (java.io.InputStream in = new java.io.FileInputStream(item.file); java.io.OutputStream out = new java.io.FileOutputStream(copy)) {
                Store.copy(in, out);
            }
            List<Store.Saved> s = new ArrayList<>();
            s.add(Store.save(this, copy, item.baseName().replace(" (locked)", "") + " (no password).pdf", "application/pdf", original));
            return s;
        }, s -> showSaved(s, null))));
    }

    private void lock(EditText e1, EditText e2) {
        String pw = e1.getText().toString();
        if (pw.length() < 4) { e1.setError("Use at least 4 characters"); return; }
        for (int i = 0; i < pw.length(); i++) {
            char c = pw.charAt(i);
            if (c < 32 || c > 126) { e1.setError("Use English letters, numbers and symbols only (other characters may not work in all PDF apps)"); return; }
        }
        if (!pw.equals(e2.getText().toString())) { e2.setError("The two passwords are different"); return; }
        withStorage(() -> askHow(item, original -> Ui.work(this, "Locking", p -> {
            List<File> in = new ArrayList<>();
            in.add(item.file);
            Jobs.Out o = Jobs.writePdf(this, in, Jobs::allPages, pw, item.pages, p);
            List<Store.Saved> s = new ArrayList<>();
            s.add(Store.save(this, o.file, item.baseName() + " (locked).pdf", "application/pdf", original));
            return new Object[]{s, o.pictures};
        }, r -> {
            @SuppressWarnings("unchecked") List<Store.Saved> s = (List<Store.Saved>) ((Object[]) r)[0];
            showSaved(s, "Locked with AES encryption." + ((Boolean) ((Object[]) r)[1] ? " This file was unusual, so its pages were saved as pictures." : ""));
        })));
    }
}
