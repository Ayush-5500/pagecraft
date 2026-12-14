package app.pagecraft;

import android.content.Intent;
import android.graphics.Bitmap;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** One input file (a PDF or a photo) copied into the app's own storage. */
final class Item {
    File file;
    final String name;
    final boolean pdf;
    boolean office; // a Word or PowerPoint file
    // shortcut: only known for files from Pagecraft's own file list; system-picker and shared files can't be replaced
    String source; // where the person's original is
    int pages = 1;
    boolean wasLocked;
    // photos only
    int rotation;
    float[] crop; // left, top, right, bottom as fractions of the rotated photo; null = whole photo
    Bitmap thumbBase;

    Item(File file, String name, boolean pdf) {
        this.file = file;
        this.name = name;
        this.pdf = pdf;
    }

    String baseName() {
        String n = name;
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        n = n.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return n.isEmpty() ? "document" : n;
    }

    static void put(Intent i, List<Item> items) {
        ArrayList<String> paths = new ArrayList<>(), names = new ArrayList<>(), sources = new ArrayList<>();
        int[] pages = new int[items.size()];
        boolean[] pdf = new boolean[items.size()], locked = new boolean[items.size()], office = new boolean[items.size()];
        for (int k = 0; k < items.size(); k++) {
            Item it = items.get(k);
            paths.add(it.file.getPath());
            names.add(it.name);
            sources.add(it.source);
            pages[k] = it.pages;
            pdf[k] = it.pdf;
            locked[k] = it.wasLocked;
            office[k] = it.office;
        }
        i.putStringArrayListExtra("paths", paths);
        i.putStringArrayListExtra("names", names);
        i.putExtra("pages", pages);
        i.putExtra("pdf", pdf);
        i.putExtra("locked", locked);
        i.putExtra("office", office);
        i.putStringArrayListExtra("sources", sources);
    }

    /** Items handed over by another screen, or null. */
    static List<Item> get(Intent i) {
        ArrayList<String> paths = i.getStringArrayListExtra("paths"), names = i.getStringArrayListExtra("names");
        int[] pages = i.getIntArrayExtra("pages");
        boolean[] pdf = i.getBooleanArrayExtra("pdf"), locked = i.getBooleanArrayExtra("locked"), office = i.getBooleanArrayExtra("office");
        if (paths == null || names == null || pages == null || pdf == null || locked == null) return null;
        ArrayList<String> sources = i.getStringArrayListExtra("sources");
        List<Item> out = new ArrayList<>();
        for (int k = 0; k < paths.size(); k++) {
            File f = new File(paths.get(k));
            if (!f.exists()) return null;
            Item it = new Item(f, names.get(k), pdf[k]);
            it.pages = pages[k];
            it.wasLocked = locked[k];
            it.office = office != null && office[k];
            it.source = sources == null ? null : sources.get(k);
            out.add(it);
        }
        return out;
    }
}
