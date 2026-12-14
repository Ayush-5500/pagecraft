package app.pagecraft.pdf;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * TIFF, TGA, QOI and PNM (PBM/PGM/PPM) pictures, which Android can't open.
 * TIFF: the first page only; uncompressed, PackBits, LZW, Deflate, JPEG and fax (CCITT) compression.
 * shortcut: no BigTIFF, floating-point or separate-plane TIFF; big pictures are shrunk by skipping pixels.
 */
public final class ImageIn {
    private ImageIn() {}

    public static final class Image {
        public int w, h; // of px
        public int[] px; // ARGB
        public int rotation; // degrees clockwise still to apply
        public boolean alpha;
    }

    /** Decodes a JPEG held inside a TIFF: returns ARGB and fills size with its width and height. */
    public interface Jpeg {
        int[] decode(byte[] data, int[] size) throws IOException;
    }

    private static final String BAD = "This picture is damaged or uses a form Pagecraft can't read";

    /** Whether this is one of these types, in a form that can be read. */
    public static boolean readable(File f) {
        try {
            byte[] head = new byte[18];
            try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
                in.readFully(head);
            }
            if (head[0] == 'q' && head[1] == 'o' && head[2] == 'i' && head[3] == 'f') return true;
            if (head[0] == 'P' && head[1] >= '1' && head[1] <= '6') return true;
            if (tiffMagic(head)) return new Tiff(bytes(f)).supported();
            return isTga(f, head);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return false;
        }
    }

    /** The picture, shrunk so its longest side is less than twice maxSide; null if it is none of these types. */
    public static Image read(File f, int maxSide, Jpeg jpeg) throws IOException {
        byte[] d = bytes(f);
        if (d.length < 8) return null;
        try {
            if (d[0] == 'q' && d[1] == 'o' && d[2] == 'i' && d[3] == 'f') return qoi(d, maxSide);
            if (d[0] == 'P' && d[1] >= '1' && d[1] <= '6') return pnm(d, maxSide);
            if (tiffMagic(d)) return new Tiff(d).read(maxSide, jpeg);
            if (d.length >= 18 && isTga(f, d)) return tga(d, maxSide);
            return null;
        } catch (RuntimeException e) {
            throw new IOException(BAD);
        }
    }

    private static byte[] bytes(File f) throws IOException {
        if (f.length() > 150L << 20) throw new IOException("This picture is too big to open on a phone");
        byte[] d = new byte[(int) f.length()];
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
            in.readFully(d);
        }
        return d;
    }

    private static boolean tiffMagic(byte[] d) {
        return d[0] == 'I' && d[1] == 'I' && d[2] == 42 && d[3] == 0 || d[0] == 'M' && d[1] == 'M' && d[2] == 0 && d[3] == 42;
    }

    /** TGA has no signature, so the name and a sensible header both have to say so. */
    private static boolean isTga(File f, byte[] d) {
        int type = d[2] & 255, bits = d[16] & 255;
        return f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".tga") && (d[1] == 0 || d[1] == 1)
                && (type >= 1 && type <= 3 || type >= 9 && type <= 11) && (bits == 8 || bits == 15 || bits == 16 || bits == 24 || bits == 32);
    }

    /** Where decoders put pixels; keeps every step-th one when the picture is bigger than needed. */
    private static final class Sink {
        final Image img = new Image();
        private final int step;

        Sink(long w, long h, int maxSide) throws IOException {
            if (w <= 0 || h <= 0 || w > 100000 || h > 100000 || w * h > 250_000_000L) throw new IOException(BAD);
            int s = 1;
            while (Math.max(w, h) / (s * 2) >= maxSide) s *= 2;
            step = s;
            img.w = (int) ((w + s - 1) / s);
            img.h = (int) ((h + s - 1) / s);
            img.px = new int[img.w * img.h];
        }

        void set(int x, int y, int argb) {
            if (x % step == 0 && y % step == 0) img.px[y / step * img.w + x / step] = argb;
        }
    }

    private static int argb(int a, int r, int g, int b) { return a << 24 | r << 16 | g << 8 | b; }

    private static int grey(int v) { return argb(255, v, v, v); }

    // ---- QOI ----

    private static Image qoi(byte[] d, int maxSide) throws IOException {
        int w = be32(d, 4), h = be32(d, 8);
        Sink out = new Sink(w, h, maxSide);
        out.img.alpha = d[12] == 4;
        int[] seen = new int[64];
        int r = 0, g = 0, b = 0, a = 255, at = 14, run = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (run > 0) {
                    run--;
                } else {
                    int op = d[at++] & 255;
                    if (op == 0xFE || op == 0xFF) {
                        r = d[at++] & 255;
                        g = d[at++] & 255;
                        b = d[at++] & 255;
                        if (op == 0xFF) a = d[at++] & 255;
                    } else if (op >> 6 == 0) {
                        int c = seen[op];
                        a = c >>> 24;
                        r = c >> 16 & 255;
                        g = c >> 8 & 255;
                        b = c & 255;
                    } else if (op >> 6 == 1) {
                        r = r + (op >> 4 & 3) - 2 & 255;
                        g = g + (op >> 2 & 3) - 2 & 255;
                        b = b + (op & 3) - 2 & 255;
                    } else if (op >> 6 == 2) {
                        int next = d[at++] & 255, dg = (op & 63) - 32;
                        r = r + dg - 8 + (next >> 4) & 255;
                        g = g + dg & 255;
                        b = b + dg - 8 + (next & 15) & 255;
                    } else {
                        run = op & 63;
                    }
                    seen[(r * 3 + g * 5 + b * 7 + a * 11) % 64] = argb(a, r, g, b);
                }
                out.set(x, y, argb(a, r, g, b));
            }
        }
        return out.img;
    }

    private static int be32(byte[] d, int at) {
        return (d[at] & 255) << 24 | (d[at + 1] & 255) << 16 | (d[at + 2] & 255) << 8 | d[at + 3] & 255;
    }

    // ---- PBM, PGM, PPM ----

    private static final class Text {
        final byte[] d;
        int at = 2;

        Text(byte[] d) { this.d = d; }

        private void skip() {
            while (d[at] == '#' || Character.isWhitespace(d[at])) {
                if (d[at] == '#') while (d[at] != '\n') at++;
                else at++;
            }
        }

        int number() throws IOException {
            skip();
            int v = 0, start = at;
            while (at < d.length && d[at] >= '0' && d[at] <= '9') {
                v = v * 10 + d[at++] - '0';
                if (v > 10_000_000) throw new IOException(BAD);
            }
            if (at == start) throw new IOException(BAD);
            return v;
        }

        int digit() { // plain PBM allows the 0s and 1s to run together
            skip();
            return d[at++] - '0';
        }
    }

    private static Image pnm(byte[] d, int maxSide) throws IOException {
        int type = d[1] - '0';
        Text t = new Text(d);
        int w = t.number(), h = t.number();
        boolean bitmap = type == 1 || type == 4, plain = type <= 3, colour = type == 3 || type == 6;
        int max = bitmap ? 1 : t.number();
        if (max < 1 || max > 65535) throw new IOException(BAD);
        Sink out = new Sink(w, h, maxSide);
        int at = t.at + 1; // one blank ends the header
        int[] v = new int[3];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (bitmap) {
                    int bit = plain ? t.digit() : d[at + y * ((w + 7) / 8) + x / 8] >> (7 - x % 8) & 1;
                    out.set(x, y, grey(bit == 1 ? 0 : 255));
                    continue;
                }
                for (int c = 0; c < (colour ? 3 : 1); c++) {
                    int s = plain ? t.number() : max < 256 ? d[at++] & 255 : (d[at++] & 255) << 8 | d[at++] & 255;
                    v[c] = (Math.min(s, max) * 255 + max / 2) / max;
                }
                out.set(x, y, colour ? argb(255, v[0], v[1], v[2]) : grey(v[0]));
            }
        }
        return out.img;
    }

    // ---- TGA ----

    private static Image tga(byte[] d, int maxSide) throws IOException {
        int type = d[2] & 255, bits = d[16] & 255, desc = d[17] & 255;
        int mapFirst = le16(d, 3), mapLength = le16(d, 5), mapBits = d[7] & 255;
        int w = le16(d, 12), h = le16(d, 14);
        boolean rle = type >= 9, mapped = (type & 7) == 1, mono = (type & 7) == 3;
        boolean alpha = (desc & 15) > 0 && (mapped ? mapBits == 32 : bits == 32 || mono && bits == 16);
        int at = 18 + (d[0] & 255);
        int[] map = null;
        if (d[1] == 1) {
            int each = (mapBits + 7) / 8;
            if (mapped) {
                map = new int[mapFirst + mapLength];
                for (int i = 0; i < mapLength; i++) map[mapFirst + i] = tgaColour(d, at + i * each, mapBits, alpha);
            }
            at += mapLength * each;
        }
        Sink out = new Sink(w, h, maxSide);
        out.img.alpha = alpha;
        int size = (bits + 7) / 8, left = 0, value = 0;
        boolean repeat = false;
        for (int i = 0; i < w * h; i++) {
            boolean fetch = true;
            if (rle) {
                if (left == 0) {
                    int c = d[at++] & 255;
                    repeat = c >= 128;
                    left = (c & 127) + 1;
                } else {
                    fetch = !repeat;
                }
                left--;
            }
            if (fetch) {
                if (mapped) value = map[size == 1 ? d[at] & 255 : le16(d, at)];
                else if (mono) value = bits == 16 ? argb(alpha ? d[at + 1] & 255 : 255, d[at] & 255, d[at] & 255, d[at] & 255) : grey(d[at] & 255);
                else value = tgaColour(d, at, bits, alpha);
                at += size;
            }
            int x = i % w, y = i / w;
            out.set((desc & 16) != 0 ? w - 1 - x : x, (desc & 32) != 0 ? y : h - 1 - y, value); // usually bottom row first
        }
        return out.img;
    }

    private static int tgaColour(byte[] d, int at, int bits, boolean alpha) {
        if (bits <= 16) {
            int v = le16(d, at), r = v >> 10 & 31, g = v >> 5 & 31, b = v & 31;
            return argb(255, r << 3 | r >> 2, g << 3 | g >> 2, b << 3 | b >> 2);
        }
        return argb(bits == 32 && alpha ? d[at + 3] & 255 : 255, d[at + 2] & 255, d[at + 1] & 255, d[at] & 255);
    }

    private static int le16(byte[] d, int at) { return d[at] & 255 | (d[at + 1] & 255) << 8; }

    // ---- TIFF ----

    private static final class Tiff {
        private final byte[] d;
        private final boolean little;
        private final java.util.Map<Integer, long[]> tags = new java.util.HashMap<>();
        private byte[] tables; // shared JPEG tables

        Tiff(byte[] d) throws IOException {
            this.d = d;
            little = d[0] == 'I';
            int ifd = (int) num(4, 4);
            int n = (int) num(ifd, 2);
            for (int i = 0; i < n; i++) {
                int e = ifd + 2 + i * 12, tag = (int) num(e, 2), type = (int) num(e + 2, 2);
                long count = num(e + 4, 4);
                int each = type == 3 ? 2 : type == 4 ? 4 : type == 1 || type == 7 ? 1 : 0;
                if (each == 0 || count < 0 || count > d.length) continue;
                int at = count * each <= 4 ? e + 8 : (int) num(e + 8, 4);
                if (tag == 347) {
                    tables = java.util.Arrays.copyOfRange(d, at, at + (int) count);
                    continue;
                }
                if (tag < 254 || tag > 530) continue;
                long[] v = new long[(int) count];
                for (int k = 0; k < v.length; k++) v[k] = num(at + k * each, each);
                tags.put(tag, v);
            }
        }

        private long num(int at, int n) {
            long v = 0;
            for (int i = 0; i < n; i++) v |= (long) (d[at + i] & 255) << 8 * (little ? i : n - 1 - i);
            return v;
        }

        private int tag(int tag, int fallback) {
            long[] v = tags.get(tag);
            return v == null || v.length == 0 ? fallback : (int) v[0];
        }

        boolean supported() {
            int comp = tag(259, 1), bits = tag(258, 1), photo = tag(262, 1), spp = tag(277, 1);
            boolean packing = comp == 1 || comp == 5 || comp == 8 || comp == 32946 || comp == 32773
                    || comp == 7 && bits == 8 || comp >= 2 && comp <= 4 && bits == 1 && spp == 1;
            boolean colours = photo <= 1 || photo == 3 && spp >= 1 && bits <= 8 && tags.containsKey(320)
                    || photo == 2 && spp >= 3 || photo == 5 && spp >= 4 && bits == 8 || photo == 6 && comp == 7;
            // a first page marked as a preview (DNG) must not pass for the photo
            return (tag(254, 0) & 1) == 0 && tag(256, 0) > 0 && tag(257, 0) > 0 && packing && colours && (bits == 1 || bits == 2 || bits == 4 || bits == 8 || bits == 16)
                    && (tag(284, 1) == 1 || spp == 1) && tag(339, 1) == 1 && tag(317, 1) <= 2;
        }

        Image read(int maxSide, Jpeg jpeg) throws IOException {
            if (!supported()) throw new IOException(BAD);
            int w = tag(256, 0), h = tag(257, 0), comp = tag(259, 1), bits = tag(258, 1), photo = tag(262, 1), spp = tag(277, 1);
            int predictor = tag(317, 1), extra = tag(338, 0);
            boolean tiled = tags.containsKey(322);
            int cw = tiled ? tag(322, 0) : w, ch = tiled ? tag(323, 0) : Math.min(tag(278, h) <= 0 ? h : tag(278, h), h);
            long[] offsets = tags.get(tiled ? 324 : 273), counts = tags.get(tiled ? 325 : 279);
            if (cw <= 0 || ch <= 0 || cw > 100000 || offsets == null || spp > 16) throw new IOException(BAD);
            Sink out = new Sink(w, h, maxSide);
            boolean alpha = (photo == 2 && spp >= 4 || photo <= 1 && spp >= 2) && (extra == 1 || extra == 2);
            out.img.alpha = alpha;
            int rot = tag(274, 1);
            out.img.rotation = rot == 3 ? 180 : rot == 6 ? 90 : rot == 8 ? 270 : 0;
            long rowBytes = ((long) cw * spp * bits + 7) / 8;
            if (rowBytes * ch > 200L << 20) throw new IOException("This picture is too big to open on a phone");
            int across = (w + cw - 1) / cw, chunks = across * ((h + ch - 1) / ch);
            long[] map = tags.get(320);
            int top = (1 << bits) - 1;
            int[] s = new int[spp];
            for (int c = 0; c < chunks; c++) {
                int x0 = c % across * cw, y0 = c / across * ch;
                int rows = tiled ? ch : Math.min(ch, h - y0);
                int off = (int) offsets[c];
                int len = counts != null ? (int) Math.min(counts[c], d.length - off) : d.length - off;
                if (comp == 7) {
                    int[] size = new int[2];
                    int[] px = jpeg.decode(wholeJpeg(off, len, photo == 2), size);
                    for (int y = 0; y < Math.min(size[1], h - y0); y++) {
                        for (int x = 0; x < Math.min(size[0], w - x0); x++) out.set(x0 + x, y0 + y, px[y * size[0] + x]);
                    }
                    continue;
                }
                byte[] raw = unpack(comp, off, len, (int) rowBytes, rows, cw);
                for (int y = 0; y < rows && y0 + y < h; y++) {
                    int line = (int) (y * rowBytes);
                    if (predictor == 2) undoDifferences(raw, line, cw * spp, spp, bits);
                    for (int x = 0; x < cw && x0 + x < w; x++) {
                        for (int k = 0; k < spp; k++) {
                            int i = x * spp + k;
                            if (bits == 8) s[k] = raw[line + i] & 255;
                            else if (bits == 16) s[k] = raw[line + i * 2 + (little ? 1 : 0)] & 255; // the top half is enough for 8 bits
                            else s[k] = raw[line + i * bits / 8] >> (8 - bits - i * bits % 8) & top;
                        }
                        out.set(x0 + x, y0 + y, colour(photo, bits, s, map, alpha, extra));
                    }
                }
            }
            return out.img;
        }

        private static int colour(int photo, int bits, int[] s, long[] map, boolean alpha, int extra) {
            int scale = bits >= 8 ? 1 : 255 / ((1 << bits) - 1);
            if (photo == 3) {
                int n = map.length / 3, i = s[0];
                return argb(255, (int) (map[i] >> 8), (int) (map[n + i] >> 8), (int) (map[2 * n + i] >> 8));
            }
            if (photo == 5) {
                int k = 255 - s[3];
                return argb(255, (255 - s[0]) * k / 255, (255 - s[1]) * k / 255, (255 - s[2]) * k / 255);
            }
            int r, g, b, a = 255;
            if (photo == 2) {
                r = s[0] * scale;
                g = s[1] * scale;
                b = s[2] * scale;
                if (alpha) a = s[3] * scale;
            } else {
                r = photo == 0 ? 255 - s[0] * scale : s[0] * scale;
                g = b = r;
                if (alpha) a = s[1] * scale;
            }
            if (alpha && extra == 1 && a > 0 && a < 255) { // colours were already multiplied by the alpha
                r = Math.min(255, r * 255 / a);
                g = Math.min(255, g * 255 / a);
                b = Math.min(255, b * 255 / a);
            }
            return argb(a, r, g, b);
        }

        private void undoDifferences(byte[] raw, int line, int samples, int spp, int bits) {
            if (bits == 8) {
                for (int i = spp; i < samples; i++) raw[line + i] += raw[line + i - spp];
            } else if (bits == 16) {
                int hi = little ? 1 : 0, lo = 1 - hi;
                for (int i = spp; i < samples; i++) {
                    int at = line + i * 2, before = at - spp * 2;
                    int v = ((raw[at + hi] & 255) << 8 | raw[at + lo] & 255) + ((raw[before + hi] & 255) << 8 | raw[before + lo] & 255);
                    raw[at + hi] = (byte) (v >> 8);
                    raw[at + lo] = (byte) v;
                }
            }
        }

        /** A JPEG strip with the shared tables put back in. */
        private byte[] wholeJpeg(int off, int len, boolean rgb) {
            byte[] strip = java.util.Arrays.copyOfRange(d, off, off + len);
            boolean shared = tables != null && tables.length >= 4;
            if (strip.length < 2 || !shared && !rgb) return strip;
            ByteArrayOutputStream o = new ByteArrayOutputStream(strip.length + 1024);
            o.write(strip, 0, 2); // the start mark
            // without this mark, decoders take three colour parts to be YCbCr
            if (rgb) o.write(new byte[]{-1, -18, 0, 14, 'A', 'd', 'o', 'b', 'e', 0, 100, 0, 0, 0, 0, 0}, 0, 16);
            if (shared) o.write(tables, 2, tables.length - 4); // without their own start and end marks
            o.write(strip, 2, strip.length - 2);
            return o.toByteArray();
        }

        private byte[] unpack(int comp, int off, int len, int rowBytes, int rows, int width) throws IOException {
            byte[] out = new byte[rowBytes * rows];
            if (off < 0 || len < 0) throw new IOException(BAD);
            boolean reversed = tag(266, 1) == 2;
            if (comp == 1) {
                System.arraycopy(d, off, out, 0, Math.min(len, out.length));
                if (reversed) for (int i = 0; i < out.length; i++) out[i] = (byte) (Integer.reverse(out[i] & 255) >>> 24);
            } else if (comp == 32773) {
                for (int in = off, at = 0; in < off + len && at < out.length; ) {
                    int n = d[in++];
                    if (n >= 0) {
                        int copy = Math.min(n + 1, out.length - at);
                        System.arraycopy(d, in, out, at, copy);
                        in += n + 1;
                        at += copy;
                    } else if (n != -128) {
                        for (int k = 0; k < 1 - n && at < out.length; k++) out[at++] = d[in];
                        in++;
                    }
                }
            } else if (comp == 5) {
                lzw(off, len, out);
            } else if (comp == 8 || comp == 32946) {
                Inflater z = new Inflater();
                z.setInput(d, off, len);
                try {
                    int at = 0;
                    while (at < out.length) {
                        int n = z.inflate(out, at, out.length - at);
                        if (n == 0) break;
                        at += n;
                    }
                } catch (DataFormatException e) {
                    throw new IOException(BAD);
                } finally {
                    z.end();
                }
            } else {
                new Fax(d, off, len, reversed).decode(comp, tag(292, 0), width, rows, out, rowBytes);
            }
            return out;
        }

        private void lzw(int off, int len, byte[] out) throws IOException {
            int[] from = new int[4096], length = new int[4096]; // each entry is a stretch of what was already written
            int next = 258, width = 9, at = 0, buffer = 0, have = 0, in = off, lastAt = 0, lastLen = 0;
            while (at < out.length) {
                while (have < width && in < off + len) {
                    buffer = buffer << 8 | d[in++] & 255;
                    have += 8;
                }
                if (have < width) return;
                int code = buffer >> (have - width) & (1 << width) - 1;
                have -= width;
                if (code == 257) return;
                if (code == 256) {
                    next = 258;
                    width = 9;
                    lastLen = 0;
                    continue;
                }
                int start = at, n;
                if (code < 256) {
                    out[at++] = (byte) code;
                    n = 1;
                } else {
                    if (code > next || code == next && lastLen == 0) throw new IOException(BAD);
                    int src = code == next ? lastAt : from[code];
                    n = code == next ? lastLen + 1 : length[code];
                    for (int k = 0; k < n && at < out.length; k++) out[at++] = out[src + k];
                }
                if (lastLen > 0 && next < 4096) {
                    from[next] = lastAt;
                    length[next] = lastLen + 1;
                    next++;
                    if (next >= (1 << width) - 1 && width < 12) width++;
                }
                lastAt = start;
                lastLen = n;
            }
        }
    }

    // ---- fax compression (ITU T.4 and T.6) ----

    private static final class Fax {
        // run lengths 0 to 63, then 64, 128 ... 1728
        private static final String WHITE = "00110101 000111 0111 1000 1011 1100 1110 1111 10011 10100 00111 01000 001000 000011 110100 110101 "
                + "101010 101011 0100111 0001100 0001000 0010111 0000011 0000100 0101000 0101011 0010011 0100100 0011000 00000010 00000011 00011010 "
                + "00011011 00010010 00010011 00010100 00010101 00010110 00010111 00101000 00101001 00101010 00101011 00101100 00101101 00000100 00000101 00001010 "
                + "00001011 01010010 01010011 01010100 01010101 00100100 00100101 01011000 01011001 01011010 01011011 01001010 01001011 00110010 00110011 00110100 "
                + "11011 10010 010111 0110111 00110110 00110111 01100100 01100101 01101000 01100111 011001100 011001101 011010010 011010011 011010100 011010101 011010110 "
                + "011010111 011011000 011011001 011011010 011011011 010011000 010011001 010011010 011000 010011011";
        private static final String BLACK = "0000110111 010 11 10 011 0011 0010 00011 000101 000100 0000100 0000101 0000111 00000100 00000111 000011000 "
                + "0000010111 0000011000 0000001000 00001100111 00001101000 00001101100 00000110111 00000101000 00000010111 00000011000 000011001010 000011001011 000011001100 000011001101 000001101000 000001101001 "
                + "000001101010 000001101011 000011010010 000011010011 000011010100 000011010101 000011010110 000011010111 000001101100 000001101101 000011011010 000011011011 000001010100 000001010101 000001010110 000001010111 "
                + "000001100100 000001100101 000001010010 000001010011 000000100100 000000110111 000000111000 000000100111 000000101000 000001011000 000001011001 000000101011 000000101100 000001011010 000001100110 000001100111 "
                + "0000001111 000011001000 000011001001 000001011011 000000110011 000000110100 000000110101 0000001101100 0000001101101 0000001001010 0000001001011 0000001001100 0000001001101 0000001110010 0000001110011 0000001110100 0000001110101 "
                + "0000001110110 0000001110111 0000001010010 0000001010011 0000001010100 0000001010101 0000001011010 0000001011011 0000001100100 0000001100101";
        // 1792, 1856 ... 2560, the same for both colours
        private static final String LONG = "00000001000 00000001100 00000001101 000000010010 000000010011 000000010100 000000010101 000000010110 "
                + "000000010111 000000011100 000000011101 000000011110 000000011111";

        private static final java.util.Map<String, Integer> WHITES = table(WHITE), BLACKS = table(BLACK);

        private static java.util.Map<String, Integer> table(String codes) {
            java.util.Map<String, Integer> m = new java.util.HashMap<>();
            String[] c = codes.split(" ");
            for (int i = 0; i < c.length; i++) m.put(c[i], i < 64 ? i : (i - 63) * 64);
            String[] l = LONG.split(" ");
            for (int i = 0; i < l.length; i++) m.put(l[i], 1792 + i * 64);
            return m;
        }

        private final byte[] d;
        private final int end;
        private final boolean reversed;
        private int bit;

        Fax(byte[] d, int off, int len, boolean reversed) {
            this.d = d;
            this.bit = off * 8;
            this.end = (off + len) * 8;
            this.reversed = reversed;
        }

        private int next() {
            if (bit >= end) return 0;
            int b = d[bit >> 3] >> (reversed ? bit & 7 : 7 - (bit & 7)) & 1;
            bit++;
            return b;
        }

        private int run(boolean black) throws IOException {
            int total = 0;
            java.util.Map<String, Integer> table = black ? BLACKS : WHITES;
            StringBuilder code = new StringBuilder();
            while (true) {
                if (bit >= end) throw new IOException(BAD);
                code.append(next() == 1 ? '1' : '0');
                Integer n = table.get(code.toString());
                if (n != null) {
                    total += n;
                    if (n < 64) return total;
                    code.setLength(0);
                } else if (code.length() > 13) {
                    throw new IOException(BAD);
                }
            }
        }

        /** An end-of-line mark: eleven or more zeros and a one. Leaves the position alone if there is none. */
        private boolean endOfLine() {
            int start = bit, zeros = 0;
            while (bit < end) {
                if (next() == 0) zeros++;
                else if (zeros >= 11) return true;
                else break;
            }
            bit = start;
            return false;
        }

        /** Black pixels come out as 1, as TIFF expects. Lines are kept as the positions where the colour changes. */
        void decode(int comp, int options, int width, int rows, byte[] out, int rowBytes) throws IOException {
            int[] ref = new int[width + 4], cur = new int[width + 4];
            int refN = 0;
            for (int y = 0; y < rows; y++) {
                if (bit >= end) return;
                boolean two = comp == 4;
                if (comp == 3) {
                    endOfLine();
                    if ((options & 1) != 0) two = next() == 0;
                }
                int n = 0, a0 = 0;
                boolean black = false;
                if (two) {
                    int b = 0; // first change in the line above that is past a0
                    boolean first = true;
                    while (a0 < width) {
                        while (b > 0 && ref[b - 1] > a0) b--;
                        while (b < refN && (ref[b] <= a0 && !first || (b & 1) != (black ? 1 : 0))) b++;
                        int b1 = b < refN ? ref[b] : width, b2 = b + 1 < refN ? ref[b + 1] : width;
                        first = false;
                        int shift;
                        if (next() == 1) shift = 0;
                        else if (next() == 1) shift = next() == 1 ? 1 : -1;
                        else if (next() == 1) { // two runs, spelled out
                            int a1 = a0 + run(black);
                            int a2 = a1 + run(!black);
                            if (n + 2 > cur.length || a2 > width || a2 <= a0) throw new IOException(BAD);
                            cur[n++] = a1;
                            cur[n++] = a2;
                            a0 = a2;
                            continue;
                        } else if (next() == 1) { // the line above has a stretch that is skipped over
                            a0 = b2;
                            continue;
                        } else if (next() == 1) shift = next() == 1 ? 2 : -2;
                        else if (next() == 1) shift = next() == 1 ? 3 : -3;
                        else if (bit >= end) break;
                        else throw new IOException(BAD);
                        int a1 = b1 + shift;
                        if (n >= cur.length || a1 < a0 || a1 > width) throw new IOException(BAD);
                        cur[n++] = a1;
                        a0 = a1;
                        black = !black;
                    }
                } else {
                    while (a0 < width) {
                        a0 += run(black);
                        if (n >= cur.length || a0 > width) throw new IOException(BAD);
                        cur[n++] = a0;
                        black = !black;
                    }
                }
                for (int i = 0; i < n; i += 2) {
                    int stop = i + 1 < n ? cur[i + 1] : width;
                    for (int x = cur[i]; x < stop; x++) out[y * rowBytes + x / 8] |= (byte) (128 >> (x % 8));
                }
                int[] swap = ref;
                ref = cur;
                cur = swap;
                refN = n;
                if (comp == 2) bit = (bit + 7) & ~7; // each line starts on a new byte
            }
        }
    }
}
