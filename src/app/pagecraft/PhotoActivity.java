package app.pagecraft;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.ExifInterface;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import app.pagecraft.pdf.PhotoInfo;
import app.pagecraft.pdf.Tools;

/** Photos made to fit: "fit" (under a file size), "resize" (passport, signature, any size) and "clean" (hidden location removed). Always new files. */
public final class PhotoActivity extends BaseActivity {
    private static final String[] NAMES = {"Passport photo, 35 × 45 mm", "Visa photo, 2 × 2 inch", "Exam photo, 200 × 230", "Exam signature, 140 × 60", "My own size", "Percent of the size now"};
    private static final int[][] SIZES = {{413, 531}, {600, 600}, {200, 230}, {140, 60}};
    private static final int OWN = 4, PERCENT = 5, FULL = 6000;

    private String mode;
    private List<Item> items = new ArrayList<>();
    private int choice;
    private String kb = "", wide = "", high = "", percent = "50";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        mode = getIntent().getStringExtra("mode");
        if (mode.equals("fit")) kb = "50";
        List<Item> given = Item.get(getIntent());
        if (given != null) items = given;
        show();
        if (items.isEmpty()) choose();
    }

    @Override boolean canRebuild() { return items.isEmpty(); }

    private void choose() {
        pick(PHOTOS, true, uris -> {
            if (uris != null) load(uris, TAKE_PHOTO, got -> {
                if (got.isEmpty()) return;
                items = got;
                show();
            });
        });
    }

    private void show() {
        LinearLayout body = column(mode.equals("fit") ? "Photo under a size" : mode.equals("resize") ? "Resize photos" : "Remove location");
        if (items.isEmpty()) { button(body, "Choose photos", true, this::choose); return; }
        long all = 0;
        for (Item it : items) all += it.file.length();
        if (items.size() == 1) {
            int[] s = size(items.get(0).file);
            info(body, items.get(0).name, (s == null ? "" : s[0] + " × " + s[1] + " · ") + Tools.size(all));
        } else info(body, count(items.size(), "photo"), Tools.size(all) + " altogether");
        if (mode.equals("fit")) {
            body.addView(Ui.text(this, "Each photo must be under (KB):", 15, Ui.TEXT, true));
            EditText e = number(body, kb, s -> kb = s);
            Ui.segmented(this, body, new String[] {"20", "50", "100", "200"}, -1, k -> e.setText(new String[] {"20", "50", "100", "200"}[k]));
            note(body, "\nThe photo is kept as good as that size allows. If it has to, it also gets fewer pixels. 1 MB is 1024 KB.");
            button(body, "Make them smaller", true, () -> {
                long max = max(e);
                if (max > 0) withStorage(() -> run(max));
            });
        } else if (mode.equals("resize")) {
            for (int k = 0; k < NAMES.length; k++) {
                int n = k;
                android.widget.TextView t = Ui.text(this, (k == choice ? "●  " : "○  ") + NAMES[k], 16, k == choice ? Ui.PRIMARY : Ui.TEXT, k == choice);
                t.setPadding(Ui.dp(this, 14), Ui.dp(this, 13), Ui.dp(this, 14), Ui.dp(this, 13));
                Ui.clickable(t, k == choice ? Ui.PRIMARY_SOFT : Ui.CARD, 12, k == choice ? Ui.PRIMARY : Ui.LINE);
                t.setOnClickListener(v -> { choice = n; show(); });
                body.addView(t, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 0, 0, 6));
            }
            EditText w = null, h = null, pc = null;
            if (choice == OWN) {
                body.addView(Ui.text(this, "Width in pixels:", 15, Ui.TEXT, true));
                w = number(body, wide, s -> wide = s);
                body.addView(Ui.text(this, "Height in pixels (empty: keep the shape):", 15, Ui.TEXT, true));
                h = number(body, high, s -> high = s);
            } else if (choice == PERCENT) {
                body.addView(Ui.text(this, "Percent:", 15, Ui.TEXT, true));
                pc = number(body, percent, s -> percent = s);
            }
            body.addView(Ui.text(this, "Also keep it under (KB), if a website asks for that:", 15, Ui.TEXT, true));
            EditText cap = number(body, kb, s -> kb = s);
            note(body, "Rules differ between countries and websites, so check the size yours asks for.");
            EditText fw = w, fh = h, fp = pc;
            button(body, "Next", true, () -> {
                long max = cap.getText().toString().trim().isEmpty() ? Long.MAX_VALUE : max(cap);
                if (max <= 0) return;
                int[] to;
                if (choice == OWN) {
                    int a = whole(fw, 1, 10000, false), b = whole(fh, 1, 10000, true);
                    if (a < 0 || b < 0) return;
                    to = new int[] {a, b};
                } else if (choice == PERCENT) {
                    int a = whole(fp, 1, 400, false);
                    if (a < 0) return;
                    to = new int[] {-a, 0};
                } else to = SIZES[choice];
                if (to[1] > 0) crop(0, to, new ArrayList<>(), max);
                else withStorage(() -> resize(to, null, max));
            });
        } else {
            note(body, "Photos carry hidden details: where and when they were taken, and with which phone. The new copies have none of that, and the picture stays exactly the same.\n\nThe originals are not changed and still have the details, so share the new copies.");
            button(body, "Remove hidden details", true, () -> withStorage(this::clean));
        }
        button(body, "Choose other photos", false, this::choose);
    }

    private EditText number(LinearLayout into, String now, java.util.function.Consumer<String> keep) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(now);
        e.setTextColor(Ui.TEXT);
        e.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) { keep.accept(s.toString()); }
        });
        into.addView(e, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        return e;
    }

    private long max(EditText e) {
        int v = whole(e, 3, 100000, false);
        return v < 0 ? -1 : v * 1024L;
    }

    /** -1 after saying what is wrong; 0 for an empty box that may be empty. */
    private int whole(EditText e, int lo, int hi, boolean mayBeEmpty) {
        String s = e.getText().toString().trim();
        if (s.isEmpty() && mayBeEmpty) return 0;
        try {
            int v = Integer.parseInt(s);
            if (v >= lo && v <= hi) return v;
        } catch (NumberFormatException ex) { /* said below */ }
        e.setError("Type a number from " + lo + " to " + hi);
        e.requestFocus();
        return -1;
    }

    private static int[] size(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        return o.outWidth <= 0 ? null : Images.exifRotation(f) % 180 == 0 ? new int[] {o.outWidth, o.outHeight} : new int[] {o.outHeight, o.outWidth};
    }

    // ---------------- working through the photos ----------------

    private interface Work { byte[] make(int k, Item it) throws IOException; }

    /** Saves what work makes of each photo; one that fails doesn't stop the others. */
    private void each(String title, String suffix, Work work) {
        List<Item> todo = new ArrayList<>(items);
        List<String> failed = new ArrayList<>();
        long[] range = {Long.MAX_VALUE, 0};
        Ui.work(this, title, p -> {
            List<Store.Saved> out = new ArrayList<>();
            for (int k = 0; k < todo.size(); k++) {
                Item it = todo.get(k);
                p.set("Photo " + (k + 1) + " of " + todo.size());
                try {
                    byte[] d = work.make(k, it);
                    String ext = d[0] == (byte) 0x89 ? "png" : "jpg";
                    File f = Store.temp(this, "photo." + ext);
                    try (OutputStream o = new FileOutputStream(f)) { o.write(d); }
                    out.add(Store.save(this, f, it.baseName() + suffix + "." + ext, Store.mimeFor("x." + ext)));
                    range[0] = Math.min(range[0], d.length);
                    range[1] = Math.max(range[1], d.length);
                } catch (Ui.Cancelled e) {
                    throw e;
                } catch (IOException | RuntimeException | OutOfMemoryError e) {
                    failed.add(it.name + ": " + Ui.friendly(e));
                }
            }
            if (out.isEmpty()) throw new IOException("Not done:\n" + TextUtils.join("\n", failed));
            return out;
        }, s -> showSaved(s, (s.size() > 1 ? "Sizes: " + Tools.size(range[0]) + " to " + Tools.size(range[1]) + ". " : "") + "The originals are not changed."
                + (failed.isEmpty() ? "" : "\n\nNot done:\n" + TextUtils.join("\n", failed))));
    }

    private void run(long max) {
        each("Making them smaller", " (small)", (k, it) -> {
            String e = Store.ext(it.name);
            if (it.file.length() <= max && (e.equals("jpg") || e.equals("jpeg"))) return read(it.file); // already fits: the very same picture
            return under(Images.load(it.file, FULL), max, false);
        });
    }

    /** to: width and height, width alone (height 0), or minus a percentage. crops: one for each photo, or null. */
    private void resize(int[] to, List<float[]> crops, long max) {
        each("Resizing", to[1] > 0 ? " (" + to[0] + "x" + to[1] + ")" : " (resized)", (k, it) -> {
            Bitmap b = Images.transform(Images.load(it.file, FULL), 0, crops == null ? null : crops.get(k));
            int w = to[0], h = to[1];
            if (w < 0) { h = Math.round(b.getHeight() * -w / 100f); w = Math.round(b.getWidth() * -w / 100f); }
            else if (h == 0) h = Math.round(b.getHeight() * (w / (float) b.getWidth()));
            w = Math.max(1, w);
            h = Math.max(1, h);
            if ((long) w * h > 50_000_000) throw new IOException("That would be too big for this phone");
            byte[] d = under(scaled(b, w, h), max, true);
            // 300 dots an inch, so a passport photo prints at its real size
            if (d.length > 18 && d[2] == (byte) 0xFF && d[3] == (byte) 0xE0) { d[13] = 1; d[14] = d[16] = 1; d[15] = d[17] = 44; }
            return d;
        });
    }

    /** Halving first keeps fine lines that one big jump would lose. */
    private static Bitmap scaled(Bitmap b, int w, int h) {
        while (b.getWidth() > w * 2 && b.getHeight() > h * 2) b = swap(b, Bitmap.createScaledBitmap(b, b.getWidth() / 2, b.getHeight() / 2, true));
        return swap(b, Bitmap.createScaledBitmap(b, w, h, true));
    }

    private static Bitmap swap(Bitmap old, Bitmap now) {
        if (old != now) old.recycle();
        return now;
    }

    /** The best JPEG no bigger than max bytes. keep: the number of pixels must stay as it is. */
    private static byte[] under(Bitmap b, long max, boolean keep) throws IOException {
        while (true) {
            byte[] d = Images.jpeg(b, 95);
            if (d.length <= max) return d;
            int lo = keep ? 5 : 45, hi = 94; // below 45 a photo looks worse than the same photo with fewer pixels
            byte[] low = Images.jpeg(b, lo);
            if (low.length <= max) {
                while (lo < hi) {
                    int q = (lo + hi + 1) / 2;
                    d = Images.jpeg(b, q);
                    if (d.length <= max) { lo = q; low = d; } else hi = q - 1;
                }
                return low;
            }
            if (keep) throw new IOException("It can't be that small at this number of pixels. Allow more KB.");
            double s = Math.max(0.3, Math.min(0.92, Math.sqrt((double) max / low.length)));
            int w = (int) (b.getWidth() * s), h = (int) (b.getHeight() * s);
            if (w < 24 || h < 24) throw new IOException("It can't be made that small. Allow more KB.");
            b = scaled(b, w, h);
        }
    }

    private void clean() {
        each("Removing hidden details", " (no location)", (k, it) -> {
            int turn = ExifInterface.ORIENTATION_NORMAL;
            try { turn = new ExifInterface(it.file.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1); } catch (IOException | RuntimeException e) { /* it has none */ }
            byte[] d = PhotoInfo.clean(read(it.file), turn);
            return d != null ? d : Images.jpeg(Images.load(it.file, FULL), 95); // HEIC and others are made again as JPEG
        });
    }

    private static byte[] read(File f) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream((int) f.length() + 1);
        try (InputStream in = new FileInputStream(f)) { Store.copy(in, o); }
        return o.toByteArray();
    }

    // ---------------- choosing the part to keep, photo by photo ----------------

    private void crop(int k, int[] to, List<float[]> done, long max) {
        if (k >= items.size()) { cropping = false; show(); withStorage(() -> resize(to, done, max)); return; }
        Ui.work(this, "Opening", p -> Images.load(items.get(k).file, 1600), b -> {
            cropping = true;
            LinearLayout col = Ui.box(this, true);
            col.setBackgroundColor(Ui.BG);
            col.addView(Ui.header(this, items.size() == 1 ? "Choose the part to keep" : "Photo " + (k + 1) + " of " + items.size()));
            CropView v = new CropView(this, b, null, to[0] / (float) to[1]);
            col.addView(v, Ui.lp(Ui.MATCH, 0, 1));
            LinearLayout r = Ui.box(this, false);
            int p = Ui.dp(this, 16);
            r.setPadding(p, Ui.dp(this, 8), p, p);
            r.addView(Ui.button(this, "Cancel", false, x -> onBackPressed()), Ui.margins(this, 0, Ui.WRAP, 1, 0, 0, 4, 0));
            r.addView(Ui.button(this, k + 1 == items.size() ? "Save" : "Next photo", true, x -> {
                done.add(v.crop());
                crop(k + 1, to, done, max);
            }), Ui.margins(this, 0, Ui.WRAP, 1, 4, 0, 0, 0));
            col.addView(r);
            setContentView(col);
        });
    }

    private boolean cropping;

    @Override public void onBackPressed() {
        if (cropping) { cropping = false; show(); } else super.onBackPressed();
    }
}
