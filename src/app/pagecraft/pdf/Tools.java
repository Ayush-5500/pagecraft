package app.pagecraft.pdf;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Small pure helpers: page ranges, sizes, the "clean scan" filter. */
public final class Tools {
    private Tools() {}

    /**
     * Parses "1-3, 5, 8-" into 0-based inclusive {from, to} ranges.
     * Throws IllegalArgumentException with a message a person can read.
     */
    public static List<int[]> ranges(String text, int pageCount) {
        List<int[]> out = new ArrayList<>();
        String t = text.replace('–', '-').replace('—', '-').replace(" to ", "-").trim();
        if (t.isEmpty()) throw new IllegalArgumentException("Type the pages, for example 1-3, 5");
        for (String part : t.split("[,;]")) {
            String s = part.replace(" ", "");
            if (s.isEmpty()) continue;
            int a, b;
            try {
                int dash = s.indexOf('-');
                if (dash < 0) a = b = Integer.parseInt(s);
                else {
                    a = dash == 0 ? 1 : Integer.parseInt(s.substring(0, dash));
                    b = dash == s.length() - 1 ? pageCount : Integer.parseInt(s.substring(dash + 1));
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("\"" + part.trim() + "\" is not a page number or range");
            }
            if (a < 1 || b < 1 || a > pageCount || b > pageCount)
                throw new IllegalArgumentException("This PDF has pages 1 to " + pageCount + ", but you typed \"" + part.trim() + "\"");
            if (a > b) throw new IllegalArgumentException("\"" + part.trim() + "\" goes backwards; write it as " + b + "-" + a);
            out.add(new int[]{a - 1, b - 1});
        }
        if (out.isEmpty()) throw new IllegalArgumentException("Type the pages, for example 1-3, 5");
        return out;
    }

    public static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.US, bytes < 10L * 1024 * 1024 ? "%.1f MB" : "%.0f MB", bytes / 1048576.0);
        return String.format(Locale.US, "%.2f GB", bytes / 1073741824.0);
    }

    /**
     * Turns a photo of paper into a clean black-on-white page: estimates the paper brightness
     * around each spot (so shadows disappear) and stretches ink to black, paper to white.
     */
    public static void cleanScan(int[] px, int w, int h) {
        int[] gray = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            gray[i] = (((c >> 16) & 255) * 299 + ((c >> 8) & 255) * 587 + (c & 255) * 114) / 1000;
        }
        // paper brightness = brightest value in coarse blocks, then smoothed between blocks
        int bs = Math.max(8, Math.max(w, h) / 40);
        int bw = (w + bs - 1) / bs, bh = (h + bs - 1) / bs;
        int[] bmax = new int[bw * bh];
        for (int y = 0; y < h; y++) {
            int row = (y / bs) * bw;
            for (int x = 0; x < w; x++) {
                int v = gray[y * w + x], k = row + x / bs;
                if (v > bmax[k]) bmax[k] = v;
            }
        }
        // spread a little so a block full of ink borrows its neighbours' paper colour
        int[] bg = new int[bmax.length];
        for (int by = 0; by < bh; by++)
            for (int bx = 0; bx < bw; bx++) {
                int m = 0;
                for (int dy = -1; dy <= 1; dy++)
                    for (int dx = -1; dx <= 1; dx++) {
                        int yy = by + dy, xx = bx + dx;
                        if (yy >= 0 && yy < bh && xx >= 0 && xx < bw) m = Math.max(m, bmax[yy * bw + xx]);
                    }
                bg[by * bw + bx] = Math.max(m, 40);
            }
        for (int y = 0; y < h; y++) {
            double fy = Math.max(0, Math.min(bh - 1, (y + 0.5) / bs - 0.5));
            int y0 = (int) fy, y1 = Math.min(bh - 1, y0 + 1);
            double ty = fy - y0;
            for (int x = 0; x < w; x++) {
                double fx = Math.max(0, Math.min(bw - 1, (x + 0.5) / bs - 0.5));
                int x0 = (int) fx, x1 = Math.min(bw - 1, x0 + 1);
                double tx = fx - x0;
                double b = (bg[y0 * bw + x0] * (1 - tx) + bg[y0 * bw + x1] * tx) * (1 - ty)
                        + (bg[y1 * bw + x0] * (1 - tx) + bg[y1 * bw + x1] * tx) * ty;
                double r = gray[y * w + x] / b;                 // 1.0 = paper
                double v = (r - 0.55) / (0.90 - 0.55);          // ink -> 0, paper -> 1
                int g = (int) Math.round(255 * Math.max(0, Math.min(1, v)));
                px[y * w + x] = 0xFF000000 | (g << 16) | (g << 8) | g;
            }
        }
    }
}
