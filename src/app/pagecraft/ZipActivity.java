package app.pagecraft;

import android.net.Uri;
import android.os.Bundle;
import android.os.StatFs;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import app.pagecraft.pdf.Tools;
import app.pagecraft.pdf.Zips;

/** Makes a ZIP of any files and folders, or shows what is in one and unpacks it. */
public final class ZipActivity extends BaseActivity {
    private static final int SHOWN = 300, MOST = 20000; // rows on screen; files in one ZIP
    private static final long SPARE = 200L << 20; // always left free on the phone

    private final List<Uri> chosen = new ArrayList<>();
    private Item zip;
    private List<String> names; // of the files inside
    private List<Long> sizes;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        List<Item> given = Item.get(getIntent());
        if (given == null || given.isEmpty()) start();
        else if (given.size() == 1 && given.get(0).kind == Store.KIND_ZIP) open(given.get(0));
        else {
            for (Item it : given) { chosen.add(Uri.fromFile(it.file)); known.add(it.name); }
            making();
        }
    }

    /** Names for files handed over by another app, whose copies here are called something else. */
    private final List<String> known = new ArrayList<>();

    private void start() {
        LinearLayout body = column("ZIP files");
        note(body, "A ZIP is one file that holds many others, so they can be sent together.");
        button(body, "Make a ZIP", true, this::add);
        button(body, "Open a ZIP", false, () -> pickKinds(TAKE_ZIP, false, uris -> {
            if (uris != null) load(uris, TAKE_ZIP, got -> { if (!got.isEmpty()) open(got.get(0)); });
        }));
    }

    @Override public void onBackPressed() {
        boolean inside = zip != null || !chosen.isEmpty();
        if (!inside || Item.get(getIntent()) != null) { super.onBackPressed(); return; }
        zip = null;
        chosen.clear();
        known.clear();
        start();
    }

    // ---------------- making one ----------------

    private void add() {
        pickKinds(TAKE_ANY, true, uris -> {
            if (uris == null) return;
            for (Uri u : uris) if (!chosen.contains(u)) { chosen.add(u); known.add(null); }
            making();
        });
    }

    private void making() {
        LinearLayout body = column("Make a ZIP");
        body.addView(Ui.text(this, count(chosen.size(), "thing") + " to put in:", 15, Ui.TEXT, true));
        LinearLayout list = Ui.card(this);
        for (int k = 0; k < Math.min(SHOWN, chosen.size()); k++) {
            boolean folder = isFolder(chosen.get(k));
            list.addView(Ui.text(this, (folder ? "📁  " : "📄  ") + name(k), 15, Ui.TEXT, false));
        }
        if (chosen.size() > SHOWN) list.addView(Ui.text(this, "and " + (chosen.size() - SHOWN) + " more", 15, Ui.MUTED, false));
        body.addView(list, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 6, 0, 6));
        button(body, "Add more", false, this::add);
        body.addView(Ui.text(this, "\nName:", 15, Ui.TEXT, true));
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setTextColor(Ui.TEXT);
        String first = name(0);
        int dot = first.lastIndexOf('.');
        e.setText(chosen.size() == 1 ? dot > 0 && !isFolder(chosen.get(0)) ? first.substring(0, dot) : first : "Files " + stamp());
        body.addView(e, Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        button(body, "Make ZIP", true, () -> {
            String n = e.getText().toString().trim().replaceAll("[\\\\/:*?\"<>|]", "_");
            if (n.isEmpty()) { e.setError("Type a name"); return; }
            withStorage(() -> make(n.toLowerCase(java.util.Locale.ROOT).endsWith(".zip") ? n : n + ".zip"));
        });
    }

    private String name(int k) { return known.get(k) != null ? known.get(k) : Store.displayName(this, chosen.get(k)); }

    private static boolean isFolder(Uri u) { return "file".equals(u.getScheme()) && new File(u.getPath()).isDirectory(); }

    private void make(String name) {
        List<Uri> from = new ArrayList<>(chosen);
        List<String> called = new ArrayList<>(), missed = new ArrayList<>();
        for (int k = 0; k < from.size(); k++) called.add(name(k));
        int[] done = {0};
        Ui.work(this, "Making the ZIP", p -> {
            File out = Store.temp(this, "new.zip");
            try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out), 1 << 16))) {
                Set<String> used = new HashSet<>();
                for (int k = 0; k < from.size(); k++) {
                    Uri u = from.get(k);
                    if (isFolder(u)) folder(z, new File(u.getPath()), Zips.unique(called.get(k), used) + "/", p, done, missed);
                    else try (InputStream in = getContentResolver().openInputStream(u)) {
                        if (in == null) throw new IOException("It can't be opened");
                        put(z, in, Zips.unique(called.get(k), used), System.currentTimeMillis(), p, done);
                    } catch (java.io.FileNotFoundException | SecurityException e) {
                        missed.add(called.get(k));
                    }
                }
            } catch (IOException | RuntimeException e) {
                out.delete();
                throw e;
            }
            if (done[0] == 0) { out.delete(); throw new IOException("There was nothing that could be put in the ZIP"); }
            p.set("Saving…");
            return Store.save(this, out, name, "application/zip");
        }, s -> showSaved(s, count(done[0], "file") + " inside." + (missed.isEmpty() ? "" : "\n\nCouldn't be read and left out:\n" + TextUtils.join("\n", missed.size() > 10 ? missed.subList(0, 10) : missed)
                + (missed.size() > 10 ? "\nand " + (missed.size() - 10) + " more" : ""))));
    }

    private void folder(ZipOutputStream z, File d, String path, Ui.Progress p, int[] done, List<String> missed) throws IOException {
        File[] fs = d.listFiles();
        if (fs == null) { missed.add(path); return; }
        if (fs.length == 0) { z.putNextEntry(new ZipEntry(path)); z.closeEntry(); }
        for (File f : fs) {
            if (f.isDirectory()) { folder(z, f, path + f.getName() + "/", p, done, missed); continue; }
            FileInputStream in;
            try { in = new FileInputStream(f); } catch (java.io.FileNotFoundException e) { missed.add(path + f.getName()); continue; }
            try { put(z, in, path + f.getName(), f.lastModified(), p, done); } finally { in.close(); }
        }
    }

    private void put(ZipOutputStream z, InputStream in, String name, long time, Ui.Progress p, int[] done) throws IOException {
        p.set("File " + (done[0] + 1) + "\n" + name);
        if (new StatFs(getCacheDir().getPath()).getAvailableBytes() < SPARE) throw new IOException("The phone storage is nearly full, so the ZIP wasn't made");
        ZipEntry e = new ZipEntry(name);
        e.setTime(time);
        z.putNextEntry(e);
        byte[] b = new byte[1 << 16];
        for (int n; (n = in.read(b)) > 0; ) {
            p.check();
            z.write(b, 0, n);
        }
        z.closeEntry();
        done[0]++;
    }

    // ---------------- opening one ----------------

    private void open(Item it) {
        Ui.work(this, "Opening", p -> {
            List<String> n = new ArrayList<>();
            List<Long> s = new ArrayList<>();
            try (ZipFile z = Zips.open(it.file)) {
                for (Enumeration<? extends ZipEntry> e = z.entries(); e.hasMoreElements(); ) {
                    ZipEntry x = e.nextElement();
                    if (x.isDirectory()) continue;
                    if (n.size() >= MOST) throw new IOException("This ZIP holds more than " + MOST + " files, which is too many to open here");
                    n.add(x.getName());
                    s.add(x.getSize());
                }
            }
            if (n.isEmpty()) throw new IOException("This ZIP is empty");
            return new Object[] {n, s};
        }, r -> {
            zip = it;
            @SuppressWarnings("unchecked") List<String> n = (List<String>) r[0];
            @SuppressWarnings("unchecked") List<Long> s = (List<Long>) r[1];
            names = n;
            sizes = s;
            inside();
        }, () -> { if (Item.get(getIntent()) != null) start(); });
    }

    private void inside() {
        LinearLayout body = column("Open a ZIP");
        long all = 0;
        for (long s : sizes) all += Math.max(0, s);
        info(body, zip.name, count(names.size(), "file") + " · " + Tools.size(all) + " unpacked");
        button(body, "Unpack all", true, () -> withStorage(this::unpack));
        note(body, "\nOr tap one file to take out just that:");
        for (int k = 0; k < Math.min(SHOWN, names.size()); k++) {
            int n = k;
            TextView t = Ui.text(this, "📄  " + names.get(k) + (sizes.get(k) >= 0 ? "   " + Tools.size(sizes.get(k)) : ""), 15, Ui.TEXT, false);
            int p = Ui.dp(this, 12);
            t.setPadding(p, p, p, p);
            Ui.clickable(t, Ui.CARD, 10, Ui.LINE);
            t.setOnClickListener(v -> withStorage(() -> single(n)));
            body.addView(t, Ui.margins(this, Ui.MATCH, Ui.WRAP, 0, 0, 0, 0, 4));
        }
        if (names.size() > SHOWN) note(body, "and " + (names.size() - SHOWN) + " more. Use \"Unpack all\" to get them.");
    }

    /** Reads no further than the phone has room for, whatever size the ZIP claims. */
    private static final class Careful extends FilterInputStream {
        private final long[] room;
        private final Ui.Progress p;
        Careful(InputStream in, long[] room, Ui.Progress p) { super(in); this.room = room; this.p = p; }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            p.check();
            int n = super.read(b, off, len);
            if (n > 0 && (room[0] -= n) < 0) throw new Full();
            return n;
        }
    }

    private static final class Full extends RuntimeException { // passes through "storage full?" handling without being mistaken for a bad file
        Full() { super("There isn't enough free space on the phone to unpack this ZIP"); }
    }

    private long[] room() { return new long[] {new StatFs(getCacheDir().getPath()).getAvailableBytes() - SPARE}; }

    private void single(int k) {
        Ui.work(this, "Unpacking", p -> {
            String safe = Zips.safe(names.get(k)), name = safe.substring(safe.lastIndexOf('/') + 1);
            File out = Store.temp(this, "unzipped");
            try (ZipFile z = Zips.open(zip.file); InputStream in = new Careful(z.getInputStream(entry(z, k)), room(), p); FileOutputStream o = new FileOutputStream(out)) {
                Store.copy(in, o);
            } catch (Full e) {
                out.delete();
                throw new IOException(e.getMessage());
            }
            String mime = Store.mimeFor(name);
            return Store.save(this, out, name, mime.isEmpty() ? "application/octet-stream" : mime);
        }, s -> showSaved(s, null));
    }

    /** The k-th file; by place and not by name, as two can have the same one. */
    private static ZipEntry entry(ZipFile z, int k) throws IOException {
        for (Enumeration<? extends ZipEntry> e = z.entries(); e.hasMoreElements(); ) {
            ZipEntry x = e.nextElement();
            if (!x.isDirectory() && k-- == 0) return x;
        }
        throw new IOException("That file is no longer in the ZIP");
    }

    private void unpack() {
        String folder = Zips.safe(zip.baseName().replace('/', ' '));
        List<String> failed = new ArrayList<>();
        int[] done = {0};
        Ui.work(this, "Unpacking", p -> {
            long need = 0;
            for (long s : sizes) need += Math.max(0, s);
            long[] room = room();
            if (need > room[0]) throw new IOException("It needs " + Tools.size(need) + ", and the phone doesn't have that much free space");
            try (ZipFile z = Zips.open(zip.file)) {
                for (Enumeration<? extends ZipEntry> e = z.entries(); e.hasMoreElements(); ) {
                    ZipEntry x = e.nextElement();
                    if (x.isDirectory()) continue;
                    p.set("File " + (done[0] + failed.size() + 1) + " of " + names.size());
                    String safe = Zips.safe(x.getName());
                    int cut = safe.lastIndexOf('/');
                    try (InputStream in = new Careful(z.getInputStream(x), room, p)) {
                        Store.saveInto(this, in, cut < 0 ? folder : folder + "/" + safe.substring(0, cut), safe.substring(cut + 1));
                        done[0]++;
                    } catch (IOException ex) {
                        if (room[0] < 0) throw new IOException("The phone ran out of free space. " + count(done[0], "file") + " unpacked before that.");
                        failed.add(safe);
                    }
                }
            }
            if (done[0] == 0) throw new IOException("Nothing in this ZIP could be unpacked");
            return true;
        }, ok -> Ui.alert(this, "Unpacked ✓", count(done[0], "file") + " saved in Download/Pagecraft/" + folder
                + (failed.isEmpty() ? "" : "\n\nDamaged and left out:\n" + TextUtils.join("\n", failed.size() > 10 ? failed.subList(0, 10) : failed))));
    }
}
