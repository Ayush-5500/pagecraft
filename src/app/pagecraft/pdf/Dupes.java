package app.pagecraft.pdf;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Finding duplicate files, and the rule that a delete never takes every copy. */
public final class Dupes {
    private Dupes() {}

    /** Called between files and while reading; throw from it to cancel. */
    public interface Tick { void tick(int done, int total); }

    /** Groups of files with identical contents: same size first, then SHA-256. Unreadable files are left out. */
    public static List<List<File>> exact(List<File> files, Tick t) {
        Map<Long, List<File>> bySize = new HashMap<>();
        for (File f : files) if (f.length() > 0) bySize.computeIfAbsent(f.length(), k -> new ArrayList<>()).add(f);
        int total = 0, done = 0;
        for (List<File> l : bySize.values()) if (l.size() > 1) total += l.size();
        List<List<File>> out = new ArrayList<>();
        for (List<File> same : bySize.values()) {
            if (same.size() < 2) continue;
            Map<String, List<File>> byHash = new LinkedHashMap<>();
            for (File f : same) {
                t.tick(++done, total);
                try {
                    byHash.computeIfAbsent(sha256(f, t, done, total), k -> new ArrayList<>()).add(f);
                } catch (IOException e) { /* can't read it, so can't call it a duplicate */ }
            }
            for (List<File> g : byHash.values()) if (g.size() > 1) out.add(g);
        }
        return out;
    }

    private static String sha256(File f, Tick t, int done, int total) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) {
                md.update(b, 0, n);
                t.tick(done, total);
            }
            return new java.math.BigInteger(1, md.digest()).toString(16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** dHash of a 9x8 grey picture: one bit per "left pixel brighter than right". */
    public static long dhash(int[] grey9x8) {
        long h = 0;
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++) h = (h << 1) | (grey9x8[y * 9 + x] > grey9x8[y * 9 + x + 1] ? 1 : 0);
        return h;
    }

    /**
     * Index groups whose hashes are within maxBits of the group's first member (not chained,
     * so very different pictures can't end up together through in-between ones).
     */
    public static List<List<Integer>> similar(List<Long> hashes, int maxBits) {
        boolean[] used = new boolean[hashes.size()];
        List<List<Integer>> out = new ArrayList<>();
        // shortcut: compares every pair, fine for some thousands of photos; bucket by hash bits beyond that
        for (int i = 0; i < hashes.size(); i++) {
            if (used[i]) continue;
            List<Integer> g = new ArrayList<>();
            g.add(i);
            for (int j = i + 1; j < hashes.size(); j++) {
                if (!used[j] && Long.bitCount(hashes.get(i) ^ hashes.get(j)) <= maxBits) {
                    used[j] = true;
                    g.add(j);
                }
            }
            if (g.size() > 1) out.add(g);
        }
        return out;
    }

    /**
     * What may be deleted: the ticked files of each group, but nothing from a group where no
     * unticked copy still exists on disk.
     */
    public static List<File> deletable(List<List<File>> groups, java.util.Set<File> ticked) {
        List<File> out = new ArrayList<>();
        for (List<File> g : groups) {
            boolean keeps = false;
            for (File f : g) if (!ticked.contains(f) && f.isFile()) keeps = true;
            if (!keeps) continue;
            for (File f : g) if (ticked.contains(f)) out.add(f);
        }
        return out;
    }
}
