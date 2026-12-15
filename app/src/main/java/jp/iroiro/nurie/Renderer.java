package jp.iroiro.nurie;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;

import java.util.List;

/** 絵・背景・ペンの線を描く */
final class Renderer {

    static final float SIZE = 400f;
    static final int[] RAINBOW = {0xFFEF5350, 0xFFFFA726, 0xFFFFEE58, 0xFF66BB6A, 0xFF42A5F5, 0xFF5C6BC0, 0xFFAB47BC};

    private Renderer() {}

    // ------------------------------------------------------------------
    // 背景
    // ------------------------------------------------------------------

    static void drawBackground(Canvas c, Ops.Background bg) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(bg.secondary);
        c.save();
        c.clipRect(0, 0, SIZE, SIZE);
        c.drawColor(bg.primary);
        switch (bg.pattern) {
            case Ops.BG_VSTRIPE:
                for (int x = 24; x < 400; x += 48) c.drawRect(x, 0, x + 24, SIZE, p);
                break;
            case Ops.BG_HSTRIPE:
                for (int y = 24; y < 400; y += 48) c.drawRect(0, y, SIZE, y + 24, p);
                break;
            case Ops.BG_GRADIENT:
                p.setShader(new LinearGradient(0, 0, SIZE, SIZE, bg.primary, bg.secondary, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, SIZE, SIZE, p);
                break;
            case Ops.BG_DOTS:
                for (int row = 0; row < 11; row++) {
                    for (int col = 0; col < 11; col++) {
                        c.drawCircle(col * 40f + 20f + (row % 2 == 1 ? 20f : 0f), row * 40f + 20f, 8f, p);
                    }
                }
                break;
            case Ops.BG_GINGHAM:
                for (int row = 0; row < 17; row++) {
                    for (int col = 0; col < 17; col++) {
                        int count = (row % 2) + (col % 2);
                        if (count > 0) {
                            p.setColor(mix(bg.primary, bg.secondary, count == 2 ? 0.75f : 0.5f));
                            c.drawRect(col * 24f, row * 24f, col * 24f + 24f, row * 24f + 24f, p);
                        }
                    }
                }
                break;
            case Ops.BG_DIAGONAL:
                for (int x = -400; x <= 400; x += 48) {
                    Path path = new Path();
                    path.moveTo(x, 0);
                    path.lineTo(x + 24f, 0);
                    path.lineTo(x + 424f, SIZE);
                    path.lineTo(x + 400f, SIZE);
                    path.close();
                    c.drawPath(path, p);
                }
                break;
            case Ops.BG_CHECK:
                for (int row = 0; row < 17; row++) {
                    for (int col = 0; col < 17; col++) {
                        if ((row + col) % 2 == 1) c.drawRect(col * 24f, row * 24f, col * 24f + 24f, row * 24f + 24f, p);
                    }
                }
                break;
            case Ops.BG_STARS:
                for (int row = 0; row < 9; row++) {
                    for (int col = 0; col < 9; col++) {
                        float cx = col * 48f + 24f, cy = row * 48f + 24f;
                        Path star = new Path();
                        for (int i = 0; i < 10; i++) {
                            double ang = i * Math.PI / 5 - Math.PI / 2;
                            float rad = i % 2 == 0 ? 10f : 4.5f;
                            float x = (float) Math.cos(ang) * rad + cx, y = (float) Math.sin(ang) * rad + cy;
                            if (i == 0) star.moveTo(x, y);
                            else star.lineTo(x, y);
                        }
                        star.close();
                        c.drawPath(star, p);
                    }
                }
                break;
            default:
                break;
        }
        c.restore();
    }

    static int mix(int a, int b, float t) {
        return Color.rgb((int) (Color.red(a) * (1 - t) + Color.red(b) * t),
                (int) (Color.green(a) * (1 - t) + Color.green(b) * t),
                (int) (Color.blue(a) * (1 - t) + Color.blue(b) * t));
    }

    // ------------------------------------------------------------------
    // 絵ぜんたい
    // ------------------------------------------------------------------

