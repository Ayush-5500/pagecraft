package app.pagecraft.pdf;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A PowerPoint file: either each page as a picture on its own slide (addPage; slides take the first page's shape),
 * or 16:9 slides with editable text (addSlide).
 */
public final class PptxOut implements PageDoc {
    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String TYPE = "application/vnd.openxmlformats-officedocument.";
    private static final String NS = " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"" + REL
            + "\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"";
    private static final String TREE = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>";

    private final ZipOutputStream zip;
    private int slides;
    private long cx, cy; // slide size in EMU
    private boolean text; // slides have a title and a text box
    private int media;
    private final java.util.Set<String> exts = new java.util.TreeSet<>(java.util.Collections.singleton("jpg"));

    public PptxOut(File f) throws IOException {
        zip = new ZipOutputStream(new FileOutputStream(f));
    }

    @Override public void addPage(byte[] jpeg, double wPt, double hPt) throws IOException {
        int n = ++slides;
        if (n == 1) {
            // PowerPoint accepts slides from 1 to 56 inches
            double s = Math.min(1, 4032 / Math.max(wPt, hPt));
            cx = Math.max(914400, Math.round(wPt * s * 12700));
            cy = Math.max(914400, Math.round(hPt * s * 12700));
        }
        double s = Math.min(cx / wPt, cy / hPt);
        long w = Math.round(wPt * s), h = Math.round(hPt * s);
        entry("ppt/media/page" + n + ".jpg", jpeg);
        entry("ppt/slides/slide" + n + ".xml", "<p:sld" + NS + "><p:cSld><p:spTree>" + TREE
                + "<p:pic><p:nvPicPr><p:cNvPr id=\"2\" name=\"Page " + n + "\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr>"
                + "<p:blipFill><a:blip r:embed=\"img\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>"
                + "<p:spPr><a:xfrm><a:off x=\"" + (cx - w) / 2 + "\" y=\"" + (cy - h) / 2 + "\"/><a:ext cx=\"" + w + "\" cy=\"" + h
                + "\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>"
                + "</p:spTree></p:cSld></p:sld>");
        rels("ppt/slides/_rels/slide" + n + ".xml.rels",
                rel("lay", "slideLayout", "../slideLayouts/slideLayout1.xml") + rel("img", "image", "../media/page" + n + ".jpg"));
    }

    /** Stores a picture for addShapes and returns its name; store each only once. */
    String addMedia(byte[] data, String ext) throws IOException {
        String name = "image" + (++media) + "." + ext;
        entry("ppt/media/" + name, data);
        exts.add(ext);
        return name;
    }

    /** A slide with exactly these shapes, for rebuilding an old presentation; images: relationship id to addMedia name. */
    void addShapes(long width, long height, boolean hidden, String background, String shapes, java.util.Map<String, String> images)
            throws IOException {
        int n = ++slides;
        text = true;
        cx = width;
        cy = height;
        StringBuilder links = new StringBuilder(rel("lay", "slideLayout", "../slideLayouts/slideLayout1.xml"));
        for (java.util.Map.Entry<String, String> e : images.entrySet()) links.append(rel(e.getKey(), "image", "../media/" + e.getValue()));
        entry("ppt/slides/slide" + n + ".xml", "<p:sld" + NS + (hidden ? " show=\"0\"" : "") + "><p:cSld>" + background
                + "<p:spTree>" + TREE + shapes + "</p:spTree></p:cSld></p:sld>");
        rels("ppt/slides/_rels/slide" + n + ".xml.rels", links.toString());
    }

    private static final long X = 838200, WIDE = 10515600, TITLE_Y = 365125, TITLE_H = 1325563, BODY_Y = 1825625, BODY_H = 4572000;

    void addSlide(String title, boolean main, java.util.List<Office.Para> paras, java.util.List<Office.Pic> pics, Office.Table table)
            throws IOException {
        int n = ++slides;
        text = true;
        cx = 12192000;
        cy = 6858000;
        StringBuilder tree = new StringBuilder(TREE);
        StringBuilder links = new StringBuilder(rel("lay", "slideLayout", "../slideLayouts/slideLayout1.xml"));
        int id = 2;
        boolean cover = main && pics.isEmpty() && table == null && paras.size() <= 3;
        for (Office.Para p : paras) cover &= p.list == 0 && p.text().length() <= 120;
        if (!title.isEmpty()) {
            int size = title.length() > 90 ? 2400 : title.length() > 45 ? 3200 : 4000;
            tree.append(box(id++, "Title", "type=\"title\"", X, cover ? 1600000 : TITLE_Y, WIDE, cover ? 2000000 : TITLE_H,
                    "b", cover, "<a:p>" + (cover ? "<a:pPr algn=\"ctr\"/>" : "") + "<a:r><a:rPr lang=\"en-US\" sz=\"" + size + "\" b=\"1\"/><a:t>"
                    + Office.xml(title) + "</a:t></a:r></a:p>"));
        }
        long top = cover ? 3800000 : title.isEmpty() ? 457200 : BODY_Y;
        long height = cover ? 1800000 : title.isEmpty() ? 5943600 : BODY_H;
        if (!paras.isEmpty()) {
            StringBuilder ps = new StringBuilder();
            for (Office.Para p : paras) ps.append(paragraph(p, cover));
            tree.append(box(id++, "Text", "type=\"body\" idx=\"1\"", X, top, pics.isEmpty() ? WIDE : WIDE * 11 / 20, height, "t", cover, ps.toString()));
        }
        if (!pics.isEmpty()) { // beside the text in a column, or side by side when there is no text
            boolean alone = paras.isEmpty();
            long left = alone ? X : X + WIDE * 3 / 5, wide = alone ? WIDE : WIDE * 2 / 5;
            long slotW = alone ? wide / pics.size() : wide, slotH = alone ? height : height / pics.size();
            for (int k = 0; k < pics.size(); k++) {
                Office.Pic p = pics.get(k);
                String name = "image" + (++media) + "." + p.ext;
                entry("ppt/media/" + name, p.data);
                exts.add(p.ext);
                links.append(rel("i" + k, "image", "../media/" + name));
                double fit = Math.min((double) (slotW - 91440) / p.cx, (double) (slotH - 91440) / p.cy);
                fit = Math.min(fit, 2); // small pictures are not blown up past twice their size
                long w = Math.round(p.cx * fit), h = Math.round(p.cy * fit);
                long px = left + (alone ? k * slotW : 0) + (slotW - w) / 2, py = top + (alone ? 0 : k * slotH) + (slotH - h) / 2;
                tree.append("<p:pic><p:nvPicPr><p:cNvPr id=\"").append(id++).append("\" name=\"Picture ").append(k + 1)
                        .append("\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"i").append(k)
                        .append("\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm><a:off x=\"").append(px).append("\" y=\"").append(py)
                        .append("\"/><a:ext cx=\"").append(w).append("\" cy=\"").append(h)
                        .append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>");
            }
        }
        if (table != null) tree.append(table(id, table, top, height));
        entry("ppt/slides/slide" + n + ".xml", "<p:sld" + NS + "><p:cSld><p:spTree>" + tree + "</p:spTree></p:cSld></p:sld>");
        rels("ppt/slides/_rels/slide" + n + ".xml.rels", links.toString());
    }

    private static String box(int id, String name, String ph, long x, long y, long w, long h, String anchor, boolean middle, String paragraphs) {
        return "<p:sp><p:nvSpPr><p:cNvPr id=\"" + id + "\" name=\"" + name + "\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph " + ph
                + "/></p:nvPr></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"" + x + "\" y=\"" + y + "\"/><a:ext cx=\"" + w + "\" cy=\"" + h
                + "\"/></a:xfrm></p:spPr><p:txBody><a:bodyPr wrap=\"square\" anchor=\"" + anchor + "\"><a:normAutofit/></a:bodyPr><a:lstStyle/>"
                + paragraphs + "</p:txBody></p:sp>";
    }

    private static String paragraph(Office.Para p, boolean centred) {
        StringBuilder s = new StringBuilder("<a:p><a:pPr lvl=\"").append(p.level).append('"');
        int indent = 342900;
        if (p.list != 0) s.append(" marL=\"").append(indent * (p.level + 1)).append("\" indent=\"").append(-indent).append('"');
        else s.append(" marL=\"0\" indent=\"0\"");
        if (centred) s.append(" algn=\"ctr\"");
        s.append("><a:spcBef><a:spcPts val=\"600\"/></a:spcBef>");
        if (p.list == 1) s.append("<a:buFont typeface=\"Arial\"/><a:buChar char=\"").append(p.level % 2 == 0 ? "•" : "–").append("\"/>");
        else if (p.list == 2) s.append("<a:buFont typeface=\"+mj-lt\"/><a:buAutoNum type=\"arabicPeriod\" startAt=\"").append(Math.max(1, p.number)).append("\"/>");
        else s.append("<a:buNone/>");
        s.append("</a:pPr>");
        int size = p.level == 0 ? 1800 : 1600;
        for (Office.Run r : p.runs) {
            String props = "lang=\"en-US\" sz=\"" + size + "\"" + (r.b ? " b=\"1\"" : "") + (r.i ? " i=\"1\"" : "") + (r.u ? " u=\"sng\"" : "");
            String[] lines = r.text.split("\n", -1);
            for (int k = 0; k < lines.length; k++) {
                if (k > 0) s.append("<a:br/>");
                if (!lines[k].isEmpty()) s.append("<a:r><a:rPr ").append(props).append("/><a:t>").append(Office.xml(lines[k])).append("</a:t></a:r>");
            }
        }
        return s.append("</a:p>").toString();
    }

    private static String table(int id, Office.Table t, long top, long height) {
        int cols = 0;
        for (java.util.List<String> row : t.rows) cols = Math.max(cols, row.size());
        cols = Math.max(1, cols);
        long width = WIDE / cols, rowH = Math.min(370840, height / t.rows.size());
        int size = cols > 6 ? 1000 : cols > 4 ? 1200 : 1400;
        StringBuilder s = new StringBuilder("<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"").append(id)
                .append("\" name=\"Table\"/><p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr><p:xfrm><a:off x=\"").append(X).append("\" y=\"").append(top)
                .append("\"/><a:ext cx=\"").append(width * cols).append("\" cy=\"").append(rowH * t.rows.size())
                .append("\"/></p:xfrm><a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/table\"><a:tbl><a:tblPr/><a:tblGrid>");
        for (int c = 0; c < cols; c++) s.append("<a:gridCol w=\"").append(width).append("\"/>");
        s.append("</a:tblGrid>");
        String line = "<a:solidFill><a:srgbClr val=\"808080\"/></a:solidFill>";
        String borders = "<a:lnL w=\"9525\">" + line + "</a:lnL><a:lnR w=\"9525\">" + line + "</a:lnR><a:lnT w=\"9525\">" + line
                + "</a:lnT><a:lnB w=\"9525\">" + line + "</a:lnB>";
        for (java.util.List<String> row : t.rows) {
            s.append("<a:tr h=\"").append(rowH).append("\">");
            for (int c = 0; c < cols; c++) {
                s.append("<a:tc><a:txBody><a:bodyPr/><a:lstStyle/>");
                for (String part : (c < row.size() ? row.get(c) : "").split("\n", -1)) {
                    s.append("<a:p><a:r><a:rPr lang=\"en-US\" sz=\"").append(size).append("\"/><a:t>").append(Office.xml(part)).append("</a:t></a:r></a:p>");
                }
                s.append("</a:txBody><a:tcPr>").append(borders).append("</a:tcPr></a:tc>");
            }
            s.append("</a:tr>");
        }
        return s.append("</a:tbl></a:graphicData></a:graphic></p:graphicFrame>").toString();
    }

    /** An empty title or text box on the master and layout, so PowerPoint knows what the slide's boxes are. */
    private static String holder(int id, String name, String ph, long y, long h) {
        return box(id, name, ph, X, y, WIDE, h, "t", false, "<a:p><a:endParaRPr lang=\"en-US\"/></a:p>");
    }

    @Override public void close() throws IOException {
        try {
            StringBuilder types = new StringBuilder(), ids = new StringBuilder(), pres = new StringBuilder();
            for (String e : exts) {
                String mime = e.equals("jpg") || e.equals("jpeg") ? "jpeg" : e.equals("tif") || e.equals("tiff") ? "tiff"
                        : e.equals("emf") ? "x-emf" : e.equals("wmf") ? "x-wmf" : e;
                types.append("<Default Extension=\"").append(e).append("\" ContentType=\"image/").append(mime).append("\"/>");
            }
            String holders = text ? holder(2, "Title", "type=\"title\"", TITLE_Y, TITLE_H) + holder(3, "Text", "type=\"body\" idx=\"1\"", BODY_Y, BODY_H) : "";
            for (int n = 1; n <= slides; n++) {
                types.append(override("/ppt/slides/slide" + n + ".xml", "presentationml.slide"));
                ids.append("<p:sldId id=\"").append(255 + n).append("\" r:id=\"s").append(n).append("\"/>");
                pres.append(rel("s" + n, "slide", "slides/slide" + n + ".xml"));
            }
            entry("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                    + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                    + override("/ppt/presentation.xml", "presentationml.presentation.main")
                    + override("/ppt/slideMasters/slideMaster1.xml", "presentationml.slideMaster")
                    + override("/ppt/slideLayouts/slideLayout1.xml", "presentationml.slideLayout")
                    + override("/ppt/theme/theme1.xml", "theme") + types + "</Types>");
            rels("_rels/.rels", rel("d", "officeDocument", "ppt/presentation.xml"));
            entry("ppt/presentation.xml", "<p:presentation" + NS + "><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"m\"/></p:sldMasterIdLst>"
                    + "<p:sldIdLst>" + ids + "</p:sldIdLst><p:sldSz cx=\"" + cx + "\" cy=\"" + cy + "\"/>"
                    + "<p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>");
            rels("ppt/_rels/presentation.xml.rels",
                    rel("m", "slideMaster", "slideMasters/slideMaster1.xml") + rel("t", "theme", "theme/theme1.xml") + pres);
            entry("ppt/slideMasters/slideMaster1.xml", "<p:sldMaster" + NS + "><p:cSld><p:spTree>" + TREE + holders + "</p:spTree></p:cSld>"
                    + "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\""
                    + " accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"
                    + "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"lay\"/></p:sldLayoutIdLst></p:sldMaster>");
            rels("ppt/slideMasters/_rels/slideMaster1.xml.rels",
                    rel("lay", "slideLayout", "../slideLayouts/slideLayout1.xml") + rel("t", "theme", "../theme/theme1.xml"));
            entry("ppt/slideLayouts/slideLayout1.xml", "<p:sldLayout" + NS + (text ? " type=\"obj\"><p:cSld name=\"Title and Content\">" : " type=\"blank\"><p:cSld name=\"Blank\">")
                    + "<p:spTree>" + TREE + holders + "</p:spTree></p:cSld></p:sldLayout>");
            rels("ppt/slideLayouts/_rels/slideLayout1.xml.rels", rel("m", "slideMaster", "../slideMasters/slideMaster1.xml"));
            entry("ppt/theme/theme1.xml", theme());
        } finally {
            zip.close();
        }
    }

    /** The smallest theme PowerPoint accepts without asking to repair the file. */
    private static String theme() {
        String[][] colours = {{"dk1", "000000"}, {"lt1", "FFFFFF"}, {"dk2", "1F497D"}, {"lt2", "EEECE1"}, {"accent1", "4F81BD"},
                {"accent2", "C0504D"}, {"accent3", "9BBB59"}, {"accent4", "8064A2"}, {"accent5", "4BACC6"}, {"accent6", "F79646"},
                {"hlink", "0000FF"}, {"folHlink", "800080"}};
        StringBuilder c = new StringBuilder();
        for (String[] k : colours) c.append("<a:").append(k[0]).append("><a:srgbClr val=\"").append(k[1]).append("\"/></a:").append(k[0]).append('>');
        String font = "<a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/>";
        String fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>";
        String line = "<a:ln w=\"9525\">" + fill + "</a:ln>";
        String effect = "<a:effectStyle><a:effectLst/></a:effectStyle>";
        return "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Plain\"><a:themeElements>"
                + "<a:clrScheme name=\"Plain\">" + c + "</a:clrScheme>"
                + "<a:fontScheme name=\"Plain\"><a:majorFont>" + font + "</a:majorFont><a:minorFont>" + font + "</a:minorFont></a:fontScheme>"
                + "<a:fmtScheme name=\"Plain\"><a:fillStyleLst>" + fill + fill + fill + "</a:fillStyleLst><a:lnStyleLst>" + line + line + line
                + "</a:lnStyleLst><a:effectStyleLst>" + effect + effect + effect + "</a:effectStyleLst><a:bgFillStyleLst>" + fill + fill + fill
                + "</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>";
    }

    private static String override(String part, String type) {
        return "<Override PartName=\"" + part + "\" ContentType=\"" + TYPE + type + "+xml\"/>";
    }

    private static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + REL + "/" + type + "\" Target=\"" + target + "\"/>";
    }

    private void rels(String name, String body) throws IOException {
        entry(name, "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + body + "</Relationships>");
    }

    private void entry(String name, String xml) throws IOException { entry(name, (HEAD + xml).getBytes(StandardCharsets.UTF_8)); }

    private void entry(String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }
}
