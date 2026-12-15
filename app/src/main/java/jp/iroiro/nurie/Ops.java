package jp.iroiro.nurie;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** ぬった操作の記録（やりなおし・保存に使う） */
final class Ops {

    static final int STYLE_SOLID = 0, STYLE_RAINBOW = 1, STYLE_GRADIENT = 2;

    static final int BG_PLAIN = 0, BG_VSTRIPE = 1, BG_HSTRIPE = 2, BG_GRADIENT = 3, BG_DOTS = 4,
            BG_GINGHAM = 5, BG_DIAGONAL = 6, BG_CHECK = 7, BG_STARS = 8;

    static final String[] BG_NAMES = {"むじ", "たてしま", "よこしま", "グラデ", "みずたま", "ギンガム", "ななめ", "チェック", "ほし"};

    abstract static class Op {
        abstract JSONObject toJson() throws Exception;
    }

    static final class Background extends Op {
        final int pattern, primary, secondary;

        Background(int pattern, int primary, int secondary) {
            this.pattern = pattern;
            this.primary = primary;
            this.secondary = secondary;
        }

        JSONObject toJson() throws Exception {
            return new JSONObject().put("t", "bg").put("p", pattern).put("a", primary).put("b", secondary);
        }
    }

    /** color == 0 のときは「塗りをけす」 */
    static final class Fill extends Op {
        final int shape, color, style;

        Fill(int shape, int color, int style) {
            this.shape = shape;
            this.color = color;
            this.style = style;
        }

        JSONObject toJson() throws Exception {
            return new JSONObject().put("t", "fill").put("s", shape).put("c", color).put("y", style);
        }
    }

    static final class Stroke extends Op {
        final int color;
        final float width;
        final boolean eraser;
        float[] pts = new float[64];
        int n;   // 座標の数（x,y で 2 つ）

        Stroke(int color, float width, boolean eraser) {
            this.color = color;
            this.width = width;
            this.eraser = eraser;
        }

        void add(float x, float y) {
            if (n + 2 > pts.length) pts = java.util.Arrays.copyOf(pts, pts.length * 2);
            pts[n++] = x;
            pts[n++] = y;
        }

        JSONObject toJson() throws Exception {
            JSONArray a = new JSONArray();
            for (int i = 0; i < n; i++) a.put(Math.round(pts[i] * 10f) / 10.0);
            return new JSONObject().put("t", "stroke").put("c", color).put("w", width)
                    .put("e", eraser).put("p", a);
        }
    }

    static Op fromJson(JSONObject o) throws Exception {
        String t = o.getString("t");
        switch (t) {
            case "bg":
                return new Background(o.getInt("p"), o.getInt("a"), o.getInt("b"));
            case "fill":
                return new Fill(o.getInt("s"), o.getInt("c"), o.optInt("y", 0));
            case "stroke": {
                Stroke s = new Stroke(o.getInt("c"), (float) o.getDouble("w"), o.optBoolean("e"));
                JSONArray a = o.getJSONArray("p");
                for (int i = 0; i + 1 < a.length(); i += 2) s.add((float) a.getDouble(i), (float) a.getDouble(i + 1));
                return s;
            }
            default:
                return null;
        }
    }

    static JSONArray toJson(List<Op> ops) throws Exception {
        JSONArray a = new JSONArray();
        for (Op op : ops) a.put(op.toJson());
        return a;
    }

    static List<Op> listFromJson(JSONArray a) {
        List<Op> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            try {
                Op op = fromJson(a.getJSONObject(i));
                if (op != null) out.add(op);
            } catch (Exception ignore) {
            }
        }
        return out;
    }

    /** 操作のならびから「いまの絵の状態」を作る */
    static final class Scene {
        Background bg = new Background(BG_PLAIN, -1, -8337185);
        final Map<Integer, Fill> fills = new HashMap<>();
        final List<Stroke> strokes = new ArrayList<>();

        static Scene from(List<Op> ops) {
            Scene s = new Scene();
            for (Op op : ops) {
                if (op instanceof Background) {
                    s.bg = (Background) op;
                } else if (op instanceof Fill) {
                    Fill f = (Fill) op;
                    if (f.color == 0) s.fills.remove(f.shape);
                    else s.fills.put(f.shape, f);
                } else if (op instanceof Stroke) {
                    s.strokes.add((Stroke) op);
                }
            }
            return s;
        }
    }
}
