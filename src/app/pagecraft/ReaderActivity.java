package app.pagecraft;

import android.app.AlertDialog;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.pagecraft.pdf.PdfReader;
import app.pagecraft.pdf.PdfText;

/** Reads a PDF: zoom, night mode, search, and opens again where reading stopped. */
public final class ReaderActivity extends BaseActivity {
    private final ExecutorService search = Executors.newSingleThreadExecutor(); // PdfReader is used on this thread only
    private PdfReader reader;
    private List<PdfText.Words>[] words;
    private volatile int searchToken;

    private Item item;
    private PagesView view;
    private LinearLayout root, bar, find;
    private EditText box;
    private TextView count, moon;
    private final List<PagesView.Hit> hits = new ArrayList<>();
    private int at = -1;
    private boolean searching;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = Ui.box(this, true);
        root.setBackgroundColor(Ui.BG);
        setContentView(root);
        showEmpty();
        List<Item> given = Item.get(getIntent());
        if (given != null && !given.isEmpty()) open(given.get(0));
        else pickOnePdf(this::open);
    }

    private void showEmpty() {
        root.removeAllViews();
        root.addView(Ui.header(this, "Read PDF"));
        LinearLayout pad = Ui.box(this, true);
        int p = Ui.dp(this, 16);
        pad.setPadding(p, Ui.dp(this, 24), p, p);
        pad.addView(Ui.button(this, "Choose a PDF", true, v -> pickOnePdf(this::open)), Ui.lp(Ui.MATCH, Ui.WRAP, 0));
        root.addView(pad);
    }

    private void open(Item it) {
        Ui.work(this, "Opening", p -> {
            File f = Jobs.shown(this, it.file);
            if (f != it.file) own(f);
            PdfRenderer r = Jobs.renderer(f);
            float[][] s = new float[r.getPageCount()][];
            for (int i = 0; i < s.length; i++) {
                double[] d = Jobs.pageSize(r, i);
                s[i] = new float[] {(float) d[0], (float) d[1]};
            }
            return new Object[] {r, s};
        }, r -> {
            item = it;
            view = new PagesView(this, (float[][]) r[1]);
            view.renderer = (PdfRenderer) r[0];
            build();
        });
    }

    private void build() {
        root.removeAllViews();
        bar = Ui.header(this, item.name);
        TextView name = (TextView) bar.getChildAt(1);
        name.setTextSize(17);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        name.setLayoutParams(Ui.lp(0, Ui.WRAP, 1));
        bar.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        icon(bar, "🔍", "Search in this PDF", v -> showSearch(true));
        moon = icon(bar, "", "Night mode", v -> {
            Prefs.setNight(this, !Prefs.night(this));
            night();
        });
        icon(bar, "⋮", "More", v -> more());
        root.addView(bar);
        find = searchBar();
        find.setVisibility(View.GONE);
        root.addView(find);
        root.addView(view, Ui.lp(Ui.MATCH, 0, 1));
        view.onTap = () -> { // a tap gives the page the whole screen, another brings the bar back
            if (find.getVisibility() != View.VISIBLE) bar.setVisibility(bar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        };
        night();
        float place = Prefs.readingPlace(this, item);
        view.goTo(place);
        if (place >= 1) Ui.toast(this, "Back to page " + ((int) place + 1));
    }

    private TextView icon(LinearLayout into, String s, String says, View.OnClickListener l) {
        TextView t = Ui.text(this, s, 21, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setContentDescription(says);
        Ui.clickable(t, Ui.BG, 24, 0);
        t.setOnClickListener(l);
        into.addView(t, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 48)));
        return t;
    }

    private void night() {
        boolean on = Prefs.night(this);
        moon.setText(on ? "☀️" : "🌙");
        view.setNight(on);
    }

    @Override protected void onPause() {
        super.onPause();
        if (view != null) Prefs.setReadingPlace(this, item, view.place());
    }

    @Override public void onBackPressed() {
        if (find != null && find.getVisibility() == View.VISIBLE) showSearch(false);
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        searchToken++;
        search.execute(() -> { try { if (reader != null) reader.close(); } catch (IOException ignored) { /* only reading */ } });
        search.shutdown();
        PagesView v = view;
        if (v != null) Ui.WORKER.execute(() -> {
            PdfRenderer r = v.renderer;
            v.renderer = null;
            if (r != null) r.close();
        });
    }

    // ---------------- menu ----------------

    private void more() {
        String[] labels = {"Go to page…", "🖍️  Fill, write & highlight", "📤  Share", "🖨️  Print", "🧰  Other tools"};
        new AlertDialog.Builder(this).setItems(labels, (d, w) -> {
            List<Item> one = Collections.singletonList(item);
            switch (w) {
                case 0: askPage(); break;
                case 1: startActivity(toolIntent(ToolList.byId("edit"), one).putExtra("keep", true).putExtra("page", view.page())); break;
                case 2: Ui.work(this, "Getting it ready", p -> Store.shareable(this, item.file, item.baseName() + ".pdf"), s -> Store.share(this, Collections.singletonList(s))); break;
                case 3: Ui.work(this, "Getting it ready", p -> Store.shareable(this, Jobs.shown(this, item.file), item.baseName() + ".pdf").copy, f -> Jobs.print(this, f, item.name, item.pages)); break;
                default: {
                    List<ToolList.Tool> l = ToolList.fitting(this, one);
                    l.removeIf(t -> t.id.equals("read") || t.id.equals("print"));
                    choose(l, one, true, null);
                }
            }
        }).show();
    }

    private void askPage() {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setHint("1 to " + item.pages);
        LinearLayout pad = Ui.box(this, true);
        int p = Ui.dp(this, 20);
        pad.setPadding(p, Ui.dp(this, 8), p, 0);
        pad.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Go to page").setView(pad).setNegativeButton("Cancel", null)
                .setPositiveButton("Go", (x, w) -> {
                    try { view.goTo(Math.max(1, Math.min(item.pages, Integer.parseInt(e.getText().toString().trim()))) - 1); }
                    catch (NumberFormatException ex) { /* nothing typed */ }
                }).create();
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        e.requestFocus();
    }

    // ---------------- search ----------------

    private LinearLayout searchBar() {
        LinearLayout r = Ui.box(this, false);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        box = new EditText(this);
        box.setHint("Search the whole PDF");
        box.setSingleLine(true);
        box.setTextColor(Ui.TEXT);
        box.setHintTextColor(Ui.MUTED);
        box.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        Runnable go = this::startSearch;
        box.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void afterTextChanged(Editable e) {
                box.removeCallbacks(go);
                box.postDelayed(go, 350);
            }
        });
        box.setOnEditorActionListener((v, id, e) -> {
            keyboard(false);
            if (!hits.isEmpty()) step(1);
            return true;
        });
        r.addView(box, Ui.lp(0, Ui.WRAP, 1));
        count = Ui.text(this, "", 14, Ui.MUTED, true);
        count.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 4), 0);
        r.addView(count);
        icon(r, "▲", "Previous match", v -> step(-1));
        icon(r, "▼", "Next match", v -> step(1));
        icon(r, "✕", "Close search", v -> showSearch(false));
        return r;
    }

    private void showSearch(boolean on) {
        find.setVisibility(on ? View.VISIBLE : View.GONE);
        bar.setVisibility(on ? View.GONE : View.VISIBLE);
        if (on) box.requestFocus();
        else {
            searchToken++;
            hits.clear();
            view.setHits(hits, null);
            box.setText("");
        }
        keyboard(on);
    }

    private void keyboard(boolean on) {
        InputMethodManager m = getSystemService(InputMethodManager.class);
        if (on) box.post(() -> m.showSoftInput(box, 0));
        else m.hideSoftInputFromWindow(box.getWindowToken(), 0);
    }

    private void step(int by) {
        if (hits.isEmpty()) return;
        at = Math.floorMod(at + by, hits.size());
        show();
    }

    private void show() {
        view.setHits(hits, at < 0 || hits.isEmpty() ? null : hits.get(at));
        count.setText(hits.isEmpty() ? searching ? "…" : box.getText().toString().trim().isEmpty() ? "" : "None" : (at + 1) + "/" + hits.size() + (searching ? "…" : ""));
    }

    /** Looks from the page on screen to the end, then from the start; matches appear while it is still looking. */
    private void startSearch() {
        if (isDestroyed() || find.getVisibility() != View.VISIBLE) return;
        int token = ++searchToken, from = view.page();
        String what = box.getText().toString();
        hits.clear();
        at = -1;
        searching = !what.trim().isEmpty();
        show();
        if (!searching) return;
        search.execute(() -> {
            boolean any = false;
            String problem = null;
            try {
                if (reader == null) {
                    reader = PdfReader.open(item.file, null);
                    @SuppressWarnings("unchecked") List<PdfText.Words>[] w = new List[reader.pages.size()];
                    words = w;
                }
                for (int k = 0; k < words.length; k++) {
                    if (token != searchToken) return;
                    int page = (from + k) % words.length;
                    if (words[page] == null) words[page] = PdfText.words(reader, page);
                    any |= !words[page].isEmpty();
                    List<PagesView.Hit> got = new ArrayList<>();
                    for (List<float[]> m : PdfText.find(words[page], what)) got.add(new PagesView.Hit(page, m));
                    if (!got.isEmpty()) Ui.MAIN.post(() -> { if (token == searchToken) add(got, page < from); });
                }
                if (!any) problem = "This PDF has no text to search. Its pages are pictures, like a scan or photo.";
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                problem = "This PDF is unusual, and Pagecraft couldn't search it.";
            }
            String say = problem;
            Ui.MAIN.post(() -> {
                if (token != searchToken || isDestroyed()) return;
                searching = false;
                show();
                if (say != null) Ui.toast(this, say);
            });
        });
    }

    /** Keeps the matches in page order while later and earlier pages come in. */
    private void add(List<PagesView.Hit> got, boolean early) {
        PagesView.Hit now = at < 0 ? got.get(0) : hits.get(at);
        int i = hits.size();
        if (early) for (i = 0; i < hits.size() && hits.get(i).page < got.get(0).page; i++) { /* find its place */ }
        hits.addAll(i, got);
        at = hits.indexOf(now);
        show();
    }
}
