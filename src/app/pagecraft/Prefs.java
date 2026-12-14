package app.pagecraft;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The user's settings. */
final class Prefs {
    private Prefs() {}

    static final int THEME_SYSTEM = 0, THEME_LIGHT = 1, THEME_DARK = 2;

    private static SharedPreferences p(Context c) {
        return c.getApplicationContext().getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static int theme(Context c) { return p(c).getInt("theme", THEME_SYSTEM); }
    static void setTheme(Context c, int v) { p(c).edit().putInt("theme", v).apply(); }

    /** Compress level picked first: 0 Tidy, 1 Small, 2 Medium, 3 Strong. */
    static int compressLevel(Context c) { return p(c).getInt("compress", 2); }
    static void setCompressLevel(Context c, int v) { p(c).edit().putInt("compress", v).apply(); }

    /** Photos to PDF page size: 0 = A4 with border, 1 = same as photo. */
    static int photoPage(Context c) { return p(c).getInt("photoPage", 0); }
    static void setPhotoPage(Context c, int v) { p(c).edit().putInt("photoPage", v).apply(); }

    /** How long a signature stays unlocked, in seconds (0 = ask every time). */
    static int unlockSeconds(Context c) { return p(c).getInt("unlock", 120); }
    static void setUnlockSeconds(Context c, int v) { p(c).edit().putInt("unlock", v).apply(); }

    /** Tool ids in the order the user wants them on the home screen. */
    static List<String> toolOrder(Context c) {
        String s = p(c).getString("order", "");
        List<String> l = new ArrayList<>();
        if (!s.isEmpty()) l.addAll(Arrays.asList(s.split(",")));
        return l;
    }

    static void setToolOrder(Context c, List<String> ids) { p(c).edit().putString("order", String.join(",", ids)).apply(); }

    static List<String> hiddenTools(Context c) {
        String s = p(c).getString("hidden", "");
        List<String> l = new ArrayList<>();
        if (!s.isEmpty()) l.addAll(Arrays.asList(s.split(",")));
        return l;
    }

    static void setHiddenTools(Context c, List<String> ids) { p(c).edit().putString("hidden", String.join(",", ids)).apply(); }

    /** Whether we already explained the "All files access" permission. */
    static boolean askedFiles(Context c) { return p(c).getBoolean("askedFiles", false); }
    static void setAskedFiles(Context c) { p(c).edit().putBoolean("askedFiles", true).apply(); }
}
