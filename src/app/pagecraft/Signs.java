package app.pagecraft;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Saved signatures and initials: PNG files in the app's private storage, never backed up. */
final class Signs {
    private Signs() {}

    static final class Sign {
        final String id, label;
        final File file;
        Sign(String id, String label, File file) { this.id = id; this.label = label; this.file = file; }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("signs", Context.MODE_PRIVATE); }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "signs");
        d.mkdirs();
        return d;
    }

    static List<Sign> all(Context c) {
        List<Sign> out = new ArrayList<>();
        for (String id : prefs(c).getString("ids", "").split(",")) {
            if (id.isEmpty()) continue;
            File f = new File(dir(c), id + ".png");
            if (f.isFile()) out.add(new Sign(id, prefs(c).getString("label_" + id, "Signature"), f));
        }
        return out;
    }

    static void add(Context c, Bitmap b, String label) throws IOException {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        File f = new File(dir(c), id + ".png");
        try (FileOutputStream out = new FileOutputStream(f)) {
            if (!b.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("Couldn't save the signature");
        }
        String ids = prefs(c).getString("ids", "");
        prefs(c).edit().putString("ids", ids.isEmpty() ? id : ids + "," + id).putString("label_" + id, label).apply();
    }

    static void delete(Context c, Sign s) {
        StringBuilder sb = new StringBuilder();
        for (Sign o : all(c)) if (!o.id.equals(s.id)) sb.append(sb.length() == 0 ? "" : ",").append(o.id);
        prefs(c).edit().putString("ids", sb.toString()).remove("label_" + s.id).apply();
        s.file.delete();
    }

    static Bitmap load(Sign s) { return BitmapFactory.decodeFile(s.file.getPath()); }

    static boolean setupDone(Context c) { return prefs(c).getBoolean("setup_done", false); }

    static void markSetupDone(Context c) { prefs(c).edit().putBoolean("setup_done", true).apply(); }
}
