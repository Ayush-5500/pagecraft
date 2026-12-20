package app.pagecraft;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/** Every tool on the home screen, with a stable id so the user's order survives updates. */
final class ToolList {
    private ToolList() {}

    /** What a tool can take when a file is shared to Pagecraft. */
    static final int TAKES_PDF = 1, TAKES_PDFS = 2, TAKES_PHOTOS = 4, TAKES_WORD = 8, TAKES_SLIDES = 16,
            TAKES_OFFICE = TAKES_WORD | TAKES_SLIDES, TAKES_NOTHING = 0,
            TAKES_SHEET = 32, TAKES_ZIP = 64, TAKES_ANY = 128, /* several Office files at once */ TAKES_MANY = 256;

    /** Home screen sections, in order. */
    static final String[] SECTIONS = {"PDF", "Convert", "Photos", "Files"};

    static final class Tool {
        final String id, title, desc, icon, mode;
        final Class<?> screen;
        final int takes;
        int section;
        /** For a tile that stands for two tools; null for a plain tool. */
        Tool[] parts;

        Tool(String id, String title, String desc, String icon, Class<?> screen, String mode, int takes) {
            this.id = id; this.title = title; this.desc = desc; this.icon = icon;
            this.screen = screen; this.mode = mode; this.takes = takes;
        }
    }

    /** The tiles on the home screen. */
    static final List<Tool> ALL = new ArrayList<>();
    static {
        add(0, new Tool("read", "Read PDF", "Read, zoom, search and night mode", "📖", ReaderActivity.class, null, TAKES_PDF));
        add(0, new Tool("scan", "Scan", "Turn paper or a book into a PDF with the camera", "📷", ScanActivity.class, null, TAKES_PHOTOS));
        add(0, new Tool("merge", "Merge", "Join PDFs and photos into one, in your order", "📎", CombineActivity.class, "merge", TAKES_PDFS | TAKES_PHOTOS));
        add(0, new Tool("compress", "Compress", "Make a PDF smaller, see the size first", "🗜️", CompressActivity.class, null, TAKES_PDF));
        add(0, new Tool("sign", "Sign", "Put your saved signature on a page", "✍️", SignActivity.class, null, TAKES_PDF));
        pair(0, "pages", "Pages", "Organise or split pages", "📑",
                new Tool("organise", "Organise pages", "Rotate, delete or reorder pages", "📑", PagesActivity.class, "organise", TAKES_PDF),
                new Tool("split", "Split / extract", "Take pages out into new PDFs", "✂️", PagesActivity.class, "split", TAKES_PDF));
        add(0, new Tool("password", "Password", "Lock a PDF, or remove its password", "🔒", PasswordActivity.class, null, TAKES_PDF));
        add(0, new Tool("edit", "Fill & write", "Fill forms, write, tick, highlight and draw", "🖍️", EditActivity.class, "edit", TAKES_PDF));
        add(0, new Tool("black", "Black out", "Remove private details for good", "⬛", EditActivity.class, "black", TAKES_PDF));
        add(0, new Tool("nup", "Pages per sheet", "Fit 2 or 4 pages on one sheet", "🗂️", QuickActivity.class, "nup", TAKES_PDF));
        add(0, new Tool("print", "Print", "Print a PDF, photo, Word, PowerPoint or Excel file", "🖨️", QuickActivity.class, "print", TAKES_PDF | TAKES_PHOTOS | TAKES_OFFICE | TAKES_SHEET));
        add(0, new Tool("batch", "Many at once", "Compress, lock or convert many files in one go", "📚", BatchActivity.class, null,
                TAKES_PDFS | TAKES_PHOTOS | TAKES_OFFICE | TAKES_SHEET | TAKES_MANY));
        pair(1, "pdfword", "PDF ⇄ Word", "PDF to a Word file, or Word to PDF", "📘",
                new Tool("word", "PDF to Word", "A Word file that looks like the PDF", "📘", ConvertActivity.class, "word", TAKES_PDF),
                new Tool("wordpdf", "Word to PDF", "Turn a Word file into a PDF", "📄", OfficeActivity.class, "pdf", TAKES_WORD));
        pair(1, "pdfslides", "PDF ⇄ PowerPoint", "PDF to slides, or slides to PDF or pictures", "📙",
                new Tool("slides", "PDF to PowerPoint", "Slides that look like the PDF", "📙", ConvertActivity.class, "slides", TAKES_PDF),
                new Tool("slidespdf", "PowerPoint to PDF or pictures", "Turn slides into a PDF or JPEGs", "📊", OfficeActivity.class, "pdf", TAKES_SLIDES));
        add(1, new Tool("office", "Word ⇄ PowerPoint", "Document to slides, or slides to document", "🔁", OfficeActivity.class, null, TAKES_OFFICE));
        pair(1, "pictures", "PDF ⇄ Pictures", "PDF pages to JPEG, or photos to a PDF", "🏞️",
                new Tool("jpg", "PDF to JPEG", "Save pages as pictures", "🏞️", PagesActivity.class, "jpg", TAKES_PDF),
                new Tool("photos", "Photos to PDF", "Turn photos into one PDF, in your order", "🖼️", CombineActivity.class, "photos", TAKES_PHOTOS));
        add(1, new Tool("excel", "Excel to PDF", "Turn an Excel file into a PDF", "📗", QuickActivity.class, "excel", TAKES_SHEET));
        add(1, new Tool("pics", "Photos in a PDF", "Take the original photos out of a PDF", "🎞️", QuickActivity.class, "pics", TAKES_PDF));
        add(2, new Tool("convert", "Convert photos", "Change photos to JPEG, PNG, WebP and more", "🔄", ConvertActivity.class, null, TAKES_PHOTOS));
        add(2, new Tool("fit", "Photo under a size", "Make photos smaller than, say, 50 KB", "⚖️", PhotoActivity.class, "fit", TAKES_PHOTOS));
        add(2, new Tool("resize", "Resize photos", "Passport, signature or any size", "📐", PhotoActivity.class, "resize", TAKES_PHOTOS));
        add(2, new Tool("clean", "Remove location", "Take the hidden place and time out of photos", "📍", PhotoActivity.class, "clean", TAKES_PHOTOS));
        add(3, new Tool("zip", "ZIP files", "Make a ZIP, or open one", "🤐", ZipActivity.class, null, TAKES_ZIP | TAKES_ANY));
        add(3, new Tool("dupes", "Duplicates", "Free space by removing extra copies", "🔍", DupesActivity.class, null, TAKES_NOTHING));
        add(3, new Tool("bin", "Recycle bin", "Get back deleted and replaced files", "♻️", BinActivity.class, null, TAKES_NOTHING));
        add(3, new Tool("history", "History", "Open or share what you made before", "🕘", HistoryActivity.class, null, TAKES_NOTHING));
    }

