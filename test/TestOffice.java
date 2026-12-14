import app.pagecraft.pdf.Office;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Scanner;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** java TestOffice outDir: self-check. java TestOffice in.docx out.pptx (or the reverse): just convert. */
public class TestOffice {
    static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static int failed;

    public static void main(String[] args) throws Exception {
        if (args.length == 2) {
            Office.Result r = Office.convert(new File(args[0]), new File(args[1]));
            System.out.println((r.toSlides ? "slides " + r.slides : "word") + ", skipped " + r.skipped);
            return;
        }
        File dir = new File(args[0]);
        File deck = new File(dir, "hand.pptx"), word = new File(dir, "hand.docx"), back = new File(dir, "back.pptx"), again = new File(dir, "again.docx");

        // the file called slide2 is shown first
        zip(deck, "_rels/.rels", rels("d", "officeDocument", "ppt/presentation.xml"),
                "ppt/presentation.xml", "<p:presentation " + ns() + "><p:sldIdLst><p:sldId id=\"256\" r:id=\"b\"/><p:sldId id=\"257\" r:id=\"a\"/></p:sldIdLst></p:presentation>",
                "ppt/_rels/presentation.xml.rels", "<Relationships>" + rel("a", "slide", "slides/slide1.xml") + rel("b", "slide", "slides/slide2.xml") + "</Relationships>",
                "ppt/slides/slide1.xml", slide("Second slide", "after &amp; &lt;last&gt;"),
                "ppt/slides/slide2.xml", slide("First slide", "one &amp; &lt;two&gt;"));
        check(!Office.isWord(deck), "pptx is seen as PowerPoint");
        Office.convert(deck, word);
        String doc = read(word, "word/document.xml");
        check(doc.indexOf("First slide") > 0 && doc.indexOf("First slide") < doc.indexOf("Second slide"), "slide order follows sldIdLst");
        check(doc.contains("one &amp; &lt;two&gt;"), "& and < survive");
        check(doc.contains("<w:numId w:val=\"1\"/>"), "body text keeps its bullet");

        check(Office.isWord(word), "docx is seen as Word");
        Office.Result r = Office.convert(word, back);
        check(r.toSlides && r.slides == 2, "two headings make two slides, got " + r.slides);
        check(read(back, "ppt/slides/slide1.xml").contains("First slide"), "title on slide 1");
        check(read(back, "ppt/slides/slide2.xml").contains("after &amp; &lt;last&gt;"), "body on slide 2");

        // a long paragraph spreads over several slides without losing words
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 700; i++) big.append("word").append(i).append(' ');
        File longDoc = new File(dir, "long.docx");
        zip(longDoc, "_rels/.rels", rels("d", "officeDocument", "word/document.xml"), "word/document.xml",
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>" + big + "</w:t></w:r></w:p></w:body></w:document>");
        r = Office.convert(longDoc, back);
        check(r.slides >= 4, "long text is split, got " + r.slides + " slides");
        Office.convert(back, again);
        String all = read(again, "word/document.xml").replaceAll("<[^>]+>", " ");
        boolean whole = true;
        for (int i = 0; i < 700; i++) whole &= all.contains("word" + i + " ");
        check(whole, "no word is lost or cut in half");

        // a picture with no size in the slide keeps its own shape (here 200 x 100)
        File plain = new File(dir, "nosize.pptx");
        byte[] gif = {'G', 'I', 'F', '8', '9', 'a', (byte) 200, 0, 100, 0, 0, 0, 0};
        zip(plain, "_rels/.rels", rels("d", "officeDocument", "ppt/presentation.xml"),
                "ppt/presentation.xml", "<p:presentation " + ns() + "><p:sldIdLst><p:sldId id=\"256\" r:id=\"a\"/></p:sldIdLst></p:presentation>",
                "ppt/_rels/presentation.xml.rels", rels("a", "slide", "slides/slide1.xml"),
                "ppt/slides/slide1.xml", "<p:sld " + ns() + "><p:cSld><p:spTree><p:pic><p:blipFill><a:blip r:embed=\"i\"/></p:blipFill><p:spPr/></p:pic></p:spTree></p:cSld></p:sld>",
                "ppt/slides/_rels/slide1.xml.rels", rels("i", "image", "../media/a.gif"),
                "ppt/media/a.gif", new String(gif, "ISO-8859-1"));
        Office.convert(plain, again);
        check(read(again, "word/document.xml").contains("<wp:extent cx=\"3600000\" cy=\"1800000\"/>"), "picture without a size keeps its shape");

        File old = new File(dir, "old.doc");
        try (FileOutputStream o = new FileOutputStream(old)) { o.write(new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0}); o.write(new byte[2000]); }
        try {
            Office.convert(old, back);
            check(false, "broken old file refused");
        } catch (IOException e) {
            check(e.getMessage().contains("damaged"), "broken old file refused with a reason");
        }
        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    static String ns() {
        return "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"" + REL
                + "\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"";
    }

    static String slide(String title, String body) {
        return "<p:sld " + ns() + "><p:cSld><p:spTree>"
                + "<p:sp><p:nvSpPr><p:nvPr><p:ph type=\"title\"/></p:nvPr></p:nvSpPr><p:txBody><a:p><a:r><a:t>" + title + "</a:t></a:r></a:p></p:txBody></p:sp>"
                + "<p:sp><p:nvSpPr><p:nvPr><p:ph idx=\"1\"/></p:nvPr></p:nvSpPr><p:txBody><a:p><a:r><a:t>" + body + "</a:t></a:r></a:p></p:txBody></p:sp>"
                + "</p:spTree></p:cSld></p:sld>";
    }

    static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + REL + "/" + type + "\" Target=\"" + target + "\"/>";
    }

    static String rels(String id, String type, String target) { return "<Relationships>" + rel(id, type, target) + "</Relationships>"; }

    static void zip(File f, String... nameAndText) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            for (int i = 0; i < nameAndText.length; i += 2) {
                z.putNextEntry(new ZipEntry(nameAndText[i]));
                z.write(nameAndText[i + 1].getBytes(nameAndText[i].endsWith(".gif") ? "ISO-8859-1" : "UTF-8"));
                z.closeEntry();
            }
        }
    }

    static String read(File f, String entry) throws IOException {
        try (ZipFile z = new ZipFile(f); InputStream in = z.getInputStream(z.getEntry(entry)); Scanner s = new Scanner(in, "UTF-8")) {
            return s.useDelimiter("\\A").next();
        }
    }
}
