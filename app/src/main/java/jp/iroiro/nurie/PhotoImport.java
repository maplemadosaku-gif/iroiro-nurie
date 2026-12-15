package jp.iroiro.nurie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.InputStream;

/** 写真を読み込んで、PhotoPipeline に渡せる形にする */
final class PhotoImport {

    static final class Decoded {
        Bitmap src;          // 向きをなおした元画像
        int[] gray;
        int[] rgb;
        int x0, y0, x1, y1;
    }

    private PhotoImport() {}

    static Decoded decode(Context ctx, Uri uri) throws Exception {
        final int n = PhotoPipeline.N;
        final int margin = 32;
        final int box = n - margin * 2;

        BitmapFactory.Options bo = new BitmapFactory.Options();
        bo.inJustDecodeBounds = true;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bo);
        }
        if (bo.outWidth <= 0 || bo.outHeight <= 0) throw new IllegalStateException("画像を読めませんでした");
        int sample = 1;
        while (Math.max(bo.outWidth, bo.outHeight) / (sample * 2) >= box) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample;
        Bitmap src;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            src = BitmapFactory.decodeStream(in, null, o2);
        }
        if (src == null) throw new IllegalStateException("画像を読めませんでした");

        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in != null) {
                orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL);
            }
        } catch (Exception ignore) {
        }
        Matrix m = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90: m.postRotate(90); break;
            case ExifInterface.ORIENTATION_ROTATE_180: m.postRotate(180); break;
            case ExifInterface.ORIENTATION_ROTATE_270: m.postRotate(270); break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: m.postScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: m.postRotate(90); m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: m.postRotate(270); m.postScale(-1, 1); break;
            default: break;
        }
        if (!m.isIdentity()) {
            Bitmap r = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
            if (r != src) src.recycle();
            src = r;
        }

        Decoded d = new Decoded();
        d.src = src;
        return d;
    }

    /** 作業用の 1024x1024 に収める。線画のときは、まわりの白いところを切り落として絵を大きく使う */
    private static void prepare(Decoded d, boolean crop) {
        final int n = PhotoPipeline.N;
        final int margin = 32;
        final int box = n - margin * 2;
        Bitmap src = d.src;
        int sx0 = 0, sy0 = 0, sw = src.getWidth(), sh = src.getHeight();
        if (crop) {
            int[] bb = darkBounds(src);
            if (bb != null) {
                sx0 = bb[0];
                sy0 = bb[1];
                sw = bb[2] - bb[0] + 1;
                sh = bb[3] - bb[1] + 1;
            }
        }
        float sc = Math.min((float) box / sw, (float) box / sh);
        int w = Math.max(8, Math.round(sw * sc)), h = Math.max(8, Math.round(sh * sc));
        int x0 = (n - w) / 2, y0 = (n - h) / 2;

        Bitmap canvasBmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(canvasBmp);
        c.drawColor(Color.WHITE);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        c.drawBitmap(src, new android.graphics.Rect(sx0, sy0, sx0 + sw, sy0 + sh),
                new android.graphics.Rect(x0, y0, x0 + w, y0 + h), p);

        int[] px = new int[n * n];
        canvasBmp.getPixels(px, 0, n, 0, 0, n, n);
        canvasBmp.recycle();
        d.gray = new int[n * n];
        d.rgb = new int[n * n];
        for (int i = 0; i < px.length; i++) {
            int v = px[i];
            int r = (v >> 16) & 255, g = (v >> 8) & 255, b = v & 255;
            d.rgb[i] = v & 0xFFFFFF;
            d.gray[i] = (int) (0.299f * r + 0.587f * g + 0.114f * b + 0.5f);
        }
        d.x0 = x0;
        d.y0 = y0;
        d.x1 = x0 + w;
        d.y1 = y0 + h;
    }

    /** 暗い画素がある範囲（[左,上,右,下]）。ほぼ全体なら null */
    private static int[] darkBounds(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int step = Math.max(1, Math.max(w, h) / 700);
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        int[] row = new int[w];
        for (int y = 0; y < h; y += step) {
            src.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x += step) {
                int v = row[x];
                int g = (int) (0.299f * ((v >> 16) & 255) + 0.587f * ((v >> 8) & 255) + 0.114f * (v & 255));
                if (Color.alpha(v) > 128 && g < 170) {
                    if (x < x0) x0 = x;
                    if (x > x1) x1 = x;
                    if (y < y0) y0 = y;
                    if (y > y1) y1 = y;
                }
            }
        }
        if (x1 < 0) return null;
        int mx = (int) ((x1 - x0) * 0.02f) + step * 2, my = (int) ((y1 - y0) * 0.02f) + step * 2;
        x0 = Math.max(0, x0 - mx);
        y0 = Math.max(0, y0 - my);
        x1 = Math.min(w - 1, x1 + mx);
        y1 = Math.min(h - 1, y1 + my);
        if ((x1 - x0 + 1) > w * 0.97f && (y1 - y0 + 1) > h * 0.97f) return null;
        return new int[]{x0, y0, x1, y1};
    }

    static String convert(Decoded d, int mode, int strength, String title) {
        synchronized (d) {
            prepare(d, mode == PhotoPipeline.MODE_LINE);
            PhotoPipeline.Result r = PhotoPipeline.run(d.gray, d.rgb, d.x0, d.y0, d.x1, d.y1, mode, strength, title);
            return r.svg;
        }
    }
}
