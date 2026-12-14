package app.pagecraft.pdf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** PDF standard security handler: reads RC4 / AES-128 / AES-256 files, writes AES-128 (revision 4). */
final class Security {
    private static final byte[] PAD = {
            0x28, (byte) 0xBF, 0x4E, 0x5E, 0x4E, 0x75, (byte) 0x8A, 0x41, 0x64, 0x00, 0x4E, 0x56, (byte) 0xFF, (byte) 0xFA, 0x01, 0x08,
            0x2E, 0x2E, 0x00, (byte) 0xB6, (byte) 0xD0, 0x68, 0x3E, (byte) 0x80, 0x2F, 0x0C, (byte) 0xA9, (byte) 0xFE, 0x64, 0x53, 0x69, 0x7A};
    private static final int NONE = 0, RC4 = 1, AES128 = 2, AES256 = 3;
    private static final SecureRandom RNG = new SecureRandom();

    private int r, keyLen, stmMethod, strMethod, p;
    private boolean encMeta = true;
    private byte[] key, o, u, id0;

    // ---------------- reading ----------------

    static Security forReading(Pdf.Dict ed, byte[] id0, String password) throws IOException {
        if (!"Standard".equals(ed.name("Filter"))) throw new IOException("This PDF uses a kind of protection this app can't open");
        Security s = new Security();
        s.id0 = id0;
        int v = Pdf.intOf(ed.get("V"), 0);
        s.r = Pdf.intOf(ed.get("R"), 2);
        Object po = Pdf.resolve(ed.get("P"));
        s.p = po instanceof Number ? (int) ((Number) po).longValue() : -4;
        s.encMeta = !Boolean.FALSE.equals(Pdf.resolve(ed.get("EncryptMetadata")));
        s.o = str(ed.get("O"));
        s.u = str(ed.get("U"));
        int bits = Pdf.intOf(ed.get("Length"), 40);
        if (v == 1 || v == 2) {
            s.keyLen = v == 1 ? 5 : Math.max(5, Math.min(16, bits / 8));
            s.stmMethod = s.strMethod = RC4;
        } else if (v == 4) {
            s.keyLen = 16;
            Pdf.Dict cf = Pdf.dict(ed.get("CF"));
            s.stmMethod = method(cf, ed.name("StmF"));
            s.strMethod = method(cf, ed.name("StrF"));
            if (s.stmMethod == RC4 || s.strMethod == RC4) {
                if (bits >= 40 && bits <= 128) s.keyLen = bits / 8;
            }
        } else if (v == 5) {
            s.keyLen = 32;
            s.stmMethod = s.strMethod = AES256;
            Pdf.Dict cf = Pdf.dict(ed.get("CF"));
            if (ed.name("StmF") != null && "Identity".equals(ed.name("StmF"))) s.stmMethod = NONE;
            if (ed.name("StrF") != null && "Identity".equals(ed.name("StrF"))) s.strMethod = NONE;
            if (cf == null) { /* defaults are fine */ }
        } else {
            throw new IOException("This PDF uses a kind of protection this app can't open");
        }
        if (s.o == null || s.u == null) throw new IOException("This PDF's protection data is damaged");
        boolean given = password != null && !password.isEmpty();
        if (s.r <= 4) {
            if (s.o.length < 32 || s.u.length < 16) throw new IOException("This PDF's protection data is damaged");
            byte[] pw = latin1(password == null ? "" : password);
            s.key = s.tryUser(pw);
            if (s.key == null) s.key = s.tryOwner(pw);
        } else {
            if (s.o.length < 48 || s.u.length < 48) throw new IOException("This PDF's protection data is damaged");
            byte[] pw = password == null ? new byte[0] : password.getBytes(StandardCharsets.UTF_8);
            if (pw.length > 127) pw = Arrays.copyOf(pw, 127);
            boolean r6 = s.r >= 6;
            byte[] ue = str(ed.get("UE")), oe = str(ed.get("OE"));
            byte[] u48 = Arrays.copyOf(s.u, 48);
            if (Arrays.equals(hash(pw, Arrays.copyOfRange(s.u, 32, 40), new byte[0], r6), Arrays.copyOf(s.u, 32))) {
                if (ue != null && ue.length >= 32) s.key = aesNoPad(hash(pw, Arrays.copyOfRange(s.u, 40, 48), new byte[0], r6), Arrays.copyOf(ue, 32));
            } else if (Arrays.equals(hash(pw, Arrays.copyOfRange(s.o, 32, 40), u48, r6), Arrays.copyOf(s.o, 32))) {
                if (oe != null && oe.length >= 32) s.key = aesNoPad(hash(pw, Arrays.copyOfRange(s.o, 40, 48), u48, r6), Arrays.copyOf(oe, 32));
            }
        }
        if (s.key == null) throw new PasswordException(given);
        return s;
    }

    private static int method(Pdf.Dict cf, String filterName) {
        if (filterName == null || filterName.equals("Identity")) return NONE;
        Pdf.Dict f = cf == null ? null : Pdf.dict(cf.get(filterName));
        String m = f == null ? null : f.name("CFM");
        if ("AESV2".equals(m)) return AES128;
        if ("AESV3".equals(m)) return AES256;
        if ("V2".equals(m)) return RC4;
        return NONE;
    }

