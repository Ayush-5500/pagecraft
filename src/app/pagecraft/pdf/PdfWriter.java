package app.pagecraft.pdf;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes a new PDF by copying the objects reachable from the new catalog. Objects are renumbered,
 * pages that are not kept become null, and everything is optionally encrypted.
 */
final class PdfWriter {
    private final OutputStream out;
    private final Security sec;
    private final boolean squeeze;
    private long pos;
    private final List<Long> offsets = new ArrayList<>();
    private final Map<PdfReader, Map<Integer, Integer>> refMap = new IdentityHashMap<>();
    private final Map<Pdf.Indirect, Integer> newMap = new IdentityHashMap<>();
    private final ArrayDeque<Object> queue = new ArrayDeque<>();
    private int cur;

    /** squeeze: also compress streams that were stored without compression. */
    PdfWriter(OutputStream out, Security sec, boolean squeeze) throws IOException {
        this.out = out;
        this.sec = sec;
        this.squeeze = squeeze;
        w("%PDF-1.7\n");
        raw(new byte[]{'%', (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, '\n'});
    }

    private int alloc() {
        offsets.add(-1L);
        return offsets.size();
    }

    int num(Pdf.Indirect i) {
        Integer n = newMap.get(i);
        if (n == null) {
            n = alloc();
            newMap.put(i, n);
            queue.add(i);
        }
        return n;
    }

    /** Returns the new number for a source object, or -1 for a page / page-tree node that is not kept. */
    private int num(Pdf.Ref r) {
        Map<Integer, Integer> m = map(r.doc);
        Integer n = m.get(r.num);
        if (n != null) return n;
        if (r.doc.treeNums.contains(r.num)) return -1;
        n = alloc();
        m.put(r.num, n);
        queue.add(r);
        return n;
    }

    private Map<Integer, Integer> map(PdfReader doc) {
        Map<Integer, Integer> m = refMap.get(doc);
        if (m == null) refMap.put(doc, m = new HashMap<>());
        return m;
    }

    /** Links to the old page now point to its new copy. */
    void alias(Pdf.Ref oldPage, Pdf.Indirect newPage) {
        Map<Integer, Integer> m = map(oldPage.doc);
        if (!m.containsKey(oldPage.num)) m.put(oldPage.num, num(newPage));
    }

    void finish(Pdf.Indirect catalog, Pdf.Dict info, byte[] id) throws IOException {
        int root = num(catalog);
        int infoNum = info == null ? -1 : num(new Pdf.Indirect(info));
        while (!queue.isEmpty()) {
            Object q = queue.poll();
            if (q instanceof Pdf.Indirect) {
                writeObj(newMap.get(q), ((Pdf.Indirect) q).value);
            } else {
                Pdf.Ref r = (Pdf.Ref) q;
                writeObj(map(r.doc).get(r.num), r.doc.get(r.num));
            }
        }
        int encNum = -1;
        if (sec != null) {
            encNum = alloc();
            offsets.set(encNum - 1, pos);
            w(encNum + " 0 obj\n");
            cur = -1; // the encryption dictionary itself is never encrypted
            value(sec.encryptDict());
            w("\nendobj\n");
        }
        long xrefPos = pos;
        w("xref\n0 " + (offsets.size() + 1) + "\n0000000000 65535 f \n");
        for (long off : offsets) {
            if (off < 0) w("0000000000 65535 f \n");
            else w(String.format("%010d 00000 n \n", off));
        }
        w("trailer\n<< /Size " + (offsets.size() + 1) + " /Root " + root + " 0 R");
        if (infoNum > 0) w(" /Info " + infoNum + " 0 R");
        String hex = hex(id);
        w(" /ID [<" + hex + "> <" + hex + ">]");
        if (encNum > 0) w(" /Encrypt " + encNum + " 0 R");
        w(" >>\nstartxref\n" + xrefPos + "\n%%EOF\n");
        out.flush();
    }

    private void writeObj(int n, Object o) throws IOException {
        offsets.set(n - 1, pos);
        cur = n;
        w(n + " 0 obj\n");
        if (o instanceof Pdf.Stream) {
            Pdf.Stream s = (Pdf.Stream) o;
            Pdf.Dict d = new Pdf.Dict(s.dict);
            byte[] data = s.data;
            if (squeeze && d.get("Filter") == null && data.length > 64) {
                byte[] z = Pdf.deflate(data);
                if (z.length < data.length) {
                    data = z;
                    d.put("Filter", Pdf.name("FlateDecode"));
                    d.remove("DecodeParms");
                }
            }
            if (sec != null) data = sec.encrypt(data, n, 0);
            d.remove("Length");
            d.put("Length", (long) data.length);
            value(d);
            w("\nstream\n");
            raw(data);
            w("\nendstream");
        } else {
            value(o);
        }
        w("\nendobj\n");
    }

    private void value(Object o) throws IOException {
        if (o == null) w("null");
        else if (o instanceof Boolean) w(o.toString());
        else if (o instanceof Long || o instanceof Integer) w(o.toString());
        else if (o instanceof Number) w(num(((Number) o).doubleValue()));
        else if (o instanceof Pdf.Name) w("/" + escapeName(((Pdf.Name) o).v));
        else if (o instanceof Pdf.Str) {
            byte[] b = ((Pdf.Str) o).b;
            if (sec != null && cur > 0) b = sec.encrypt(b, cur, 0);
            w("<" + hex(b) + ">");
        } else if (o instanceof Pdf.Ref) {
            int n = num((Pdf.Ref) o);
            w(n < 0 ? "null" : n + " 0 R");
        } else if (o instanceof Pdf.Indirect) {
            w(num((Pdf.Indirect) o) + " 0 R");
        } else if (o instanceof List) {
            w("[");
            boolean first = true;
            for (Object e : (List<?>) o) {
                if (!first) w(" ");
                first = false;
                value(e);
            }
            w("]");
        } else if (o instanceof Pdf.Dict) {
            w("<<");
            for (Map.Entry<String, Object> e : ((Pdf.Dict) o).entrySet()) {
                w("/" + escapeName(e.getKey()) + " ");
                value(e.getValue());
                w("\n");
            }
            w(">>");
        } else if (o instanceof Pdf.Stream) {
            // a stream can only be written as its own object
            w(num(new Pdf.Indirect(o)) + " 0 R");
        } else {
            w("null");
        }
    }

    static String num(double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) return "0";
        if (Math.abs(d - Math.rint(d)) < 1e-9 && Math.abs(d) < 1e15) return Long.toString((long) Math.rint(d));
        String s = BigDecimal.valueOf(d).setScale(5, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        return s.equals("-0") ? "0" : s;
    }

    private static String escapeName(String n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            int c = n.charAt(i) & 0xff;
            if (c < 33 || c > 126 || c == '#' || Pdf.isDelim(c)) sb.append('#').append(String.format("%02X", c));
            else sb.append((char) c);
        }
        return sb.toString();
    }

    static String hex(byte[] b) {
        char[] h = "0123456789ABCDEF".toCharArray();
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(h[(x >> 4) & 15]).append(h[x & 15]);
        return sb.toString();
    }

    private void w(String s) throws IOException { raw(s.getBytes(StandardCharsets.ISO_8859_1)); }

    private void raw(byte[] b) throws IOException {
        out.write(b);
        pos += b.length;
    }
}
