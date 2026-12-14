import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import app.pagecraft.pdf.OfficeLayout;
import app.pagecraft.pdf.OfficeLayout.Box;
import app.pagecraft.pdf.OfficeLayout.Para;
import app.pagecraft.pdf.OfficeLayout.Run;

/** java TestLayout outDir: self-check of what is read for Word/PowerPoint to PDF. java TestLayout file: print what it reads. */
public class TestLayout {
    static int failed;

    public static void main(String[] args) throws Exception {
        File a = new File(args[0]);
        if (a.isFile()) { dump(OfficeLayout.read(a)); return; }
        a.mkdirs();

        String ns = " xmlns:a=\"a\" xmlns:p=\"p\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:w=\"w\"";
        File deck = new File(a, "l.pptx");
        zip(deck,
                "_rels/.rels", rels("officeDocument", "ppt/presentation.xml"),
                "ppt/presentation.xml", "<p:presentation" + ns + "><p:sldIdLst><p:sldId r:id=\"r1\"/></p:sldIdLst><p:sldSz cx=\"12192000\" cy=\"6858000\"/></p:presentation>",
                "ppt/_rels/presentation.xml.rels", rels("slide", "slides/s.xml"),
                "ppt/slides/s.xml", "<p:sld" + ns + "><p:cSld><p:spTree>"
                        + "<p:sp><p:nvSpPr><p:nvPr><p:ph type=\"title\"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr><a:normAutofit fontScale=\"50000\"/></a:bodyPr>"
                        + "<a:p><a:r><a:t>Hello</a:t></a:r></a:p><a:p/></p:txBody></p:sp></p:spTree></p:cSld></p:sld>",
                "ppt/slides/_rels/s.xml.rels", rels("slideLayout", "../layouts/l.xml"),
                "ppt/layouts/l.xml", "<p:sldLayout" + ns + "><p:cSld><p:spTree/></p:cSld></p:sldLayout>",
                "ppt/layouts/_rels/l.xml.rels", rels("slideMaster", "../masters/m.xml"),
                "ppt/masters/m.xml", "<p:sldMaster" + ns + "><p:cSld><p:bg><p:bgPr><a:solidFill><a:schemeClr val=\"bg1\"/></a:solidFill></p:bgPr></p:bg><p:spTree>"
                        + "<p:sp><p:nvSpPr><p:nvPr><p:ph type=\"title\"/></p:nvPr></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"127000\" y=\"254000\"/><a:ext cx=\"1270000\" cy=\"635000\"/></a:xfrm></p:spPr></p:sp>"
                        + "</p:spTree></p:cSld><p:clrMap bg1=\"dk1\" tx1=\"lt1\"/>"
                        + "<p:txStyles><p:titleStyle><a:lvl1pPr><a:defRPr sz=\"4400\"><a:solidFill><a:schemeClr val=\"tx1\"/></a:solidFill></a:defRPr></a:lvl1pPr></p:titleStyle></p:txStyles></p:sldMaster>",
                "ppt/masters/_rels/m.xml.rels", rels("theme", "../theme.xml"),
                "ppt/theme.xml", "<a:theme" + ns + "><a:themeElements><a:clrScheme><a:dk1><a:srgbClr val=\"101010\"/></a:dk1><a:lt1><a:srgbClr val=\"FAFAFA\"/></a:lt1></a:clrScheme></a:themeElements></a:theme>");
        OfficeLayout.Doc d = OfficeLayout.read(deck);
        Box title = d.pages.get(0).boxes.get(0);
        Para p = (Para) title.blocks.get(0);
        check(d.slides && d.width == 960 && d.height == 540, "slide size");
        check(title.x == 10 && title.y == 20 && title.w == 100 && title.h == 50, "position comes from the master");
        check(d.pages.get(0).background == 0xFF101010, "dark background through the colour map");
        check(p.runs.get(0).color == 0xFFFAFAFA, "light text through the colour map");
        check(p.runs.get(0).size == 44 && title.fontScale == 0.5f && title.autofit, "size from the text styles, shrink noted");
        check(title.blocks.size() == 2, "empty line kept");

        File doc = new File(a, "l.docx");
        zip(doc,
                "_rels/.rels", rels("officeDocument", "word/document.xml"),
                "word/document.xml", "<w:document" + ns + "><w:body>"
                        + "<w:p><w:pPr><w:pStyle w:val=\"H\"/></w:pPr><w:r><w:t>Head</w:t></w:r><w:r><w:br w:type=\"page\"/></w:r></w:p>"
                        + "<w:p><w:pPr><w:numPr><w:numId w:val=\"1\"/></w:numPr></w:pPr><w:r><w:t>one</w:t></w:r></w:p>"
                        + "<w:p><w:pPr><w:numPr><w:numId w:val=\"1\"/></w:numPr></w:pPr><w:r><w:t>two</w:t></w:r></w:p>"
                        + "<w:tbl><w:tblGrid><w:gridCol w:w=\"2000\"/><w:gridCol w:w=\"3000\"/></w:tblGrid>"
                        + "<w:tr><w:tc><w:tcPr><w:gridSpan w:val=\"2\"/></w:tcPr><w:p/></w:tc></w:tr>"
                        + "<w:tr><w:tc><w:tcPr><w:vMerge w:val=\"restart\"/></w:tcPr><w:p/></w:tc><w:tc><w:p/></w:tc></w:tr>"
                        + "<w:tr><w:tc><w:tcPr><w:vMerge/></w:tcPr><w:p/></w:tc><w:tc><w:p/></w:tc></w:tr></w:tbl>"
                        + "<w:p><w:pPr><w:framePr w:xAlign=\"center\"/></w:pPr><w:r><w:t>7</w:t></w:r></w:p><w:p/>"
                        + "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:left=\"720\" w:right=\"720\" w:top=\"1440\" w:bottom=\"1440\"/></w:sectPr></w:body></w:document>",
                "word/_rels/document.xml.rels", "<Relationships><Relationship Id=\"r1\" Type=\"x/styles\" Target=\"styles.xml\"/><Relationship Id=\"r2\" Type=\"x/numbering\" Target=\"numbering.xml\"/></Relationships>",
                "word/styles.xml", "<w:styles" + ns + "><w:docDefaults><w:rPrDefault><w:rPr><w:sz w:val=\"22\"/></w:rPr></w:rPrDefault></w:docDefaults>"
                        + "<w:style w:type=\"paragraph\" w:styleId=\"B\"><w:rPr><w:b/><w:color w:val=\"FF0000\"/></w:rPr></w:style>"
                        + "<w:style w:type=\"paragraph\" w:styleId=\"H\"><w:basedOn w:val=\"B\"/><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:rPr><w:sz w:val=\"32\"/></w:rPr></w:style></w:styles>",
                "word/numbering.xml", "<w:numbering" + ns + "><w:abstractNum w:abstractNumId=\"0\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"3\"/><w:numFmt w:val=\"lowerLetter\"/><w:lvlText w:val=\"%1)\"/></w:lvl></w:abstractNum>"
                        + "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num></w:numbering>");
        OfficeLayout.Doc w = OfficeLayout.read(doc);
        OfficeLayout.Section s = w.sections.get(0);
        check(!w.slides && s.width == 612 && s.height == 792 && s.left == 36 && s.top == 72, "page size and margins");
        Para head = (Para) s.blocks.get(0);
        Run r = head.runs.get(0);
        check(r.size == 16 && r.b && r.color == 0xFFFF0000 && head.align == 1, "style and the style it is based on");
        check(head.runs.get(head.runs.size() - 1).text.equals("\f"), "page break");
        check(((Para) s.blocks.get(1)).bullet.equals("c)") && ((Para) s.blocks.get(2)).bullet.equals("d)"), "list numbering");
        OfficeLayout.Table t = (OfficeLayout.Table) s.blocks.get(3);
        check(t.cols.length == 2 && t.rows.get(0).cells.get(0).span == 2, "cell across two columns");
        check(t.rows.get(1).cells.get(0).rows == 2 && t.rows.get(2).cells.get(0).covered, "cell down two rows");
        check(s.blocks.size() == 5 && ((Para) s.blocks.get(4)).align == 1, "framed page number centred, no extra line");

        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed != 0) System.exit(1);
    }

    static void dump(OfficeLayout.Doc d) {
        System.out.println((d.slides ? "slides " + d.width + "x" + d.height : "word") + ", skipped " + d.skipped);
        for (int i = 0; i < d.pages.size(); i++) {
            System.out.printf("slide %d bg %08x%n", i + 1, d.pages.get(i).background);
            for (Box b : d.pages.get(i).boxes) box(b, "  ");
        }
        for (OfficeLayout.Section s : d.sections) {
            System.out.println("section " + s.width + "x" + s.height + " margins " + s.left + " " + s.top);
            blocks(s.header, "  header ");
            blocks(s.blocks, "  ");
            blocks(s.footer, "  footer ");
        }
    }

    static void box(Box b, String in) {
        System.out.printf("%sbox %s %.0f,%.0f %.0fx%.0f fill %08x%s%s%n", in, b.geom, b.x, b.y, b.w, b.h, b.fill,
                b.line != null ? " line" : "", b.pic != null ? " picture" : "");
        if (b.table != null) System.out.println(in + " table " + b.table.rows.size() + " rows");
        blocks(b.blocks, in + "  ");
    }

    static void blocks(List<Object> list, String in) {
        for (Object o : list) {
            if (o instanceof Para) {
                Para p = (Para) o;
                StringBuilder s = new StringBuilder();
                for (Run r : p.runs) s.append(r.pic != null ? "[picture]" : r.field != 0 ? "{" + r.field + "}" : r.text);
                Run r = p.runs.isEmpty() ? p.mark : p.runs.get(0);
                System.out.printf("%s%s\"%s\" %s %.1f %08x left %.0f first %.0f space %.0f/%.0f line %.2f%n", in, p.bullet.isEmpty() ? "" : p.bullet + " ",
                        s.length() > 50 ? s.substring(0, 50) : s, r.font, r.size, r.color, p.left, p.first, p.before, p.after, p.line);
                for (Box b : p.floats) box(b, in + " float ");
            } else if (o instanceof OfficeLayout.Table) {
                OfficeLayout.Table t = (OfficeLayout.Table) o;
                System.out.println(in + "table " + t.cols.length + "x" + t.rows.size());
                for (OfficeLayout.Row row : t.rows) for (OfficeLayout.Cell c : row.cells) blocks(c.blocks, in + "   ");
            } else if (o instanceof Box) {
                box((Box) o, in);
            }
        }
    }

    static String rels(String type, String target) {
        return "<Relationships><Relationship Id=\"r1\" Type=\"x/" + type + "\" Target=\"" + target + "\"/></Relationships>";
    }

    static void zip(File f, String... nameText) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            for (int i = 0; i < nameText.length; i += 2) {
                z.putNextEntry(new ZipEntry(nameText[i]));
                z.write(nameText[i + 1].getBytes("UTF-8"));
            }
        }
    }

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }
}
