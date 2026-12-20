package app.pagecraft.pdf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Finding a sheet of paper or an open book in a photo, and cleaning the picture up. Pixels are ARGB. */
public final class Scan {
    private Scan() {}

    private static final int SIDE = 240; // photos are looked at this small: fast, and print becomes texture instead of edges

    /**
     * The four corners of the paper (top left, top right, bottom right, bottom left; x, y as fractions), or null.
     * Looks for long straight edges, then for the four of them that make the most believable page.
     */
    public static float[] corners(int[] px, int w0, int h0) {
        double f = Math.min(1, SIDE / (double) Math.max(w0, h0));
        int w = Math.max(1, (int) Math.round(w0 * f)), h = Math.max(1, (int) Math.round(h0 * f));
        if (w < 40 || h < 40) return null;
        float[][] ch = shrink(px, w0, h0, w, h);
        float[] gx = new float[w * h], gy = new float[w * h], mag = new float[w * h];
        for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
            int i = y * w + x;
            for (float[] c : ch) { // the colour channel with the clearest edge wins
                float a = c[i - w + 1] + 2 * c[i + 1] + c[i + w + 1] - c[i - w - 1] - 2 * c[i - 1] - c[i + w - 1];
                float b = c[i + w - 1] + 2 * c[i + w] + c[i + w + 1] - c[i - w - 1] - 2 * c[i - w] - c[i - w + 1];
                float m = (float) Math.hypot(a, b);
                if (m > mag[i]) { mag[i] = m; gx[i] = a; gy[i] = b; }
            }
        }
        float[] sorted = mag.clone();
        Arrays.sort(sorted);
        float strong = Math.max(14, Math.min(60, sorted[(int) (sorted.length * 0.9)]));

