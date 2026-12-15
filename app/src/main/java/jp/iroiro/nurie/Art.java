package jp.iroiro.nurie;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.RectF;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** ぬりえの絵（図形のあつまり） */
final class Art {

    static final class Shape {
        final String id;
        final String label;
        final Path path;
        final boolean paintable;
        final boolean paper;      // 何も塗っていないときは背景がすけて見える
        final int fill;           // 塗り色（noFill のときは無効）
        final boolean noFill;
        final RectF bounds = new RectF();

        Shape(String id, String label, Path path, boolean paintable, boolean paper, int fill, boolean noFill) {
            this.id = id;
            this.label = label;
            this.path = path;
            this.paintable = paintable;
            this.paper = paper;
            this.fill = fill;
            this.noFill = noFill;
            path.computeBounds(bounds, true);
        }
    }

    static final class Artwork {
        String id = "";
        String title = "";
        String emoji = "🎨";
        List<String> categories = new ArrayList<>();
        final List<Shape> shapes = new ArrayList<>();
        int strokeColor = 0xFF494253;
        float strokeWidth = 5f;
        boolean imported;

        int paintableCount() {
            int c = 0;
            for (Shape s : shapes) if (s.paintable) c++;
            return c;
        }
    }

    static final class Entry {
        String id, title, emoji, asset;
        List<String> categories = new ArrayList<>();
    }

    private static final Pattern PATH_TAG = Pattern.compile("<path\\s([^>]*?)/?>", Pattern.DOTALL);
    private static final Pattern ATTR = Pattern.compile("([\\w:-]+)\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern ROOT = Pattern.compile("<svg\\s([^>]*)>", Pattern.DOTALL);
    private static final Pattern TITLE = Pattern.compile("<title>([^<]*)</title>");

    private static Map<String, String> attrs(String text) {
        Map<String, String> m = new HashMap<>();
        Matcher a = ATTR.matcher(text);
        while (a.find()) m.put(a.group(1), a.group(2));
        return m;
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
    }

    private static int color(String v, int def) {
        if (v == null || v.equals("none")) return def;
        try {
            return Color.parseColor(v);
        } catch (IllegalArgumentException e) {
            return def;
        }
    }

    static Artwork parse(String id, String svg, boolean imported) {
        Artwork art = new Artwork();
        art.id = id;
        art.imported = imported;
        Matcher r = ROOT.matcher(svg);
        if (r.find()) {
            Map<String, String> ra = attrs(r.group(1));
            art.strokeColor = color(ra.get("stroke"), art.strokeColor) | 0xFF000000;
            String sw = ra.get("stroke-width");
            if (sw != null) {
                try {
                    art.strokeWidth = Float.parseFloat(sw);
                } catch (NumberFormatException ignore) {
                }
            }
        }
        Matcher t = TITLE.matcher(svg);
        if (t.find()) art.title = unescape(t.group(1));
        Matcher m = PATH_TAG.matcher(svg);
        int n = 0;
        while (m.find()) {
            Map<String, String> a = attrs(m.group(1));
            String d = a.get("d");
            if (d == null || d.isEmpty()) continue;
            boolean eo = "evenodd".equals(a.get("fill-rule"));
            Path p = SvgPath.parse(d, eo);
            String fill = a.get("fill");
            boolean noFill = fill == null || fill.equals("none");
            boolean paintable = "true".equals(a.get("data-paintable"));
            boolean paper = "true".equals(a.get("data-paper"));
            String sid = a.get("id");
            String label = a.get("data-label");
            art.shapes.add(new Shape(sid != null ? sid : "s" + n, label != null ? unescape(label) : "", p,
                    paintable, paper, noFill ? 0 : (color(fill, Color.WHITE) | 0xFF000000), noFill));
            n++;
        }
        return art;
    }

    // ------------------------------------------------------------------
    // 目次と読み込み
    // ------------------------------------------------------------------

    private static List<Entry> catalog;
    private static final Map<String, Artwork> cache = new HashMap<>();

    static synchronized List<Entry> catalog(Context ctx) {
        if (catalog != null) return catalog;
        List<Entry> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(readAsset(ctx, "catalog.json"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Entry e = new Entry();
                e.id = o.getString("id");
                e.title = o.getString("title");
                e.emoji = o.optString("emoji", "🎨");
                e.asset = o.getString("asset");
                JSONArray cs = o.optJSONArray("categories");
                if (cs != null) for (int k = 0; k < cs.length(); k++) e.categories.add(cs.getString(k));
                out.add(e);
            }
        } catch (Exception ignore) {
        }
        catalog = out;
        return out;
    }

    static Entry entry(Context ctx, String id) {
        for (Entry e : catalog(ctx)) if (e.id.equals(id)) return e;
        return null;
    }

    static synchronized Artwork load(Context ctx, String id) {
        Artwork a = cache.get(id);
        if (a != null) return a;
        try {
            if (id.startsWith(Store.PERSONAL_PREFIX)) {
                String svg = readFile(new File(new File(ctx.getFilesDir(), "personal"), id + ".svg"));
                a = parse(id, svg, true);
                a.emoji = "🖼️";
                a.categories.add("personal");
            } else {
                Entry e = entry(ctx, id);
                if (e == null) return null;
                a = parse(id, readAsset(ctx, e.asset), false);
                a.title = e.title;
                a.emoji = e.emoji;
                a.categories = e.categories;
            }
        } catch (Exception ex) {
            return null;
        }
        if (cache.size() > 24) cache.clear();
        cache.put(id, a);
        return a;
    }

    static synchronized void forget(String id) {
        cache.remove(id);
    }

    private static String readAsset(Context ctx, String name) throws Exception {
        try (InputStream in = ctx.getAssets().open(name)) {
            return readAll(in);
        }
    }

    static String readFile(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            return readAll(in);
        }
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toString("UTF-8");
    }
}
