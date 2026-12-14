package app.pagecraft.pdf;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** A Word file where each page is a full-page picture ("looks the same"). Written page by page. */
public final class DocxOut implements PageDoc {
    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    private final ZipOutputStream zip;
    private final StringBuilder body = new StringBuilder(), rels = new StringBuilder();
    private int pages;
    private long lastW, lastH;

    public DocxOut(File f) throws IOException {
        zip = new ZipOutputStream(new FileOutputStream(f));
    }

    @Override public void addPage(byte[] jpeg, double wPt, double hPt) throws IOException {
        int n = ++pages;
        // Word allows pages up to 22 inches
        double s = Math.min(1, 1584 / Math.max(wPt, hPt));
        long w = Math.round(wPt * s * 20), h = Math.round(hPt * s * 20); // twentieths of a point
        entry("word/media/page" + n + ".jpg", jpeg);
        rels.append("<Relationship Id=\"p").append(n).append("\" Type=\"").append(REL)
                .append("/image\" Target=\"media/page").append(n).append(".jpg\"/>");
        if (n > 1) body.append("<w:p><w:pPr>").append(SPACING).append(section(lastW, lastH)).append("</w:pPr></w:p>");
        lastW = w;
        lastH = h;
        long cx = w * 635, cy = h * 635; // EMU
        // floating, pinned to the page corner, so it can't spill onto a second page
        body.append("<w:p><w:pPr>").append(SPACING).append("</w:pPr><w:r><w:drawing>")
                .append("<wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\" simplePos=\"0\" relativeHeight=\"").append(n)
                .append("\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\"><wp:simplePos x=\"0\" y=\"0\"/>")
                .append("<wp:positionH relativeFrom=\"page\"><wp:posOffset>0</wp:posOffset></wp:positionH>")
                .append("<wp:positionV relativeFrom=\"page\"><wp:posOffset>0</wp:posOffset></wp:positionV>")
                .append("<wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/><wp:wrapNone/>")
                .append("<wp:docPr id=\"").append(n).append("\" name=\"Page ").append(n).append("\"/>")
                .append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>")
                .append("<pic:nvPicPr><pic:cNvPr id=\"").append(n).append("\" name=\"page").append(n).append(".jpg\"/><pic:cNvPicPr/></pic:nvPicPr>")
                .append("<pic:blipFill><a:blip r:embed=\"p").append(n).append("\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
                .append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy)
                .append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>")
                .append("</pic:pic></a:graphicData></a:graphic></wp:anchor></w:drawing></w:r></w:p>");
    }

    private static final String SPACING = "<w:spacing w:before=\"0\" w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/>";

    private static String section(long w, long h) {
        return "<w:sectPr><w:pgSz w:w=\"" + w + "\" w:h=\"" + h + "\"" + (w > h ? " w:orient=\"landscape\"" : "")
                + "/><w:pgMar w:top=\"0\" w:right=\"0\" w:bottom=\"0\" w:left=\"0\" w:header=\"0\" w:footer=\"0\" w:gutter=\"0\"/></w:sectPr>";
    }

    @Override public void close() throws IOException {
        try {
            entry("[Content_Types].xml", HEAD + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                    + "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"jpg\" ContentType=\"image/jpeg\"/>"
                    + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
            entry("_rels/.rels", HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"d\" Type=\"" + REL + "/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
            entry("word/_rels/document.xml.rels", HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + rels + "</Relationships>");
            entry("word/document.xml", HEAD + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
                    + " xmlns:r=\"" + REL + "\""
                    + " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
                    + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                    + " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><w:body>"
                    + body + section(lastW, lastH) + "</w:body></w:document>");
        } finally {
            zip.close();
        }
    }

    private void entry(String name, String xml) throws IOException { entry(name, xml.getBytes(StandardCharsets.UTF_8)); }

    private void entry(String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }
}
