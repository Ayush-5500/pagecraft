package app.pagecraft.pdf;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/** Opening ZIP files safely, and names for new ones. */
public final class Zips {
    private Zips() {}

    public static ZipFile open(File f) throws IOException {
        if (locked(f)) throw new IOException("This ZIP is locked with a password. Pagecraft can't open locked ZIP files.");
        try {
            try {
                return new ZipFile(f);
            } catch (IllegalArgumentException | ZipException e) { // names written by an older program, not in UTF-8
                return new ZipFile(f, StandardCharsets.ISO_8859_1);
            }
        } catch (IllegalArgumentException | ZipException e) {
            throw new IOException("This ZIP is damaged, or holds unsafe file names, so it wasn't opened");
        }
    }

    /** True when any file inside needs a password (read from the list at the end of the ZIP). */
    static boolean locked(File f) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
            byte[] end = new byte[(int) Math.min(in.length(), 66000)];
            in.seek(in.length() - end.length);
            in.readFully(end);
            for (int i = end.length - 22; i >= 0; i--) {
                if (Cfb.s32(end, i) != 0x06054b50) continue;
                long size = Cfb.s32(end, i + 12) & 0xffffffffL, at = Cfb.s32(end, i + 16) & 0xffffffffL;
                if (size > 64 << 20 || at + size > in.length()) return false;
                byte[] list = new byte[(int) size];
                in.seek(at);
                in.readFully(list);
                for (int k = 0; k + 46 <= list.length && Cfb.s32(list, k) == 0x02014b50;
                        k += 46 + Cfb.u16(list, k + 28) + Cfb.u16(list, k + 30) + Cfb.u16(list, k + 32))
                    if ((Cfb.u16(list, k + 8) & 1) != 0) return true;
                return false;
            }
        }
        return false;
    }

    /** The folder and file name to use for something inside a ZIP: never outside the folder it is unpacked to. */
    public static String safe(String name) {
        List<String> out = new ArrayList<>();
        for (String s : name.replace('\\', '/').split("/")) {
            String c = s.replaceAll("[\\x00-\\x1f:*?\"<>|]", "_").trim();
            while (c.startsWith(".")) c = c.substring(1); // "..", and hidden files nobody would find
            if (!c.isEmpty()) out.add(c.length() > 120 ? c.substring(c.length() - 120) : c);
        }
        return out.isEmpty() ? "file" : String.join("/", out);
    }

    /** name, or "name (1).ext" and so on when it is already in used. */
    public static String unique(String name, Set<String> used) {
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "", n = name;
        for (int k = 1; !used.add(n.toLowerCase(Locale.ROOT)); k++) n = base + " (" + k + ")" + ext;
        return n;
    }
}
