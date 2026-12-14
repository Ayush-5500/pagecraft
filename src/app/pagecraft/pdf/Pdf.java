package app.pagecraft.pdf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * PDF object types. PDF null is Java null, numbers are Long or Double, booleans are Boolean,
 * arrays are java.util.List. Pure Java (no Android imports) so it can be tested on a PC.
 */
public final class Pdf {
    private Pdf() {}

    public static final class Name {
        public final String v;
        public Name(String v) { this.v = v; }
        @Override public boolean equals(Object o) { return o instanceof Name && ((Name) o).v.equals(v); }
        @Override public int hashCode() { return v.hashCode(); }
        @Override public String toString() { return "/" + v; }
    }

    public static final class Str {
        public final byte[] b;
        public Str(byte[] b) { this.b = b; }
    }

    /** Reference to an object inside a source file. */
    public static final class Ref {
        public final PdfReader doc;
        public final int num, gen;
        Ref(PdfReader doc, int num, int gen) { this.doc = doc; this.num = num; this.gen = gen; }
    }

    public static final class Dict extends LinkedHashMap<String, Object> {
        public Dict() {}
        public Dict(Map<String, Object> m) { super(m); }
        public String name(String k) {
            Object o = resolve(get(k));
            return o instanceof Name ? ((Name) o).v : null;
        }
    }

    public static final class Stream {
        public final Dict dict;
        public final byte[] data; // still encoded with its /Filter
        public Stream(Dict dict, byte[] data) { this.dict = dict; this.data = data; }
    }

    /** A new object made by this app; the writer gives it a number. */
    public static final class Indirect {
        public final Object value;
        public Indirect(Object value) { this.value = value; }
    }

    public static Object resolve(Object o) {
        try {
            for (int i = 0; i < 32; i++) {
                if (o instanceof Ref) o = ((Ref) o).doc.get(((Ref) o).num);
                else if (o instanceof Indirect) o = ((Indirect) o).value;
                else return o;
            }
        } catch (IOException e) {
            return null;
        }
        return null;
    }

    public static Dict dict(Object o) {
        o = resolve(o);
        if (o instanceof Stream) return ((Stream) o).dict;
        return o instanceof Dict ? (Dict) o : null;
    }

    public static int intOf(Object o, int def) {
        o = resolve(o);
        return o instanceof Number ? ((Number) o).intValue() : def;
    }

    public static double[] rect(Object o) {
        o = resolve(o);
        if (!(o instanceof List) || ((List<?>) o).size() < 4) return null;
        double[] r = new double[4];
        for (int i = 0; i < 4; i++) {
            Object v = resolve(((List<?>) o).get(i));
            if (!(v instanceof Number)) return null;
            r[i] = ((Number) v).doubleValue();
        }
        // normalise so r = [left bottom right top]
        if (r[0] > r[2]) { double t = r[0]; r[0] = r[2]; r[2] = t; }
        if (r[1] > r[3]) { double t = r[1]; r[1] = r[3]; r[3] = t; }
        return r;
    }

    public static Name name(String s) { return new Name(s); }

    public static List<Object> list(Object... items) {
        List<Object> l = new ArrayList<>();
        for (Object o : items) l.add(o);
        return l;
    }

    static boolean isWs(int c) { return c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32; }

    static boolean isDelim(int c) {
        return c == '(' || c == ')' || c == '<' || c == '>' || c == '[' || c == ']'
                || c == '{' || c == '}' || c == '/' || c == '%';
    }

    // ---------- stream filters ----------

    /** Decodes a stream. Only Flate (with PNG/TIFF-less predictors) is needed for structure streams. */
    public static byte[] decode(Stream s) throws IOException {
        Object f = resolve(s.dict.get("Filter"));
        Object p = resolve(s.dict.get("DecodeParms"));
        List<Object> filters = new ArrayList<>(), parms = new ArrayList<>();
        if (f instanceof Name) { filters.add(f); parms.add(p); }
        else if (f instanceof List) {
            filters.addAll((List<?>) f);
            if (p instanceof List) parms.addAll((List<?>) p);
        }
        byte[] d = s.data;
        for (int i = 0; i < filters.size(); i++) {
            Object fn = resolve(filters.get(i));
            String n = fn instanceof Name ? ((Name) fn).v : "";
            if (n.equals("FlateDecode") || n.equals("Fl")) {
                d = inflate(d);
                Dict dp = dict(i < parms.size() ? parms.get(i) : null);
                if (dp != null) d = unpredict(d, dp);
            } else if (n.equals("ASCII85Decode") || n.equals("A85")) {
                d = ascii85(d);
            } else {
                throw new IOException("Unsupported filter " + n);
            }
        }
        return d;
    }

