package jp.iroiro.nurie;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public class MainActivity extends Activity {

    private static final int REQ_PICK = 11;
    static final String VERSION = "0.6";

    private static final String[] SWATCH_NAMES = {"あか", "オレンジ", "きいろ", "きみどり", "みどり", "みずいろ", "あお", "むらさき",
            "ピンク", "ももいろ", "うすきいろ", "ミント", "うすみずいろ", "ラベンダー", "さくらいろ", "クリーム",
            "ちゃいろ", "こげちゃ", "おうどいろ", "ベージュ", "はいいろ", "くろ", "しろ", "ふかみどり"};
    private static final long[] SWATCH_VALUES = {4293225591L, 4294222439L, 4294301295L, 4289712762L, 4284855692L,
            4286630111L, 4285110482L, 4288316100L, 4293699269L, 4294231220L, 4294962608L, 4290305997L, 4291159789L,
            4291871464L, 4294366690L, 4294963672L, 4289034337L, 4285551692L, 4291930982L, 4292658603L, 4289573823L,
            4282991187L, 4294967295L, 4281959795L};

    private static final String[][] CATEGORIES = {
            {"animals", "どうぶつ", "🐱"}, {"dinosaurs", "きょうりゅう", "🦕"}, {"vehicles", "のりもの", "🚙"},
            {"food", "たべもの", "🧁"}, {"nature", "しぜん", "🌼"}, {"sky", "そら・ゆめ", "🌈"}};
    private static final int[] CATEGORY_TINTS = {Ui.PINK, Ui.MINT, Ui.SKY, Ui.BUTTER, Ui.MINT, Ui.LILAC};

    private Store store;
    private FrameLayout host;
    private Runnable backAction;

    // エディタ
    private ColoringView coloring;
    private Store.Work work;
    private Runnable afterEditor;
    private final List<View> toolButtons = new ArrayList<>();
    private TextView undoBtn, redoBtn, widthBtn;
    private int widthIndex = 1;
    private final float[] widths = {8f, 14f, 26f};
    private final String[] widthNames = {"ほそい", "ふつう", "ふとい"};
    private final List<View> swatchViews = new ArrayList<>();

    // 写真取り込み
    private PhotoImport.Decoded decoded;
    private int importMode = PhotoPipeline.MODE_PHOTO;
    private int importStrength = 1;
    private String importSvg;
    private int importGen;
    private ImageView importPreview;
    private TextView importStatus, importGo;
    private final List<TextView> modeBtns = new ArrayList<>();
    private final List<TextView> strengthBtns = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        host = new FrameLayout(this);
        host.setBackgroundColor(Ui.PAPER);
        setContentView(host);
        showHome();
        final String selftest = getIntent().getStringExtra("selftest");
        if (selftest != null) selfTest(selftest, getIntent().getIntExtra("mode", 1));
    }

    /** 動作確認用: 自分のフォルダに置いた画像で、取り込み〜塗り画面まで自動で進める（adb から使う） */
    private void selfTest(String file, int mode) {
        importMode = mode;
        importStrength = 1;
        showImport();
        new Thread(() -> {
            try {
                long t0 = System.currentTimeMillis();
                PhotoImport.Decoded d = PhotoImport.decode(this, Uri.fromFile(new java.io.File(getFilesDir(), file)));
                long t1 = System.currentTimeMillis();
                String svg = PhotoImport.convert(d, importMode, importStrength, "じぶんのえ");
                long t2 = System.currentTimeMillis();
                Art.Artwork art = Art.parse("preview", svg, true);
                Bitmap bmp = Renderer.toBitmap(art, new ArrayList<>(), 800);
                long t3 = System.currentTimeMillis();
                android.util.Log.i("nurie", "SELFTEST decode=" + (t1 - t0) + "ms convert=" + (t2 - t1) + "ms render=" + (t3 - t2)
                        + "ms regions=" + art.paintableCount() + " svgKB=" + svg.length() / 1024);
                runOnUiThread(() -> {
                    decoded = d;
                    importSvg = svg;
                    importPreview.setImageBitmap(bmp);
                    importStatus.setText("SELFTEST OK");
                    importGo.setAlpha(1f);
                });
            } catch (Throwable t) {
                android.util.Log.e("nurie", "SELFTEST FAILED", t);
            }
        }).start();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveWork();
    }

    @Override
    public void onBackPressed() {
        if (backAction != null) backAction.run();
        else super.onBackPressed();
    }

    private void screen(View v, Runnable back) {
        host.removeAllViews();
        host.addView(v, new FrameLayout.LayoutParams(-1, -1));
        backAction = back;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    // ------------------------------------------------------------------
    // ホーム
    // ------------------------------------------------------------------

    private void showHome() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(20), dp(16), dp(24));
        sv.addView(col);

        TextView title = Ui.text(this, "いろいろぬりえ", 30, Ui.INK, true);
        title.setGravity(Gravity.CENTER);
        col.addView(title);
        TextView hint = Ui.text(this, "すきな えを えらんでね", 15, 0xFF7A7285, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(4), 0, dp(14));
        col.addView(hint);

        for (int i = 0; i < CATEGORIES.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int k = 0; k < 2; k++) {
                final String[] cat = CATEGORIES[i + k];
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER);
                tile.setBackground(Ui.ripple(this, CATEGORY_TINTS[i + k], 22));
                TextView em = Ui.text(this, cat[2], 44, Ui.INK, false);
                em.setGravity(Gravity.CENTER);
                TextView lb = Ui.text(this, cat[1], 18, Ui.INK, true);
                lb.setGravity(Gravity.CENTER);
                tile.addView(em);
                tile.addView(lb);
                tile.setOnClickListener(v -> showCategory(cat[0], cat[1]));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(116), 1f);
                p.setMargins(dp(6), dp(6), dp(6), dp(6));
                row.addView(tile, p);
            }
            col.addView(row);
        }

        List<Store.Work> unfinished = store.list(false);
        if (!unfinished.isEmpty()) {
            col.addView(Ui.button(this, "▶ つづきから", Ui.ACCENT, Color.WHITE, 18, v -> {
                Store.Work w = unfinished.get(0);
                Art.Artwork a = Art.load(this, w.artId);
                if (a == null) {
                    Toast.makeText(this, "えが みつからなかったよ", Toast.LENGTH_SHORT).show();
                    return;
                }
                openEditor(a, w, this::showHome);
            }), Ui.margins(Ui.lp(-1, -2), this, 6, 12, 6, 0));
        }

        LinearLayout row2 = new LinearLayout(this);
        row2.addView(Ui.button(this, "🖼️ じぶんのえ", Ui.SKY, Ui.INK, 16, v -> showPersonal()),
                Ui.margins(Ui.lpw(1), this, 6, 0, 6, 0));
        row2.addView(Ui.button(this, "🏆 ギャラリー", Ui.BUTTER, Ui.INK, 16, v -> showGallery()),
                Ui.margins(Ui.lpw(1), this, 6, 0, 6, 0));
        col.addView(row2, Ui.margins(Ui.lp(-1, -2), this, 0, 10, 0, 0));

        col.addView(Ui.button(this, "📷 しゃしんから つくる", Ui.PINK, Ui.INK, 17, v -> showImport()),
                Ui.margins(Ui.lp(-1, -2), this, 6, 10, 6, 0));

        TextView parent = Ui.text(this, "保護者の方へ", 13, 0xFF8E869A, false);
        parent.setGravity(Gravity.CENTER);
        parent.setPadding(dp(12), dp(18), dp(12), dp(12));
        parent.setOnClickListener(v -> askGate());
        col.addView(parent, Ui.lp(-1, -2));

        screen(sv, null);
    }

    // ------------------------------------------------------------------
    // ぬりえの一覧
    // ------------------------------------------------------------------

    private LinearLayout page(String title, Runnable back, View... actions) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(8), dp(8), dp(8));
        TextView backBtn = Ui.button(this, "←", Ui.LILAC, Ui.INK, 20, v -> back.run());
        backBtn.setMinWidth(dp(48));
        bar.addView(backBtn);
        TextView t = Ui.text(this, title, 20, Ui.INK, true);
        t.setPadding(dp(12), 0, dp(8), 0);
        bar.addView(t, Ui.lpw(1));
        for (View a : actions) bar.addView(a);
        root.addView(bar, Ui.lp(-1, -2));
        return root;
    }

    private GridView grid(int columns, int count, java.util.function.IntFunction<View> maker,
                          java.util.function.IntConsumer click, java.util.function.IntConsumer longClick) {
        GridView g = new GridView(this);
        g.setNumColumns(columns);
        g.setPadding(dp(10), dp(4), dp(10), dp(16));
        g.setClipToPadding(false);
        g.setVerticalSpacing(dp(10));
        g.setHorizontalSpacing(dp(10));
        g.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        g.setAdapter(new BaseAdapter() {
            public int getCount() { return count; }
            public Object getItem(int i) { return i; }
            public long getItemId(int i) { return i; }
            public View getView(int i, View cv, ViewGroup parent) { return maker.apply(i); }
        });
        g.setOnItemClickListener((p, v, i, id) -> click.accept(i));
        if (longClick != null) {
            g.setOnItemLongClickListener((p, v, i, id) -> {
                longClick.accept(i);
                return true;
            });
        }
        return g;
    }

    private View card(String thumbKey, java.util.concurrent.Callable<Bitmap> maker, String label) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(6), dp(6), dp(6), dp(8));
        c.setBackground(Ui.rounded(this, Color.WHITE, 16));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setAdjustViewBounds(true);
        int size = Math.min(getResources().getDisplayMetrics().widthPixels / 3, dp(200));
        c.addView(iv, new LinearLayout.LayoutParams(-1, size));
        Ui.thumb(iv, thumbKey, maker);
        if (label != null) {
            TextView t = Ui.text(this, label, 12, Ui.INK, false);
            t.setGravity(Gravity.CENTER);
            t.setMaxLines(1);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            c.addView(t, Ui.lp(-1, -2));
        }
        return c;
    }

    private void showCategory(String catId, String catName) {
        List<Art.Entry> items = new ArrayList<>();
        for (Art.Entry e : Art.catalog(this)) if (e.categories.contains(catId)) items.add(e);
        LinearLayout root = page(catName, this::showHome);
        GridView g = grid(3, items.size(), i -> {
            Art.Entry e = items.get(i);
            return card("art:" + e.id, () -> {
                Art.Artwork a = Art.load(this, e.id);
                return a == null ? null : Renderer.toBitmap(a, new ArrayList<>(), 240);
            }, e.title);
        }, i -> {
            Art.Artwork a = Art.load(this, items.get(i).id);
            if (a == null) return;
            Store.Work w = new Store.Work();
            w.artId = a.id;
            openEditor(a, w, () -> showCategory(catId, catName));
        }, null);
        root.addView(g, Ui.lp(-1, 0));
        ((LinearLayout.LayoutParams) g.getLayoutParams()).weight = 1;
        screen(root, this::showHome);
    }

    private void showPersonal() {
        List<String> ids = store.personalIds();
        LinearLayout root = page("じぶんのえ", this::showHome);
        if (ids.isEmpty()) {
            TextView t = Ui.text(this, "まだ ないよ。\nホームの「しゃしんから つくる」で\nじぶんの ぬりえを つくろう！", 16, 0xFF7A7285, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(24), dp(48), dp(24), 0);
            root.addView(t);
        } else {
            GridView g = grid(3, ids.size(), i -> {
                String id = ids.get(i);
                return card("art:" + id, () -> {
                    Art.Artwork a = Art.load(this, id);
                    return a == null ? null : Renderer.toBitmap(a, new ArrayList<>(), 240);
                }, null);
            }, i -> {
                Art.Artwork a = Art.load(this, ids.get(i));
                if (a == null) return;
                Store.Work w = new Store.Work();
                w.artId = a.id;
                openEditor(a, w, this::showPersonal);
            }, i -> new AlertDialog.Builder(this)
                    .setMessage("この えを けす？")
                    .setPositiveButton("けす", (d, w) -> {
                        store.deletePersonal(ids.get(i));
                        showPersonal();
                    })
                    .setNegativeButton("やめる", null).show());
            root.addView(g, Ui.lp(-1, 0));
            ((LinearLayout.LayoutParams) g.getLayoutParams()).weight = 1;
            TextView tip = Ui.text(this, "ながおしで けせるよ", 12, 0xFF8E869A, false);
            tip.setGravity(Gravity.CENTER);
            tip.setPadding(0, 0, 0, dp(8));
            root.addView(tip);
        }
        screen(root, this::showHome);
    }

    // ------------------------------------------------------------------
    // ギャラリー
    // ------------------------------------------------------------------

    private void showGallery() {
        List<Store.Work> works = store.list(true);
        LinearLayout root = page("ギャラリー", this::showHome);
        if (works.isEmpty()) {
            TextView t = Ui.text(this, "「できた！」を おすと、\nここに かざられるよ ✨", 16, 0xFF7A7285, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(24), dp(48), dp(24), 0);
            root.addView(t);
        } else {
            GridView g = grid(2, works.size(), i -> {
                Store.Work w = works.get(i);
                return card("work:" + w.id + w.updated, () -> {
                    Art.Artwork a = Art.load(this, w.artId);
                    return a == null ? null : Renderer.toBitmap(a, w.ops, 420);
                }, null);
            }, i -> showWorkDialog(works.get(i)), null);
            root.addView(g, Ui.lp(-1, 0));
            ((LinearLayout.LayoutParams) g.getLayoutParams()).weight = 1;
        }
        screen(root, this::showHome);
    }

    private void showWorkDialog(Store.Work w) {
        Art.Artwork a = Art.load(this, w.artId);
        if (a == null) return;
        ImageView iv = new ImageView(this);
        iv.setPadding(dp(12), dp(12), dp(12), dp(4));
        iv.setAdjustViewBounds(true);
        Bitmap big = Renderer.toBitmap(a, w.ops, 900);
        iv.setImageBitmap(big);
        new AlertDialog.Builder(this)
                .setView(iv)
                .setPositiveButton("つづきから ぬる", (d, x) -> openEditor(a, w, this::showGallery))
                .setNeutralButton("がぞうを ほぞん", (d, x) -> saveToPhotos(big))
                .setNegativeButton("けす", (d, x) -> new AlertDialog.Builder(this)
                        .setMessage("この えを けす？")
                        .setPositiveButton("けす", (d2, y) -> {
                            store.delete(w.id);
                            showGallery();
                        })
                        .setNegativeButton("やめる", null).show())
                .show();
    }

    private void saveToPhotos(Bitmap bmp) {
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, "nurie_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".png");
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/いろいろぬりえ");
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IllegalStateException();
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            Toast.makeText(this, "ほぞんしたよ（ピクチャ）", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "ほぞんできなかったよ", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------
    // エディタ
    // ------------------------------------------------------------------

    private void openEditor(Art.Artwork art, Store.Work w, Runnable after) {
        work = w;
        afterEditor = after;
        toolButtons.clear();
        swatchViews.clear();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // 上のバー
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(6), dp(6), dp(6));
        TextView back = Ui.button(this, "←", Ui.LILAC, Ui.INK, 20, v -> leaveEditor());
        back.setMinWidth(dp(48));
        bar.addView(back);
        TextView title = Ui.text(this, art.title, 16, Ui.INK, true);
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(dp(8), 0, dp(4), 0);
        bar.addView(title, Ui.lpw(1));
        undoBtn = Ui.button(this, "↶", Ui.SKY, Ui.INK, 20, v -> coloring.undo());
        redoBtn = Ui.button(this, "↷", Ui.SKY, Ui.INK, 20, v -> coloring.redo());
        undoBtn.setMinWidth(dp(44));
        redoBtn.setMinWidth(dp(44));
        bar.addView(undoBtn, Ui.margins(Ui.lp(-2, -2), this, 2, 0, 2, 0));
        bar.addView(redoBtn, Ui.margins(Ui.lp(-2, -2), this, 2, 0, 2, 0));
        bar.addView(Ui.button(this, "できた！", Ui.ACCENT, Color.WHITE, 15, v -> finishWork()),
                Ui.margins(Ui.lp(-2, -2), this, 6, 0, 0, 0));
        root.addView(bar, Ui.lp(-1, -2));

        // ぬる場所
        coloring = new ColoringView(this);
        coloring.vibrate = store.vibration();
        coloring.color = Ui.parseColor(SWATCH_VALUES[0]);
        coloring.penWidth = widths[widthIndex];
        coloring.listener = this::refreshUndo;
        coloring.setArt(art, w.ops);
        root.addView(coloring, Ui.lp(-1, 0));
        ((LinearLayout.LayoutParams) coloring.getLayoutParams()).weight = 1;

        // 場所ボタン（保護者の設定）
        if (store.regionButtons()) {
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = new LinearLayout(this);
            chips.setPadding(dp(6), dp(4), dp(6), dp(2));
            int seq = 0;
            for (int i = 0; i < art.shapes.size(); i++) {
                Art.Shape s = art.shapes.get(i);
                if (!s.paintable || s.paper) continue;
                seq++;
                final int idx = i;
                String lb = s.label.isEmpty() ? "ばしょ " + seq : s.label;
                chips.addView(Ui.button(this, lb, Color.WHITE, Ui.INK, 13, v -> coloring.fillShape(idx)),
                        Ui.margins(Ui.lp(-2, -2), this, 3, 0, 3, 0));
                if (seq >= 60) break;
            }
            hs.addView(chips);
            root.addView(hs, Ui.lp(-1, -2));
        }

        // 道具
        HorizontalScrollView tools = new HorizontalScrollView(this);
        tools.setHorizontalScrollBarEnabled(false);
        LinearLayout tl = new LinearLayout(this);
        tl.setPadding(dp(4), dp(4), dp(4), dp(2));
        addTool(tl, "🪣", "バケツ", ColoringView.TOOL_FILL);
        addTool(tl, "✏️", "ペン", ColoringView.TOOL_PEN);
        addTool(tl, "🌈", "にじ", ColoringView.TOOL_RAINBOW);
        addTool(tl, "🎨", "グラデ", ColoringView.TOOL_GRADIENT);
        addTool(tl, "🧽", "けしゴム", ColoringView.TOOL_ERASER);
        TextView bgBtn = toolLabel("🖼️", "はいけい");
        bgBtn.setOnClickListener(v -> showBackgroundDialog());
        tl.addView(bgBtn, Ui.margins(Ui.lp(dp(66), -2), this, 3, 0, 3, 0));
        widthBtn = toolLabel("◎", widthNames[widthIndex]);
        widthBtn.setOnClickListener(v -> {
            widthIndex = (widthIndex + 1) % widths.length;
            coloring.penWidth = widths[widthIndex];
            widthBtn.setText("◎\n" + widthNames[widthIndex]);
        });
        tl.addView(widthBtn, Ui.margins(Ui.lp(dp(66), -2), this, 3, 0, 3, 0));
        tools.addView(tl);
        root.addView(tools, Ui.lp(-1, -2));
        selectTool(ColoringView.TOOL_FILL);

        // 色
        HorizontalScrollView ps = new HorizontalScrollView(this);
        ps.setHorizontalScrollBarEnabled(false);
        LinearLayout pl = new LinearLayout(this);
        pl.setPadding(dp(6), dp(4), dp(6), dp(10));
        for (int i = 0; i < SWATCH_VALUES.length; i++) {
            final int idx = i;
            View sw = new View(this);
            sw.setContentDescription(SWATCH_NAMES[i]);
            sw.setOnClickListener(v -> selectSwatch(idx));
            swatchViews.add(sw);
            pl.addView(sw, Ui.margins(Ui.lp(dp(44), dp(44)), this, 3, 0, 3, 0));
        }
        ps.addView(pl);
        root.addView(ps, Ui.lp(-1, -2));
        selectSwatch(0);
        refreshUndo();

        screen(root, this::leaveEditor);
        if (store.keepScreenOn()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private TextView toolLabel(String emoji, String label) {
        TextView t = Ui.text(this, emoji + "\n" + label, 12, Ui.INK, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(4), dp(6), dp(4), dp(6));
        t.setBackground(Ui.rounded(this, Color.WHITE, 14));
        return t;
    }

    private void addTool(LinearLayout parent, String emoji, String label, int tool) {
        TextView t = toolLabel(emoji, label);
        t.setTag(tool);
        t.setOnClickListener(v -> selectTool(tool));
        toolButtons.add(t);
        parent.addView(t, Ui.margins(Ui.lp(dp(66), -2), this, 3, 0, 3, 0));
    }

    private void selectTool(int tool) {
        coloring.tool = tool;
        for (View v : toolButtons) {
            boolean on = ((Integer) v.getTag()) == tool;
            v.setBackground(Ui.roundedStroke(this, on ? Ui.BUTTER : Color.WHITE, 14, on ? Ui.ACCENT : 0xFFE3DCEB, on ? 3 : 1));
        }
    }

    private void selectSwatch(int i) {
        coloring.color = Ui.parseColor(SWATCH_VALUES[i]);
        for (int k = 0; k < swatchViews.size(); k++) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(Ui.parseColor(SWATCH_VALUES[k]));
            boolean on = k == i;
            g.setStroke(dp(on ? 4 : 1), on ? Ui.ACCENT : 0xFFD6CEDF);
            swatchViews.get(k).setBackground(g);
        }
    }

    private void refreshUndo() {
        if (undoBtn == null || coloring == null) return;
        undoBtn.setAlpha(coloring.canUndo() ? 1f : 0.35f);
        redoBtn.setAlpha(coloring.canRedo() ? 1f : 0.35f);
    }

    private void saveWork() {
        if (coloring == null || work == null) return;
        List<Ops.Op> ops = coloring.ops();
        if (ops.isEmpty() && !work.finished) return;
        work.ops = new ArrayList<>(ops);
        store.save(work);
    }

    private void leaveEditor() {
        saveWork();
        Ui.dropThumbs();
        Runnable r = afterEditor;
        coloring = null;
        work = null;
        if (r != null) r.run();
        else showHome();
    }

    private void finishWork() {
        if (coloring.ops().isEmpty()) {
            Toast.makeText(this, "まだ ぬってないよ。ぬってから おしてね", Toast.LENGTH_SHORT).show();
            return;
        }
        work.ops = new ArrayList<>(coloring.ops());
        work.finished = true;
        store.save(work);
        Ui.dropThumbs();
        new AlertDialog.Builder(this)
                .setTitle("✨ できたね！ ✨")
                .setMessage("じょうずに ぬれたね！")
                .setCancelable(false)
                .setPositiveButton("ギャラリーへ", (d, x) -> {
                    coloring = null;
                    work = null;
                    showGallery();
                })
                .setNegativeButton("もっと ぬる", (d, x) -> {
                })
                .show();
    }

    private void showBackgroundDialog() {
        final Ops.Background cur = coloring.background();
        final int[] pattern = {cur.pattern};
        final int[] primary = {cur.primary};
        final int[] secondary = {cur.secondary};

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(12), dp(16), dp(4));

        col.addView(Ui.text(this, "もよう", 14, Ui.INK, true));
        final List<TextView> pbtns = new ArrayList<>();
        LinearLayout row = null;
        for (int i = 0; i < Ops.BG_NAMES.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                col.addView(row, Ui.lp(-1, -2));
            }
            final int pi = i;
            TextView b = Ui.button(this, Ops.BG_NAMES[i], Color.WHITE, Ui.INK, 13, null);
            b.setOnClickListener(v -> {
                pattern[0] = pi;
                markChoices(pbtns, pi);
            });
            pbtns.add(b);
            row.addView(b, Ui.margins(Ui.lpw(1), this, 3, 3, 3, 3));
        }
        markChoices(pbtns, pattern[0]);

        col.addView(Ui.text(this, "ベースの いろ", 14, Ui.INK, true), Ui.margins(Ui.lp(-2, -2), this, 0, 10, 0, 2));
        col.addView(colorRow(primary), Ui.lp(-1, -2));
        col.addView(Ui.text(this, "もようの いろ", 14, Ui.INK, true), Ui.margins(Ui.lp(-2, -2), this, 0, 10, 0, 2));
        col.addView(colorRow(secondary), Ui.lp(-1, -2));

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        new AlertDialog.Builder(this)
                .setTitle("はいけい")
                .setView(sv)
                .setPositiveButton("きめる", (d, x) -> coloring.setBackground(new Ops.Background(pattern[0], primary[0], secondary[0])))
                .setNegativeButton("やめる", null)
                .show();
    }

    private void markChoices(List<TextView> btns, int on) {
        for (int i = 0; i < btns.size(); i++) {
            boolean s = i == on;
            btns.get(i).setBackground(Ui.roundedStroke(this, s ? Ui.BUTTER : Color.WHITE, 14, s ? Ui.ACCENT : 0xFFE3DCEB, s ? 3 : 1));
        }
    }

    private View colorRow(final int[] target) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout l = new LinearLayout(this);
        final List<View> views = new ArrayList<>();
        for (int i = 0; i < SWATCH_VALUES.length; i++) {
            final int c = Ui.parseColor(SWATCH_VALUES[i]);
            View v = new View(this);
            views.add(v);
            v.setOnClickListener(x -> {
                target[0] = c;
                paintRow(views, c);
            });
            l.addView(v, Ui.margins(Ui.lp(dp(38), dp(38)), this, 3, 3, 3, 3));
        }
        paintRow(views, target[0]);
        hs.addView(l);
        return hs;
    }

    private void paintRow(List<View> views, int selected) {
        for (int k = 0; k < views.size(); k++) {
            int c = Ui.parseColor(SWATCH_VALUES[k]);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(c);
            boolean on = c == selected;
            g.setStroke(dp(on ? 4 : 1), on ? Ui.ACCENT : 0xFFD6CEDF);
            views.get(k).setBackground(g);
        }
    }

    // ------------------------------------------------------------------
    // 写真から つくる
    // ------------------------------------------------------------------

    private void showImport() {
        modeBtns.clear();
        strengthBtns.clear();
        LinearLayout root = page("しゃしんから つくる", () -> {
            decoded = null;
            importSvg = null;
            showHome();
        });
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(4), dp(16), dp(20));
        sv.addView(col);

        importPreview = new ImageView(this);
        importPreview.setBackground(Ui.rounded(this, Color.WHITE, 16));
        importPreview.setPadding(dp(6), dp(6), dp(6), dp(6));
        int side = Math.min(getResources().getDisplayMetrics().widthPixels - dp(32), dp(420));
        col.addView(importPreview, new LinearLayout.LayoutParams(side, side));
        ((LinearLayout.LayoutParams) importPreview.getLayoutParams()).gravity = Gravity.CENTER_HORIZONTAL;

        importStatus = Ui.text(this, "しゃしんを えらぶと、ぬりえに なるよ", 14, 0xFF7A7285, false);
        importStatus.setGravity(Gravity.CENTER);
        importStatus.setPadding(0, dp(8), 0, dp(8));
        col.addView(importStatus, Ui.lp(-1, -2));

        col.addView(Ui.text(this, "どんな えを えらぶ？", 14, Ui.INK, true));
        LinearLayout mrow = new LinearLayout(this);
        String[] mnames = {"📷 しゃしん", "✏️ せんがの え"};
        for (int i = 0; i < 2; i++) {
            final int mi = i == 0 ? PhotoPipeline.MODE_PHOTO : PhotoPipeline.MODE_LINE;
            TextView b = Ui.button(this, mnames[i], Color.WHITE, Ui.INK, 14, null);
            b.setOnClickListener(v -> {
                importMode = mi;
                refreshImportButtons();
                runImport();
            });
            modeBtns.add(b);
            mrow.addView(b, Ui.margins(Ui.lpw(1), this, 3, 3, 3, 3));
        }
        col.addView(mrow, Ui.lp(-1, -2));

        col.addView(Ui.text(this, "せんの おおさ", 14, Ui.INK, true), Ui.margins(Ui.lp(-2, -2), this, 0, 8, 0, 0));
        LinearLayout srow = new LinearLayout(this);
        String[] snames = {"すくなめ", "ふつう", "おおめ"};
        for (int i = 0; i < 3; i++) {
            final int si = i;
            TextView b = Ui.button(this, snames[i], Color.WHITE, Ui.INK, 14, null);
            b.setOnClickListener(v -> {
                importStrength = si;
                refreshImportButtons();
                runImport();
            });
            strengthBtns.add(b);
            srow.addView(b, Ui.margins(Ui.lpw(1), this, 3, 3, 3, 3));
        }
        col.addView(srow, Ui.lp(-1, -2));
        refreshImportButtons();

        col.addView(Ui.button(this, decoded == null ? "📂 しゃしんを えらぶ" : "📂 べつの がぞうを えらぶ", Ui.SKY, Ui.INK, 16, v -> pickPhoto()),
                Ui.margins(Ui.lp(-1, -2), this, 3, 14, 3, 0));
        importGo = Ui.button(this, "🎨 これで ぬる", Ui.ACCENT, Color.WHITE, 18, v -> startFromImport());
        importGo.setAlpha(0.4f);
        col.addView(importGo, Ui.margins(Ui.lp(-1, -2), this, 3, 10, 3, 0));

        root.addView(sv, Ui.lp(-1, 0));
        ((LinearLayout.LayoutParams) sv.getLayoutParams()).weight = 1;
        screen(root, () -> {
            decoded = null;
            importSvg = null;
            showHome();
        });
        decoded = null;
        importSvg = null;
    }

    private void refreshImportButtons() {
        markChoices(modeBtns, importMode == PhotoPipeline.MODE_PHOTO ? 0 : 1);
        markChoices(strengthBtns, importStrength);
    }

    private void pickPhoto() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "しゃしんを えらぶ"), REQ_PICK);
        } catch (Exception e) {
            Toast.makeText(this, "しゃしんを ひらけなかったよ", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (importStatus == null) return;
        importStatus.setText("よみこんでいるよ…");
        final int gen = ++importGen;
        new Thread(() -> {
            try {
                PhotoImport.Decoded d = PhotoImport.decode(this, uri);
                runOnUiThread(() -> {
                    if (gen != importGen) return;
                    decoded = d;
                    runImport();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (importStatus != null) importStatus.setText("がぞうを よめなかったよ。べつの がぞうで ためしてね");
                });
            }
        }).start();
    }

    private void runImport() {
        if (decoded == null || importStatus == null) return;
        final PhotoImport.Decoded d = decoded;
        final int mode = importMode, strength = importStrength;
        final int gen = ++importGen;
        importStatus.setText("ぬりえを つくっているよ…");
        importGo.setAlpha(0.4f);
        importSvg = null;
        new Thread(() -> {
            try {
                String svg = PhotoImport.convert(d, mode, strength, "じぶんのえ");
                Art.Artwork art = Art.parse("preview", svg, true);
                Bitmap bmp = Renderer.toBitmap(art, new ArrayList<>(), 800);
                final int regions = art.paintableCount();
                runOnUiThread(() -> {
                    if (gen != importGen || importPreview == null) return;
                    importSvg = svg;
                    importPreview.setImageBitmap(bmp);
                    importStatus.setText("できたよ！（ぬれる ばしょ: " + regions + "）\nせんが おおすぎ・すくなすぎる ときは「せんの おおさ」を かえてね");
                    importGo.setAlpha(1f);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (gen == importGen && importStatus != null) {
                        importStatus.setText("うまく つくれなかったよ。べつの がぞうで ためしてね");
                    }
                });
            }
        }).start();
    }

    private void startFromImport() {
        if (importSvg == null) {
            Toast.makeText(this, "しゃしんを えらんでね", Toast.LENGTH_SHORT).show();
            return;
        }
        String id = store.newPersonalId();
        String stamp = new SimpleDateFormat("M/d HH:mm", Locale.JAPAN).format(new Date());
        String svg = importSvg.replace("<title>じぶんのえ</title>", "<title>じぶんのえ " + stamp + "</title>");
        store.savePersonal(id, svg);
        Art.Artwork a = Art.load(this, id);
        decoded = null;
        importSvg = null;
        if (a == null) {
            Toast.makeText(this, "ほぞんできなかったよ", Toast.LENGTH_SHORT).show();
            return;
        }
        Store.Work w = new Store.Work();
        w.artId = id;
        openEditor(a, w, this::showHome);
    }

    // ------------------------------------------------------------------
    // 保護者の方へ
    // ------------------------------------------------------------------

    private void askGate() {
        Random r = new Random();
        final int a = 12 + r.nextInt(18), b = 12 + r.nextInt(18);
        final int correct = a + b;
        List<Integer> choices = new ArrayList<>();
        choices.add(correct);
        choices.add(correct + 3);
        choices.add(correct - 2);
        java.util.Collections.shuffle(choices);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(12), dp(20), dp(4));
        col.addView(Ui.text(this, "おとなの かたへ。こたえを えらんでください", 14, Ui.INK, false));
        TextView q = Ui.text(this, a + " + " + b + " = ?", 28, Ui.INK, true);
        q.setGravity(Gravity.CENTER);
        q.setPadding(0, dp(12), 0, dp(12));
        col.addView(q);
        final AlertDialog[] dlg = new AlertDialog[1];
        LinearLayout row = new LinearLayout(this);
        for (int c : choices) {
            row.addView(Ui.button(this, String.valueOf(c), Ui.SKY, Ui.INK, 20, v -> {
                dlg[0].dismiss();
                if (c == correct) showSettings();
                else Toast.makeText(this, "ちがうよ", Toast.LENGTH_SHORT).show();
            }), Ui.margins(Ui.lpw(1), this, 4, 0, 4, 0));
        }
        col.addView(row);
        dlg[0] = new AlertDialog.Builder(this).setView(col).setNegativeButton("もどる", null).show();
    }

    private void showSettings() {
        LinearLayout root = page("保護者の方へ", this::showHome);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(8), dp(20), dp(24));
        sv.addView(col);

        col.addView(switchRow("タップ時の振動", store.vibration(), store::setVibration));
        col.addView(switchRow("遊んでいる間は画面を点灯", store.keepScreenOn(), store::setKeepScreenOn));
        col.addView(switchRow("塗る場所をボタンでも表示", store.regionButtons(), store::setRegionButtons));
        TextView sub = Ui.text(this, "ボタン表示は、細かい場所をタップしにくいお子さま向けの補助です。", 12, 0xFF8E869A, false);
        sub.setPadding(0, 0, 0, dp(16));
        col.addView(sub);

        col.addView(Ui.button(this, "途中の絵と完成作品をすべて消去", 0xFFFFD9D6, 0xFFB3261E, 14, v ->
                new AlertDialog.Builder(this)
                        .setMessage("途中の絵と完成作品をすべて消します。元に戻せません。よろしいですか？")
                        .setPositiveButton("消去する", (d, x) -> {
                            store.clearWorks();
                            Ui.dropThumbs();
                            Toast.makeText(this, "消去しました", Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton("やめる", null).show()), Ui.lp(-1, -2));

        TextView about = Ui.text(this, "いろいろぬりえ  " + VERSION + "\n\n"
                + "このアプリについて…\n"
                + "・広告はありません\n"
                + "・課金はありません\n"
                + "・インターネットにつながなくても遊べます\n"
                + "・ぬった絵や写真は、この端末の中だけに保存されます\n"
                + "・" + Art.catalog(this).size() + "枚のぬりえが入っています\n"
                + "・「しゃしんから つくる」で選んだ写真は端末の外に送られません", 13, 0xFF6B6477, false);
        about.setPadding(0, dp(24), 0, 0);
        col.addView(about);

        root.addView(sv, Ui.lp(-1, 0));
        ((LinearLayout.LayoutParams) sv.getLayoutParams()).weight = 1;
        screen(root, this::showHome);
    }

    private View switchRow(String label, boolean value, java.util.function.Consumer<Boolean> onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        TextView t = Ui.text(this, label, 16, Ui.INK, false);
        row.addView(t, Ui.lpw(1));
        Switch sw = new Switch(this);
        sw.setChecked(value);
        sw.setOnCheckedChangeListener((b, on) -> onChange.accept(on));
        row.addView(sw);
        return row;
    }
}
