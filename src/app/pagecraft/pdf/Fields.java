package app.pagecraft.pdf;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** The boxes of a fillable PDF form. */
public final class Fields {
    private Fields() {}

    public static final int TEXT = 0, TICK = 1, CHOICE = 2;

    public static final class Field {
        /** Its place in the page's list, for PageSpec.leaveOut. */
        public int index;
        public int kind;
        public boolean multiline, on;
        /** For round buttons: only one with the same group can be on. */
        public String group = "", value = "";
        public final List<String> options = new ArrayList<>();
        public double x, y, w, h; // fractions of the page as shown
    }

    /** Fields on one page that can be filled in. Buttons, signatures and locked or hidden fields are not included. */
    public static List<Field> on(PdfReader r, int page) {
        List<Field> out = new ArrayList<>();
        PdfReader.Page p = r.pages.get(page);
        Object l = Pdf.resolve(p.dict.get("Annots"));
        if (!(l instanceof List)) return out;
        Pdf.Dict whole = new Pdf.Dict(p.inherited);
        whole.putAll(p.dict);
        double[] box = PdfOps.box(whole);
        int rot = PdfOps.norm(Pdf.intOf(whole.get("Rotate"), 0)), k = -1;
        for (Object a : (List<?>) l) {
            k++;
            Pdf.Dict d = Pdf.dict(a);
            double[] rc = d == null ? null : Pdf.rect(d.get("Rect"));
            if (rc == null || !"Widget".equals(d.name("Subtype")) || (Pdf.intOf(d.get("F"), 0) & (2 | 32)) != 0) continue;
            int flags = Pdf.intOf(up(d, "Ff"), 0);
            Object ft = Pdf.resolve(up(d, "FT"));
            if ((flags & 1) != 0 || !(ft instanceof Pdf.Name)) continue;
            Field f = new Field();
            f.index = k;
            switch (((Pdf.Name) ft).v) {
                case "Tx": f.multiline = (flags & 1 << 12) != 0; break;
                case "Ch": {
                    f.kind = CHOICE;
                    Object opt = Pdf.resolve(up(d, "Opt"));
                    if (opt instanceof List) for (Object o : (List<?>) opt) {
                        Object v = Pdf.resolve(o);
                        f.options.add(text(v instanceof List && ((List<?>) v).size() > 1 ? ((List<?>) v).get(1) : v));
                    }
                    break;
                }
                case "Btn":
                    if ((flags & 1 << 16) != 0) continue; // a push button
                    f.kind = TICK;
                    f.on = d.name("AS") != null && !"Off".equals(d.name("AS"));
                    if ((flags & 1 << 15) != 0) {
                        Object parent = d.get("Parent");
                        f.group = parent instanceof Pdf.Ref ? "g" + ((Pdf.Ref) parent).num : "page" + page;
                    }
                    break;
                default: continue;
            }
            if (f.kind != TICK) f.value = text(up(d, "V"));
            double[] m = PdfOps.unmap(box, rot, rc[0], rc[1]), n = PdfOps.unmap(box, rot, rc[2], rc[3]);
            f.x = Math.min(m[0], n[0]);
            f.y = Math.min(m[1], n[1]);
            f.w = Math.abs(m[0] - n[0]);
            f.h = Math.abs(m[1] - n[1]);
            if (f.w > 0.002 && f.h > 0.002) out.add(f);
        }
        return out;
    }

    /** A value that may be kept on the field's parent. */
    private static Object up(Pdf.Dict d, String key) {
        for (int k = 0; d != null && k < 20; k++) {
            if (d.containsKey(key)) return d.get(key);
            d = Pdf.dict(d.get("Parent"));
        }
        return null;
    }

    private static String text(Object o) {
        o = Pdf.resolve(o);
        if (!(o instanceof Pdf.Str)) return "";
        byte[] b = ((Pdf.Str) o).b;
        String s = b.length > 1 && (b[0] & 255) == 0xFE && (b[1] & 255) == 0xFF ? new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE)
                : b.length > 2 && (b[0] & 255) == 0xEF && (b[1] & 255) == 0xBB ? new String(b, 3, b.length - 3, StandardCharsets.UTF_8)
                : new String(b, StandardCharsets.ISO_8859_1);
        return s.replace("\r\n", "\n").replace('\r', '\n');
    }
}