    static void drawScene(Canvas c, Art.Artwork art, Ops.Scene sc) {
        c.save();
        c.clipRect(0, 0, SIZE, SIZE);
        drawBackground(c, sc.bg);

        // 1) 塗り
        Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
        fp.setStyle(Paint.Style.FILL);
        List<Art.Shape> shapes = art.shapes;
        for (int i = 0; i < shapes.size(); i++) {
            Art.Shape s = shapes.get(i);
            if (!s.paintable) continue;
            Ops.Fill f = sc.fills.get(i);
            if (f != null) {
                setFillPaint(fp, s, f);
                c.drawPath(s.path, fp);
            } else if (!s.paper) {
                fp.setShader(null);
                fp.setColor(Color.WHITE);
                c.drawPath(s.path, fp);
            }
        }

        // 2) ペン・けしゴム
        if (!sc.strokes.isEmpty()) {
            int layer = c.saveLayer(0, 0, SIZE, SIZE, null);
            for (Ops.Stroke st : sc.strokes) drawStroke(c, st);
            c.restoreToCount(layer);
        }

        // 3) ふちどり線・かざり
        Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeCap(Paint.Cap.ROUND);
        sp.setStrokeJoin(Paint.Join.ROUND);
        sp.setStrokeWidth(art.strokeWidth);
        sp.setColor(art.strokeColor);
        boolean strokes = art.strokeWidth > 0f;
        for (int i = 0; i < shapes.size(); i++) {
            Art.Shape s = shapes.get(i);
            if (s.paintable && !strokes) continue;
            boolean clipped = false;
            if (!art.imported && strokes) {
                // 手前にある図形の下にかくれる線は見せない
                for (int j = i + 1; j < shapes.size(); j++) {
                    Art.Shape o = shapes.get(j);
                    if (!o.paintable || o.paper) continue;
                    if (!RectF.intersects(o.bounds, s.bounds)) continue;
                    if (!clipped) {
                        c.save();
                        clipped = true;
                    }
                    c.clipOutPath(o.path);
                }
            }
            if (!s.paintable && !s.noFill) {
                fp.setShader(null);
                fp.setColor(s.fill);
                c.drawPath(s.path, fp);
            }
            if (strokes) c.drawPath(s.path, sp);
            if (clipped) c.restore();
        }
        c.restore();
    }

    private static void setFillPaint(Paint p, Art.Shape s, Ops.Fill f) {
        p.setShader(null);
        p.setColor(f.color);
        if (f.style == Ops.STYLE_RAINBOW) {
            p.setShader(new LinearGradient(s.bounds.left, s.bounds.top, s.bounds.right, s.bounds.bottom,
                    RAINBOW, null, Shader.TileMode.CLAMP));
        } else if (f.style == Ops.STYLE_GRADIENT) {
            p.setShader(new LinearGradient(0, s.bounds.top, 0, s.bounds.bottom,
                    f.color, mix(f.color, Color.WHITE, 0.62f), Shader.TileMode.CLAMP));
        }
    }

    static void drawStroke(Canvas c, Ops.Stroke st) {
        if (st.n < 2) return;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(st.width);
        if (st.eraser) {
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        } else {
            p.setColor(st.color);
        }
        if (st.n == 2) {
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(st.pts[0], st.pts[1], st.width / 2f, p);
            return;
        }
        Path path = new Path();
        path.moveTo(st.pts[0], st.pts[1]);
        for (int i = 2; i + 1 < st.n; i += 2) {
            float mx = (st.pts[i - 2] + st.pts[i]) / 2f, my = (st.pts[i - 1] + st.pts[i + 1]) / 2f;
            if (i == 2) path.lineTo(mx, my);
            else path.quadTo(st.pts[i - 2], st.pts[i - 1], mx, my);
        }
        path.lineTo(st.pts[st.n - 2], st.pts[st.n - 1]);
        c.drawPath(path, p);
    }

    // ------------------------------------------------------------------
    // 画像にして取り出す
    // ------------------------------------------------------------------

    static Bitmap toBitmap(Art.Artwork art, List<Ops.Op> ops, int px) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(px / SIZE, px / SIZE);
        drawScene(c, art, Ops.Scene.from(ops));
        return b;
    }

    /** 場所あて用: 図形ごとに番号を色にして描いた画像 */
    static Bitmap idMap(Art.Artwork art, int px) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        c.scale(px / SIZE, px / SIZE);
        Paint p = new Paint();
        p.setAntiAlias(false);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < art.shapes.size(); i++) {
            Art.Shape s = art.shapes.get(i);
            if (!s.paintable) continue;
            p.setColor(0xFF000000 | (i + 1));
            c.drawPath(s.path, p);
        }
        return b;
    }
}