        // vote for lines x cos t + y sin t = r, each edge point only for lines along its own direction
        int turns = 180, reach = (int) Math.ceil(Math.hypot(w, h));
        float[][] votes = new float[turns][2 * reach + 1];
        double[] cos = new double[turns], sin = new double[turns];
        for (int t = 0; t < turns; t++) { cos[t] = Math.cos(Math.toRadians(t)); sin[t] = Math.sin(Math.toRadians(t)); }
        for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
            int i = y * w + x;
            if (mag[i] < strong) continue;
            int t0 = (int) Math.round(Math.toDegrees(Math.atan2(gy[i], gx[i])));
            for (int d = -4; d <= 4; d++) {
                int t = ((t0 + d) % 180 + 180) % 180;
                votes[t][(int) Math.round(x * cos[t] + y * sin[t]) + reach] += Math.min(1, mag[i] / (2 * strong));
            }
        }
        List<double[]> sides = peaks(votes, reach, cos, sin, false, w, h), tops = peaks(votes, reach, cos, sin, true, w, h);
        // a page that runs off one edge of the photo ends at that edge
        sides.add(new double[] {1, 0, 0, 1}); sides.add(new double[] {1, 0, w - 1, 1});
        tops.add(new double[] {0, 1, 0, 1}); tops.add(new double[] {0, 1, h - 1, 1});

        double best = 0;
        double[] found = null;
        for (int a = 0; a < sides.size(); a++) for (int b = a + 1; b < sides.size(); b++)
            for (int c = 0; c < tops.size(); c++) for (int d = c + 1; d < tops.size(); d++) {
                double[] l = sides.get(a), r = sides.get(b), t = tops.get(c), u = tops.get(d);
                if (l[3] + r[3] + t[3] + u[3] > 1) continue; // at most one side may be the photo's own edge
                if (at(l, h / 2.0, true) > at(r, h / 2.0, true)) { double[] s = l; l = r; r = s; }
                if (at(t, w / 2.0, false) > at(u, w / 2.0, false)) { double[] s = t; t = u; u = s; }
                double[] q = new double[8];
                if (!cross(l, t, q, 0) || !cross(r, t, q, 2) || !cross(r, u, q, 4) || !cross(l, u, q, 6)) continue;
                double size = good(q, w, h);
                if (size < 0.12) continue;
                double worst = 1, sum = 0;
                double[][] line = {t, r, u, l};
                for (int k = 0; k < 4; k++) {
                    double s = line[k][3] > 0 ? 0.45
                            : support(mag, gx, gy, w, h, q[2 * k], q[2 * k + 1], q[(2 * k + 2) % 8], q[(2 * k + 3) % 8], strong);
                    worst = Math.min(worst, s);
                    sum += s;
                }
                if (worst < 0.4) continue;
                double score = (sum / 4 + worst) * (0.45 + Math.sqrt(size));
                if (score > best) { best = score; found = q; }
            }
        if (found == null) return null;
        float[] out = new float[8];
        for (int k = 0; k < 4; k++) {
            out[2 * k] = (float) Math.max(0, Math.min(1, (found[2 * k] + 0.5) / w));
            out[2 * k + 1] = (float) Math.max(0, Math.min(1, (found[2 * k + 1] + 0.5) / h));
        }
        return out;
    }

    /** The three colours, averaged down to w x h and softened a little. */
    private static float[][] shrink(int[] px, int w0, int h0, int w, int h) {
        float[][] c = new float[3][w * h];
        for (int y = 0; y < h; y++) {
            int y0 = y * h0 / h, y1 = Math.max(y0 + 1, (y + 1) * h0 / h);
            for (int x = 0; x < w; x++) {
                int x0 = x * w0 / w, x1 = Math.max(x0 + 1, (x + 1) * w0 / w), step = Math.max(1, Math.min(y1 - y0, x1 - x0) / 4);
                long r = 0, g = 0, b = 0;
                int n = 0;
                for (int yy = y0; yy < y1; yy += step) for (int xx = x0; xx < x1; xx += step) {
                    int p = px[yy * w0 + xx];
                    r += p >> 16 & 255; g += p >> 8 & 255; b += p & 255;
                    n++;
                }
                int i = y * w + x;
                c[0][i] = r / (float) n; c[1][i] = g / (float) n; c[2][i] = b / (float) n;
            }
        }
        for (int k = 0; k < 3; k++) {
            float[] s = c[k], o = s.clone();
            for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                o[i] = (4 * s[i] + 2 * (s[i - 1] + s[i + 1] + s[i - w] + s[i + w]) + s[i - w - 1] + s[i - w + 1] + s[i + w - 1] + s[i + w + 1]) / 16;
            }
            c[k] = o;
        }
        return c;
    }

    /** The strongest lines that run roughly across (or down), well apart from each other: {cos, sin, r, 0}. */
    private static List<double[]> peaks(float[][] votes, int reach, double[] cos, double[] sin, boolean across, int w, int h) {
        List<double[]> out = new ArrayList<>();
        List<int[]> taken = new ArrayList<>();
        float least = (across ? w : h) * 0.12f;
        while (out.size() < 10) {
            float top = least;
            int bt = -1, br = 0;
            for (int t = 0; t < 180; t++) {
                if ((t > 45 && t < 135) != across) continue;
                for (int r = 1; r < 2 * reach; r++) {
                    float v = votes[t][r] + 0.5f * (votes[t][r - 1] + votes[t][r + 1]);
                    if (v <= top) continue;
                    boolean near = false;
                    for (int[] k : taken) {
                        int dt = Math.abs(t - k[0]), rr = r - reach;
                        if (dt > 90) { dt = 180 - dt; rr = -rr; }
                        if (dt < 8 && Math.abs(rr - k[1]) < 7) { near = true; break; }
                    }
                    if (!near) { top = v; bt = t; br = r - reach; }
                }
            }
            if (bt < 0) break;
            taken.add(new int[] {bt, br});
            out.add(new double[] {cos[bt], sin[bt], br, 0});
        }
        return out;
    }

    private static double at(double[] line, double v, boolean down) {
        return down ? (line[2] - v * line[1]) / nonzero(line[0]) : (line[2] - v * line[0]) / nonzero(line[1]);
    }

    private static double nonzero(double v) { return Math.abs(v) < 1e-6 ? 1e-6 : v; }

    private static boolean cross(double[] a, double[] b, double[] q, int k) {
        double det = a[0] * b[1] - a[1] * b[0];
        if (Math.abs(det) < 0.3) return false;
        q[k] = (a[2] * b[1] - a[1] * b[2]) / det;
        q[k + 1] = (a[0] * b[2] - a[2] * b[0]) / det;
        return true;
    }

    /** The share of the photo a four-sided shape covers, or 0 when it can't be a page. */
    private static double good(double[] q, int w, int h) {
        double area = 0;
        for (int k = 0; k < 4; k++) {
            double x = q[2 * k], y = q[2 * k + 1], x1 = q[(2 * k + 2) % 8], y1 = q[(2 * k + 3) % 8], x2 = q[(2 * k + 4) % 8], y2 = q[(2 * k + 5) % 8];
            if (x < -0.04 * w || y < -0.04 * h || x > 1.04 * w || y > 1.04 * h) return 0;
            double ax = x1 - x, ay = y1 - y, bx = x2 - x1, by = y2 - y1, la = Math.hypot(ax, ay), lb = Math.hypot(bx, by);
            if (la < 0.15 * Math.min(w, h) || lb < 0.15 * Math.min(w, h)) return 0;
            if (ax * by - ay * bx <= 0 || Math.abs(ax * bx + ay * by) / (la * lb) > 0.6) return 0; // folded over, or a corner far from square
            area += x * y1 - x1 * y;
        }
        double top = Math.hypot(q[2] - q[0], q[3] - q[1]), bottom = Math.hypot(q[4] - q[6], q[5] - q[7]),
                left = Math.hypot(q[6] - q[0], q[7] - q[1]), right = Math.hypot(q[4] - q[2], q[5] - q[3]);
        if (Math.min(top, bottom) / Math.max(top, bottom) < 0.5 || Math.min(left, right) / Math.max(left, right) < 0.5) return 0;
        return area / 2 / (w * (double) h);
    }

    /** How much of a side really has an edge under it, 0 to 1. */
    private static double support(float[] mag, float[] gx, float[] gy, int w, int h, double x0, double y0, double x1, double y1, float strong) {
        double len = Math.hypot(x1 - x0, y1 - y0), nx = -(y1 - y0) / len, ny = (x1 - x0) / len;
        int n = (int) Math.max(8, len), hit = 0;
        for (int k = 0; k < n; k++) {
            double x = x0 + (x1 - x0) * (k + 0.5) / n, y = y0 + (y1 - y0) * (k + 0.5) / n;
            boolean ok = false;
            for (int d = -2; d <= 2 && !ok; d++) {
                int xx = (int) Math.round(x + d * nx), yy = (int) Math.round(y + d * ny);
                if (xx < 1 || yy < 1 || xx >= w - 1 || yy >= h - 1) continue;
                int i = yy * w + xx;
                ok = mag[i] >= strong * 0.6 && Math.abs(gx[i] * nx + gy[i] * ny) > 0.85 * mag[i];
            }
            if (ok) hit++;
        }
        return hit / (double) n;
    }

    /** Where the fold of an open book is, as a fraction of the width of the straightened photo; 0.5 when it doesn't show. */
    public static float fold(int[] px, int w, int h) {
        int n = Math.min(w, 400);
        double[] col = new double[n];
        int[] v = new int[60];
        for (int x = 0; x < n; x++) {
            int xx = x * w / n;
            for (int k = 0; k < 60; k++) {
                int p = px[(int) ((k + 0.5) * h / 60) * w + xx];
                v[k] = (p >> 16 & 255) * 3 + (p >> 8 & 255) * 6 + (p & 255);
            }
            Arrays.sort(v);
            col[x] = (v[35] + v[40] + v[45]) / 30.0; // the paper's brightness here, not the print's
        }
        int r = Math.max(1, n / 100), far = n / 16;
        double best = 4;
        int at = -1;
        for (int x = n * 32 / 100; x < n * 68 / 100; x++) {
            double dip = Math.min(mean(col, x - far - r, x - far + r), mean(col, x + far - r, x + far + r)) - mean(col, x - r, x + r);
            dip *= 1 - Math.abs(x / (double) n - 0.5); // when in doubt, nearer the middle
            if (dip > best) { best = dip; at = x; }
        }
        return at < 0 ? 0.5f : (at + 0.5f) / n;
    }

    private static double mean(double[] v, int from, int to) {
        double s = 0;
        for (int k = from; k <= to; k++) s += v[Math.max(0, Math.min(v.length - 1, k))];
        return s / (to - from + 1);
    }

    /** Lightens the dark band beside the fold of a book page; what is printed there stays. */
    public static void unfold(int[] px, int w, int h, boolean foldRight) {
        int wide = Math.max(1, w / 7), bands = 8;
        double[] far = new double[bands];
        double[][] near = new double[bands][wide + 1];
        int[] v = new int[h / bands + 1];
        for (int b = 0; b < bands; b++) for (int d = 0; d <= wide; d++) {
            int x = foldRight ? w - 1 - d : d, n = 0;
            for (int y = b * h / bands; y < (b + 1) * h / bands && n < v.length; y++) v[n++] = light(px[y * w + x]);
            if (n == 0) return;
            Arrays.sort(v, 0, n);
            near[b][d] = v[n * 7 / 10]; // the paper in this column, not the print
            if (d == wide) far[b] = near[b][d];
        }
        for (int y = 0; y < h; y++) {
            double fy = Math.max(0, Math.min(bands - 1, (y + 0.5) * bands / h - 0.5));
            int b0 = (int) fy, b1 = Math.min(bands - 1, b0 + 1);
            for (int d = 0; d < wide; d++) {
                double t = fy - b0, here = near[b0][d] * (1 - t) + near[b1][d] * t, gain = Math.min(5, (far[b0] * (1 - t) + far[b1] * t) / Math.max(1, here));
                if (gain <= 1) continue;
                int i = y * w + (foldRight ? w - 1 - d : d), p = px[i];
                px[i] = 0xFF << 24 | (int) Math.min(255, (p >> 16 & 255) * gain) << 16 | (int) Math.min(255, (p >> 8 & 255) * gain) << 8 | (int) Math.min(255, (p & 255) * gain);
            }
        }
    }

    private static int light(int p) { return ((p >> 16 & 255) * 3 + (p >> 8 & 255) * 6 + (p & 255)) / 10; }

    /** Paints over thin strips of table left along the edges of a cleaned page. A page that is dark right up to an edge is left alone there. */
    public static void edges(int[] px, int w, int h) {
        int depth = Math.max(w, h) / 45;
        for (int side = 0; side < 4; side++) {
            int lines = side < 2 ? h : w, step = new int[] {1, -1, w, -w}[side], dark = 0;
            int[] run = new int[lines];
            for (int k = 0; k < lines; k++) {
                int at = start(side, k, w, h), last = -1;
                for (int d = 0; d < depth * 2; d++) {
                    if (light(px[at + d * step]) < 225) last = d;
                    else if (d - last > 3) break;
                }
                run[k] = last + 1;
                if (run[k] > depth) dark++;
            }
            if (dark > lines / 10) continue;
            for (int k = 0; k < lines; k++) {
                if (run[k] == 0 || run[k] > depth) continue;
                int at = start(side, k, w, h), paper = px[at + (run[k] + 2) * step];
                for (int d = 0; d < run[k] + 2; d++) px[at + d * step] = paper;
            }
        }
    }

    private static int start(int side, int k, int w, int h) {
        return side == 0 ? k * w : side == 1 ? k * w + w - 1 : side == 2 ? k : (h - 1) * w + k;
    }

    /** Evens out shadows and yellow light but keeps the colours: each spot is compared with the paper around it. */
    public static void colour(int[] px, int w, int h) {
        int bs = Math.max(8, Math.max(w, h) / 40), bw = (w + bs - 1) / bs, bh = (h + bs - 1) / bs;
        float[][] paper = new float[3][bw * bh];
        int[][] seen = new int[3][256];
        for (int by = 0; by < bh; by++) for (int bx = 0; bx < bw; bx++) {
            for (int[] s : seen) Arrays.fill(s, 0);
            int n = 0;
            for (int y = by * bs; y < Math.min(h, (by + 1) * bs); y += 2) for (int x = bx * bs; x < Math.min(w, (bx + 1) * bs); x += 2) {
                int p = px[y * w + x];
                seen[0][p >> 16 & 255]++; seen[1][p >> 8 & 255]++; seen[2][p & 255]++;
                n++;
            }
            for (int c = 0; c < 3; c++) {
                int left = n / 5, v = 255;
                while (v > 0 && (left -= seen[c][v]) >= 0) v--;
                paper[c][by * bw + bx] = v;
            }
        }
        for (int c = 0; c < 3; c++) {
            float[] s = paper[c], all = s.clone(), o = new float[s.length];
            Arrays.sort(all);
            float usual = all[all.length * 3 / 4];
            for (int k = 0; k < s.length; k++) s[k] = Math.max(s[k], usual * 0.45f); // a dark picture is not a shadow
            // a block full of print borrows its paper from its brightest neighbour, then the blocks blend
            for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++)
                for (int yy = Math.max(0, y - 1); yy <= Math.min(bh - 1, y + 1); yy++) for (int xx = Math.max(0, x - 1); xx <= Math.min(bw - 1, x + 1); xx++)
                    o[y * bw + x] = Math.max(o[y * bw + x], s[yy * bw + xx]);
            for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) {
                float m = 0;
                int n = 0;
                for (int yy = Math.max(0, y - 1); yy <= Math.min(bh - 1, y + 1); yy++) for (int xx = Math.max(0, x - 1); xx <= Math.min(bw - 1, x + 1); xx++) { m += o[yy * bw + xx]; n++; }
                s[y * bw + x] = m / n;
            }
        }
        int[] curve = new int[512]; // brightness against the paper (256 = the same) to output
        for (int k = 0; k < 512; k++) curve[k] = (int) Math.max(0, Math.min(255, 255 * (k / 256.0 - 0.1) / 0.82));
        for (int y = 0; y < h; y++) {
            float fy = Math.max(0, Math.min(bh - 1, (y + 0.5f) / bs - 0.5f));
            int y0 = (int) fy, y1 = Math.min(bh - 1, y0 + 1);
            float ty = fy - y0;
            for (int x = 0; x < w; x++) {
                float fx = Math.max(0, Math.min(bw - 1, (x + 0.5f) / bs - 0.5f));
                int x0 = (int) fx, x1 = Math.min(bw - 1, x0 + 1), p = px[y * w + x], out = 0xFF;
                float tx = fx - x0;
                for (int c = 0; c < 3; c++) {
                    float[] s = paper[c];
                    float bg = (s[y0 * bw + x0] * (1 - tx) + s[y0 * bw + x1] * tx) * (1 - ty) + (s[y1 * bw + x0] * (1 - tx) + s[y1 * bw + x1] * tx) * ty;
                    out = out << 8 | curve[Math.min(511, (int) ((p >> (16 - 8 * c) & 255) * 256 / Math.max(1, bg)))];
                }
                px[y * w + x] = out;
            }
        }
    }
}
