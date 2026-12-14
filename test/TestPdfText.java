import app.pagecraft.pdf.PdfText;
import app.pagecraft.pdf.RasterPdfWriter;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

/** java TestPdfText outDir: self-check. java TestPdfText outDir file.pdf: print what is read from a PDF. */
public class TestPdfText {
    static int failed;

    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        dir.mkdirs();
        if (args.length > 1) {
            File out = new File(dir, "read.docx");
            System.out.println("left out: " + PdfText.convert(new File(args[1]), out, false));
            System.out.println(part(out, "word/document.xml").replaceAll("</w:p>", "\n").replaceAll("<[^>]*>", ""));
            return;
        }
        // chrome-style flipped page, a TJ gap, kerning, an inline picture, a form, ASCII85 and two bullets
        String form = "BT /F1 12 Tf 72 500 Td (Inside a form.) Tj ET";
        String content = "q 1 0 0 -1 0 842 cm\n"
                + "BT /B 24 Tf 1 0 0 -1 72 80 Tm (Big heading) Tj ET\n"
                + "BT /F1 12 Tf 1 0 0 -1 72 120 Tm [(Hel) -20 (lo) -300 (world, a first line long enough to wrap)] TJ 0 -14 TD (second li) Tj (ne of it.) Tj ET\n"
                + "BI /W 1 /H 1 /BPC 8 /CS /G ID \u0007) Tj EI\n"
                + "BT /F1 12 Tf 1 0 0 -1 72 180 Tm (\\225 first point) Tj 0 -14 TD (\\225 second point) Tj ET\n"
                + "Q /Fm Do";
        File pdf = new File(dir, "text.pdf");
        write(pdf, content, form);
        File docx = new File(dir, "text.docx");
        check(PdfText.convert(pdf, docx, false) == 0, "no page left out");
        String xml = part(docx, "word/document.xml");
        String plain = xml.replaceAll("</w:p>", "|").replaceAll("<[^>]*>", "").trim();
        check(plain.equals("Big heading|Hello world, a first line long enough to wrap second line of it.|first point|second point|Inside a form.|"), "text and paragraphs: " + plain);
        check(xml.contains("Title") && xml.contains("numPr"), "a heading and a bulleted list");
        File pptx = new File(dir, "text.pptx");
        PdfText.convert(pdf, pptx, true);
        check(part(pptx, "ppt/slides/slide1.xml").contains("Big heading"), "slides");

        File scan = new File(dir, "scan.pdf");
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(20, 30, BufferedImage.TYPE_INT_RGB), "jpg", jpg);
        try (RasterPdfWriter w = new RasterPdfWriter(scan)) {
            w.addPage(jpg.toByteArray(), 200, 300, 0, 0, 200, 300);
        }
        try {
            PdfText.convert(scan, new File(dir, "scan.docx"), false);
            check(false, "a scan is refused");
        } catch (IOException e) {
            check(e.getMessage().contains("scan"), "a scan is refused with a reason");
        }
        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed != 0) System.exit(1);
    }

    static void write(File f, String content, String form) throws IOException {
        String font = "<< /Type /Font /Subtype /TrueType /Encoding /WinAnsiEncoding /BaseFont /Arial";
        String[] objs = {
                "<< /Type /Catalog /Pages 2 0 R >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 /Resources << /Font << /F1 5 0 R /B 6 0 R >> /XObject << /Fm 7 0 R >> >> >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R >>",
                stream("/Filter /ASCII85Decode", ascii85(content.getBytes(StandardCharsets.ISO_8859_1))),
                font + " >>",
                font + ",Bold >>",
                stream("/Type /XObject /Subtype /Form /BBox [0 0 595 842]", form)};
        StringBuilder s = new StringBuilder("%PDF-1.7\n");
        for (int i = 0; i < objs.length; i++) s.append(i + 1).append(" 0 obj\n").append(objs[i]).append("\nendobj\n");
        s.append("trailer\n<< /Root 1 0 R >>\n%%EOF"); // no xref table: the reader rebuilds it
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(s.toString().getBytes(StandardCharsets.ISO_8859_1));
        }
    }

    static String stream(String dict, String data) {
        return "<< " + dict + " /Length " + data.length() + " >>\nstream\n" + data + "\nendstream";
    }

    static String ascii85(byte[] in) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < in.length; i += 4) {
            int n = Math.min(4, in.length - i);
            long v = 0;
            for (int k = 0; k < 4; k++) v = v << 8 | (k < n ? in[i + k] & 0xff : 0);
            char[] c = new char[5];
            for (int k = 4; k >= 0; k--) {
                c[k] = (char) ('!' + v % 85);
                v /= 85;
            }
            out.append(c, 0, n + 1);
        }
        return out.append("~>").toString();
    }

    static String part(File f, String name) throws IOException {
        try (ZipFile z = new ZipFile(f)) {
            return new String(z.getInputStream(z.getEntry(name)).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }
}
