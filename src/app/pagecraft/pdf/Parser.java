package app.pagecraft.pdf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Tokenizer and object parser over a byte buffer. Lenient, like PDF viewers. */
final class Parser {
    /** A bare keyword such as endobj or stream, found where an object was expected. */
    static final class Kw {
        final String t;
        final int pos;
        Kw(String t, int pos) { this.t = t; this.pos = pos; }
    }

    final PdfReader doc;
    final ByteBuffer buf;
    final int len;
    int p;
    int lastGen;

    Parser(PdfReader doc, ByteBuffer buf) {
        this.doc = doc;
        this.buf = buf;
        this.len = buf.limit();
    }

    int b(int i) { return i >= 0 && i < len ? buf.get(i) & 0xff : -1; }

    void skipWs() {
        while (p < len) {
            int c = b(p);
            if (c == '%') { while (p < len && b(p) != '\n' && b(p) != '\r') p++; }
            else if (Pdf.isWs(c)) p++;
            else break;
        }
    }

    boolean at(String kw) {
        if (p + kw.length() > len) return false;
        for (int i = 0; i < kw.length(); i++) if (b(p + i) != kw.charAt(i)) return false;
        return true;
    }

    /** Run of regular characters. */
    String token() {
        int s = p;
        while (p < len) {
            int c = b(p);
            if (Pdf.isWs(c) || Pdf.isDelim(c)) break;
            p++;
        }
        StringBuilder sb = new StringBuilder(p - s);
        for (int i = s; i < p; i++) sb.append((char) b(i));
        return sb.toString();
    }

    static boolean digits(String s) {
        if (s.isEmpty() || s.length() > 10) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return true;
    }

    /** Parses one object; returns a Kw for stray keywords. */
    Object parseAny() throws IOException {
        skipWs();
        if (p >= len) throw new IOException("Unexpected end of data");
        int c = b(p);
        switch (c) {
            case '/': p++; return new Pdf.Name(readName());
            case '(': p++; return new Pdf.Str(readLiteral());
            case '<':
                if (b(p + 1) == '<') { p += 2; return readDict(); }
                p++;
                return new Pdf.Str(readHex());
            case '[': p++; return readArray();
            case ']': case '>': case ')': case '{': case '}':
                p++;
                return null;
            default:
        }
        if (c == '+' || c == '-' || c == '.' || (c >= '0' && c <= '9')) return readNumberOrRef();
        int start = p;
        String t = token();
        if (t.isEmpty()) { p++; return null; }
        if (t.equals("true")) return Boolean.TRUE;
        if (t.equals("false")) return Boolean.FALSE;
        if (t.equals("null")) return null;
        return new Kw(t, start);
    }

    Object parse() throws IOException {
        Object o = parseAny();
        return o instanceof Kw ? null : o;
    }

    private Object readNumberOrRef() throws IOException {
        String t = token();
        if (t.isEmpty()) { p++; return 0L; }
        if (digits(t)) {
            int save = p;
            skipWs();
            if (b(p) >= '0' && b(p) <= '9') {
                String g = token();
                if (digits(g)) {
                    skipWs();
                    int n = b(p + 1);
                    if (b(p) == 'R' && (n < 0 || Pdf.isWs(n) || Pdf.isDelim(n))) {
                        p++;
                        long num = Long.parseLong(t), gen = Long.parseLong(g);
                        if (num > 0 && num < Integer.MAX_VALUE && gen < 65536) return new Pdf.Ref(doc, (int) num, (int) gen);
                        return null;
                    }
                }
            }
            p = save;
            return Long.parseLong(t);
        }
        try {
            if (t.indexOf('.') < 0 && t.indexOf('e') < 0 && t.indexOf('E') < 0 && t.length() < 18) return Long.parseLong(t);
            return Double.parseDouble(t);
        } catch (NumberFormatException e) {
            // things like "--5" or "5-" appear in broken files; read the digits we can
            String clean = t.replaceAll("[^0-9.]", "");
            try { return clean.isEmpty() ? 0L : Double.parseDouble(clean); } catch (NumberFormatException e2) { return 0L; }
        }
    }

    private String readName() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (p < len) {
            int c = b(p);
            if (Pdf.isWs(c) || Pdf.isDelim(c)) break;
            if (c == '#' && hex(b(p + 1)) >= 0 && hex(b(p + 2)) >= 0) {
                out.write(hex(b(p + 1)) * 16 + hex(b(p + 2)));
                p += 3;
            } else {
                out.write(c);
                p++;
            }
        }
        return new String(out.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    static int hex(int c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    private byte[] readLiteral() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int depth = 1;
        while (p < len) {
            int c = b(p++);
            if (c == '\\') {
                int e = b(p++);
                switch (e) {
                    case 'n': out.write('\n'); break;
                    case 'r': out.write('\r'); break;
                    case 't': out.write('\t'); break;
                    case 'b': out.write('\b'); break;
                    case 'f': out.write('\f'); break;
                    case '\r': if (b(p) == '\n') p++; break; // line continuation
                    case '\n': break;
                    case -1: return out.toByteArray();
                    default:
                        if (e >= '0' && e <= '7') {
                            int v = e - '0';
                            for (int k = 0; k < 2 && b(p) >= '0' && b(p) <= '7'; k++) v = v * 8 + (b(p++) - '0');
                            out.write(v & 0xff);
                        } else {
                            out.write(e); // \( \) \\ and unknown escapes
                        }
                }
            } else if (c == '(') {
                depth++;
                out.write(c);
            } else if (c == ')') {
                if (--depth == 0) break;
                out.write(c);
            } else if (c == '\r') {
                if (b(p) == '\n') p++;
                out.write('\n');
            } else {
                out.write(c);
            }
        }
        return out.toByteArray();
    }

    private byte[] readHex() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int hi = -1;
        while (p < len) {
            int c = b(p++);
            if (c == '>') break;
            int h = hex(c);
            if (h < 0) continue;
            if (hi < 0) hi = h;
            else { out.write(hi * 16 + h); hi = -1; }
        }
        if (hi >= 0) out.write(hi * 16);
        return out.toByteArray();
    }

