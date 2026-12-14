package app.pagecraft.pdf;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reads a PDF file: cross-reference tables and streams, object streams, the page tree and
 * standard password protection. If the cross-reference data is broken it rebuilds it by scanning.
 */
public final class PdfReader implements Closeable {
    static final String[] INHERITED = {"Resources", "MediaBox", "CropBox", "Rotate"};

    public static final class Page {
        public final Pdf.Ref ref;      // null if the page dictionary is a direct object
        public final Pdf.Dict dict;
        public final Pdf.Dict inherited;
        Page(Pdf.Ref ref, Pdf.Dict dict, Pdf.Dict inherited) { this.ref = ref; this.dict = dict; this.inherited = inherited; }
    }

    private final RandomAccessFile raf;
    final ByteBuffer buf;
    final int len;
    private final Map<Integer, long[]> xref = new HashMap<>(); // num -> {type, a, b}
    Pdf.Dict trailer;
    private Security sec;
    private int encryptNum = -1;
    private Map<Integer, Integer> scan;
    private final List<Integer> scannedObjStms = new ArrayList<>();
    private final Map<Integer, ObjStm> objStms = new LinkedHashMap<Integer, ObjStm>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, ObjStm> e) { return size() > 8; }
    };
    public final List<Page> pages = new ArrayList<>();
    final Set<Integer> treeNums = new HashSet<>();
    /** True when the file had a password (even an empty one) that we removed. */
    public boolean encrypted;
    /** True when the file was damaged and had to be rebuilt by scanning. */
    public boolean repaired;

    private static final class ObjStm {
        int[] nums, offs;
        int first;
        byte[] data;
    }

    private PdfReader(File f) throws IOException {
        if (f.length() > Integer.MAX_VALUE) throw new IOException("File is too large (over 2 GB)");
        raf = new RandomAccessFile(f, "r");
        try {
            FileChannel ch = raf.getChannel();
            buf = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size());
            len = (int) ch.size();
        } catch (IOException | RuntimeException e) {
            raf.close();
            throw e;
        }
    }

    /** Opens a PDF. password may be null. Throws PasswordException if a password is needed or wrong. */
    public static PdfReader open(File f, String password) throws IOException {
        PdfReader r = new PdfReader(f);
        try {
            r.load(password);
            return r;
        } catch (IOException | RuntimeException e) {
            r.close();
            if (e instanceof RuntimeException) throw new IOException("Could not read this PDF", e);
            throw e;
        }
    }

    @Override public void close() throws IOException { raf.close(); }

    private void load(String pw) throws IOException {
        if (len < 8) throw new IOException("This file is empty or not a PDF");
        try {
            readXrefChain();
            setupSecurity(pw);
            buildPages();
            if (!pages.isEmpty()) return;
        } catch (PasswordException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // fall through to rebuilding
        }
        recover();
        setupSecurity(pw);
        indexScannedObjStms();
        buildPages();
        if (pages.isEmpty()) throw new IOException("This PDF has no pages");
    }

    // ---------------- objects ----------------

    /** Returns the object with this number, decrypted. Missing objects are null. */
    public Object get(int num) throws IOException {
        long[] e = xref.get(num);
        Object o = null;
        int gen = 0;
        boolean found = false;
        if (e != null && e[0] == 2) {
            try { return fromObjStm((int) e[1], (int) e[2], num); } catch (IOException | RuntimeException ex) { /* try scan */ }
        } else if (e != null && e[0] == 1 && e[1] < len) {
            try {
                Parser ps = new Parser(this, buf);
                o = ps.parseIndirect((int) e[1], num, false);
                gen = ps.lastGen;
                found = true;
            } catch (IOException | RuntimeException ex) { /* try scan */ }
        }
        if (!found) {
            Integer off = scanIndex().get(num);
            if (off == null) return null;
            try {
                Parser ps = new Parser(this, buf);
                o = ps.parseIndirect(off, num, false);
                gen = ps.lastGen;
            } catch (IOException | RuntimeException ex) {
                return null;
            }
        }
        if (sec != null && num != encryptNum) o = sec.decryptObject(o, num, gen);
        return o;
    }

    private Object fromObjStm(int stmNum, int idx, int num) throws IOException {
        ObjStm s = objStms.get(stmNum);
        if (s == null) {
            Object o = get(stmNum);
            if (!(o instanceof Pdf.Stream)) throw new IOException("Missing object stream");
            Pdf.Stream st = (Pdf.Stream) o;
            s = new ObjStm();
            s.data = Pdf.decode(st);
            int n = Pdf.intOf(st.dict.get("N"), 0);
            s.first = Pdf.intOf(st.dict.get("First"), 0);
            s.nums = new int[n];
            s.offs = new int[n];
            Parser ps = new Parser(null, ByteBuffer.wrap(s.data));
            for (int i = 0; i < n; i++) {
                Object a = ps.parse(), b = ps.parse();
                if (!(a instanceof Number) || !(b instanceof Number)) throw new IOException("Bad object stream");
                s.nums[i] = ((Number) a).intValue();
                s.offs[i] = ((Number) b).intValue();
            }
            objStms.put(stmNum, s);
        }
        int i = idx;
        if (i < 0 || i >= s.nums.length || s.nums[i] != num) {
            i = -1;
            for (int k = 0; k < s.nums.length; k++) if (s.nums[k] == num) { i = k; break; }
            if (i < 0) throw new IOException("Object not in its stream");
        }
        Parser ps = new Parser(this, ByteBuffer.wrap(s.data));
        ps.p = s.first + s.offs[i];
        return ps.parse();
    }

    // ---------------- cross-reference ----------------

    private void readXrefChain() throws IOException {
        xref.clear();
        trailer = null;
        Parser ps = new Parser(this, buf);
        int sx = ps.lastIndexOf("startxref", len - 1, Math.max(0, len - 4096));
        if (sx < 0) throw new IOException("No startxref");
        ps.p = sx + 9;
        Object o = ps.parse();
        if (!(o instanceof Number)) throw new IOException("Bad startxref");
        Set<Integer> seen = new HashSet<>();
        Deque<Integer> todo = new ArrayDeque<>();
        todo.push(((Number) o).intValue());
        while (!todo.isEmpty()) {
            int off = todo.pop();
            if (off <= 0 || off >= len || !seen.add(off)) continue;
            Pdf.Dict t = readXrefSection(off);
            if (trailer == null) trailer = new Pdf.Dict(t);
            else for (String k : new String[]{"Root", "Info", "ID", "Encrypt"}) if (!trailer.containsKey(k) && t.containsKey(k)) trailer.put(k, t.get(k));
            Object xs = t.get("XRefStm");
            if (xs instanceof Number && seen.add(((Number) xs).intValue())) {
                try { readXrefSection(((Number) xs).intValue()); } catch (IOException | RuntimeException ex) { /* optional */ }
            }
            Object prev = t.get("Prev");
            if (prev instanceof Number) todo.push(((Number) prev).intValue());
        }
        if (trailer == null || !trailer.containsKey("Root")) throw new IOException("No document root");
    }

    private Pdf.Dict readXrefSection(int off) throws IOException {
        Parser ps = new Parser(this, buf);
        ps.p = off;
        ps.skipWs();
        if (ps.at("xref")) {
            ps.p += 4;
            while (true) {
                ps.skipWs();
                if (ps.at("trailer")) {
                    ps.p += 7;
                    Object t = ps.parse();
                    if (!(t instanceof Pdf.Dict)) throw new IOException("Bad trailer");
                    return (Pdf.Dict) t;
                }
                String a = ps.token();
                ps.skipWs();
                String c = ps.token();
                if (!Parser.digits(a) || !Parser.digits(c)) throw new IOException("Bad xref table");
                long start = Long.parseLong(a), count = Long.parseLong(c);
                for (long k = 0; k < count; k++) {
                    ps.skipWs();
                    String o1 = ps.token();
                    ps.skipWs();
                    String g1 = ps.token();
                    ps.skipWs();
                    String type = ps.token();
                    if (!Parser.digits(o1) || !Parser.digits(g1)) throw new IOException("Bad xref entry");
                    long ofs = Long.parseLong(o1);
                    if (type.equals("n") && ofs > 0 && start + k > 0) xref.putIfAbsent((int) (start + k), new long[]{1, ofs, Long.parseLong(g1)});
                }
            }
        }
        Parser hp = new Parser(this, buf);
        Object o = hp.parseIndirect(off, -1, false);
        if (!(o instanceof Pdf.Stream)) throw new IOException("Bad xref stream");
        Pdf.Stream s = (Pdf.Stream) o;
        byte[] d = Pdf.decode(s);
        Object wo = Pdf.resolve(s.dict.get("W"));
        if (!(wo instanceof List) || ((List<?>) wo).size() < 3) throw new IOException("Bad xref stream widths");
        int[] w = new int[3];
        for (int i = 0; i < 3; i++) w[i] = Pdf.intOf(((List<?>) wo).get(i), 0);
        int rec = w[0] + w[1] + w[2];
        if (rec <= 0) throw new IOException("Bad xref stream widths");
        List<Integer> index = new ArrayList<>();
        Object io = Pdf.resolve(s.dict.get("Index"));
        if (io instanceof List) for (Object x : (List<?>) io) index.add(Pdf.intOf(x, 0));
        else { index.add(0); index.add(Pdf.intOf(s.dict.get("Size"), 0)); }
        int pos = 0;
        for (int i = 0; i + 1 < index.size(); i += 2) {
            int start = index.get(i), count = index.get(i + 1);
            for (int k = 0; k < count && pos + rec <= d.length; k++, pos += rec) {
                long t = w[0] == 0 ? 1 : field(d, pos, w[0]);
                long f2 = field(d, pos + w[0], w[1]), f3 = field(d, pos + w[0] + w[1], w[2]);
                int num = start + k;
                if (num <= 0) continue;
                if (t == 1 && f2 > 0) xref.putIfAbsent(num, new long[]{1, f2, f3});
                else if (t == 2) xref.putIfAbsent(num, new long[]{2, f2, f3});
            }
        }
        return s.dict;
    }

    private static long field(byte[] d, int pos, int w) {
        long v = 0;
        for (int i = 0; i < w; i++) v = (v << 8) | (d[pos + i] & 0xff);
        return v;
    }

    // ---------------- repair ----------------

    private Map<Integer, Integer> scanIndex() {
        if (scan != null) return scan;
        Map<Integer, Integer> m = new HashMap<>();
        Parser ps = new Parser(this, buf);
        for (int i = 1; i + 3 <= len; i++) {
            if (ps.b(i) != 'o' || ps.b(i + 1) != 'b' || ps.b(i + 2) != 'j') continue;
            int after = ps.b(i + 3);
            if (after >= 0 && !Pdf.isWs(after) && !Pdf.isDelim(after)) continue;
            int j = i - 1;
            if (!Pdf.isWs(ps.b(j))) continue;
            while (j >= 0 && Pdf.isWs(ps.b(j))) j--;
            int ge = j;
            while (j >= 0 && ps.b(j) >= '0' && ps.b(j) <= '9') j--;
            if (j == ge || j < 0 || !Pdf.isWs(ps.b(j))) continue;
            while (j >= 0 && Pdf.isWs(ps.b(j))) j--;
            int ne = j;
            while (j >= 0 && ps.b(j) >= '0' && ps.b(j) <= '9') j--;
            if (j == ne || ne - j > 10) continue;
            if (j >= 0 && !Pdf.isWs(ps.b(j)) && !Pdf.isDelim(ps.b(j))) continue;
            long num = 0;
            for (int k = j + 1; k <= ne; k++) num = num * 10 + (ps.b(k) - '0');
            if (num > 0 && num < Integer.MAX_VALUE) m.put((int) num, j + 1); // later copies win
        }
        scan = m;
        return m;
    }

    private void recover() throws IOException {
        repaired = true;
        xref.clear();
        objStms.clear();
        scannedObjStms.clear();
        trailer = null;
        Map<Integer, Integer> idx = scanIndex();
        for (Map.Entry<Integer, Integer> e : idx.entrySet()) xref.put(e.getKey(), new long[]{1, e.getValue(), 0});
        Parser ps = new Parser(this, buf);
        for (int i = ps.lastIndexOf("trailer", len - 1, 0); i >= 0 && trailer == null; i = ps.lastIndexOf("trailer", i - 1, 0)) {
            try {
                ps.p = i + 7;
                Object t = ps.parse();
                if (t instanceof Pdf.Dict && ((Pdf.Dict) t).containsKey("Root")) trailer = (Pdf.Dict) t;
            } catch (IOException | RuntimeException e) { /* keep looking */ }
        }
        Pdf.Dict xrefTrailer = null;
        int xrefTrailerOff = -1;
        Integer catalog = null;
        for (Map.Entry<Integer, Integer> e : new TreeMap<>(idx).entrySet()) {
            Object o;
            try { o = new Parser(this, buf).parseIndirect(e.getValue(), e.getKey(), true); } catch (IOException | RuntimeException ex) { continue; }
            Pdf.Dict d = o instanceof Pdf.Stream ? ((Pdf.Stream) o).dict : o instanceof Pdf.Dict ? (Pdf.Dict) o : null;
            if (d == null) continue;
            Object type = d.get("Type");
            String t = type instanceof Pdf.Name ? ((Pdf.Name) type).v : "";
            if (t.equals("ObjStm")) scannedObjStms.add(e.getKey());
            else if (t.equals("XRef") && d.containsKey("Root") && e.getValue() > xrefTrailerOff) { xrefTrailer = d; xrefTrailerOff = e.getValue(); }
            else if (t.equals("Catalog")) catalog = e.getKey();
        }
        if (trailer == null) trailer = xrefTrailer;
        if (trailer == null && catalog != null) {
            trailer = new Pdf.Dict();
            trailer.put("Root", new Pdf.Ref(this, catalog, 0));
        }
        if (trailer == null) throw new IOException("This file is damaged and can't be read");
    }

    private void indexScannedObjStms() {
        for (int stm : scannedObjStms) {
            try {
                Object o = get(stm);
                if (!(o instanceof Pdf.Stream)) continue;
                Pdf.Stream st = (Pdf.Stream) o;
                byte[] data = Pdf.decode(st);
                int n = Pdf.intOf(st.dict.get("N"), 0);
                Parser ps = new Parser(null, ByteBuffer.wrap(data));
                for (int i = 0; i < n; i++) {
                    Object a = ps.parse();
                    ps.parse();
                    if (a instanceof Number) xref.putIfAbsent(((Number) a).intValue(), new long[]{2, stm, i});
                }
            } catch (IOException | RuntimeException e) { /* skip damaged stream */ }
        }
    }

    // ---------------- security ----------------

    private void setupSecurity(String pw) throws IOException {
        sec = null;
        encryptNum = -1;
        encrypted = false;
        Object e = trailer.get("Encrypt");
        if (e == null) return;
        if (e instanceof Pdf.Ref) encryptNum = ((Pdf.Ref) e).num;
        Pdf.Dict ed = Pdf.dict(e); // sec is null here, so nothing is decrypted
        if (ed == null) return;
        byte[] id0 = new byte[0];
        Object ids = Pdf.resolve(trailer.get("ID"));
        if (ids instanceof List && !((List<?>) ids).isEmpty()) {
            Object first = Pdf.resolve(((List<?>) ids).get(0));
            if (first instanceof Pdf.Str) id0 = ((Pdf.Str) first).b;
        }
        sec = Security.forReading(ed, id0, pw);
        encrypted = true;
    }

    // ---------------- pages ----------------

    private void buildPages() throws IOException {
        pages.clear();
        treeNums.clear();
        Pdf.Dict root = Pdf.dict(trailer.get("Root"));
        if (root == null) throw new IOException("No document root");
        Set<Integer> visited = new HashSet<>();
        Deque<Object[]> stack = new ArrayDeque<>();
        stack.push(new Object[]{root.get("Pages"), new Pdf.Dict()});
        while (!stack.isEmpty()) {
            Object[] top = stack.pop();
            Object node = top[0];
            Pdf.Dict inh = (Pdf.Dict) top[1];
            Pdf.Ref ref = node instanceof Pdf.Ref ? (Pdf.Ref) node : null;
            if (ref != null && !visited.add(ref.num)) continue;
            Object o = ref != null ? get(ref.num) : node;
            if (!(o instanceof Pdf.Dict)) continue;
            Pdf.Dict d = (Pdf.Dict) o;
            Object kids = Pdf.resolve(d.get("Kids"));
            String type = d.name("Type");
            if (ref != null) treeNums.add(ref.num);
            if (!"Page".equals(type) && kids instanceof List) {
                Pdf.Dict ni = new Pdf.Dict(inh);
                for (String k : INHERITED) if (d.containsKey(k)) ni.put(k, d.get(k));
                List<?> k = (List<?>) kids;
                for (int i = k.size() - 1; i >= 0; i--) stack.push(new Object[]{k.get(i), ni});
            } else if (!"Pages".equals(type)) {
                pages.add(new Page(ref, d, inh));
                if (pages.size() > 200000) throw new IOException("Too many pages");
            }
        }
    }
}
