package app.pagecraft.pdf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Takes the hidden details (place, time, camera, captions) out of a photo without touching the picture itself. */
public final class PhotoInfo {
    private PhotoInfo() {}

    /** The cleaned file, or null when it is not a JPEG or PNG. orientation is the EXIF turn (1 to 8) to keep. */
    public static byte[] clean(byte[] d, int orientation) throws IOException {
        if (d.length > 3 && (d[0] & 255) == 0xFF && (d[1] & 255) == 0xD8) return jpeg(d, orientation);
        if (d.length > 8 && (d[0] & 255) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return png(d);
        return null;
    }

    private static byte[] jpeg(byte[] d, int orientation) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(d.length);
        out.write(0xFF);
        out.write(0xD8);
        if (orientation > 1 && orientation < 9) { // the smallest EXIF there is: only "turn me this way"
            byte[] e = {(byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1,
                    1, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0};
            out.write(e, 0, e.length);
        }
        int i = 2;
        while (i + 4 <= d.length) {
            if ((d[i] & 255) != 0xFF) throw damaged();
            int m = d[i + 1] & 255;
            if (m == 0xFF) { i++; continue; } // padding
            if (m == 0xD9) break;
            int len = (d[i + 2] & 255) << 8 | d[i + 3] & 255, end = i + 2 + len;
            if (len < 2 || end > d.length) throw damaged();
            boolean keep = m < 0xE0 || m == 0xEE // what the picture needs; EE says how its colours are stored
                    || m == 0xE0 && starts(d, i + 4, "JFIF\0") || m == 0xE2 && starts(d, i + 4, "ICC_PROFILE");
            if (keep) out.write(d, i, end - i);
            i = end;
            if (m != 0xDA) continue;
            int from = i; // the picture data, up to the next marker
            while (i + 1 < d.length && !((d[i] & 255) == 0xFF && d[i + 1] != 0 && ((d[i + 1] & 255) < 0xD0 || (d[i + 1] & 255) > 0xD7))) i++;
            if (i + 1 >= d.length) i = d.length;
            out.write(d, from, i - from);
        }
        out.write(0xFF);
        out.write(0xD9); // anything after the end (a second photo, a video) has details of its own
        return out.toByteArray();
    }

    private static byte[] png(byte[] d) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(d.length);
        out.write(d, 0, 8);
        for (int i = 8; i + 12 <= d.length; ) {
            long len = (d[i] & 255L) << 24 | (d[i + 1] & 255) << 16 | (d[i + 2] & 255) << 8 | d[i + 3] & 255;
            if (i + 12 + len > d.length) throw damaged();
            String type = new String(d, i + 4, 4, StandardCharsets.ISO_8859_1);
            if (!type.matches("eXIf|tEXt|zTXt|iTXt|tIME")) out.write(d, i, (int) len + 12);
            i += (int) len + 12;
            if (type.equals("IEND")) break;
        }
        return out.toByteArray();
    }

    private static boolean starts(byte[] d, int at, String s) {
        for (int k = 0; k < s.length(); k++) if (at + k >= d.length || d[at + k] != (byte) s.charAt(k)) return false;
        return true;
    }

    private static IOException damaged() { return new IOException("This photo is damaged and couldn't be read"); }
}
