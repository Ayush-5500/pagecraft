package app.pagecraft;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import app.pagecraft.pdf.PasswordException;
import app.pagecraft.pdf.PdfOps;
import app.pagecraft.pdf.PdfReader;
import app.pagecraft.pdf.RasterPdfWriter;

/** The slow work behind every tool. Always called on Ui.WORKER. */
final class Jobs {
    private Jobs() {}

    static final int MAX_PX = 3000; // biggest side of a rendered page, keeps memory use safe

    // ---------------- Android's PDF renderer ----------------

    static PdfRenderer renderer(File f) throws IOException {
        ParcelFileDescriptor pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        try {
            return new PdfRenderer(pfd);
        } catch (IOException | RuntimeException e) {
            pfd.close();
            if (e instanceof SecurityException) throw new PasswordException(false);
            throw new IOException("This file seems damaged or isn't a real PDF", e);
        }
    }

    /** Renders a page on white so that the longest side is about px pixels (or at dpi if px <= 0). */
    static Bitmap render(PdfRenderer r, int index, int px, float dpi) {
        PdfRenderer.Page p = r.openPage(index);
        try {
            float w = p.getWidth(), h = p.getHeight(); // points
            float scale = px > 0 ? px / Math.max(w, h) : dpi / 72f;
            scale = Math.min(scale, MAX_PX / Math.max(w, h));
            int bw = Math.max(1, Math.round(w * scale)), bh = Math.max(1, Math.round(h * scale));
            Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE); // pages are transparent; JPEG would turn that black
            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return b;
        } finally {
            p.close();
        }
    }

    // ---------------- checking inputs ----------------

    enum Check { OK, NEEDS_PASSWORD, WRONG_PASSWORD }

    /**
     * Makes sure a PDF can be used by every tool: removes a password (with the user's
     * password if needed) and checks that the phone can draw it.
     */
    static Check check(Context c, Item it, String pw) throws IOException {
        boolean engineOk = false;
        try (PdfReader r = PdfReader.open(it.file, pw)) {
            engineOk = true;
            if (r.encrypted) {
                File plain = Store.temp(c, "unlocked.pdf");
                List<PdfOps.PageSpec> all = new ArrayList<>();
                for (int i = 0; i < r.pages.size(); i++) all.add(new PdfOps.PageSpec(r, i));
                PdfOps.write(all, plain, null);
                it.file = plain;
                it.wasLocked = pw != null && !pw.isEmpty();
            }
        } catch (PasswordException e) {
            return e.wrong ? Check.WRONG_PASSWORD : Check.NEEDS_PASSWORD;
        } catch (IOException | RuntimeException e) {
            engineOk = false; // the phone's renderer may still manage
        }
        try (PdfRenderer r = renderer(it.file)) {
            it.pages = r.getPageCount();
            if (it.pages <= 0) throw new IOException("The file " + it.name + " has no pages");
            return Check.OK;
        } catch (IOException e) {
            if (!engineOk) throw new IOException("The file " + it.name + " seems damaged or isn't a real PDF");
        }
        // our reader understood it but the phone can't draw it: rewrite it cleanly and try again
        File fixed = Store.temp(c, "fixed.pdf");
        try (PdfReader r = PdfReader.open(it.file, pw)) {
            List<PdfOps.PageSpec> all = new ArrayList<>();
            for (int i = 0; i < r.pages.size(); i++) all.add(new PdfOps.PageSpec(r, i));
            PdfOps.write(all, fixed, null);
        }
        it.file = fixed;
        try (PdfRenderer r = renderer(it.file)) {
            it.pages = r.getPageCount();
            return Check.OK;
        } catch (IOException e) {
            throw new IOException("The file " + it.name + " can't be shown on this phone");
        }
    }

    /**
     * The file to draw pages from. The phone's renderer leaves out notes and filled-in form values,
     * so for a PDF that has any this is a copy with them drawn into the pages.
     */
    static File shown(Context c, File f) {
        try (PdfReader r = PdfReader.open(f, null)) {
            if (!PdfOps.hasNotes(r)) return f;
            List<PdfOps.PageSpec> all = allPages(java.util.Collections.singletonList(r));
            for (PdfOps.PageSpec s : all) s.flatten = true;
            File out = Store.temp(c, "shown.pdf");
            PdfOps.write(all, out, null);
            return verify(out, null, all.size()) ? out : f;
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return f;
        }
    }

    /** Any file Pagecraft can open, as a PDF. skipped counts parts that couldn't be shown. */
    static File toPdf(Context c, Item it, int[] skipped, Ui.Progress p) throws IOException {
        if (it.pdf) return shown(c, it.file);
        if (it.kind == Store.KIND_PHOTO) return photoPdf(c, it, true, false);
        app.pagecraft.pdf.OfficeLayout.Doc doc = it.kind == Store.KIND_SHEET ? app.pagecraft.pdf.Excel.read(it.file) : app.pagecraft.pdf.OfficeLayout.read(it.file);
        if (doc.slides && doc.pages.isEmpty()) throw new IOException("This presentation has no slides to show");
        OfficeDraw draw = new OfficeDraw();
        File out = Store.temp(c, "office.pdf");
        draw.pdf(doc, out, p);
        skipped[0] += doc.skipped + draw.skipped;
        return out;
    }

    /** Hands a PDF to Android's own print screen. The file must stay: printing goes on after this screen closes. */
    static void print(android.app.Activity a, File pdf, String name, int pages) {
        android.print.PrintManager m = (android.print.PrintManager) a.getSystemService(Context.PRINT_SERVICE);
        if (m == null) { Ui.alert(a, "Can't print", "This phone has no printing. Share the PDF to another device instead."); return; }
        m.print(name, new android.print.PrintDocumentAdapter() {
            @Override public void onLayout(android.print.PrintAttributes old, android.print.PrintAttributes now, android.os.CancellationSignal stop, LayoutResultCallback cb, android.os.Bundle b) {
                cb.onLayoutFinished(new android.print.PrintDocumentInfo.Builder(name).setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(pages).build(), !now.equals(old));
            }

            @Override public void onWrite(android.print.PageRange[] which, ParcelFileDescriptor to, android.os.CancellationSignal stop, WriteResultCallback cb) {
                new Thread(() -> {
                    String problem = null;
                    try (java.io.InputStream in = new java.io.FileInputStream(pdf); OutputStream out = new FileOutputStream(to.getFileDescriptor())) {
                        Store.copy(in, out);
                    } catch (IOException e) {
                        problem = "Couldn't send the file to the printer";
                    }
                    String failed = problem;
                    Ui.MAIN.post(() -> {
                        if (failed == null) cb.onWriteFinished(new android.print.PageRange[] {android.print.PageRange.ALL_PAGES});
                        else cb.onWriteFailed(failed);
                    });
                }).start();
            }
        }, null);
    }

    // ---------------- photos ----------------

    /** A one-page PDF from a photo: page the size of the photo, or A4 with a white border. */
    static File photoPdf(Context c, Item it, boolean a4, boolean scan) throws IOException {
        Bitmap b = Images.transform(Images.load(it.file, 2600), it.rotation, it.crop);
        if (scan) b = Images.cleanScan(b);
        int w = b.getWidth(), h = b.getHeight();
        byte[] jpg = Images.jpeg(b, scan ? 80 : 85);
        b.recycle();
        File out = Store.temp(c, "photo.pdf");
        try (RasterPdfWriter rw = new RasterPdfWriter(out)) {
            if (a4) {
                double pw = w > h ? 842 : 595, ph = w > h ? 595 : 842, m = 24;
                double s = Math.min((pw - 2 * m) / w, (ph - 2 * m) / h);
                double iw = w * s, ih = h * s;
                rw.addPage(jpg, pw, ph, (pw - iw) / 2, (ph - ih) / 2, iw, ih);
            } else {
                double s = 842.0 / Math.max(w, h);
                rw.addPage(jpg, w * s, h * s, 0, 0, w * s, h * s);
            }
        }
        return out;
    }

    // ---------------- re-drawing pages as pictures ----------------

    /** Writes a copy of the PDF where every page is a JPEG picture. Returns the new size. */
    static long rasterize(File in, File out, float dpi, int quality, Ui.Progress p) throws IOException {
        try (PdfRenderer r = renderer(in)) {
            int n = r.getPageCount();
            try (RasterPdfWriter rw = new RasterPdfWriter(out)) {
                for (int i = 0; i < n; i++) {
                    if (p != null) p.set("Page " + (i + 1) + " of " + n);
                    double[] size = pageSize(r, i);
                    Bitmap b = render(r, i, 0, dpi);
                    byte[] j = Images.jpeg(b, quality);
                    b.recycle();
                    rw.addPage(j, size[0], size[1], 0, 0, size[0], size[1]);
                }
            }
        }
        return out.length();
    }

    static double[] pageSize(PdfRenderer r, int i) {
        PdfRenderer.Page p = r.openPage(i);
        try { return new double[]{p.getWidth(), p.getHeight()}; } finally { p.close(); }
    }

    /** Lossless rewrite: drops unused data and compresses what was stored uncompressed. Returns the size, or Long.MAX_VALUE if it failed. */
    static long tidy(File in, File out, int pages) {
        try (PdfReader r = PdfReader.open(in, null)) {
            List<PdfOps.PageSpec> all = new ArrayList<>();
            for (int i = 0; i < r.pages.size(); i++) all.add(new PdfOps.PageSpec(r, i));
            PdfOps.write(all, out, null, true);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return Long.MAX_VALUE;
        }
        return verify(out, null, pages) ? out.length() : Long.MAX_VALUE;
    }

    /** Guesses the size rasterize() would produce, from a few sample pages. */
    static long estimate(File in, float dpi, int quality, int samples, Ui.Progress p) throws IOException {
        try (PdfRenderer r = renderer(in)) {
            int n = r.getPageCount();
            int k = Math.min(samples, n);
            long sum = 0;
            for (int s = 0; s < k; s++) {
                if (p != null) p.check();
                int i = k == 1 ? 0 : (int) Math.round(s * (n - 1) / (double) (k - 1));
                Bitmap b = render(r, i, 0, dpi);
                sum += Images.jpeg(b, quality).length;
                b.recycle();
            }
            return sum / k * n + 600L * n + 1000;
        }
    }

    // ---------------- building PDFs from pages of other PDFs ----------------

    interface Plan { List<PdfOps.PageSpec> build(List<PdfReader> docs) throws IOException; }

    static final class Out {
        final File file;
        final boolean pictures;
        Out(File file, boolean pictures) { this.file = file; this.pictures = pictures; }
    }

    /**
     * Writes a PDF from pages of the inputs, keeping text sharp. If an input is too unusual for
     * that, its pages are re-drawn as pictures and it is tried again.
     */
    static Out writePdf(Context c, List<File> inputs, Plan plan, String password, int expectedPages, Ui.Progress p) throws IOException {
        File out = Store.temp(c, "out.pdf");
        try {
            if (p != null) p.set("Building the PDF…");
            writeWith(inputs, plan, password, out);
            if (verify(out, password, expectedPages)) return new Out(out, false);
        } catch (Ui.Cancelled e) {
            throw e;
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            // fall back below
        }
        List<File> flat = new ArrayList<>();
        for (File f : inputs) {
            File t = Store.temp(c, "flat.pdf");
            if (p != null) p.set("Redrawing an unusual file…");
            rasterize(f, t, 200, 85, p);
            flat.add(t);
        }
        if (p != null) p.set("Building the PDF…");
        writeWith(flat, plan, password, out);
        if (!verify(out, password, expectedPages)) throw new IOException("Couldn't build a working PDF from these files");
        return new Out(out, true);
    }

    private static void writeWith(List<File> inputs, Plan plan, String password, File out) throws IOException {
        List<PdfReader> docs = new ArrayList<>();
        try {
            for (File f : inputs) docs.add(PdfReader.open(f, null));
            PdfOps.write(plan.build(docs), out, password);
        } finally {
            for (PdfReader d : docs) try { d.close(); } catch (IOException ignored) { /* nothing to do */ }
        }
    }

    /** Re-opens the result to be sure it works before telling the user it's done. */
    static boolean verify(File out, String password, int expectedPages) {
        if (password != null) {
            try (PdfReader r = PdfReader.open(out, password)) {
                return r.pages.size() == expectedPages;
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }
        try (PdfRenderer r = renderer(out)) {
            if (r.getPageCount() != expectedPages) return false;
            render(r, 0, 64, 0).recycle();
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    static List<PdfOps.PageSpec> allPages(List<PdfReader> docs) {
        List<PdfOps.PageSpec> s = new ArrayList<>();
        for (PdfReader d : docs) for (int i = 0; i < d.pages.size(); i++) s.add(new PdfOps.PageSpec(d, i));
        return s;
    }

    // ---------------- pages to pictures ----------------

    static List<File> toJpegs(Context c, File in, List<Integer> pages, float dpi, Ui.Progress p) throws IOException {
        List<File> out = new ArrayList<>();
        try (PdfRenderer r = renderer(in)) {
            for (int k = 0; k < pages.size(); k++) {
                p.set("Picture " + (k + 1) + " of " + pages.size());
                Bitmap b = render(r, pages.get(k), 0, dpi);
                File f = Store.temp(c, "page.jpg");
                try (OutputStream os = new FileOutputStream(f)) {
                    os.write(Images.jpeg(b, 92));
                }
                b.recycle();
                out.add(f);
            }
        }
        return out;
    }
}
