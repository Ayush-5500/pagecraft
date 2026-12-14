package app.pagecraft.pdf;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/** BMP, ICO, TIFF and GIF files, which Android can't write itself. */
public final class ImageOut {
    private ImageOut() {}

    /** 24-bit BMP; px is ARGB, already flattened (alpha is ignored). */
    public static void bmp(int[] px, int w, int h, OutputStream out) throws IOException {
        int row = (w * 3 + 3) & ~3;
        out.write('B');
        out.write('M');
        le(out, 54 + row * h, 4);
        le(out, 0, 4);
        le(out, 54, 4);
        le(out, 40, 4);
        le(out, w, 4);
        le(out, h, 4);
        le(out, 1, 2);
        le(out, 24, 2);
        le(out, 0, 4);
        le(out, row * h, 4);
        le(out, 2835, 4);
        le(out, 2835, 4);
        le(out, 0, 4);
        le(out, 0, 4);
        byte[] line = new byte[row];
        for (int y = h - 1; y >= 0; y--) { // bottom row first
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                line[x * 3] = (byte) p;
                line[x * 3 + 1] = (byte) (p >> 8);
                line[x * 3 + 2] = (byte) (p >> 16);
            }
            out.write(line);
        }
    }

    /** An icon holding one PNG; w and h must be 1 to 256. */
    public static void ico(byte[] png, int w, int h, OutputStream out) throws IOException {
        if (w < 1 || h < 1 || w > 256 || h > 256) throw new IllegalArgumentException("Icon size " + w + "x" + h);
        le(out, 0, 2);
        le(out, 1, 2);
        le(out, 1, 2);
        out.write(w & 0xff); // 256 is stored as 0
        out.write(h & 0xff);
        out.write(0);
        out.write(0);
        le(out, 1, 2);
        le(out, 32, 2);
        le(out, png.length, 4);
        le(out, 22, 4);
        out.write(png);
    }

    /** Uncompressed 24-bit TIFF; px is ARGB, already flattened. */
    public static void tiff(int[] px, int w, int h, OutputStream out) throws IOException {
        out.write('I');
        out.write('I');
        le(out, 42, 2);
        le(out, 8, 4);
        // tag, type (3 = short, 4 = long, 5 = fraction), count, value or offset; data starts at 180
        int[][] tags = {{256, 4, 1, w}, {257, 4, 1, h}, {258, 3, 3, 158}, {259, 3, 1, 1}, {262, 3, 1, 2}, {273, 4, 1, 180},
                {277, 3, 1, 3}, {278, 4, 1, h}, {279, 4, 1, w * h * 3}, {282, 5, 1, 164}, {283, 5, 1, 172}, {296, 3, 1, 2}};
        le(out, tags.length, 2);
        for (int[] t : tags) {
            le(out, t[0], 2);
            le(out, t[1], 2);
            le(out, t[2], 4);
            le(out, t[3], 4);
        }
        le(out, 0, 4);
        for (int i = 0; i < 3; i++) le(out, 8, 2);
        for (int i = 0; i < 2; i++) {
            le(out, 72, 4);
            le(out, 1, 4);
        }
        byte[] line = new byte[w * 3];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                line[x * 3] = (byte) (p >> 16);
                line[x * 3 + 1] = (byte) (p >> 8);
                line[x * 3 + 2] = (byte) p;
            }
            out.write(line);
        }
    }

    /** GIF with at most 256 colours; px is ARGB, already flattened. */
    public static void gif(int[] px, int w, int h, OutputStream out) throws IOException {
        if (w < 1 || h < 1 || w > 65535 || h > 65535) throw new IllegalArgumentException("GIF size " + w + "x" + h);
        int[] pal = new int[256];
        byte[] idx = new byte[w * h];
        if (!exact(px, pal, idx)) {
            medianCut(px, pal);
            dither(px, w, h, pal, idx);
        }
        out.write(new byte[]{'G', 'I', 'F', '8', '9', 'a'});
        le(out, w, 2);
        le(out, h, 2);
        out.write(0xF7); // one table of 256 colours
        out.write(0);
        out.write(0);
        for (int c : pal) {
            out.write(c >> 16);
            out.write(c >> 8);
            out.write(c);
        }
        out.write(',');
        le(out, 0, 4);
        le(out, w, 2);
        le(out, h, 2);
        out.write(0);
        lzw(idx, out);
        out.write(';');
    }

    /** Keeps the colours as they are when there are 256 or fewer. */
    private static boolean exact(int[] px, int[] pal, byte[] idx) {
        HashMap<Integer, Integer> seen = new HashMap<>();
        for (int i = 0; i < idx.length; i++) {
            int c = px[i] & 0xffffff;
            Integer k = seen.get(c);
            if (k == null) {
                if (seen.size() == 256) return false;
                k = seen.size();
                seen.put(c, k);
                pal[k] = c;
            }
            idx[i] = (byte) (int) k;
        }
        return true;
    }

    /** Picks 256 colours by repeatedly halving the most spread-out group of colours (5 bits a channel). */
    private static void medianCut(int[] px, int[] pal) {
        int[] count = new int[32768];
        long[][] sum = new long[3][32768]; // the true colours, so a palette entry isn't rounded to 5 bits
        for (int p : px) {
            int k = (p >> 9 & 0x7c00) | (p >> 6 & 0x3e0) | (p >> 3 & 31);
            count[k]++;
            for (int c = 0; c < 3; c++) sum[c][k] += p >> (16 - 8 * c) & 255;
        }
        int[] all = new int[32768];
        int n = 0;
        for (int k = 0; k < 32768; k++) if (count[k] > 0) all[n++] = k;
        List<int[]> boxes = new ArrayList<>();
        boxes.add(Arrays.copyOf(all, n));
        while (boxes.size() < 256) {
            int best = -1, shift = 0;
            long score = 0;
            for (int i = 0; i < boxes.size(); i++) {
                int[] b = boxes.get(i);
                if (b.length < 2) continue;
                long pixels = 0;
                for (int k : b) pixels += count[k];
                for (int s = 0; s <= 10; s += 5) {
                    int lo = 31, hi = 0;
                    for (int k : b) {
                        lo = Math.min(lo, k >> s & 31);
                        hi = Math.max(hi, k >> s & 31);
                    }
                    if ((hi - lo) * pixels > score) {
                        score = (hi - lo) * pixels;
                        best = i;
                        shift = s;
                    }
                }
            }
            if (best < 0) break;
            int[] b = boxes.get(best);
            long[] order = new long[b.length];
            long total = 0, run = 0;
            for (int i = 0; i < b.length; i++) {
                order[i] = (long) (b[i] >> shift & 31) << 32 | b[i];
                total += count[b[i]];
            }
            Arrays.sort(order);
            int cut = 0;
            while (cut < b.length - 1 && run * 2 < total) run += count[(int) order[cut++]];
            cut = Math.max(1, cut);
            int[] low = new int[cut], high = new int[b.length - cut];
            for (int i = 0; i < b.length; i++) {
                if (i < cut) low[i] = (int) order[i];
                else high[i - cut] = (int) order[i];
            }
            boxes.set(best, low);
            boxes.add(high);
        }
        for (int i = 0; i < boxes.size(); i++) {
            long r = 0, g = 0, bl = 0, t = 0;
            for (int k : boxes.get(i)) {
                r += sum[0][k];
                g += sum[1][k];
                bl += sum[2][k];
                t += count[k];
            }
            if (t > 0) pal[i] = (int) (r / t << 16 | g / t << 8 | bl / t);
        }
    }

    /** Floyd-Steinberg: spreads each pixel's colour error over its neighbours so smooth areas don't band. */
    private static void dither(int[] px, int w, int h, int[] pal, byte[] idx) {
        int[] near = new int[32768];
        Arrays.fill(near, -1);
        int[] err = new int[(w + 2) * 3], next = new int[(w + 2) * 3];
        int[] v = new int[3];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                for (int c = 0; c < 3; c++) v[c] = Math.max(0, Math.min(255, (p >> (16 - 8 * c) & 255) + err[(x + 1) * 3 + c] / 16));
                int key = v[0] >> 3 << 10 | v[1] >> 3 << 5 | v[2] >> 3;
                if (near[key] < 0) near[key] = nearest(pal, v[0], v[1], v[2]);
                int k = near[key];
                idx[y * w + x] = (byte) k;
                for (int c = 0; c < 3; c++) {
                    int e = v[c] - (pal[k] >> (16 - 8 * c) & 255);
                    err[(x + 2) * 3 + c] += e * 7;
                    next[x * 3 + c] += e * 3;
                    next[(x + 1) * 3 + c] += e * 5;
                    next[(x + 2) * 3 + c] += e;
                }
            }
            int[] swap = err;
            err = next;
            next = swap;
            Arrays.fill(next, 0);
        }
    }

    private static int nearest(int[] pal, int r, int g, int b) {
        int best = 0, least = Integer.MAX_VALUE;
        for (int i = 0; i < pal.length; i++) {
            int dr = r - (pal[i] >> 16 & 255), dg = g - (pal[i] >> 8 & 255), db = b - (pal[i] & 255);
            int d = dr * dr + dg * dg + db * db;
            if (d < least) {
                least = d;
                best = i;
            }
        }
        return best;
    }

    /** GIF's LZW: codes of 9 to 12 bits, in blocks of up to 255 bytes. */
    private static void lzw(byte[] idx, OutputStream out) throws IOException {
        out.write(8);
        Bits bits = new Bits(out);
        int[] dict = new int[4096 * 256]; // (code, next byte) -> longer code; 0 = none yet
        int next = 258, size = 9, prefix = idx[0] & 255;
        bits.put(256, size);
        for (int i = 1; i < idx.length; i++) {
            int k = idx[i] & 255, longer = dict[prefix << 8 | k];
            if (longer != 0) {
                prefix = longer;
                continue;
            }
            bits.put(prefix, size);
            if (next < 4096) {
                if (next == 1 << size) size++;
                dict[prefix << 8 | k] = next++;
            } else {
                bits.put(256, size);
                Arrays.fill(dict, 0);
                next = 258;
                size = 9;
            }
            prefix = k;
        }
        bits.put(prefix, size);
        if (next == 1 << size && size < 12) size++;
        bits.put(257, size);
        bits.end();
    }

    private static final class Bits {
        private final OutputStream out;
        private final byte[] block = new byte[255];
        private int used, acc, n;

        Bits(OutputStream out) { this.out = out; }

        void put(int code, int size) throws IOException {
            acc |= code << n;
            n += size;
            while (n >= 8) {
                add(acc);
                acc >>>= 8;
                n -= 8;
            }
        }

        private void add(int b) throws IOException {
            block[used++] = (byte) b;
            if (used == 255) flush();
        }

        private void flush() throws IOException {
            if (used == 0) return;
            out.write(used);
            out.write(block, 0, used);
            used = 0;
        }

        void end() throws IOException {
            if (n > 0) add(acc);
            flush();
            out.write(0);
        }
    }

    private static void le(OutputStream o, int v, int bytes) throws IOException {
        for (int i = 0; i < bytes; i++) o.write(v >>> (8 * i));
    }
}
