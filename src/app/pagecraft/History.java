package app.pagecraft;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** What was saved, newest first. Kept on this phone only; never touches the files themselves. */
final class History {
    private History() {}

    // shortcut: a JSON list rewritten on each save, capped at 200; use a database if it must hold more
    private static final int MAX = 200;

    private static SharedPreferences p(Context c) {
        return c.getApplicationContext().getSharedPreferences("history", Context.MODE_PRIVATE);
    }

    static JSONArray all(Context c) {
        try { return new JSONArray(p(c).getString("list", "[]")); } catch (JSONException e) { return new JSONArray(); }
    }

    /** at: the content:// address of the saved file, or its path on Android 9 and older. */
    static synchronized void add(Context c, String name, String mime, String where, String at) {
        try {
            JSONArray old = all(c), l = new JSONArray();
            l.put(new JSONObject().put("name", name).put("mime", mime).put("where", where).put("at", at).put("time", System.currentTimeMillis()));
            for (int i = 0; i < old.length() && l.length() < MAX; i++) l.put(old.get(i));
            p(c).edit().putString("list", l.toString()).apply();
        } catch (JSONException e) { /* the file is saved; only the note about it is lost */ }
    }

    static synchronized void clear(Context c) { p(c).edit().clear().apply(); }
}
