package app.pagecraft;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import app.pagecraft.pdf.Fields;
import app.pagecraft.pdf.PdfOps;
import app.pagecraft.pdf.PdfReader;
import app.pagecraft.pdf.RasterPdfWriter;

/** Fill in, write, tick, highlight and draw (mode "edit"), or black out private details for good (mode "black"). */
public final class EditActivity extends BaseActivity implements EditPageView.Events {
    private static final int DATE = 20;
    private static final int[] INKS = {0xFF111111, 0xFF1A3FBF, 0xFFD32F2F, 0xFF1B8A3A};
    private static final int[] MARKERS = {0xFFFFE600, 0xFF6CF06C, 0xFFFF8AC4, 0xFF6CCBFF};

    private boolean black;
    private Item item;
    private File base; // what is drawn and saved from: notes are part of the pages, form boxes are taken off and become marks
    private PdfRenderer renderer; // Ui.WORKER only
    private float[][] sizes;
    private List<Mark>[] marks;
    private final List<Mark> order = new ArrayList<>(); // for Undo
    private boolean changed, hasForm;
    private int page, renderToken, tool, ink = INKS[0], marker = MARKERS[0];
    private float thick = 1.8f;

    private LinearLayout root, toolRow, optionRow;
    private EditPageView view;
    private TextView help, pageLabel;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        black = "black".equals(getIntent().getStringExtra("mode"));
        tool = black ? Mark.BLACK : EditPageView.MOVE;
        root = Ui.box(this, true);
        root.setBackgroundColor(Ui.BG);
        setContentView(root);
        root.addView(Ui.header(this, title()));
        LinearLayout pad = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        pad.setPadding(p, Ui.dp(this, 24), p, p);
        pad.addView(Ui.button(this, "Choose a PDF", true, v -> pickOnePdf(this::open)), Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        root.addView(pad);
        List<Item> given = Item.get(getIntent());
        if (given != null && !given.isEmpty()) open(given.get(0));
        else pickOnePdf(this::open);
    }

    private String title() { return black ? "Black out" : "Fill & write"; }

    private void open(Item it) {
        Ui.work(this, "Opening", p -> {
            closeRenderer();
            File from = it.file;
            List<List<Fields.Field>> found = new ArrayList<>();
            try (PdfReader r = PdfReader.open(it.file, null)) {
                List<PdfOps.PageSpec> all = new ArrayList<>();
                boolean any = PdfOps.hasNotes(r);
                for (int i = 0; i < r.pages.size(); i++) {
                    PdfOps.PageSpec s = new PdfOps.PageSpec(r, i);
                    s.flatten = true;
                    List<Fields.Field> f = black ? new ArrayList<>() : Fields.on(r, i);
                    for (Fields.Field x : f) s.leaveOut.add(x.index);
                    any |= !f.isEmpty();
                    found.add(f);
                    all.add(s);
                }
                if (any) {
                    File out = Store.temp(this, "base.pdf");
                    own(out);
                    PdfOps.write(all, out, null);
                    if (Jobs.verify(out, null, all.size())) from = out;
                    else found.clear();
                }
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                found.clear(); // an unusual file: its boxes can't be filled in, but it can be written on
            }
            PdfRenderer r = Jobs.renderer(from);
            float[][] s = new float[r.getPageCount()][];
            for (int i = 0; i < s.length; i++) {
                double[] d = Jobs.pageSize(r, i);
                s[i] = new float[] {(float) d[0], (float) d[1]};
            }
            renderer = r;
            base = from;
            return new Object[] {s, found};
        }, r -> {
            item = it;
            sizes = (float[][]) r[0];
            @SuppressWarnings("unchecked") List<List<Fields.Field>> found = (List<List<Fields.Field>>) r[1];
            @SuppressWarnings("unchecked") List<Mark>[] m = new List[sizes.length];
            marks = m;
            int first = -1;
            for (int i = 0; i < sizes.length; i++) {
                marks[i] = new ArrayList<>();
                if (i < found.size()) for (Fields.Field f : found.get(i)) {
                    Mark k = new Mark(Mark.FIELD);
                    k.field = f;
                    k.x = (float) f.x * sizes[i][0];
                    k.y = (float) f.y * sizes[i][1];
                    k.w = (float) f.w * sizes[i][0];
                    k.h = (float) f.h * sizes[i][1];
                    marks[i].add(k);
                    if (first < 0) first = i;
                }
            }
            hasForm = first >= 0;
            order.clear();
            changed = false;
            int start = getIntent().getIntExtra("page", -1);
            page = start >= 0 && start < sizes.length ? start : Math.max(0, first);
            build();
        });
    }