    private static byte[] ascii85(byte[] in) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        long v = 0;
        int n = 0;
        for (byte b : in) {
            int c = b & 0xff;
            if (c == '~') break;
            if (c == 'z' && n == 0) { out.write(new byte[4], 0, 4); continue; }
            if (c < '!' || c > 'u') continue;
            v = v * 85 + c - '!';
            if (++n == 5) {
                for (int s = 24; s >= 0; s -= 8) out.write((int) (v >> s));
                v = 0;
                n = 0;
            }
        }
        if (n > 1) { // a short last group gives one byte less than its characters
            for (int k = n; k < 5; k++) v = v * 85 + 84;
            for (int k = 0; k < n - 1; k++) out.write((int) (v >> (24 - 8 * k)));
        }
        return out.toByteArray();
    }

    static byte[] inflate(byte[] in) throws IOException {
        byte[] out = inflate(in, false);
        if (out == null) out = inflate(in, true);
        if (out == null) throw new IOException("Damaged compressed data");
        return out;
    }

    private static byte[] inflate(byte[] in, boolean raw) {
        Inflater inf = new Inflater(raw);
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, in.length * 3));
        byte[] buf = new byte[65536];
        try {
            inf.setInput(in);
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                out.write(buf, 0, n);
            }
        } catch (DataFormatException e) {
            // keep what was decoded before the damage, like PDF viewers do
            if (out.size() == 0) return null;
        } finally {
            inf.end();
        }
        return out.toByteArray();
    }

    public static byte[] deflate(byte[] in) {
        Deflater def = new Deflater(Deflater.BEST_COMPRESSION);
        def.setInput(in);
        def.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, in.length / 2));
        byte[] buf = new byte[65536];
        while (!def.finished()) out.write(buf, 0, def.deflate(buf));
        def.end();
        return out.toByteArray();
    }

    static byte[] unpredict(byte[] d, Dict p) throws IOException {
        int pred = intOf(p.get("Predictor"), 1);
        if (pred < 10) {
            if (pred == 1) return d;
            throw new IOException("Unsupported predictor " + pred);
        }
        int colors = intOf(p.get("Colors"), 1), bpc = intOf(p.get("BitsPerComponent"), 8), cols = intOf(p.get("Columns"), 1);
        int bpp = Math.max(1, colors * bpc / 8);
        int rowLen = (colors * bpc * cols + 7) / 8;
        if (rowLen <= 0) throw new IOException("Bad predictor columns");
        ByteArrayOutputStream out = new ByteArrayOutputStream(d.length);
        byte[] prev = new byte[rowLen];
        for (int i = 0; i < d.length; i += rowLen + 1) {
            int type = d[i] & 0xff;
            byte[] row = new byte[rowLen];
            System.arraycopy(d, i + 1, row, 0, Math.min(rowLen, Math.max(0, d.length - i - 1)));
            for (int j = 0; j < rowLen; j++) {
                int a = j >= bpp ? row[j - bpp] & 0xff : 0, b = prev[j] & 0xff, c = j >= bpp ? prev[j - bpp] & 0xff : 0;
                int x = row[j] & 0xff, v;
                switch (type) {
                    case 1: v = x + a; break;
                    case 2: v = x + b; break;
                    case 3: v = x + ((a + b) >> 1); break;
                    case 4: {
                        int pa = Math.abs(b - c), pb = Math.abs(a - c), pc = Math.abs(a + b - 2 * c);
                        v = x + (pa <= pb && pa <= pc ? a : pb <= pc ? b : c);
                        break;
                    }
                    default: v = x;
                }
                row[j] = (byte) v;
            }
            out.write(row, 0, rowLen);
            prev = row;
        }
        return out.toByteArray();
    }
}