    private static byte[] str(Object o) {
        o = Pdf.resolve(o);
        return o instanceof Pdf.Str ? ((Pdf.Str) o).b : null;
    }

    private byte[] tryUser(byte[] pw) {
        byte[] k = computeKey(pw);
        if (r == 2) return Arrays.equals(rc4(k, PAD), Arrays.copyOf(u, 32)) ? k : null;
        MessageDigest md = md5();
        md.update(PAD);
        md.update(id0);
        byte[] x = rc4(k, md.digest());
        for (int i = 1; i <= 19; i++) x = rc4(xor(k, i), x);
        return Arrays.equals(x, Arrays.copyOf(u, 16)) ? k : null;
    }

    private byte[] tryOwner(byte[] pw) {
        byte[] h = md5().digest(pad(pw));
        if (r >= 3) for (int i = 0; i < 50; i++) h = md5().digest(h);
        byte[] k = Arrays.copyOf(h, r == 2 ? 5 : keyLen);
        byte[] x = Arrays.copyOf(o, 32);
        if (r == 2) x = rc4(k, x);
        else for (int i = 19; i >= 0; i--) x = rc4(xor(k, i), x);
        return tryUser(x);
    }

    /** Algorithm 2: file key from the (padded) user password. */
    private byte[] computeKey(byte[] pw) {
        MessageDigest md = md5();
        md.update(pad(pw));
        md.update(o, 0, 32);
        md.update(new byte[]{(byte) p, (byte) (p >> 8), (byte) (p >> 16), (byte) (p >> 24)});
        md.update(id0);
        if (r >= 4 && !encMeta) md.update(new byte[]{-1, -1, -1, -1});
        byte[] h = md.digest();
        int n = r == 2 ? 5 : keyLen;
        if (r >= 3) for (int i = 0; i < 50; i++) h = md5().digest(Arrays.copyOf(h, n));
        return Arrays.copyOf(h, n);
    }

    /** Algorithm 2.A / 2.B hash for AES-256 files. */
    static byte[] hash(byte[] pw, byte[] salt, byte[] udata, boolean r6) {
        byte[] k = sha("SHA-256", cat(pw, salt, udata));
        if (!r6) return k;
        try {
            int i = 0;
            while (true) {
                byte[] one = cat(pw, k, udata);
                byte[] k1 = new byte[one.length * 64];
                for (int j = 0; j < 64; j++) System.arraycopy(one, 0, k1, j * one.length, one.length);
                Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
                c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(Arrays.copyOf(k, 16), "AES"), new IvParameterSpec(Arrays.copyOfRange(k, 16, 32)));
                byte[] e = c.doFinal(k1);
                int sum = 0;
                for (int j = 0; j < 16; j++) sum += e[j] & 0xff;
                k = sha(sum % 3 == 0 ? "SHA-256" : sum % 3 == 1 ? "SHA-384" : "SHA-512", e);
                i++;
                if (i >= 64 && (e[e.length - 1] & 0xff) <= i - 32) break;
            }
            return Arrays.copyOf(k, 32);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    Object decryptObject(Object x, int num, int gen) {
        if (x instanceof Pdf.Str) return new Pdf.Str(crypt(((Pdf.Str) x).b, num, gen, strMethod, false));
        if (x instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object e : (List<?>) x) out.add(decryptObject(e, num, gen));
            return out;
        }
        if (x instanceof Pdf.Dict) {
            Pdf.Dict out = new Pdf.Dict();
            for (Map.Entry<String, Object> e : ((Pdf.Dict) x).entrySet()) out.put(e.getKey(), decryptObject(e.getValue(), num, gen));
            return out;
        }
        if (x instanceof Pdf.Stream) {
            Pdf.Stream s = (Pdf.Stream) x;
            Object t = s.dict.get("Type");
            String type = t instanceof Pdf.Name ? ((Pdf.Name) t).v : "";
            if (type.equals("XRef")) return s;
            Pdf.Dict d = (Pdf.Dict) decryptObject(s.dict, num, gen);
            boolean skip = type.equals("Metadata") && !encMeta;
            return new Pdf.Stream(d, skip ? s.data : crypt(s.data, num, gen, stmMethod, false));
        }
        return x;
    }

    // ---------------- writing ----------------

    /** New AES-128 protection with the given open password. */
    static Security forWriting(String password, byte[] id0) {
        Security s = new Security();
        s.r = 4;
        s.keyLen = 16;
        s.stmMethod = s.strMethod = AES128;
        s.p = -4; // every permission allowed for whoever knows the password
        s.id0 = id0;
        byte[] pw = latin1(password);
        // Algorithm 3: owner value (owner password = user password)
        byte[] h = md5().digest(pad(pw));
        for (int i = 0; i < 50; i++) h = md5().digest(h);
        byte[] ok = Arrays.copyOf(h, 16);
        byte[] x = rc4(ok, pad(pw));
        for (int i = 1; i <= 19; i++) x = rc4(xor(ok, i), x);
        s.o = x;
        s.key = s.computeKey(pw);
        // Algorithm 5: user value
        MessageDigest md = md5();
        md.update(PAD);
        md.update(id0);
        byte[] y = rc4(s.key, md.digest());
        for (int i = 1; i <= 19; i++) y = rc4(xor(s.key, i), y);
        s.u = Arrays.copyOf(y, 32);
        return s;
    }

