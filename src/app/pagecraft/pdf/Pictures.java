package app.pagecraft.pdf;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** The photos and drawings stored inside a PDF, at their original size. */
public final class Pictures {
    public interface Sink {
        /** A JPEG exactly as it was put into the PDF. */
        void jpeg(byte[] data) throws IOException;
        void pixels(int[] argb, int w, int h) throws IOException;
    }

    private final Sink sink;
    private final Set<Integer> done = new HashSet<>();
    private final Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    private int skipped;

    private Pictures(Sink sink) { this.sink = sink; }

    /** Hands every picture to sink once; returns how many could not be read. */
    public static int each(PdfReader r, Sink sink) throws IOException {
        Pictures p = new Pictures(sink);
        for (PdfReader.Page page : r.pages) {
            Object res = page.dict.containsKey("Resources") ? page.dict.get("Resources") : page.inherited.get("Resources");
            p.walk(Pdf.dict(res), 0);
        }
        return p.skipped;
    }

    private void walk(Pdf.Dict res, int depth) throws IOException {
        Pdf.Dict xo = res == null || depth > 8 ? null : Pdf.dict(res.get("XObject"));
        if (xo == null) return;
        for (Object o : xo.values()) {
            if (o instanceof Pdf.Ref && !done.add(((Pdf.Ref) o).num)) continue;
            Object v = Pdf.resolve(o);
            if (!(v instanceof Pdf.Stream) || !seen.add(v)) continue;
            Pdf.Stream s = (Pdf.Stream) v;
            if ("Form".equals(s.dict.name("Subtype"))) walk(Pdf.dict(s.dict.get("Resources")), depth + 1);
            else if ("Image".equals(s.dict.name("Subtype"))) {
                int w = Pdf.intOf(s.dict.get("Width"), 0), h = Pdf.intOf(s.dict.get("Height"), 0);
                if (w < 24 || h < 24) continue; // lines, dots and other bits of decoration
                try {
                    one(s, w, h);
                } catch (RuntimeException e) {
                    skipped++;
                }
            }
        }
    }

    private void one(Pdf.Stream s, int w, int h) throws IOException {
        Object f = Pdf.resolve(s.dict.get("Filter"));
        List<?> all = f instanceof List ? (List<?>) f : f == null ? Collections.emptyList() : Collections.singletonList(f);
        if (!all.isEmpty() && nameOf(all.get(all.size() - 1)).matches("DCTDecode|DCT")) {
            byte[] j = s.data;
            if (all.size() > 1) { // packed a second time around the JPEG
                Pdf.Dict d = new Pdf.Dict(s.dict);
                d.put("Filter", new ArrayList<Object>(all.subList(0, all.size() - 1)));
                d.remove("DecodeParms");
                j = Pdf.decode(new Pdf.Stream(d, j));
            }
            sink.jpeg(j);
            return;
        }
        if ((long) w * h > 60_000_000L) { skipped++; return; }
        int[] px;
        try { px = pixels(s.dict, Pdf.decode(s), w, h); } catch (IOException e) { px = null; } // fax, JPEG 2000 and other rare kinds
        if (px == null) skipped++;
        else sink.pixels(px, w, h);
    }

    private static int[] pixels(Pdf.Dict d, byte[] raw, int w, int h) throws IOException {
        boolean mask = Boolean.TRUE.equals(Pdf.resolve(d.get("ImageMask")));
        int bits = mask ? 1 : Pdf.intOf(d.get("BitsPerComponent"), 8);
        Object cs = Pdf.resolve(d.get("ColorSpace"));
        byte[] table = null;
        int n = mask ? 1 : parts(cs), base = n;
        if (cs instanceof List && nameOf(((List<?>) cs).get(0)).matches("Indexed|I")) {
            base = parts(Pdf.resolve(((List<?>) cs).get(1)));
            Object t = Pdf.resolve(((List<?>) cs).get(3));
            table = t instanceof Pdf.Str ? ((Pdf.Str) t).b : t instanceof Pdf.Stream ? Pdf.decode((Pdf.Stream) t) : null;
            n = 1;
            if (table == null) return null;
        }
        if (base == 0 || bits != 1 && bits != 2 && bits != 4 && bits != 8) return null;
        int row = (w * n * bits + 7) / 8;
        if (raw.length < (long) row * h) return null;
        boolean flip = false;
        Object dec = Pdf.resolve(d.get("Decode"));
        if (table == null && dec instanceof List && !((List<?>) dec).isEmpty()) {
            Object v = Pdf.resolve(((List<?>) dec).get(0));
            flip = v instanceof Number && ((Number) v).doubleValue() > 0.5;
        }
        int[] px = new int[w * h], c = new int[4];
        int top = (1 << bits) - 1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            for (int k = 0; k < n; k++) {
                int at = (x * n + k) * bits, v = (raw[y * row + at / 8] & 255) >> (8 - bits - at % 8) & top;
                c[k] = table != null ? v : flip ? 255 - v * 255 / top : v * 255 / top;
            }
            if (table != null) for (int k = 0, i = c[0] * base; k < base; k++) c[k] = i + k < table.length ? table[i + k] & 255 : 0;
            px[y * w + x] = 0xFF000000 | (base == 1 ? c[0] * 0x010101
                    : base == 3 ? c[0] << 16 | c[1] << 8 | c[2]
                    : (255 - c[0]) * (255 - c[3]) / 255 << 16 | (255 - c[1]) * (255 - c[3]) / 255 << 8 | (255 - c[2]) * (255 - c[3]) / 255);
        }
        return px;
    }

    /** How many numbers one dot takes in this colour system; 0 for one not handled. */
    private static int parts(Object cs) {
        switch (nameOf(cs instanceof List && !((List<?>) cs).isEmpty() ? ((List<?>) cs).get(0) : cs)) {
            case "DeviceGray": case "CalGray": case "G": return 1;
            case "DeviceRGB": case "CalRGB": case "RGB": return 3;
            case "DeviceCMYK": case "CMYK": return 4;
            case "ICCBased": {
                Object s = Pdf.resolve(((List<?>) cs).get(1));
                return s instanceof Pdf.Stream ? Pdf.intOf(((Pdf.Stream) s).dict.get("N"), 0) : 0;
            }
            default: return 0;
        }
    }

    private static String nameOf(Object o) {
        o = Pdf.resolve(o);
        return o instanceof Pdf.Name ? ((Pdf.Name) o).v : "";
    }
}
