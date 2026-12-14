package app.pagecraft.pdf;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** A Word file with real, editable text: each slide's title is a heading, followed by what was on the slide. */
final class DocxText {
    private DocxText() {}

    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.";
    private static final String W = " xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"";
    // A4 with 2.5 cm margins: the room a picture or table may take
    private static final long WIDE = 5760000, TALL = 8280000;
    private static final int TABLE_TWIPS = 9070;

    static void write(File f, List<Office.Section> sections) throws IOException {
        StringBuilder body = new StringBuilder(), rels = new StringBuilder(), nums = new StringBuilder();
        Set<String> exts = new TreeSet<>();
        int pics = 0, numId = 1; // 1 is the bullet list
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(f))) {
            for (Office.Section s : sections) {
                if (!s.title.isEmpty()) {
                    body.append("<w:p><w:pPr><w:pStyle w:val=\"").append(s.main ? "Title" : "Heading1").append("\"/></w:pPr>")
                            .append(run(s.title, false, false, false)).append("</w:p>");
                }
                int current = 0; // the numbered list in progress
                for (Office.Block b : s.blocks) {
                    if (b instanceof Office.Para) {
                        Office.Para p = (Office.Para) b;
                        body.append("<w:p>");
                        if (p.list != 0) {
                            if (p.list == 2 && (current == 0 || p.number == 1 && p.level == 0)) {
                                current = ++numId;
                                nums.append("<w:num w:numId=\"").append(current).append("\"><w:abstractNumId w:val=\"1\"/><w:lvlOverride w:ilvl=\"")
                                        .append(p.level).append("\"><w:startOverride w:val=\"").append(p.number).append("\"/></w:lvlOverride></w:num>");
                            }
                            body.append("<w:pPr><w:pStyle w:val=\"ListParagraph\"/><w:numPr><w:ilvl w:val=\"").append(p.level)
                                    .append("\"/><w:numId w:val=\"").append(p.list == 1 ? 1 : current).append("\"/></w:numPr></w:pPr>");
                        }
                        for (Office.Run r : p.runs) body.append(run(r.text, r.b, r.i, r.u));
                        body.append("</w:p>");
                    } else if (b instanceof Office.Pic) {
                        Office.Pic p = (Office.Pic) b;
                        int n = ++pics;
                        String name = "image" + n + "." + p.ext;
                        entry(zip, "word/media/" + name, p.data);
                        exts.add(p.ext);
                        rels.append("<Relationship Id=\"i").append(n).append("\" Type=\"").append(REL)
                                .append("/image\" Target=\"media/").append(name).append("\"/>");
                        double fit = Math.min(1, Math.min((double) WIDE / p.cx, (double) TALL / p.cy));
                        long cx = Math.round(p.cx * fit), cy = Math.round(p.cy * fit);
                        body.append("<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"").append(cx)
                                .append("\" cy=\"").append(cy).append("\"/><wp:docPr id=\"").append(n).append("\" name=\"Picture ").append(n)
                                .append("\"/><a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>")
                                .append("<pic:nvPicPr><pic:cNvPr id=\"").append(n).append("\" name=\"").append(name).append("\"/><pic:cNvPicPr/></pic:nvPicPr>")
                                .append("<pic:blipFill><a:blip r:embed=\"i").append(n).append("\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
                                .append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy)
                                .append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic>")
                                .append("</wp:inline></w:drawing></w:r></w:p>");
                    } else {
                        table(body, (Office.Table) b);
                    }
                }
            }
            rels.append("<Relationship Id=\"st\" Type=\"").append(REL).append("/styles\" Target=\"styles.xml\"/>")
                    .append("<Relationship Id=\"nu\" Type=\"").append(REL).append("/numbering\" Target=\"numbering.xml\"/>");
            StringBuilder types = new StringBuilder();
            for (String e : exts) {
                String mime = e.equals("jpg") || e.equals("jpeg") ? "jpeg" : e.equals("tif") || e.equals("tiff") ? "tiff"
                        : e.equals("emf") ? "x-emf" : e.equals("wmf") ? "x-wmf" : e;
                types.append("<Default Extension=\"").append(e).append("\" ContentType=\"image/").append(mime).append("\"/>");
            }
            text(zip, "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                    + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" + types
                    + "<Override PartName=\"/word/document.xml\" ContentType=\"" + TYPE + "document.main+xml\"/>"
                    + "<Override PartName=\"/word/styles.xml\" ContentType=\"" + TYPE + "styles+xml\"/>"
                    + "<Override PartName=\"/word/numbering.xml\" ContentType=\"" + TYPE + "numbering+xml\"/></Types>");
            text(zip, "_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"d\" Type=\"" + REL + "/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
            text(zip, "word/_rels/document.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + rels + "</Relationships>");
            text(zip, "word/styles.xml", "<w:styles" + W + "><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Calibri\"/>"
                    + "<w:sz w:val=\"22\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after=\"160\" w:line=\"259\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>"
                    + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>"
                    + style("Title", "Title", 56, "")
                    + style("Heading1", "heading 1", 32, "<w:outlineLvl w:val=\"0\"/>")
                    + "<w:style w:type=\"paragraph\" w:styleId=\"ListParagraph\"><w:name w:val=\"List Paragraph\"/><w:basedOn w:val=\"Normal\"/>"
                    + "<w:pPr><w:spacing w:after=\"60\"/></w:pPr></w:style></w:styles>");
            text(zip, "word/numbering.xml", "<w:numbering" + W + ">" + list(0, "bullet") + list(1, "decimal")
                    + "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num>" + nums + "</w:numbering>");
            text(zip, "word/document.xml", "<w:document" + W + " xmlns:r=\"" + REL + "\""
                    + " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
                    + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                    + " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><w:body>" + body
                    + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1418\" w:right=\"1418\" w:bottom=\"1418\" w:left=\"1418\""
                    + " w:header=\"709\" w:footer=\"709\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>");
        }
    }

    private static String run(String text, boolean b, boolean i, boolean u) {
        StringBuilder s = new StringBuilder("<w:r>");
        if (b || i || u) {
            s.append("<w:rPr>").append(b ? "<w:b/>" : "").append(i ? "<w:i/>" : "").append(u ? "<w:u w:val=\"single\"/>" : "").append("</w:rPr>");
        }
        String[] lines = text.split("\n", -1);
        for (int k = 0; k < lines.length; k++) {
            if (k > 0) s.append("<w:br/>");
            String[] parts = lines[k].split("\t", -1);
            for (int t = 0; t < parts.length; t++) {
                if (t > 0) s.append("<w:tab/>");
                if (!parts[t].isEmpty()) s.append("<w:t xml:space=\"preserve\">").append(Office.xml(parts[t])).append("</w:t>");
            }
        }
        return s.append("</w:r>").toString();
    }

    private static void table(StringBuilder body, Office.Table t) {
        int cols = 0;
        for (List<String> row : t.rows) cols = Math.max(cols, row.size());
        int width = TABLE_TWIPS / Math.max(1, cols);
        body.append("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>");
        for (String side : new String[] {"top", "left", "bottom", "right", "insideH", "insideV"}) {
            body.append("<w:").append(side).append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"808080\"/>");
        }
        body.append("</w:tblBorders><w:tblCellMar><w:left w:w=\"108\" w:type=\"dxa\"/><w:right w:w=\"108\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>");
        for (int c = 0; c < cols; c++) body.append("<w:gridCol w:w=\"").append(width).append("\"/>");
        body.append("</w:tblGrid>");
        for (List<String> row : t.rows) {
            body.append("<w:tr>");
            for (int c = 0; c < cols; c++) {
                body.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(width).append("\" w:type=\"dxa\"/></w:tcPr><w:p>")
                        .append(run(c < row.size() ? row.get(c) : "", false, false, false)).append("</w:p></w:tc>");
            }
            body.append("</w:tr>");
        }
        body.append("</w:tbl><w:p/>"); // keeps two tables in a row from joining
    }

    private static String style(String id, String name, int halfPoints, String extra) {
        return "<w:style w:type=\"paragraph\" w:styleId=\"" + id + "\"><w:name w:val=\"" + name + "\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/>"
                + "<w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"120\"/>" + extra + "</w:pPr><w:rPr><w:b/><w:color w:val=\"1F3864\"/><w:sz w:val=\""
                + halfPoints + "\"/></w:rPr></w:style>";
    }

    private static String list(int id, String format) {
        StringBuilder s = new StringBuilder("<w:abstractNum w:abstractNumId=\"" + id + "\">");
        for (int l = 0; l < 9; l++) {
            String mark = format.equals("bullet") ? (l % 2 == 0 ? "•" : "–") : "%" + (l + 1) + ".";
            s.append("<w:lvl w:ilvl=\"").append(l).append("\"><w:start w:val=\"1\"/><w:numFmt w:val=\"").append(format)
                    .append("\"/><w:lvlText w:val=\"").append(mark).append("\"/><w:pPr><w:ind w:left=\"").append(720 * (l + 1))
                    .append("\" w:hanging=\"360\"/></w:pPr></w:lvl>");
        }
        return s.append("</w:abstractNum>").toString();
    }

    private static void text(ZipOutputStream zip, String name, String xml) throws IOException {
        entry(zip, name, (HEAD + xml).getBytes(StandardCharsets.UTF_8));
    }

    private static void entry(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }
}