    Pdf.Dict encryptDict() {
        Pdf.Dict std = new Pdf.Dict();
        std.put("AuthEvent", Pdf.name("DocOpen"));
        std.put("CFM", Pdf.name("AESV2"));
        std.put("Length", 16L);
        Pdf.Dict cf = new Pdf.Dict();
        cf.put("StdCF", std);
        Pdf.Dict d = new Pdf.Dict();
        d.put("Filter", Pdf.name("Standard"));
        d.put("V", 4L);
        d.put("R", 4L);
        d.put("Length", 128L);
        d.put("CF", cf);
        d.put("StmF", Pdf.name("StdCF"));
        d.put("StrF", Pdf.name("StdCF"));
        d.put("O", new Pdf.Str(o));
        d.put("U", new Pdf.Str(u));
        d.put("P", (long) p);
        d.put("EncryptMetadata", Boolean.TRUE);
        return d;
    }

    byte[] encrypt(byte[] data, int num, int gen) { return crypt(data, num, gen, AES128, true); }

    // ---------------- primitives ----------------

    private byte[] crypt(byte[] data, int num, int gen, int method, boolean enc) {
        switch (method) {
            case RC4: return rc4(objKey(num, gen, false), data);
            case AES128: return enc ? aesEncrypt(objKey(num, gen, true), data) : aesDecrypt(objKey(num, gen, true), data);
            case AES256: return enc ? aesEncrypt(key, data) : aesDecrypt(key, data);
            default: return data;
        }
    }

    private byte[] objKey(int num, int gen, boolean aes) {
        MessageDigest md = md5();
        md.update(key);
        md.update(new byte[]{(byte) num, (byte) (num >> 8), (byte) (num >> 16), (byte) gen, (byte) (gen >> 8)});
        if (aes) md.update(new byte[]{0x73, 0x41, 0x6C, 0x54});
        return Arrays.copyOf(md.digest(), Math.min(key.length + 5, 16));
    }

    private static byte[] aesDecrypt(byte[] k, byte[] d) {
        if (d.length < 32) return new byte[0]; // IV plus at least one block
        int n = (d.length - 16) / 16 * 16;
        try {
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"), new IvParameterSpec(d, 0, 16));
            return c.doFinal(d, 16, n);
        } catch (GeneralSecurityException e) {
            try {
                Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
                c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"), new IvParameterSpec(d, 0, 16));
                return c.doFinal(d, 16, n);
            } catch (GeneralSecurityException e2) {
                return new byte[0];
            }
        }
    }

    private static byte[] aesEncrypt(byte[] k, byte[] d) {
        try {
            byte[] iv = new byte[16];
            RNG.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(k, "AES"), new IvParameterSpec(iv));
            return cat(iv, c.doFinal(d), new byte[0]);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] aesNoPad(byte[] k, byte[] d) {
        try {
            Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"), new IvParameterSpec(new byte[16]));
            return c.doFinal(d);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    static byte[] rc4(byte[] k, byte[] d) {
        int[] s = new int[256];
        for (int i = 0; i < 256; i++) s[i] = i;
        for (int i = 0, j = 0; i < 256; i++) {
            j = (j + s[i] + (k[i % k.length] & 0xff)) & 0xff;
            int t = s[i]; s[i] = s[j]; s[j] = t;
        }
        byte[] out = new byte[d.length];
        for (int n = 0, i = 0, j = 0; n < d.length; n++) {
            i = (i + 1) & 0xff;
            j = (j + s[i]) & 0xff;
            int t = s[i]; s[i] = s[j]; s[j] = t;
            out[n] = (byte) (d[n] ^ s[(s[i] + s[j]) & 0xff]);
        }
        return out;
    }

    private static byte[] xor(byte[] k, int v) {
        byte[] out = new byte[k.length];
        for (int i = 0; i < k.length; i++) out[i] = (byte) (k[i] ^ v);
        return out;
    }

    private static byte[] pad(byte[] pw) {
        byte[] out = new byte[32];
        int n = Math.min(32, pw.length);
        System.arraycopy(pw, 0, out, 0, n);
        System.arraycopy(PAD, 0, out, n, 32 - n);
        return out;
    }

    static byte[] latin1(String s) {
        byte[] out = new byte[s.length()];
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            out[i] = (byte) (c < 256 ? c : '?');
        }
        return out;
    }

    private static byte[] cat(byte[] a, byte[] b, byte[] c) {
        byte[] out = new byte[a.length + b.length + c.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        System.arraycopy(c, 0, out, a.length + b.length, c.length);
        return out;
    }

    private static MessageDigest md5() {
        try { return MessageDigest.getInstance("MD5"); } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    private static byte[] sha(String alg, byte[] d) {
        try { return MessageDigest.getInstance(alg).digest(d); } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
}