    private List<Object> readArray() throws IOException {
        List<Object> a = new ArrayList<>();
        while (true) {
            skipWs();
            if (p >= len) throw new IOException("Unterminated array");
            if (b(p) == ']') { p++; return a; }
            Object o = parseAny();
            if (o instanceof Kw) {
                String t = ((Kw) o).t;
                if (t.equals("endobj") || t.equals("stream") || t.equals("endstream") || t.equals("obj")) {
                    p = ((Kw) o).pos;
                    return a;
                }
                continue;
            }
            a.add(o);
        }
    }

    private Pdf.Dict readDict() throws IOException {
        Pdf.Dict d = new Pdf.Dict();
        while (true) {
            skipWs();
            if (p >= len) throw new IOException("Unterminated dictionary");
            int c = b(p);
            if (c == '>') { p += b(p + 1) == '>' ? 2 : 1; return d; }
            if (c != '/') {
                Object junk = parseAny();
                if (junk instanceof Kw) { p = ((Kw) junk).pos; return d; }
                continue;
            }
            p++;
            String k = readName();
            skipWs();
            if (b(p) == '>' ) continue; // key with no value
            Object v = parseAny();
            if (v instanceof Kw) { p = ((Kw) v).pos; return d; }
            if (v != null) d.put(k, v);
        }
    }

    /** Parses "num gen obj ... " at the given offset. */
    Object parseIndirect(int off, int expectNum, boolean headOnly) throws IOException {
        p = off;
        skipWs();
        String n = token();
        skipWs();
        String g = token();
        skipWs();
        if (!digits(n) || !digits(g) || !at("obj")) throw new IOException("Bad object header at " + off);
        long num = Long.parseLong(n);
        if (expectNum >= 0 && num != expectNum) throw new IOException("Object number mismatch at " + off);
        lastGen = (int) Math.min(65535, Long.parseLong(g));
        p += 3;
        Object o = parse();
        if (o instanceof Pdf.Dict) {
            skipWs();
            if (at("stream")) {
                p += 6;
                if (headOnly) return new Pdf.Stream((Pdf.Dict) o, new byte[0]);
                return readStream((Pdf.Dict) o);
            }
        }
        return o;
    }

    private Pdf.Stream readStream(Pdf.Dict d) throws IOException {
        if (b(p) == '\r') p++;
        if (b(p) == '\n') p++;
        int start = p;
        int length = -1;
        Object lo = d.get("Length");
        if (lo instanceof Number) length = ((Number) lo).intValue();
        else if (lo instanceof Pdf.Ref && doc != null) {
            Object v = doc.get(((Pdf.Ref) lo).num); // uses its own parser, our p is untouched
            if (v instanceof Number) length = ((Number) v).intValue();
        }
        if (length < 0 || (long) start + length > len || !endsAt(start + length)) {
            int e = indexOf("endstream", start);
            if (e < 0) {
                if (length < 0 || (long) start + length > len) throw new IOException("Stream has no end");
            } else {
                int end = e;
                if (end > start && b(end - 1) == '\n') end--;
                if (end > start && b(end - 1) == '\r') end--;
                length = end - start;
            }
        }
        byte[] data = new byte[length];
        ByteBuffer dup = buf.duplicate();
        dup.position(start);
        dup.get(data);
        p = start + length;
        skipWs();
        if (at("endstream")) p += 9;
        return new Pdf.Stream(d, data);
    }

    private boolean endsAt(int i) {
        int save = p;
        p = i;
        skipWs();
        boolean ok = at("endstream");
        p = save;
        return ok;
    }

    int indexOf(String s, int from) {
        int first = s.charAt(0);
        outer:
        for (int i = from; i + s.length() <= len; i++) {
            if (b(i) != first) continue;
            for (int k = 1; k < s.length(); k++) if (b(i + k) != s.charAt(k)) continue outer;
            return i;
        }
        return -1;
    }

    int lastIndexOf(String s, int from, int min) {
        int first = s.charAt(0);
        outer:
        for (int i = Math.min(from, len - s.length()); i >= min; i--) {
            if (b(i) != first) continue;
            for (int k = 1; k < s.length(); k++) if (b(i + k) != s.charAt(k)) continue outer;
            return i;
        }
        return -1;
    }
}
