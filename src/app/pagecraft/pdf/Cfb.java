package app.pagecraft.pdf;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The container old Office files use (.doc, .ppt): a small file system inside one file.
 * Also the drawing records and pictures that Word 97 and PowerPoint 97 share.
 * Everything here reads an untrusted file, so chains are checked for loops and sizes are capped.
 */
final class Cfb {
    static final long MAX = 100L << 20;

    private final byte[] file;
    private final int sector;
    private int[] fat, miniFat;
    private byte[] mini;
    /** Top-level streams only; embedded objects keep their own inside storages. */
    private final Map<String, long[]> streams = new HashMap<>(); // name -> {start, size}

    static boolean is(File f) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
            return in.length() > 512 && in.readInt() == 0xD0CF11E0;
        }
    }

    Cfb(File f) throws IOException {
        if (f.length() > MAX) throw new IOException("This file is too big to convert on a phone");
        file = java.nio.file.Files.readAllBytes(f.toPath());
        int shift = u16(file, 30);
        if (file.length < 512 || (shift != 9 && shift != 12)) throw damaged();
        sector = 1 << shift;
        int sectors = file.length / sector;

        int fatCount = s32(file, 44);
        if (fatCount < 0 || fatCount > sectors) throw damaged();
        List<Integer> where = new ArrayList<>();
        for (int i = 0; i < 109 && where.size() < fatCount; i++) where.add(s32(file, 76 + 4 * i));
        int next = s32(file, 68);
        for (int guard = 0; where.size() < fatCount && next >= 0 && guard <= sectors; guard++) {
            int at = offset(next);
            for (int i = 0; i < sector / 4 - 1 && where.size() < fatCount; i++) where.add(s32(file, at + 4 * i));
            next = s32(file, at + sector - 4);
        }
        fat = new int[where.size() * (sector / 4)];
        for (int k = 0; k < where.size(); k++) {
            int at = offset(where.get(k));
            for (int i = 0; i < sector / 4; i++) fat[k * (sector / 4) + i] = s32(file, at + 4 * i);
        }

        byte[] dir = chain(s32(file, 48), -1);
        if (dir.length < 128) throw damaged();
        byte[] mf = chain(s32(file, 60), -1);
        miniFat = new int[mf.length / 4];
        for (int i = 0; i < miniFat.length; i++) miniFat[i] = s32(mf, 4 * i);
        int rootStart = s32(dir, 116), rootSize = s32(dir, 120);
        mini = rootSize > 0 ? chain(rootStart, rootSize) : new byte[0];

        Deque<Integer> todo = new ArrayDeque<>();
        Set<Integer> seen = new HashSet<>();
        todo.add(s32(dir, 76));
        while (!todo.isEmpty()) {
            int id = todo.pop();
            if (id < 0 || (long) id * 128 + 128 > dir.length || !seen.add(id)) continue;
            int at = id * 128, len = Math.min(64, u16(dir, at + 64));
            String name = new String(dir, at, Math.max(0, len - 2), "UTF-16LE");
            if (dir[at + 66] == 2) streams.put(name, new long[] {s32(dir, at + 116), s32(dir, at + 120) & 0xffffffffL});
            todo.add(s32(dir, at + 68));
            todo.add(s32(dir, at + 72));
        }
    }

    static IOException damaged() { return new IOException("This file is damaged and couldn't be read"); }

    private int offset(int n) throws IOException {
        long at = (n + 1L) * sector;
        if (n < 0 || at + sector > file.length) {
            // the last sector of a file may be cut short
            if (n >= 0 && at < file.length) return (int) at;
            throw damaged();
        }
        return (int) at;
    }

    private byte[] chain(int start, long size) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int n = start, guard = file.length / sector + 1;
        while (n >= 0 && (size < 0 || out.size() < size)) {
            if (guard-- < 0) throw damaged();
            int at = offset(n);
            out.write(file, at, Math.min(sector, file.length - at));
            n = n < fat.length ? fat[n] : -2;
        }
        byte[] d = out.toByteArray();
        return size >= 0 && d.length > size ? Arrays.copyOf(d, (int) size) : d;
    }

    boolean has(String name) { return streams.containsKey(name); }

    /** The stream's bytes, or an empty array when there is no such stream. */
    byte[] stream(String name) throws IOException {
        long[] s = streams.get(name);
        if (s == null || s[1] == 0) return new byte[0];
        if (s[1] > file.length) throw damaged();
        if (s[1] >= 4096) return chain((int) s[0], s[1]);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int n = (int) s[0], guard = mini.length / 64 + 1;
        while (n >= 0 && out.size() < s[1]) {
            if (guard-- < 0 || (n + 1) * 64L > mini.length) throw damaged();
            out.write(mini, n * 64, 64);
            n = n < miniFat.length ? miniFat[n] : -2;
        }
        return Arrays.copyOf(out.toByteArray(), (int) Math.min(out.size(), s[1]));
    }

    // ---------------- numbers, little end first; reading past the end gives 0 ----------------

    static int u8(byte[] d, int at) { return at >= 0 && at < d.length ? d[at] & 255 : 0; }

    static int u16(byte[] d, int at) { return u8(d, at) | u8(d, at + 1) << 8; }

    static int s16(byte[] d, int at) { return (short) u16(d, at); }

    static int s32(byte[] d, int at) { return u16(d, at) | u16(d, at + 2) << 16; }

    // ---------------- drawing records ----------------

    /** One record: an 8-byte head (version, instance, type, length) and a body that may hold more records. */
    static final class Rec {
        final int ver, inst, type, body, end;

        private Rec(byte[] d, int at, int limit) {
            ver = u8(d, at) & 15;
            inst = u16(d, at) >> 4;
            type = u16(d, at + 2);
            body = at + 8;
            long len = s32(d, at + 4) & 0xffffffffL;
            end = (int) Math.min(limit, body + len);
        }

        static Rec at(byte[] d, int at, int limit) {
            limit = Math.min(limit, d.length);
            return at >= 0 && at + 8 <= limit ? new Rec(d, at, limit) : null;
        }

        static List<Rec> in(byte[] d, int from, int to) {
            List<Rec> out = new ArrayList<>();
            for (Rec r = at(d, from, to); r != null; r = at(d, r.end, to)) out.add(r);
            return out;
        }

        List<Rec> kids(byte[] d) { return in(d, body, end); }

        Rec kid(byte[] d, int type) {
            for (Rec r : kids(d)) if (r.type == type) return r;
            return null;
        }
    }

    /** A shape's settings, by property number. */
    static Map<Integer, Integer> options(byte[] d, Rec shape) {
        Map<Integer, Integer> m = new HashMap<>();
        for (Rec r : shape.kids(d)) {
            if (r.type != 0xF00B && r.type != 0xF121 && r.type != 0xF122) continue;
            for (int i = 0; i < r.inst && r.body + 6 * i + 6 <= r.end; i++) {
                m.put(u16(d, r.body + 6 * i) & 0x3FFF, s32(d, r.body + 6 * i + 2));
            }
        }
        return m;
    }

    // ---------------- pictures ----------------

    static final class Img {
        final byte[] data;
        final String ext;

        Img(byte[] data, String ext) { this.data = data; this.ext = ext; }
    }

    /** The picture inside one blip record; null for drawings (EMF, WMF) and anything else that cannot be shown. */
    static Img blip(byte[] d, Rec r) {
        if (r == null) return null;
        if (r.type == 0xF01D || r.type == 0xF02A) return cut(d, r, new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}, "jpg");
        if (r.type == 0xF01E) return cut(d, r, new byte[] {(byte) 0x89, 'P', 'N', 'G'}, "png");
        if (r.type != 0xF01F) return null;
        // a bitmap without its file header: put one back
        int from = r.body + ((r.inst & 1) != 0 ? 33 : 17), head = s32(d, from), bits = u16(d, from + 14), used = s32(d, from + 32);
        if (head < 40 || from >= r.end) return null;
        int colours = bits <= 8 ? (used > 0 && used <= 256 ? used : 1 << bits) * 4 : s32(d, from + 16) == 3 && head == 40 ? 12 : 0;
        int len = r.end - from;
        byte[] out = new byte[14 + len];
        out[0] = 'B';
        out[1] = 'M';
        for (int i = 0; i < 4; i++) {
            out[2 + i] = (byte) (out.length >> 8 * i);
            out[10 + i] = (byte) (14 + head + colours >> 8 * i);
        }
        System.arraycopy(d, from, out, 14, len);
        return new Img(out, "bmp");
    }

    private static Img cut(byte[] d, Rec r, byte[] sign, String ext) {
        for (int i = r.body + 16; i < Math.min(r.end - sign.length, r.body + 80); i++) {
            int k = 0;
            while (k < sign.length && d[i + k] == sign[k]) k++;
            if (k == sign.length) return new Img(Arrays.copyOfRange(d, i, r.end), ext);
        }
        return null;
    }

    /**
     * The picture store of a drawing group, in order (shapes name pictures by their place in it, from 1).
     * A picture is either inside its entry or at an offset in the other stream.
     */
    static List<Img> store(byte[] d, Rec group, byte[] other) {
        List<Img> out = new ArrayList<>();
        Rec store = group == null ? null : group.kid(d, 0xF001);
        if (store == null) return out;
        for (Rec e : store.kids(d)) {
            if (e.type != 0xF007) { out.add(blip(d, e)); continue; }
            int inside = e.body + 36 + u8(d, e.body + 33);
            if (inside + 8 <= e.end) out.add(blip(d, Rec.at(d, inside, e.end)));
            else out.add(blip(other, Rec.at(other, s32(d, e.body + 28), other.length)));
        }
        return out;
    }
}
