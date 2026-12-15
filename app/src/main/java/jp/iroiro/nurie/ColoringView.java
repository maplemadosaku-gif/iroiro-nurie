package jp.iroiro.nurie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.List;

/** ぬりえの画面。バケツ・ペン・けしゴムと、ピンチでのひろげ（拡大）に対応 */
final class ColoringView extends View {

    static final int TOOL_FILL = 0, TOOL_PEN = 1, TOOL_RAINBOW = 2, TOOL_GRADIENT = 3, TOOL_ERASER = 4;

    interface Listener {
        void onChanged();
    }

    private Art.Artwork art;
    private final List<Ops.Op> ops = new ArrayList<>();
    private final List<Ops.Op> redo = new ArrayList<>();
    private Ops.Scene scene = new Ops.Scene();
    private Bitmap idMap;
    private static final int ID_PX = 1000;

    int tool = TOOL_FILL;
    int color = 0xFFEF5350;
    float penWidth = 14f;
    boolean vibrate = true;
    Listener listener;

    // 見え方（拡大・移動）
    private float zoom = 1f, tx, ty;
    private float side;     // ズーム 1 のときの絵の一辺(px)

    // 描画キャッシュ
    private Bitmap cache;
    private final Matrix cacheM = new Matrix();
    private boolean dirty = true;
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    // タッチ
    private final ScaleGestureDetector scaler;
    private final int slop;
    private boolean gesture;
    private float downX, downY, lastMidX, lastMidY;
    private boolean moved;
    private Ops.Stroke live;

