package app.pagecraft;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import app.pagecraft.pdf.Bin;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Copying files in, temporary files, and saving results to Download / Pictures. */
final class Store {
    private Store() {}

    static final String FOLDER = "Pagecraft";

    static File dir(Context c, String sub) {
        File d = new File(sub.equals("out") ? c.getFilesDir() : c.getCacheDir(), sub);
        d.mkdirs();
        return d;
    }

    static File temp(Context c, String name) {
        return new File(dir(c, "work"), UUID.randomUUID().toString().substring(0, 8) + "_" + name);
    }

    static String displayName(Context c, Uri u) {
        String n = null;
        try (Cursor cur = c.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) n = cur.getString(0);
        } catch (RuntimeException e) { /* some apps don't answer; use the path */ }
        if (n == null) n = u.getLastPathSegment();
        if (n == null || n.trim().isEmpty()) n = "file";
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);
        return n;
    }

    static final int KIND_OTHER = 0, KIND_PDF = 1, KIND_PHOTO = 2, KIND_OFFICE = 3, KIND_SHEET = 4, KIND_ZIP = 5;

    /** Photo types Pagecraft can open (some only on newer Android, some with its own decoders). */
    static final String PHOTO_EXT = "jpg|jpeg|jfif|jpe|png|webp|heic|heif|hif|avif|gif|bmp|dib|tif|tiff|dng|ico|cur|wbmp|tga|qoi|ppm|pgm|pbm|pnm";
    static final String OFFICE_EXT = "docx|docm|dotx|doc|dot|pptx|pptm|ppsx|potx|ppt|pps|pot", SHEET_EXT = "xlsx|xlsm|xls";

    static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
    }

    static int kind(String name, String mime) {
        String e = ext(name);
        if (e.equals("pdf") || "application/pdf".equals(mime)) return KIND_PDF;
        if (e.matches(OFFICE_EXT)) return KIND_OFFICE;
        if (e.matches(SHEET_EXT)) return KIND_SHEET;
        if (e.equals("zip")) return KIND_ZIP;
        if (e.matches(PHOTO_EXT) || (mime != null && mime.startsWith("image/"))) return KIND_PHOTO;
        if (mime == null || !e.isEmpty()) return KIND_OTHER; // a name that says something else wins over a vague type
        if (mime.contains("spreadsheetml") || mime.contains("ms-excel")) return KIND_SHEET;
        if (mime.equals("application/zip") || mime.equals("application/x-zip-compressed")) return KIND_ZIP;
        if ((mime.contains("msword") || mime.contains("powerpoint") || mime.contains("officedocument"))) return KIND_OFFICE;
        return KIND_OTHER;
    }

    /** True for Word files (new or old), false for PowerPoint. */
    static boolean isWord(String name) { return ext(name).startsWith("do"); }

    static String mimeFor(String name) {
        switch (ext(name)) {
            case "pdf": return "application/pdf";
            case "docx": case "docm": return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "dotx": return "application/vnd.openxmlformats-officedocument.wordprocessingml.template";
            case "doc": case "dot": return "application/msword";
            case "pptx": case "pptm": return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "ppsx": return "application/vnd.openxmlformats-officedocument.presentationml.slideshow";
            case "potx": return "application/vnd.openxmlformats-officedocument.presentationml.template";
            case "ppt": case "pps": case "pot": return "application/vnd.ms-powerpoint";
            case "xlsx": case "xlsm": return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "xls": return "application/vnd.ms-excel";
            case "zip": return "application/zip";
            case "jpg": case "jpeg": case "jfif": case "jpe": return "image/jpeg";
            case "png": return "image/png";
            case "webp": return "image/webp";
            case "heic": case "hif": return "image/heic";
            case "heif": return "image/heif";
            case "avif": return "image/avif";
            case "gif": return "image/gif";
            case "bmp": case "dib": return "image/bmp";
            case "tif": case "tiff": return "image/tiff";
            case "dng": return "image/x-adobe-dng";
            case "ico": case "cur": return "image/x-icon";
            default: {
                String m = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext(name));
                return m == null ? "" : m;
            }
        }
    }

    static String mime(Context c, Uri u, String name) {
        String m = null;
        try { m = c.getContentResolver().getType(u); } catch (RuntimeException ignored) { /* unknown */ }
        if (m == null || m.isEmpty() || m.equals("application/octet-stream")) m = mimeFor(name);
        return m == null ? "" : m;
    }

    /** Copies a picked or shared file into the app (shared files often can't be read twice). */
    static File copyIn(Context c, Uri u, String name) throws IOException {
        File f = new File(dir(c, "in"), UUID.randomUUID().toString().substring(0, 8) + "_" + name.replaceAll("[\\\\/:*?\"<>|]", "_"));
        try (InputStream in = c.getContentResolver().openInputStream(u); OutputStream out = new FileOutputStream(f)) {
            if (in == null) throw new IOException("Couldn't open " + name);
            copy(in, out);
        } catch (SecurityException e) {
            throw new IOException("This app isn't allowed to read " + name + ". Try sharing it again.");
        }
        if (f.length() == 0) throw new IOException("The file " + name + " is empty");
        return f;
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[1 << 16];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
    }

    /** Deletes leftovers from earlier runs. */
    static void cleanup(Context c) {
        long old = System.currentTimeMillis() - 24L * 3600 * 1000;
        for (String sub : new String[]{"in", "work", "out"}) deleteOld(dir(c, sub), old);
    }

    private static void deleteOld(File d, long before) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                deleteOld(f, before);
                String[] left = f.list();
                if (left == null || left.length == 0) f.delete();
            } else if (f.lastModified() < before) {
                f.delete();
            }
        }
    }

    static final class Saved {
        String name;
        long size;
        String mime;
        File copy; // private copy used for Open / Share
        String where;
    }

    /** As save, or with an original given (only after the person chose it): replaces that file, keeping its name. */
    static Saved save(Context c, File tmp, String fileName, String mime, File original) throws IOException {
        if (original == null) return save(c, tmp, fileName, mime);
        Saved s = new Saved();
        s.mime = mime;
        s.size = tmp.length();
        Bin.replace(Files.root(), original, tmp);
        s.name = original.getName();
        s.where = original.getParent().replace(Files.root().getPath(), "Phone") + "\n\nThe old one is in the Recycle bin.";
        MediaScannerConnection.scanFile(c, new String[]{original.getPath()}, new String[]{mime}, null);
        return finish(c, s, tmp, original.getPath());
    }

    /** Saves tmp as fileName in Download/Pagecraft (PDFs) or Pictures/Pagecraft (images). */
    static Saved save(Context c, File tmp, String fileName, String mime) throws IOException {
        Saved s = new Saved();
        s.mime = mime;
        s.size = tmp.length();
        s.where = (mime.startsWith("image/") ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_DOWNLOADS) + "/" + FOLDER;
        String at; // where History finds it again
        try (InputStream in = new FileInputStream(tmp)) { at = place(c, in, s.where, fileName, mime, s); }
        return finish(c, s, tmp, at);
    }

    /** Saves one of many files in Download/Pagecraft/sub, without listing each in History. */
    static void saveInto(Context c, InputStream in, String sub, String fileName) throws IOException {
        // the phone's own type for the name: with any other, it would add a second ending to the name
        String mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext(fileName));
        place(c, in, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER + (sub.isEmpty() ? "" : "/" + sub), fileName, mime == null ? "application/octet-stream" : mime, new Saved());
    }

    /** Writes a new file in a public folder; never over another one. Returns where it is and sets the name it got. */
    private static String place(Context c, InputStream in, String folder, String fileName, String mime, Saved s) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = c.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, folder);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri coll = folder.startsWith(Environment.DIRECTORY_PICTURES) ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    : MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            Uri u = cr.insert(coll, v);
            if (u == null) throw new IOException("Couldn't save the file. Is the phone storage full?");
            try (OutputStream out = cr.openOutputStream(u)) {
                if (out == null) throw new IOException("Couldn't save the file");
                copy(in, out);
            } catch (Ui.Cancelled e) {
                cr.delete(u, null, null);
                throw e;
            } catch (IOException | RuntimeException e) {
                cr.delete(u, null, null);
                throw new IOException("Couldn't save the file. Is the phone storage full?", e);
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(u, v, null, null);
            s.name = fileName;
            try (Cursor cur = cr.query(u, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (cur != null && cur.moveToFirst() && !cur.isNull(0)) s.name = cur.getString(0); // Android may add " (1)"
            } catch (RuntimeException ignored) { /* keep our name */ }
            return u.toString();
        }
        File d = new File(Environment.getExternalStorageDirectory(), folder);
        d.mkdirs();
        File f = unique(d, fileName);
        try (OutputStream out = new FileOutputStream(f)) {
            copy(in, out);
        } catch (IOException | Ui.Cancelled e) {
            f.delete();
            if (e instanceof Ui.Cancelled) throw (Ui.Cancelled) e;
            throw new IOException("Couldn't save the file. Is the phone storage full?", e);
        }
        MediaScannerConnection.scanFile(c, new String[]{f.getPath()}, new String[]{mime}, null);
        s.name = f.getName();
        return f.getPath();
    }

    private static Saved finish(Context c, Saved s, File tmp, String at) throws IOException {
        File keep = new File(new File(dir(c, "out"), UUID.randomUUID().toString().substring(0, 8)), s.name);
        keep.getParentFile().mkdirs();
        if (!tmp.renameTo(keep)) {
            try (InputStream in = new FileInputStream(tmp); OutputStream out = new FileOutputStream(keep)) { copy(in, out); }
            tmp.delete();
        }
        s.copy = keep;
        History.add(c, s.name, s.mime, s.where, at);
        return s;
    }

    private static File unique(File d, String name) {
        File f = new File(d, name);
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; f.exists(); i++) f = new File(d, base + " (" + i + ")" + ext);
        return f;
    }

    /** A copy of an open file that other apps may read. */
    static Saved shareable(Context c, File f, String name) throws IOException {
        Saved s = new Saved();
        s.name = name;
        s.mime = mimeFor(name);
        s.copy = new File(new File(dir(c, "out"), UUID.randomUUID().toString().substring(0, 8)), name.replaceAll("[\\\\/:*?\"<>|]", "_"));
        s.copy.getParentFile().mkdirs();
        try (InputStream in = new FileInputStream(f); OutputStream out = new FileOutputStream(s.copy)) { copy(in, out); }
        return s;
    }

    static void open(Activity a, Saved s) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        if ("application/pdf".equals(s.mime)) i.setClass(a, OpenActivity.class); // straight into our own reader
        i.setDataAndType(ShareProvider.uri(a, s.copy), s.mime);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            a.startActivity(i);
        } catch (ActivityNotFoundException e) {
            Ui.toast(a, "No app on this phone can open it. The file is saved in " + s.where);
        }
    }

    static void share(Activity a, List<Saved> list) {
        Intent i;
        if (list.size() == 1) {
            i = new Intent(Intent.ACTION_SEND);
            i.setType(list.get(0).mime);
            i.putExtra(Intent.EXTRA_STREAM, ShareProvider.uri(a, list.get(0).copy));
        } else {
            i = new Intent(Intent.ACTION_SEND_MULTIPLE);
            ArrayList<Uri> uris = new ArrayList<>();
            for (Saved s : list) uris.add(ShareProvider.uri(a, s.copy));
            i.setType(list.get(0).mime);
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            a.startActivity(Intent.createChooser(i, "Share"));
        } catch (ActivityNotFoundException e) {
            Ui.toast(a, "No app on this phone can share it");
        }
    }
}
