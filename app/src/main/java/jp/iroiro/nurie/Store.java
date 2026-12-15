package jp.iroiro.nurie;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** 保存まわり（ぬりかけの絵・できた絵・じぶんのえ・せってい） */
final class Store {

    static final String PERSONAL_PREFIX = "my_";

    static final class Work {
        String id = UUID.randomUUID().toString().substring(0, 12);
        String artId = "";
        long updated = System.currentTimeMillis();
        boolean finished;
        List<Ops.Op> ops = new ArrayList<>();
    }

    private final File works;
    private final File personal;
    private final SharedPreferences prefs;

    Store(Context ctx) {
        works = new File(ctx.getFilesDir(), "works");
        personal = new File(ctx.getFilesDir(), "personal");
        works.mkdirs();
        personal.mkdirs();
        prefs = ctx.getSharedPreferences("nurie", Context.MODE_PRIVATE);
    }

    // ---- せってい ----
    boolean vibration() { return prefs.getBoolean("vibration", true); }
    boolean keepScreenOn() { return prefs.getBoolean("keepScreenOn", false); }
    boolean regionButtons() { return prefs.getBoolean("regionButtons", false); }
    void setVibration(boolean v) { prefs.edit().putBoolean("vibration", v).apply(); }
    void setKeepScreenOn(boolean v) { prefs.edit().putBoolean("keepScreenOn", v).apply(); }
    void setRegionButtons(boolean v) { prefs.edit().putBoolean("regionButtons", v).apply(); }

    // ---- ぬった絵 ----
    void save(Work w) {
        try {
            w.updated = System.currentTimeMillis();
            JSONObject o = new JSONObject();
            o.put("id", w.id).put("artId", w.artId).put("updated", w.updated)
                    .put("finished", w.finished).put("ops", Ops.toJson(w.ops));
            write(new File(works, w.id + ".json"), o.toString());
        } catch (Exception ignore) {
        }
    }

    Work load(File f) {
        try {
            JSONObject o = new JSONObject(Art.readFile(f));
            Work w = new Work();
            w.id = o.getString("id");
            w.artId = o.getString("artId");
            w.updated = o.optLong("updated");
            w.finished = o.optBoolean("finished");
            w.ops = Ops.listFromJson(o.getJSONArray("ops"));
            return w;
        } catch (Exception e) {
            return null;
        }
    }

    /** 新しい順 */
    List<Work> list(boolean finished) {
        List<Work> out = new ArrayList<>();
        File[] fs = works.listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (!f.getName().endsWith(".json")) continue;
                Work w = load(f);
                if (w != null && w.finished == finished) out.add(w);
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.updated, a.updated));
        return out;
    }

    void delete(String id) {
        new File(works, id + ".json").delete();
    }

    void clearWorks() {
        File[] fs = works.listFiles();
        if (fs != null) for (File f : fs) f.delete();
    }

    // ---- じぶんのえ（写真から作った絵） ----
    String newPersonalId() {
        return PERSONAL_PREFIX + UUID.randomUUID().toString().substring(0, 10);
    }

    void savePersonal(String id, String svg) {
        try {
            write(new File(personal, id + ".svg"), svg);
            Art.forget(id);
        } catch (Exception ignore) {
        }
    }

    List<String> personalIds() {
        List<File> fs = new ArrayList<>();
        File[] all = personal.listFiles();
        if (all != null) {
            for (File f : all) if (f.getName().endsWith(".svg")) fs.add(f);
        }
        Collections.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        List<String> ids = new ArrayList<>();
        for (File f : fs) ids.add(f.getName().substring(0, f.getName().length() - 4));
        return ids;
    }

    void deletePersonal(String id) {
        new File(personal, id + ".svg").delete();
        Art.forget(id);
    }

    private static void write(File f, String text) throws Exception {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(f)) {
            f.delete();
            tmp.renameTo(f);
        }
    }
}