    private static void add(int section, Tool t) {
        t.section = section;
        ALL.add(t);
    }

    private static void pair(int section, String id, String title, String desc, String icon, Tool a, Tool b) {
        Tool t = new Tool(id, title, desc, icon, null, null, TAKES_NOTHING);
        t.parts = new Tool[]{a, b};
        add(section, t);
    }

    static Tool byId(String id) {
        for (Tool t : ALL) if (t.id.equals(id)) return t;
        return null;
    }

    /** The tools that can use all of these files, in the user's order. */
    static List<Tool> fitting(Context c, List<Item> items) {
        List<Tool> out = new ArrayList<>();
        for (Tool tile : ordered(c)) for (Tool t : tile.parts == null ? new Tool[] {tile} : tile.parts) {
            boolean fits = true;
            for (Item it : items) fits &= takes(t, it, items.size());
            if (fits) out.add(t);
        }
        return out;
    }

    private static boolean takes(Tool t, Item it, int count) {
        if ((t.takes & TAKES_ANY) != 0 && !(it.kind == Store.KIND_ZIP && count == 1)) return true;
        boolean single = count == 1 || (t.takes & TAKES_MANY) != 0;
        switch (it.kind) {
            case Store.KIND_PDF: return (t.takes & (count == 1 ? TAKES_PDF | TAKES_PDFS : TAKES_PDFS)) != 0;
            case Store.KIND_PHOTO: return (t.takes & TAKES_PHOTOS) != 0;
            case Store.KIND_OFFICE: return single && (t.takes & (Store.isWord(it.name) ? TAKES_WORD : TAKES_SLIDES)) != 0;
            case Store.KIND_SHEET: return single && (t.takes & TAKES_SHEET) != 0;
            case Store.KIND_ZIP: return single && (t.takes & TAKES_ZIP) != 0;
            default: return false;
        }
    }

    /** The tile an id saved by an older version now belongs to. */
    private static String current(String id) {
        for (Tool t : ALL) if (t.parts != null) for (Tool part : t.parts) if (part.id.equals(id)) return t.id;
        return id;
    }

    /** All tiles by section, in the user's order within each; tiles added in an update go at the end. */
    static List<Tool> ordered(Context c) {
        List<Tool> out = new ArrayList<>();
        for (String id : Prefs.toolOrder(c)) {
            Tool t = byId(current(id));
            if (t != null && !out.contains(t)) out.add(t);
        }
        for (Tool t : ALL) if (!out.contains(t)) out.add(t);
        out.sort((x, y) -> x.section - y.section); // stable
        return out;
    }

    /** Ids of hidden tiles. A two-tool tile from an older version stays unless both were hidden. */
    static List<String> hidden(Context c) {
        List<String> saved = Prefs.hiddenTools(c);
        List<String> out = new ArrayList<>();
        for (Tool t : ALL)
            if (saved.contains(t.id) || (t.parts != null && saved.contains(t.parts[0].id) && saved.contains(t.parts[1].id))) out.add(t.id);
        return out;
    }

    /** The tiles shown on the home screen (at least one is always shown). */
    static List<Tool> visible(Context c) {
        List<String> hidden = hidden(c);
        List<Tool> out = new ArrayList<>();
        for (Tool t : ordered(c)) if (!hidden.contains(t.id)) out.add(t);
        if (out.isEmpty()) out.add(ordered(c).get(0));
        return out;
    }
}
