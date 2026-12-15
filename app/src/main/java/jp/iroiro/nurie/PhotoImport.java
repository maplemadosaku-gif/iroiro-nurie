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

        float sc = Math.min((float) box / src.getWidth(), (float) box / src.getHeight());
        int w = Math.max(8, Math.round(src.getWidth() * sc)), h = Math.max(8, Math.round(src.getHeight() * sc));
        int x0 = (n - w) / 2, y0 = (n - h) / 2;

        Bitmap canvasBmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(canvasBmp);
        c.drawColor(Color.WHITE);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        c.drawBitmap(src, null, new android.graphics.Rect(x0, y0, x0 + w, y0 + h), p);
        src.recycle();

        int[] px = new int[n * n];
        canvasBmp.getPixels(px, 0, n, 0, 0, n, n);
        canvasBmp.recycle();
        Decoded d = new Decoded();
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
        return d;
    }

    static String convert(Decoded d, int mode, int strength, String title) {
        PhotoPipeline.Result r = PhotoPipeline.run(d.gray, d.rgb, d.x0, d.y0, d.x1, d.y1, mode, strength, title);
        return r.svg;
    }
}
