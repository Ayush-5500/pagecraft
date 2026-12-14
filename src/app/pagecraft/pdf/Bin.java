package app.pagecraft.pdf;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The recycle bin: a hidden folder on the phone's storage. A binned file sits at
 * bin / time-it-was-binned / where-it-was, so it needs no separate list and survives reinstalling.
 * Nothing here ever writes over a file, and nothing is emptied on its own.
 */
public final class Bin {
    private Bin() {}

    public static final String NAME = ".PagecraftBin";

    /** A real file inside the phone's storage, not already in the bin. */
    public static boolean movable(File root, File f) {
        String p = real(f);
        return f.isFile() && p.startsWith(real(root) + File.separator) && !inside(root, f);
    }

    /** Moves f into the bin. On any failure f stays where it is. */
    public static File put(File root, File f) throws IOException {
        if (!movable(root, f)) throw new IOException("Couldn't move " + f.getName() + " to the Recycle bin, so it was left alone");
        File bin = new File(root, NAME);
        String rel = real(f).substring(real(root).length() + 1);
        long time = System.currentTimeMillis();
        File to = new File(new File(bin, String.valueOf(time)), rel);
        while (to.exists()) to = new File(new File(bin, String.valueOf(++time)), rel);
        to.getParentFile().mkdirs();
        new File(bin, ".nomedia").createNewFile(); // keeps galleries out
        if (!f.renameTo(to)) {
            prune(root, to);
            throw new IOException("Couldn't move " + f.getName() + " to the Recycle bin, so it was left alone");
        }
        return to;
    }

    /** Where a binned file came from. */
    public static File original(File root, File binned) {
        String rel = real(binned).substring(real(new File(root, NAME)).length() + 1);
        return new File(root, rel.substring(rel.indexOf(File.separatorChar) + 1));
    }

    /** When it was binned. */
    public static long when(File root, File binned) {
        String rel = real(binned).substring(real(new File(root, NAME)).length() + 1);
        try {
            return Long.parseLong(rel.substring(0, rel.indexOf(File.separatorChar)));
        } catch (RuntimeException e) {
            return binned.lastModified();
        }
    }

    /** Everything in the bin, newest first. */
    public static List<File> list(File root) {
        List<File> out = new ArrayList<>();
        File[] times = new File(root, NAME).listFiles(File::isDirectory);
        if (times != null) for (File t : times) walk(t, out);
        out.sort((a, b) -> Long.compare(when(root, b), when(root, a)));
        return out;
    }

    private static void walk(File d, List<File> out) {
        File[] all = d.listFiles();
        if (all == null) return;
        for (File f : all) {
            if (f.isDirectory()) walk(f, out);
            else out.add(f);
        }
    }

    /** Puts it back. If the name is taken now, it gets " (1)". */
    public static File restore(File root, File binned) throws IOException {
        if (!inside(root, binned)) throw new IOException("That file isn't in the Recycle bin");
        File to = free(original(root, binned));
        to.getParentFile().mkdirs();
        if (!binned.renameTo(to)) throw new IOException("Couldn't restore " + binned.getName());
        prune(root, binned);
        return to;
    }

    /** Delete for good. Refuses anything that isn't in the bin. */
    public static boolean destroy(File root, File binned) {
        if (!inside(root, binned) || !binned.isFile() || !binned.delete()) return false;
        prune(root, binned);
        return true;
    }

    /**
     * Gives target the contents of with. If target exists, the old one goes to the bin first and
     * comes back should anything fail.
     */
    public static void replace(File root, File target, File with) throws IOException {
        File next = new File(target.getParentFile(), ".pagecraft-new-" + System.nanoTime());
        try {
            try (InputStream in = new FileInputStream(with); OutputStream out = new FileOutputStream(next)) {
                byte[] b = new byte[1 << 16];
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            }
            if (next.length() != with.length() || next.length() == 0) throw new IOException("Couldn't write the new file. Is the phone storage full?");
            File old = target.exists() ? put(root, target) : null;
            if (!next.renameTo(target)) {
                if (old != null) restore(root, old);
                throw new IOException("Couldn't replace " + target.getName() + ". The original is unchanged.");
            }
        } finally {
            if (next.exists()) next.delete(); // only ever our own half-written file
        }
    }

    /** name, or "name (1)" and so on if it is taken. */
    public static File free(File f) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        File out = f;
        for (int i = 1; out.exists(); i++) out = new File(f.getParentFile(), base + " (" + i + ")" + ext);
        return out;
    }

    /** Removes the empty folders left behind inside the bin. */
    private static void prune(File root, File gone) {
        File bin = new File(root, NAME);
        for (File d = gone.getParentFile(); d != null && inside(root, d); d = d.getParentFile()) {
            String[] left = d.list();
            if (left == null || left.length > 0 || !d.delete()) break;
        }
    }

    private static boolean inside(File root, File f) {
        return real(f).startsWith(real(new File(root, NAME)) + File.separator);
    }

    private static String real(File f) {
        try {
            return f.getCanonicalPath();
        } catch (IOException e) {
            return f.getAbsolutePath();
        }
    }
}