    // ---------------- screen ----------------

    private void build() {
        root.removeAllViews();
        int p = Ui.dp(this, 12);
        LinearLayout head = Ui.header(this, title());
        TextView t = (TextView) head.getChildAt(1);
        t.setLayoutParams(Ui.lp(0, Ui.WRAP, 1));
        head.addView(Ui.button(this, "Undo", false, v -> undo()), Ui.margins(this, Ui.WRAP, Ui.WRAP, 0, 4, 0, 4, 0));
        head.addView(Ui.button(this, "Save", true, v -> save()), Ui.margins(this, Ui.WRAP, Ui.WRAP, 0, 4, 0, 8, 0));
        root.addView(head);
        help = Ui.text(this, "", 14, Ui.MUTED, false);
        help.setPadding(p, 0, p, Ui.dp(this, 6));
        root.addView(help);
        view = new EditPageView(this, this);
        root.addView(view, Ui.lp(Ui.MATCH, 0, 1));

        optionRow = Ui.box(this, false);
        optionRow.setGravity(Gravity.CENTER_VERTICAL);
        optionRow.setPadding(p, Ui.dp(this, 6), p, 0);
        root.addView(optionRow);
        toolRow = Ui.box(this, false);
        toolRow.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(toolRow);
        root.addView(scroll);

        if (sizes.length > 1) {
            LinearLayout nav = Ui.box(this, false);
            nav.setGravity(Gravity.CENTER_VERTICAL);
            nav.setPadding(p, 0, p, Ui.dp(this, 8));
            nav.addView(Ui.button(this, "◀", false, v -> go(page - 1)), new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.WRAP));
            pageLabel = Ui.text(this, "", 15, Ui.TEXT, true);
            pageLabel.setGravity(Gravity.CENTER);
            nav.addView(pageLabel, Ui.lp(0, Ui.WRAP, 1));
            nav.addView(Ui.button(this, "▶", false, v -> go(page + 1)), new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.WRAP));
            root.addView(nav);
        } else pageLabel = null;
        choose(tool);
        go(page);
    }

    private void tool(String icon, String label, int which) {
        LinearLayout b = Ui.box(this, true);
        b.setGravity(Gravity.CENTER);
        boolean on = tool == which;
        TextView i = Ui.text(this, icon, 20, on ? Ui.PRIMARY : Ui.TEXT, true), l = Ui.text(this, label, 12, on ? Ui.PRIMARY : Ui.MUTED, on);
        i.setGravity(Gravity.CENTER);
        l.setGravity(Gravity.CENTER);
        b.addView(i);
        b.addView(l);
        Ui.clickable(b, on ? Ui.PRIMARY_SOFT : Ui.CARD, 12, on ? Ui.PRIMARY : Ui.LINE);
        b.setContentDescription(label + (on ? ", chosen" : ""));
        b.setOnClickListener(v -> choose(which));
        toolRow.addView(b, Ui.margins(this, Ui.dp(this, 74), Ui.dp(this, 56), 0, 3, 0, 3, 0));
    }

    private void choose(int which) {
        tool = which;
        toolRow.removeAllViews();
        tool("✋", "Move", EditPageView.MOVE);
        if (black) tool("⬛", "Black out", Mark.BLACK);
        else {
            tool("T", "Text", Mark.TEXT);
            tool("✓", "Tick", Mark.TICK);
            tool("✗", "Cross", Mark.CROSS);
            tool("📅", "Date", DATE);
            tool("🖍️", "Highlight", Mark.HIGHLIGHT);
            tool("U̲", "Underline", Mark.UNDERLINE);
            tool("✏️", "Pen", Mark.PEN);
            tool("🗒️", "Note", Mark.NOTE);
        }
        optionRow.removeAllViews();
        boolean hi = which == Mark.HIGHLIGHT;
        if (which != EditPageView.MOVE && which != Mark.BLACK && which != Mark.NOTE) {
            for (int c : hi ? MARKERS : INKS) {
                View dot = new View(this);
                boolean on = c == (hi ? marker : ink);
                dot.setBackground(on ? ring(c) : Ui.round(this, c, 18, Ui.LINE));
                dot.setContentDescription("Colour");
                dot.setOnClickListener(v -> { if (hi) marker = c; else ink = c; choose(which); });
                optionRow.addView(dot, Ui.margins(this, Ui.dp(this, 36), Ui.dp(this, 36), 0, 0, 0, 12, 0));
            }
            if (which == Mark.PEN || hi || which == Mark.UNDERLINE) {
                LinearLayout seg = Ui.box(this, false);
                int now = thick < 1.5f ? 0 : thick < 3 ? 1 : 2;
                Ui.segmented(this, seg, new String[] {"Thin", "Mid", "Thick"}, now, k -> { thick = new float[] {1, 1.8f, 4}[k]; tell(); });
                optionRow.addView(seg, Ui.lp(0, Ui.WRAP, 1));
            }
        }
        tell();
    }

    private android.graphics.drawable.GradientDrawable ring(int c) {
        android.graphics.drawable.GradientDrawable d = Ui.round(this, c, 18, 0);
        d.setStroke(Ui.dp(this, 4), Ui.PRIMARY);
        return d;
    }

    /** Hands the tool to the page and says what to do with it. */
    private void tell() {
        view.tool = tool;
        view.color = tool == Mark.HIGHLIGHT ? marker : ink;
        view.thick = tool == Mark.HIGHLIGHT ? thick * 8 : thick;
        if (tool != EditPageView.MOVE) view.select(null);
        String s;
        switch (tool) {
            case Mark.TEXT: s = "Tap where you want to write."; break;
            case Mark.TICK: case Mark.CROSS: s = "Tap where the mark should go."; break;
            case DATE: s = "Tap where the date should go."; break;
            case Mark.HIGHLIGHT: s = "Drag along the words to highlight."; break;
            case Mark.UNDERLINE: s = "Drag under the words."; break;
            case Mark.PEN: s = "Draw with one finger. Use two fingers to zoom."; break;
            case Mark.NOTE: s = "Tap where the note should go."; break;
            case Mark.BLACK: s = "Drag a box over each private detail. Use two fingers to zoom."; break;
            default: s = hasForm ? "Tap a blue box to fill it in. Tap anything you added to move, resize or remove it."
                    : black ? "Tap a black box to move, resize or remove it." : "Pick a tool below. Tap anything you added to move, resize or remove it.";
        }
        help.setText(s);
    }

    private void go(int i) {
        if (i < 0 || i >= sizes.length) return;
        page = i;
        if (pageLabel != null) pageLabel.setText("Page " + (i + 1) + " of " + sizes.length);
        view.setPage(null, sizes[i][0], sizes[i][1], marks[i]);
        int token = ++renderToken;
        Ui.WORKER.execute(() -> {
            Bitmap b = null;
            try {
                if (renderer != null && token == renderToken) b = Jobs.render(renderer, i, 2200, 0);
            } catch (RuntimeException | OutOfMemoryError e) { /* the page stays white */ }
            Bitmap done = b;
            Ui.MAIN.post(() -> { if (token == renderToken && !isDestroyed()) view.setPage(done, sizes[i][0], sizes[i][1], marks[i]); });
        });
    }

    // ---------------- what the fingers did ----------------

    private void add(Mark m) {
        marks[page].add(m);
        order.add(m);
        changed = true;
        view.invalidate();
    }

    @Override public void place(int which, float x, float y) {
        if (which == Mark.TICK || which == Mark.CROSS) {
            Mark m = new Mark(which);
            m.color = ink;
            m.w = m.h = 16;
            m.x = x - 8;
            m.y = y - 8;
            add(m);
            return;
        }
        boolean date = which == DATE;
        String given = date ? new SimpleDateFormat("dd/MM/yyyy", Locale.US).format(new Date()) : "";
        write(which == Mark.NOTE ? "Note" : date ? "Date" : "Text", given, true, s -> {
            if (s.trim().isEmpty()) return;
            Mark m = new Mark(which == Mark.NOTE ? Mark.NOTE : Mark.TEXT);
            if (which != Mark.NOTE) m.color = ink;
            else m.size = 10;
            m.text = s;
            m.x = Math.min(x, sizes[page][0] - 30);
            m.y = Math.max(0, y - m.size * 0.7f);
            m.fit(sizes[page][0]);
            add(m);
            view.select(m);
        });
    }

    @Override public void drew(Mark m) { add(m); }

    @Override public void remove(Mark m) {
        marks[page].remove(m);
        order.remove(m);
        changed = true;
    }

    @Override public void tapped(Mark m) {
        if (m.type == Mark.FIELD) { fill(m); return; }
        if (!m.written()) { view.select(m); return; }
        write(m.type == Mark.NOTE ? "Note" : "Text", m.text, true, s -> {
            if (s.trim().isEmpty()) { remove(m); view.invalidate(); return; }
            m.text = s;
            m.fit(sizes[page][0]);
            changed = true;
            view.select(m);
        });
    }

    private void fill(Mark m) {
        Fields.Field f = m.field;
        if (f.kind == Fields.TICK) {
            boolean on = !f.on;
            if (!f.group.isEmpty()) for (List<Mark> l : marks) for (Mark o : l) if (o.type == Mark.FIELD && f.group.equals(o.field.group)) o.field.on = false;
            f.on = on;
            changed = true;
            view.invalidate();
        } else if (f.kind == Fields.CHOICE && !f.options.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Choose one").setItems(f.options.toArray(new String[0]), (d, w) -> set(f, f.options.get(w)))
                    .setNeutralButton("Clear", (d, w) -> set(f, "")).setNegativeButton("Cancel", null).show();
        } else write("Fill in", f.value, f.multiline, s -> set(f, s));
    }

    private void set(Fields.Field f, String s) {
        f.value = s;
        changed = true;
        view.invalidate();
    }

    private void write(String title, String now, boolean lines, Consumer<String> then) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | (lines ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        e.setText(now);
        e.setSelection(now.length());
        LinearLayout pad = Ui.box(this, true);
        int p = Ui.dp(this, 20);
        pad.setPadding(p, Ui.dp(this, 8), p, 0);
        pad.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(title).setView(pad).setNegativeButton("Cancel", null)
                .setPositiveButton("OK", (x, w) -> then.accept(e.getText().toString())).create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        e.requestFocus();
    }

    private void undo() {
        if (order.isEmpty()) { Ui.toast(this, "Nothing to undo"); return; }
        Mark m = order.remove(order.size() - 1);
        for (int i = 0; i < marks.length; i++) if (marks[i].remove(m) && i != page) go(i);
        view.select(null);
    }

    // ---------------- saving ----------------

    private void save() {
        boolean any = false;
        for (List<Mark> l : marks) for (Mark m : l) any |= !m.blank();
        if (!any && !changed) { Ui.toast(this, black ? "Drag a box over something first" : "Write or draw something first"); return; }
        withStorage(() -> askHow(item, original -> Ui.work(this, black ? "Blacking out" : "Saving", p -> {
            closeRenderer(); // the file is read again below
            boolean[] redraw = new boolean[sizes.length];
            List<File> in = new ArrayList<>(Arrays.asList(base));
            if (black) {
                // these pages are made again as pictures, so nothing under a black box is left in the file
                File pictures = Store.temp(this, "black.pdf");
                own(pictures);
                int count = 0;
                try (PdfRenderer r = Jobs.renderer(base); RasterPdfWriter w = new RasterPdfWriter(pictures)) {
                    for (int i = 0; i < sizes.length; i++) {
                        if (marks[i].isEmpty()) continue;
                        p.set("Page " + (i + 1));
                        Bitmap b = Jobs.render(r, i, 0, 200);
                        Canvas c = new Canvas(b);
                        c.scale(b.getWidth() / sizes[i][0], b.getHeight() / sizes[i][1]);
                        for (Mark m : marks[i]) m.draw(c);
                        byte[] j = Images.jpeg(b, 88);
                        b.recycle();
                        w.addPage(j, sizes[i][0], sizes[i][1], 0, 0, sizes[i][0], sizes[i][1]);
                        redraw[i] = true;
                        count++;
                    }
                }
                if (count > 0) in.add(pictures);
            }
            Jobs.Out out = Jobs.writePdf(this, in, docs -> {
                List<PdfOps.PageSpec> specs = new ArrayList<>();
                int k = 0;
                for (int i = 0; i < sizes.length; i++) {
                    if (redraw[i]) { specs.add(new PdfOps.PageSpec(docs.get(1), k++)); continue; }
                    PdfOps.PageSpec s = new PdfOps.PageSpec(docs.get(0), i);
                    s.onlyUsed = s.flatten = black;
                    if (!black) for (Mark m : marks[i]) {
                        if (m.blank()) continue;
                        RectF at = new RectF();
                        Bitmap b = m.picture(at, sizes[i][0], sizes[i][1]);
                        if (b == null) continue;
                        int w = b.getWidth(), h = b.getHeight();
                        int[] px = new int[w * h];
                        b.getPixels(px, 0, w, 0, 0, w, h);
                        b.recycle();
                        s.overlays.add(new PdfOps.Overlay(PdfOps.image(px, w, h), at.left / sizes[i][0], at.top / sizes[i][1], at.width() / sizes[i][0], at.height() / sizes[i][1]));
                    }
                    specs.add(s);
                }
                return specs;
            }, null, sizes.length, p);
            p.set("Saving…");
            Store.Saved s = Store.save(this, out.file, item.baseName() + (black ? " (blacked out).pdf" : hasForm ? " (filled).pdf" : " (edited).pdf"), "application/pdf", original);
            renderer = Jobs.renderer(base);
            return new Object[] {s, out.pictures, original != null};
        }, r -> {
            changed = false;
            go(page);
            String note = (Boolean) r[1] ? "This file was unusual, so its pages were saved as pictures." : null;
            if (black) note = "What is under the black boxes is gone from this file. Pages with a box are now pictures, so their text can't be selected or searched.\n\n"
                    + ((Boolean) r[2] ? "The old file with the details is in the Recycle bin. Delete it there too if nobody should find it." : "The original file still has the details. Share only this new one.");
            else if (hasForm) note = (note == null ? "" : note + "\n\n") + "The answers are now part of the page. To change one later, start again from the original form.";
            showSaved((Store.Saved) r[0], note);
        }, () -> Ui.WORKER.execute(() -> {
            try { if (renderer == null) renderer = Jobs.renderer(base); } catch (IOException ignored) { /* stays closed */ }
        }))));
    }

    @Override public void onBackPressed() {
        if (!changed) { super.onBackPressed(); return; }
        new AlertDialog.Builder(this).setTitle("Leave without saving?").setMessage("What you added will be lost.")
                .setPositiveButton("Leave", (d, w) -> finish()).setNegativeButton("Stay", null).show();
    }

    private void closeRenderer() {
        PdfRenderer r = renderer;
        renderer = null;
        if (r != null) r.close();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        Ui.WORKER.execute(this::closeRenderer);
    }
}
