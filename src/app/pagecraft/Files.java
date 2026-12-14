package app.pagecraft;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.Settings;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** "All files access": lets Pagecraft show its own tick-box file list and look for duplicates. */
final class Files {
    private Files() {}

    static final int REQ = 78;

    static boolean allowed(Context c) {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    /** Opens the phone's permission screen (Android 11+) or asks directly (older phones). */
    static void request(Activity a) {
        Prefs.setAskedFiles(a);
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + a.getPackageName()));
                a.startActivity(i);
            } catch (ActivityNotFoundException e) {
                try {
                    a.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (ActivityNotFoundException e2) {
                    Ui.toast(a, "Open Settings › Apps › Pagecraft › Permissions and allow access to all files");
                }
            }
        } else {
            a.requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ);
        }
    }

    /** Opens the phone's file manager. Phones differ, so try several ways; resolveActivity would be blind to other apps. */
    static void openManager(Activity a) {
        List<Intent> ways = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29) ways.add(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_FILES));
        ways.add(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage("com.sec.android.app.myfiles"));
        ways.add(new Intent(Intent.ACTION_VIEW).setDataAndType(
                DocumentsContract.buildRootUri("com.android.externalstorage.documents", "primary"), "vnd.android.document/root"));
        for (Intent i : ways) {
            try {
                a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (ActivityNotFoundException | SecurityException e) { /* try the next way */ }
        }
        Ui.alert(a, "Couldn't open it", "Open the Files or My Files app from your phone's app list.");
    }

    static File root() { return Environment.getExternalStorageDirectory(); }
}
