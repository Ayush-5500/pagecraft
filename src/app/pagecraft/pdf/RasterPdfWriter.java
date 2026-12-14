package app.pagecraft.pdf;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Writes a PDF whose pages are JPEG pictures, page by page, so memory use stays small. */
public final class RasterPdfWriter implements Closeable {
    private final OutputStream out;
    private long pos;
    private final List<Long> offs = new ArrayList<>();
    private final List<Integer> pages = new ArrayList<>();
    private boolean closed;

    public RasterPdfWriter(File f) throws IOException {
        out = new BufferedOutputStream(new FileOutputStream(f), 1 << 16);
        w("%PDF-1.4\n");
        raw(new byte[]{'%', (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, '\n'});
        offs.add(-1L); // 1: catalog
        offs.add(-1L); // 2: page tree
    }

    /**
     * Adds a page of pageW x pageH points showing the JPEG at (x, y, w, h) points from the
     * bottom-left corner.
     */
    public void addPage(byte[] jpeg, double pageW, double pageH, double x, double y, double w, double h) throws IOException {
        int[] info = jpegInfo(jpeg);
        if (info == null) throw new IOException("Picture could not be encoded");
        String cs = info[2] == 1 ? "/DeviceGray" : info[2] == 4 ? "/DeviceCMYK /Decode [1 0 1 0 1 0 1 0]" : "/DeviceRGB";
        int img = begin();
        w("<< /Type /XObject /Subtype /Image /Width " + info[0] + " /Height " + info[1] + " /ColorSpace " + cs
                + " /BitsPerComponent 8 /Filter /DCTDecode /Length " + jpeg.length + " >>\nstream\n");
        raw(jpeg);
        w("\nendstream\nendobj\n");
        byte[] content = ("q " + PdfWriter.num(w) + " 0 0 " + PdfWriter.num(h) + " " + PdfWriter.num(x) + " " + PdfWriter.num(y)
                + " cm /Im0 Do Q\n").getBytes(StandardCharsets.ISO_8859_1);
        int c = begin();
        w("<< /Length " + content.length + " >>\nstream\n");
        raw(content);
        w("\nendstream\nendobj\n");
        int pg = begin();
        w("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + PdfWriter.num(pageW) + " " + PdfWriter.num(pageH) + "] /Resources << /XObject << /Im0 "
                + img + " 0 R >> >> /Contents " + c + " 0 R >>\nendobj\n");
        pages.add(pg);
    }

    public int pageCount() { return pages.size(); }

    private int begin() throws IOException {
        offs.add(pos);
        int n = offs.size();
        w(n + " 0 obj\n");
        return n;
    }

    @Override public void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            if (pages.isEmpty()) throw new IOException("No pages to save");
            offs.set(1, pos);
            StringBuilder kids = new StringBuilder();
            for (int p : pages) kids.append(p).append(" 0 R ");
            w("2 0 obj\n<< /Type /Pages /Kids [" + kids + "] /Count " + pages.size() + " >>\nendobj\n");
            offs.set(0, pos);
            w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
            long x = pos;
            w("xref\n0 " + (offs.size() + 1) + "\n0000000000 65535 f \n");
            for (long o : offs) w(String.format("%010d 00000 n \n", o));
            w("trailer\n<< /Size " + (offs.size() + 1) + " /Root 1 0 R >>\nstartxref\n" + x + "\n%%EOF\n");
        } finally {
            out.close();
        }
    }

    /** {width, height, components} from a JPEG's frame header, or null. */
    static int[] jpegInfo(byte[] j) {
        if (j.length < 4 || (j[0] & 0xff) != 0xFF || (j[1] & 0xff) != 0xD8) return null;
        int i = 2;
        while (i + 9 < j.length) {
            if ((j[i] & 0xff) != 0xFF) { i++; continue; }
            int m = j[i + 1] & 0xff;
            if (m == 0xFF) { i++; continue; }
            if (m == 0xD8 || m == 0x01 || (m >= 0xD0 && m <= 0xD7)) { i += 2; continue; }
            int len = ((j[i + 2] & 0xff) << 8) | (j[i + 3] & 0xff);
            if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
                int h = ((j[i + 5] & 0xff) << 8) | (j[i + 6] & 0xff);
                int w = ((j[i + 7] & 0xff) << 8) | (j[i + 8] & 0xff);
                return new int[]{w, h, j[i + 9] & 0xff};
            }
            i += 2 + len;
        }
        return null;
    }

    private void w(String s) throws IOException { raw(s.getBytes(StandardCharsets.ISO_8859_1)); }

    private void raw(byte[] b) throws IOException {
        out.write(b);
        pos += b.length;
    }
}
