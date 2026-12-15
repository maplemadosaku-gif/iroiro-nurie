package jp.iroiro.nurie;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 画面づくりの小さな道具 */
final class Ui {

    static final int INK = 0xFF494253;
    static final int PAPER = 0xFFFFF8F0;
    static final int PINK = 0xFFFFD6E1;
    static final int MINT = 0xFFCFF1E0;
    static final int SKY = 0xFFCFE6FA;
    static final int BUTTER = 0xFFFFEDB8;
    static final int LILAC = 0xFFE3D9F7;
    static final int ACCENT = 0xFFFF8A65;

    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static GradientDrawable roundedStroke(Context c, int color, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable g = rounded(c, color, radiusDp);
        g.setStroke(dp(c, strokeDp), strokeColor);
        return g;
    }

    static Drawable ripple(Context c, int color, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(0x33000000), rounded(c, color, radiusDp), null);
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView button(Context c, String s, int bg, int fg, float sp, View.OnClickListener l) {
        TextView t = text(c, s, sp, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        t.setBackground(ripple(c, bg, 16));
        t.setOnClickListener(l);
        t.setMinHeight(dp(c, 44));
        return t;
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static LinearLayout.LayoutParams lpw(float weight) {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight);
    }

    static LinearLayout.LayoutParams margins(LinearLayout.LayoutParams p, Context c, float l, float t, float r, float b) {
        p.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        return p;
    }

    // ------------------------------------------------------------------
    // サムネイル（うしろの処理で作る）
    // ------------------------------------------------------------------

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final LruCache<String, Bitmap> THUMBS = new LruCache<>(80);

    static void thumb(ImageView iv, String key, Callable<Bitmap> maker) {
        iv.setTag(key);
        Bitmap b = THUMBS.get(key);
        if (b != null) {
            iv.setImageBitmap(b);
            return;
        }
        iv.setImageDrawable(null);
        POOL.execute(() -> {
            try {
                Bitmap r = maker.call();
                if (r == null) return;
                THUMBS.put(key, r);
                MAIN.post(() -> {
                    if (key.equals(iv.getTag())) iv.setImageBitmap(r);
                });
            } catch (Throwable ignore) {
            }
        });
    }

    static void dropThumbs() {
        THUMBS.evictAll();
    }

    static int parseColor(long argb) {
        return (int) argb;
    }

    static int withAlpha(int color, int a) {
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }
}