    ColoringView(Context ctx) {
        super(ctx);
        slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        scaler = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float nz = Math.max(1f, Math.min(8f, zoom * d.getScaleFactor()));
                float k = nz / zoom;
                tx = d.getFocusX() - (d.getFocusX() - tx) * k;
                ty = d.getFocusY() - (d.getFocusY() - ty) * k;
                zoom = nz;
                clampPan();
                invalidate();
                return true;
            }
        });
        setBackgroundColor(0xFFF3EDE4);
    }

    // ------------------------------------------------------------------
    // 絵・操作の出し入れ
    // ------------------------------------------------------------------

    void setArt(Art.Artwork a, List<Ops.Op> initial) {
        art = a;
        ops.clear();
        redo.clear();
        if (initial != null) ops.addAll(initial);
        scene = Ops.Scene.from(ops);
        if (idMap != null) idMap.recycle();
        idMap = Renderer.idMap(a, ID_PX);
        zoom = 1f;
        fitView();
        dirty = true;
        invalidate();
    }

    List<Ops.Op> ops() {
        return ops;
    }

    Art.Artwork art() {
        return art;
    }

    boolean canUndo() {
        return !ops.isEmpty();
    }

    boolean canRedo() {
        return !redo.isEmpty();
    }

    void undo() {
        if (ops.isEmpty()) return;
        redo.add(ops.remove(ops.size() - 1));
        changed();
    }

    void redo() {
        if (redo.isEmpty()) return;
        ops.add(redo.remove(redo.size() - 1));
        changed();
    }

    void add(Ops.Op op) {
        ops.add(op);
        redo.clear();
        changed();
    }

    void setBackground(Ops.Background bg) {
        add(bg);
    }

    Ops.Background background() {
        return scene.bg;
    }

    /** ボタンから場所を指定して塗る（保護者向けの設定） */
    void fillShape(int index) {
        applyFill(index);
    }

    private void changed() {
        scene = Ops.Scene.from(ops);
        dirty = true;
        invalidate();
        if (listener != null) listener.onChanged();
    }

    // ------------------------------------------------------------------
    // 座標
    // ------------------------------------------------------------------

    private void fitView() {
        float w = getWidth(), h = getHeight();
        side = Math.max(10f, Math.min(w, h) - dp(16));
        tx = (w - side) / 2f;
        ty = (h - side) / 2f;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        float oldSide = side;
        fitView();
        if (oldSide > 0 && zoom > 1f) zoom = 1f;
        if (cache != null) {
            cache.recycle();
            cache = null;
        }
        dirty = true;
    }

    private void clampPan() {
        float w = getWidth(), h = getHeight();
        float s = side * zoom;
        if (s <= w) tx = (w - s) / 2f;
        else tx = Math.max(w - s, Math.min(0f, tx));
        if (s <= h) ty = (h - s) / 2f;
        else ty = Math.max(h - s, Math.min(0f, ty));
    }

    private Matrix currentMatrix() {
        Matrix m = new Matrix();
        float sc = side * zoom / Renderer.SIZE;
        m.setScale(sc, sc);
        m.postTranslate(tx, ty);
        return m;
    }

    private float toArtX(float sx) {
        return (sx - tx) / (side * zoom / Renderer.SIZE);
    }

    private float toArtY(float sy) {
        return (sy - ty) / (side * zoom / Renderer.SIZE);
    }

    // ------------------------------------------------------------------
    // 描画
    // ------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (art == null || getWidth() == 0) return;
        Matrix cur = currentMatrix();
        if (cache == null || dirty) {
            if (cache == null) cache = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
            cache.eraseColor(0);
            Canvas cc = new Canvas(cache);
            cc.concat(cur);
            Renderer.drawScene(cc, art, scene);
            cacheM.set(cur);
            dirty = false;
        }
        if (cur.equals(cacheM)) {
            canvas.drawBitmap(cache, 0, 0, null);
        } else {
            Matrix inv = new Matrix();
            cacheM.invert(inv);
            Matrix delta = new Matrix(inv);
            delta.postConcat(cur);
            canvas.drawBitmap(cache, delta, bmpPaint);
        }
        if (live != null) {
            canvas.save();
            canvas.concat(cur);
            canvas.clipRect(0, 0, Renderer.SIZE, Renderer.SIZE);
            if (live.eraser) {
                // 消しゴムは、さわった場所を白っぽく見せるだけ（確定すると本当に消える）
                Ops.Stroke tmp = new Ops.Stroke(0x66FFFFFF, live.width, false);
                tmp.pts = live.pts;
                tmp.n = live.n;
                Renderer.drawStroke(canvas, tmp);
            } else {
                Renderer.drawStroke(canvas, live);
            }
            canvas.restore();
        }
    }

    // ------------------------------------------------------------------
    // タッチ
    // ------------------------------------------------------------------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (art == null) return false;
        scaler.onTouchEvent(e);
        int action = e.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                gesture = false;
                moved = false;
                downX = e.getX();
                downY = e.getY();
                if (tool == TOOL_PEN || tool == TOOL_ERASER) {
                    float w = penWidth / zoom;
                    if (tool == TOOL_ERASER) w *= 1.6f;
                    live = new Ops.Stroke(color, w, tool == TOOL_ERASER);
                    live.add(toArtX(downX), toArtY(downY));
                }
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (!gesture) {
                    gesture = true;
                    live = null;
                    invalidate();
                }
                lastMidX = (e.getX(0) + e.getX(1)) / 2f;
                lastMidY = (e.getY(0) + e.getY(1)) / 2f;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (gesture) {
                    if (e.getPointerCount() >= 2) {
                        float mx = (e.getX(0) + e.getX(1)) / 2f, my = (e.getY(0) + e.getY(1)) / 2f;
                        tx += mx - lastMidX;
                        ty += my - lastMidY;
                        lastMidX = mx;
                        lastMidY = my;
                        clampPan();
                        invalidate();
                    }
                    return true;
                }
                if (!moved && Math.hypot(e.getX() - downX, e.getY() - downY) > slop) moved = true;
                if (live != null && moved) {
                    for (int i = 0; i < e.getHistorySize(); i++) addPoint(e.getHistoricalX(i), e.getHistoricalY(i));
                    addPoint(e.getX(), e.getY());
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (gesture) {
                    gesture = false;
                    dirty = true;
                    invalidate();
                    return true;
                }
                finishTouch(e.getX(), e.getY());
                return true;
            case MotionEvent.ACTION_CANCEL:
                live = null;
                if (gesture) {
                    gesture = false;
                    dirty = true;
                }
                invalidate();
                return true;
            default:
                return true;
        }
    }

    private void addPoint(float sx, float sy) {
        float ax = toArtX(sx), ay = toArtY(sy);
        int n = live.n;
        if (n >= 2) {
            float dx = ax - live.pts[n - 2], dy = ay - live.pts[n - 1];
            if (dx * dx + dy * dy < 0.6f) return;
        }
        live.add(ax, ay);
    }

    private void finishTouch(float sx, float sy) {
        Ops.Stroke st = live;
        live = null;
        boolean tap = !moved;
        if (tool == TOOL_FILL || tool == TOOL_RAINBOW || tool == TOOL_GRADIENT) {
            if (tap) applyFill(hit(toArtX(sx), toArtY(sy)));
        } else if (tool == TOOL_ERASER && tap) {
            // ちょんとさわると、その場所の色をけす
            int idx = hit(toArtX(sx), toArtY(sy));
            if (idx >= 0 && scene.fills.containsKey(idx)) {
                add(new Ops.Fill(idx, 0, 0));
                buzz();
            }
        } else if (st != null) {
            add(st);
        }
        invalidate();
    }

    private void applyFill(int idx) {
        if (idx < 0) return;
        int style = tool == TOOL_RAINBOW ? Ops.STYLE_RAINBOW : tool == TOOL_GRADIENT ? Ops.STYLE_GRADIENT : Ops.STYLE_SOLID;
        Ops.Fill old = scene.fills.get(idx);
        if (old != null && old.color == color && old.style == style) return;
        add(new Ops.Fill(idx, color, style));
        buzz();
    }

    private void buzz() {
        if (vibrate) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }

    /** 絵の座標(0..400)にある、いちばん上の塗れる図形の番号。なければ -1 */
    private int hit(float ax, float ay) {
        if (idMap == null) return -1;
        float k = ID_PX / Renderer.SIZE;
        int px = Math.round(ax * k), py = Math.round(ay * k);
        // ちょうど線の上でも、まわりの図形をひろう
        for (int r = 0; r <= 4; r++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != r) continue;
                    int x = px + dx, y = py + dy;
                    if (x < 0 || y < 0 || x >= ID_PX || y >= ID_PX) continue;
                    int v = idMap.getPixel(x, y) & 0xFFFFFF;
                    if (v != 0) return v - 1;
                }
            }
        }
        return -1;
    }
}
