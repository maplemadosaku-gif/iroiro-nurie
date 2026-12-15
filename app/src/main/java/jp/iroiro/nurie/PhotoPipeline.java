package jp.iroiro.nurie;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 写真 / 線画 → ぬりえ の変換処理（Android に依存しない純 Java）。
 *
 * 1024x1024 の作業キャンバスで
 *   線の抽出 → ごみ取り → すき間とじ → 細い線に整える（骨格化）→ 一定の太さに描き直し
 *   → 領域わけ → 小さすぎる領域は隣へ合体 → なめらかなベクター輪郭にする
 * という流れで SVG 文字列を作る。
 */
public final class PhotoPipeline {

    public static final int N = 1024;
    public static final int MODE_LINE = 0;
    public static final int MODE_PHOTO = 1;

    /** 線の太さ（半径, px）。 1024px 中で 7px = 400 座標系でおよそ 2.7 */
    private static final int LINE_R = 3;
    /** この面積(px)より小さい領域は塗りにくいので隣の領域へ合体させる */
    private static final int MIN_REGION_LINE = 160;
    private static final int MIN_REGION_PHOTO = 900;
    private static final int MIN_SEGMENT = 6000;
    private static final int MAX_REGIONS = 240;

    private PhotoPipeline() {}

    public static final class Result {
        public int[] label;        // 各ピクセルの領域番号（全面を隙間なく埋める）
        public int count;          // 領域数
        public boolean[] exterior; // 外側の領域か
        public boolean[] line;     // 線のマスク
        public String svg;
    }

    // ------------------------------------------------------------------
    // 入口
    // ------------------------------------------------------------------

    /**
     * @param gray 0..255 の輝度, N*N。 余白は 255（白）にしておく
     * @param rgb  0xRRGGBB, N*N（写真モードの色分けに使う）
     * @param x0,y0,x1,y1 写真が入っている四角（x1,y1 は含まない）
     * @param mode MODE_LINE / MODE_PHOTO
     * @param strength 0..2（大きいほど線や領域が多く出る）
     */
    public static Result run(int[] gray, int[] rgb, int x0, int y0, int x1, int y1,
                             int mode, int strength, String title) {
        int n = N;
        strength = Math.max(0, Math.min(2, strength));
        boolean photo = mode == MODE_PHOTO;

        boolean[] ink = photo ? detectPhoto(gray, strength) : detectLine(gray, strength);
        // 余白と枠の外は何も無い
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (x < x0 + 2 || x >= x1 - 2 || y < y0 + 2 || y >= y1 - 2) ink[y * n + x] = false;
            }
        }

        boolean[] bnd = null;
        if (photo) {
            // 色で領域わけ → 境目を線にする（かならず閉じた領域になる）
            int[] seg = segmentPhoto(rgb, x0, y0, x1, y1, strength);
            bnd = boundaryMask(seg);
            boolean[] near = dilateSq(bnd, 9, false);
            for (int i = 0; i < n * n; i++) if (near[i]) ink[i] = false;
            removeSmall(ink, 70);
        } else {
            removeSmall(ink, 10);   // 細かい目・口も残す
        }

        int closeR = photo ? 3 : 2;
        boolean[] closed = dilateSq(ink, closeR, false);
        closed = erodeSq(closed, closeR, true);
        fillHoles(closed, photo ? 110 : 20);

        boolean[] thick = null;
        if (!photo) {
            // 太い黒ベタ（髪など）はそのまま残す
            thick = erodeSq(closed, 5, false);
            thick = dilateSq(thick, 5, false);
        }

        boolean[] skel = zhangSuen(closed);

        // 元の線の太さをはかって、描き直す線の太さを決める
        int lineR = LINE_R;
        if (!photo) {
            int inkArea = 0, skelLen = 0;
            for (int i = 0; i < n * n; i++) {
                if (closed[i]) inkArea++;
                if (skel[i]) skelLen++;
            }
            float w = skelLen > 0 ? (float) inkArea / skelLen : 3f;
            lineR = w <= 4.2f ? 1 : (w <= 6.5f ? 2 : 3);
        }

        // 短い線（目・口）は残し、ごみだけ消す
        removeSmall8(skel, photo ? 40 : 5);
        if (!photo) keepSmallBlobs(ink, skel);
        if (bnd != null) for (int i = 0; i < n * n; i++) if (bnd[i]) skel[i] = true;

        // 絵のまわりの枠
        drawFrame(skel, x0, y0, x1, y1);
        bridgeGaps(skel, photo ? 16 : 30, photo ? 3 : 14);

        boolean[] line = dilateDisk(skel, lineR);
        if (thick != null) for (int i = 0; i < n * n; i++) if (thick[i]) line[i] = true;
        if (smallBlobs != null) {
            for (int i = 0; i < n * n; i++) if (smallBlobs[i]) line[i] = true;
            smallBlobs = null;
        }

        return buildRegions(line, photo ? MIN_REGION_PHOTO : MIN_REGION_LINE, title);
    }

    private static boolean[] smallBlobs;

    /** 骨格が消えてしまった小さな点（目など）を、そのままの形で残す */
    private static void keepSmallBlobs(boolean[] ink, boolean[] skel) {
        int[] comp = new int[N * N];
        IntBuf areas = new IntBuf();
        int cc = labelComponents(ink, true, true, comp, areas, null);
        boolean[] has = new boolean[cc];
        for (int i = 0; i < comp.length; i++) if (skel[i] && comp[i] >= 0) has[comp[i]] = true;
        boolean[] out = new boolean[N * N];
        for (int i = 0; i < comp.length; i++) {
            int c = comp[i];
            if (c >= 0 && !has[c] && areas.get(c) >= 10 && areas.get(c) < 160) out[i] = true;
        }
        smallBlobs = out;
    }

    // ------------------------------------------------------------------
    // 写真の色わけ（k-means）
    // ------------------------------------------------------------------

    /** 返り値: N*N の領域番号（写真の外は -1）。 小さな領域は隣に合体済み */
    private static int[] segmentPhoto(int[] rgb, int x0, int y0, int x1, int y1, int strength) {
        final int s = 512, f = N / s;
        float[] cr = new float[s * s], cg = new float[s * s], cb = new float[s * s];
        for (int y = 0; y < s; y++) {
            for (int x = 0; x < s; x++) {
                float r = 0, g = 0, b = 0;
                for (int dy = 0; dy < f; dy++) {
                    for (int dx = 0; dx < f; dx++) {
                        int p = rgb[(y * f + dy) * N + x * f + dx];
                        r += (p >> 16) & 255;
                        g += (p >> 8) & 255;
                        b += p & 255;
                    }
                }
                cr[y * s + x] = r / (f * f);
                cg[y * s + x] = g / (f * f);
                cb[y * s + x] = b / (f * f);
            }
        }
        // 細かい模様をならす
        for (int i = 0; i < 2; i++) {
            cr = boxBlurWH(cr, s, s, 2);
            cg = boxBlurWH(cg, s, s, 2);
            cb = boxBlurWH(cb, s, s, 2);
        }
        int sx0 = x0 / f + 1, sy0 = y0 / f + 1, sx1 = x1 / f - 1, sy1 = y1 / f - 1;
        int cnt = 0;
        for (int y = sy0; y < sy1; y++) for (int x = sx0; x < sx1; x++) cnt++;
        if (cnt <= 0) {
            int[] none = new int[N * N];
            Arrays.fill(none, -1);
            return none;
        }
        float[] px = new float[cnt], py = new float[cnt], pz = new float[cnt];
        int[] idx = new int[cnt];
        int c = 0;
        for (int y = sy0; y < sy1; y++) {
            for (int x = sx0; x < sx1; x++) {
                int i = y * s + x;
                px[c] = cr[i] * 0.55f;   // 目の感じ方にあわせた重み
                py[c] = cg[i] * 0.75f;
                pz[c] = cb[i] * 0.40f;
                idx[c++] = i;
            }
        }
        int k = 5 + 2 * strength;   // 色の数
        float[] kx = new float[k], ky = new float[k], kz = new float[k];
        // いちばん遠い色を順にえらぶ
        kx[0] = px[cnt / 2];
        ky[0] = py[cnt / 2];
        kz[0] = pz[cnt / 2];
        float[] dmin = new float[cnt];
        Arrays.fill(dmin, Float.MAX_VALUE);
        for (int j = 1; j < k; j++) {
            int best = 0;
            float bd = -1;
            for (int i = 0; i < cnt; i++) {
                float dx = px[i] - kx[j - 1], dy = py[i] - ky[j - 1], dz = pz[i] - kz[j - 1];
                float d = dx * dx + dy * dy + dz * dz;
                if (d < dmin[i]) dmin[i] = d;
                if (dmin[i] > bd) {
                    bd = dmin[i];
                    best = i;
                }
            }
            kx[j] = px[best];
            ky[j] = py[best];
            kz[j] = pz[best];
        }
        int[] asg = new int[cnt];
        for (int it = 0; it < 10; it++) {
            float[] sx = new float[k], sy = new float[k], sz = new float[k];
            int[] sn = new int[k];
            for (int i = 0; i < cnt; i++) {
                int bj = 0;
                float bd = Float.MAX_VALUE;
                for (int j = 0; j < k; j++) {
                    float dx = px[i] - kx[j], dy = py[i] - ky[j], dz = pz[i] - kz[j];
                    float d = dx * dx + dy * dy + dz * dz;
                    if (d < bd) {
                        bd = d;
                        bj = j;
                    }
                }
                asg[i] = bj;
                sx[bj] += px[i];
                sy[bj] += py[i];
                sz[bj] += pz[i];
                sn[bj]++;
            }
            for (int j = 0; j < k; j++) {
                if (sn[j] > 0) {
                    kx[j] = sx[j] / sn[j];
                    ky[j] = sy[j] / sn[j];
                    kz[j] = sz[j] / sn[j];
                }
            }
        }
        // 色ごとの「確からしさ」をぼかして、境目をなめらかにする
        int[] lab512 = new int[s * s];
        Arrays.fill(lab512, -1);
        float[] bestP = new float[s * s];
        Arrays.fill(bestP, -1f);
        for (int j = 0; j < k; j++) {
            float[] pr = new float[s * s];
            for (int i = 0; i < cnt; i++) if (asg[i] == j) pr[idx[i]] = 1f;
            pr = boxBlurWH(pr, s, s, 5);
            pr = boxBlurWH(pr, s, s, 5);
            for (int i = 0; i < cnt; i++) {
                int q = idx[i];
                if (pr[q] > bestP[q]) {
                    bestP[q] = pr[q];
                    lab512[q] = j;
                }
            }
        }
        int[] seg = new int[N * N];
        Arrays.fill(seg, -1);
        for (int y = y0 + 2 * f; y < y1 - 2 * f; y++) {
            for (int x = x0 + 2 * f; x < x1 - 2 * f; x++) {
                seg[y * N + x] = lab512[(y / f) * s + x / f];
            }
        }
        return mergeSmallSegments(seg, MIN_SEGMENT);
    }

    /** 同じ色でつながった塊に分けて、小さい塊は近くの大きい塊へ合体 */
    private static int[] mergeSmallSegments(int[] seg, int minArea) {
        int n = N;
        int[] comp = new int[n * n];
        Arrays.fill(comp, -1);
        IntBuf areas = new IntBuf();
        int[] stack = new int[n * n];
        int count = 0;
        for (int st = 0; st < n * n; st++) {
            if (seg[st] < 0 || comp[st] >= 0) continue;
            int sp = 0;
            stack[sp++] = st;
            comp[st] = count;
            int area = 0;
            int v = seg[st];
            while (sp > 0) {
                int p = stack[--sp];
                area++;
                int x = p % n, y = p / n;
                if (x > 0 && comp[p - 1] < 0 && seg[p - 1] == v) { comp[p - 1] = count; stack[sp++] = p - 1; }
                if (x < n - 1 && comp[p + 1] < 0 && seg[p + 1] == v) { comp[p + 1] = count; stack[sp++] = p + 1; }
                if (y > 0 && comp[p - n] < 0 && seg[p - n] == v) { comp[p - n] = count; stack[sp++] = p - n; }
                if (y < n - 1 && comp[p + n] < 0 && seg[p + n] == v) { comp[p + n] = count; stack[sp++] = p + n; }
            }
            areas.add(area);
            count++;
        }
        int[] out = new int[n * n];
        int[] queue = new int[n * n];
        int qt = 0, qh = 0;
        for (int i = 0; i < n * n; i++) {
            int c = comp[i];
            if (c >= 0 && areas.get(c) >= minArea) {
                out[i] = c;
                queue[qt++] = i;
            } else {
                out[i] = -1;
            }
        }
        boolean[] inside = new boolean[n * n];
        for (int i = 0; i < n * n; i++) inside[i] = seg[i] >= 0;
        while (qh < qt) {
            int p = queue[qh++];
            int x = p % n, y = p / n;
            int l = out[p];
            if (x > 0 && inside[p - 1] && out[p - 1] < 0) { out[p - 1] = l; queue[qt++] = p - 1; }
            if (x < n - 1 && inside[p + 1] && out[p + 1] < 0) { out[p + 1] = l; queue[qt++] = p + 1; }
            if (y > 0 && inside[p - n] && out[p - n] < 0) { out[p - n] = l; queue[qt++] = p - n; }
            if (y < n - 1 && inside[p + n] && out[p + n] < 0) { out[p + n] = l; queue[qt++] = p + n; }
        }
        return out;
    }

    /** となりあう領域の境目 1px */
    private static boolean[] boundaryMask(int[] seg) {
        int n = N;
        boolean[] b = new boolean[n * n];
        for (int y = 0; y < n - 1; y++) {
            for (int x = 0; x < n - 1; x++) {
                int p = y * n + x;
                int l = seg[p];
                if (l < 0) continue;
                int r = seg[p + 1], d = seg[p + n];
                if (r >= 0 && r != l) b[p] = true;
                if (d >= 0 && d != l) b[p] = true;
            }
        }
        return b;
    }

    // ------------------------------------------------------------------
    // 線の抽出
    // ------------------------------------------------------------------

    private static boolean[] detectLine(int[] g, int strength) {
        int n = N;
        float[] f = new float[n * n];
        for (int i = 0; i < f.length; i++) f[i] = g[i];
        float[] mean = gauss(f, 9);
        float tg = 120f + 35f * strength;
        float c = 12f - 3f * strength;
        boolean[] ink = new boolean[n * n];
        for (int i = 0; i < ink.length; i++) {
            float v = f[i];
            ink[i] = v < tg && v < mean[i] - c;
        }
        return ink;
    }

    private static boolean[] detectPhoto(int[] g, int strength) {
        int n = N;
        float[] f = new float[n * n];
        for (int i = 0; i < f.length; i++) f[i] = g[i];
        float[] b1 = gauss(f, 2);   // 細かい模様はここでぼかす
        float[] b2 = gauss(f, 4);
        float[] b3 = gauss(f, 8);
        float eps = 6.0f - 1.5f * strength;
        boolean[] ink = new boolean[n * n];
        for (int i = 0; i < ink.length; i++) {
            float d1 = b1[i] - b2[i];
            float d2 = b2[i] - b3[i];
            // 細い輪郭 + 大きな明暗の境目
            ink[i] = d1 < -eps || d2 < -(eps * 1.5f);
        }
        return ink;
    }

    /** 3回の箱ぼかしでガウスぼかしに近づける */
    private static float[] gauss(float[] src, int r) {
        float[] a = boxBlur(src, r);
        a = boxBlur(a, r);
        return boxBlur(a, r);
    }

    private static float[] boxBlur(float[] src, int r) {
        return boxBlurWH(src, N, N, r);
    }

    private static float[] boxBlurWH(float[] src, int w, int h, int r) {
        float[] tmp = new float[w * h];
        float[] out = new float[w * h];
        float inv = 1f / (2 * r + 1);
        for (int y = 0; y < h; y++) {
            int row = y * w;
            float sum = 0;
            for (int k = -r; k <= r; k++) sum += src[row + clampTo(k, w)];
            for (int x = 0; x < w; x++) {
                tmp[row + x] = sum * inv;
                sum += src[row + clampTo(x + r + 1, w)] - src[row + clampTo(x - r, w)];
            }
        }
        for (int x = 0; x < w; x++) {
            float sum = 0;
            for (int k = -r; k <= r; k++) sum += tmp[clampTo(k, h) * w + x];
            for (int y = 0; y < h; y++) {
                out[y * w + x] = sum * inv;
                sum += tmp[clampTo(y + r + 1, h) * w + x] - tmp[clampTo(y - r, h) * w + x];
            }
        }
        return out;
    }

    private static int clampTo(int v, int size) {
        return v < 0 ? 0 : (v >= size ? size - 1 : v);
    }

    // ------------------------------------------------------------------
    // 2値画像の道具
    // ------------------------------------------------------------------

    private static boolean[] dilateSq(boolean[] m, int r, boolean outside) {
        return maxMin(m, r, true, outside);
    }

    private static boolean[] erodeSq(boolean[] m, int r, boolean outside) {
        return maxMin(m, r, false, outside);
    }

    /** 正方形の最大/最小フィルタ（縦横に分けて計算） */
    private static boolean[] maxMin(boolean[] m, int r, boolean isMax, boolean outside) {
        int n = N;
        boolean[] tmp = new boolean[n * n];
        boolean[] out = new boolean[n * n];
        for (int y = 0; y < n; y++) {
            int row = y * n;
            // 横方向: 窓の中の true の数を数える
            int cnt = 0;
            for (int k = -r; k <= r; k++) if (at(m, row, k, outside)) cnt++;
            for (int x = 0; x < n; x++) {
                tmp[row + x] = isMax ? cnt > 0 : cnt == 2 * r + 1;
                if (at(m, row, x + r + 1, outside)) cnt++;
                if (at(m, row, x - r, outside)) cnt--;
            }
        }
        for (int x = 0; x < n; x++) {
            int cnt = 0;
            for (int k = -r; k <= r; k++) if (atCol(tmp, x, k, outside)) cnt++;
            for (int y = 0; y < n; y++) {
                out[y * n + x] = isMax ? cnt > 0 : cnt == 2 * r + 1;
                if (atCol(tmp, x, y + r + 1, outside)) cnt++;
                if (atCol(tmp, x, y - r, outside)) cnt--;
            }
        }
        return out;
    }

    private static boolean at(boolean[] m, int row, int x, boolean outside) {
        return (x < 0 || x >= N) ? outside : m[row + x];
    }

    private static boolean atCol(boolean[] m, int x, int y, boolean outside) {
        return (y < 0 || y >= N) ? outside : m[y * N + x];
    }

    /** 点を中心にした円盤で太らせる（点の数が少ない前提） */
    private static boolean[] dilateDisk(boolean[] m, int r) {
        int n = N;
        boolean[] out = new boolean[n * n];
        int[] dx = new int[(2 * r + 1) * (2 * r + 1)];
        int[] dy = new int[dx.length];
        int c = 0;
        for (int y = -r; y <= r; y++) {
            for (int x = -r; x <= r; x++) {
                if (x * x + y * y <= r * r + r / 2) {
                    dx[c] = x;
                    dy[c] = y;
                    c++;
                }
            }
        }
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (!m[y * n + x]) continue;
                for (int k = 0; k < c; k++) {
                    int xx = x + dx[k], yy = y + dy[k];
                    if (xx >= 0 && xx < n && yy >= 0 && yy < n) out[yy * n + xx] = true;
                }
            }
        }
        return out;
    }

    /** 連結成分に番号をふる。 comp は -1 で初期化済みであること。 areas / border に成分ごとの値を入れる */
    private static int labelComponents(boolean[] m, boolean val, boolean eight, int[] comp,
                                       IntBuf areas, IntBuf border) {
        int n = N;
        Arrays.fill(comp, -1);
        int[] stack = new int[n * n];
        int count = 0;
        for (int s = 0; s < n * n; s++) {
            if (m[s] != val || comp[s] >= 0) continue;
            int sp = 0;
            stack[sp++] = s;
            comp[s] = count;
            int area = 0;
            int touch = 0;
            while (sp > 0) {
                int p = stack[--sp];
                area++;
                int x = p % n, y = p / n;
                if (x == 0 || y == 0 || x == n - 1 || y == n - 1) touch = 1;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0) continue;
                        if (!eight && dx != 0 && dy != 0) continue;
                        int xx = x + dx, yy = y + dy;
                        if (xx < 0 || yy < 0 || xx >= n || yy >= n) continue;
                        int q = yy * n + xx;
                        if (m[q] == val && comp[q] < 0) {
                            comp[q] = count;
                            stack[sp++] = q;
                        }
                    }
                }
            }
            if (areas != null) areas.add(area);
            if (border != null) border.add(touch);
            count++;
        }
        return count;
    }

    private static void removeSmall(boolean[] m, int minArea) {
        removeSmallImpl(m, minArea, true);
    }

    private static void removeSmall8(boolean[] m, int minArea) {
        removeSmallImpl(m, minArea, true);
    }

    private static void removeSmallImpl(boolean[] m, int minArea, boolean eight) {
        int[] comp = new int[N * N];
        IntBuf areas = new IntBuf();
        labelComponents(m, true, eight, comp, areas, null);
        for (int i = 0; i < comp.length; i++) {
            if (comp[i] >= 0 && areas.get(comp[i]) < minArea) m[i] = false;
        }
    }

    /** 外とつながっていない小さな穴を埋める */
    private static void fillHoles(boolean[] m, int maxArea) {
        int[] comp = new int[N * N];
        IntBuf areas = new IntBuf();
        IntBuf border = new IntBuf();
        labelComponents(m, false, false, comp, areas, border);
        for (int i = 0; i < comp.length; i++) {
            int c = comp[i];
            if (c >= 0 && border.get(c) == 0 && areas.get(c) < maxArea) m[i] = true;
        }
    }

    // ------------------------------------------------------------------
    // 骨格化（Zhang-Suen）
    // ------------------------------------------------------------------

    private static boolean[] zhangSuen(boolean[] src) {
        int n = N;
        byte[] img = new byte[n * n];
        for (int i = 0; i < img.length; i++) img[i] = (byte) (src[i] ? 1 : 0);
        // 端のピクセルは扱わない
        for (int i = 0; i < n; i++) {
            img[i] = 0;
            img[(n - 1) * n + i] = 0;
            img[i * n] = 0;
            img[i * n + n - 1] = 0;
        }
        int[] del = new int[n * n];
        for (int iter = 0; iter < 80; iter++) {
            boolean changed = false;
            for (int step = 0; step < 2; step++) {
                int nd = 0;
                for (int y = 1; y < n - 1; y++) {
                    int row = y * n;
                    for (int x = 1; x < n - 1; x++) {
                        int p = row + x;
                        if (img[p] == 0) continue;
                        int p2 = img[p - n], p3 = img[p - n + 1], p4 = img[p + 1], p5 = img[p + n + 1];
                        int p6 = img[p + n], p7 = img[p + n - 1], p8 = img[p - 1], p9 = img[p - n - 1];
                        int b = p2 + p3 + p4 + p5 + p6 + p7 + p8 + p9;
                        if (b < 2 || b > 6) continue;
                        int a = 0;
                        if (p2 == 0 && p3 == 1) a++;
                        if (p3 == 0 && p4 == 1) a++;
                        if (p4 == 0 && p5 == 1) a++;
                        if (p5 == 0 && p6 == 1) a++;
                        if (p6 == 0 && p7 == 1) a++;
                        if (p7 == 0 && p8 == 1) a++;
                        if (p8 == 0 && p9 == 1) a++;
                        if (p9 == 0 && p2 == 1) a++;
                        if (a != 1) continue;
                        if (step == 0) {
                            if (p2 * p4 * p6 != 0 || p4 * p6 * p8 != 0) continue;
                        } else {
                            if (p2 * p4 * p8 != 0 || p2 * p6 * p8 != 0) continue;
                        }
                        del[nd++] = p;
                    }
                }
                for (int i = 0; i < nd; i++) img[del[i]] = 0;
                if (nd > 0) changed = true;
            }
            if (!changed) break;
        }
        boolean[] out = new boolean[n * n];
        for (int i = 0; i < out.length; i++) out[i] = img[i] != 0;
        return out;
    }

    private static void drawFrame(boolean[] skel, int x0, int y0, int x1, int y1) {
        int n = N;
        int xa = Math.max(2, x0), ya = Math.max(2, y0);
        int xb = Math.min(n - 3, x1 - 1), yb = Math.min(n - 3, y1 - 1);
        for (int x = xa; x <= xb; x++) {
            skel[ya * n + x] = true;
            skel[yb * n + x] = true;
        }
        for (int y = ya; y <= yb; y++) {
            skel[y * n + xa] = true;
            skel[y * n + xb] = true;
        }
    }

    // ------------------------------------------------------------------
    // すき間とじ: 線の端っこを、近くの線までつなぐ
    // ------------------------------------------------------------------

    private static int nb8(boolean[] m, int x, int y) {
        int c = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dy == 0) continue;
                int xx = x + dx, yy = y + dy;
                if (xx < 0 || yy < 0 || xx >= N || yy >= N) continue;
                if (m[yy * N + xx]) c++;
            }
        }
        return c;
    }

    private static void bridgeGaps(boolean[] skel, int reach, int minBranch) {
        int n = N;
        IntBuf ends = new IntBuf();
        for (int y = 2; y < n - 2; y++) {
            for (int x = 2; x < n - 2; x++) {
                if (skel[y * n + x] && nb8(skel, x, y) == 1) ends.add(y * n + x);
            }
        }
        // 先に全部の橋を計算してからまとめて描く（途中の変化で結果が揺れないように）
        List<int[]> bridges = new ArrayList<>();
        int[] mark = new int[n * n];
        int stamp = 0;
        for (int e = 0; e < ends.size(); e++) {
            int p = ends.get(e);
            int ex = p % n, ey = p / n;
            stamp++;
            // 自分の枝をたどって、行き先の候補から外す
            int cx = ex, cy = ey, px = -1, py = -1;
            int back = 0;
            int dirx = 0, diry = 0;
            mark[p] = stamp;
            for (int step = 0; step < reach * 2; step++) {
                int nx = -1, ny = -1, cnt = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0) continue;
                        int xx = cx + dx, yy = cy + dy;
                        if (xx < 0 || yy < 0 || xx >= n || yy >= n) continue;
                        if (!skel[yy * n + xx] || mark[yy * n + xx] == stamp) continue;
                        cnt++;
                        nx = xx;
                        ny = yy;
                    }
                }
                if (cnt != 1) break;
                px = cx;
                py = cy;
                cx = nx;
                cy = ny;
                mark[cy * n + cx] = stamp;
                back++;
                if (back == 10) {
                    dirx = ex - cx;
                    diry = ey - cy;
                }
            }
            if (back < minBranch) continue;
            if (back < 10) {
                dirx = ex - cx;
                diry = ey - cy;
            }
            double dl = Math.sqrt(dirx * dirx + diry * diry);
            if (dl == 0) continue;
            double ux = dirx / dl, uy = diry / dl;
            // 前方の線を探す
            double best = 1e9;
            int bx = -1, by = -1;
            for (int dy = -reach; dy <= reach; dy++) {
                for (int dx = -reach; dx <= reach; dx++) {
                    int xx = ex + dx, yy = ey + dy;
                    if (xx < 1 || yy < 1 || xx >= n - 1 || yy >= n - 1) continue;
                    int q = yy * n + xx;
                    if (!skel[q] || mark[q] == stamp) continue;
                    double d = Math.sqrt(dx * dx + dy * dy);
                    if (d < 2 || d > reach) continue;
                    double cos = (dx * ux + dy * uy) / d;
                    if (cos < 0.5) continue;
                    // 角度が大きくずれるほど遠いことにする
                    double score = d * (1.6 - cos);
                    if (score < best) {
                        best = score;
                        bx = xx;
                        by = yy;
                    }
                }
            }
            if (bx >= 0) bridges.add(new int[]{ex, ey, bx, by});
        }
        for (int[] b : bridges) drawLine(skel, b[0], b[1], b[2], b[3]);
    }

    private static void drawLine(boolean[] m, int x0, int y0, int x1, int y1) {
        int dx = Math.abs(x1 - x0), dy = -Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        int x = x0, y = y0;
        while (true) {
            m[y * N + x] = true;
            if (x == x1 && y == y1) break;
            int e2 = 2 * err;
            if (e2 >= dy) {
                err += dy;
                x += sx;
            }
            if (e2 <= dx) {
                err += dx;
                y += sy;
            }
        }
    }

    // ------------------------------------------------------------------
    // 領域わけ → 小さい領域は合体 → ベクター化
    // ------------------------------------------------------------------

    private static Result buildRegions(boolean[] line, int minRegion, String title) {
        int n = N;
        int[] comp = new int[n * n];
        IntBuf areas = new IntBuf();
        IntBuf border = new IntBuf();
        int cc = labelComponents(line, false, false, comp, areas, border);

        // 残す領域を決める（外側は必ず残す。大きい順に MAX_REGIONS まで）
        Integer[] order = new Integer[cc];
        for (int i = 0; i < cc; i++) order[i] = i;
        final IntBuf fa = areas;
        Arrays.sort(order, (a, b) -> fa.get(b) - fa.get(a));
        int[] keepId = new int[cc];
        Arrays.fill(keepId, -1);
        int kept = 0;
        for (int i = 0; i < cc && kept < MAX_REGIONS; i++) {
            int c = order[i];
            if (areas.get(c) >= minRegion || border.get(c) == 1) keepId[c] = kept++;
        }
        if (kept == 0 && cc > 0) keepId[order[0]] = kept++;

        // 線・小領域のピクセルを、いちばん近い残した領域へ（幅優先で広げる）
        int[] lab = new int[n * n];
        int[] queue = new int[n * n];
        int qh = 0, qt = 0;
        for (int i = 0; i < n * n; i++) {
            int c = comp[i];
            int k = c >= 0 ? keepId[c] : -1;
            lab[i] = k;
            if (k >= 0) queue[qt++] = i;
        }
        while (qh < qt) {
            int p = queue[qh++];
            int x = p % n, y = p / n;
            int l = lab[p];
            if (x > 0 && lab[p - 1] < 0) { lab[p - 1] = l; queue[qt++] = p - 1; }
            if (x < n - 1 && lab[p + 1] < 0) { lab[p + 1] = l; queue[qt++] = p + 1; }
            if (y > 0 && lab[p - n] < 0) { lab[p - n] = l; queue[qt++] = p - n; }
            if (y < n - 1 && lab[p + n] < 0) { lab[p + n] = l; queue[qt++] = p + n; }
        }
        // 万一ひとつも領域がなければ全部 0 番
        for (int i = 0; i < n * n; i++) if (lab[i] < 0) lab[i] = 0;
        int count = Math.max(1, kept);

        boolean[] ext = new boolean[count];
        for (int i = 0; i < n; i++) {
            ext[lab[i]] = true;
            ext[lab[(n - 1) * n + i]] = true;
            ext[lab[i * n]] = true;
            ext[lab[i * n + n - 1]] = true;
        }

        Result r = new Result();
        r.label = lab;
        r.count = count;
        r.exterior = ext;
        r.line = line;
        r.svg = toSvg(lab, count, ext, line, title);
        return r;
    }

    private static String toSvg(int[] lab, int count, boolean[] ext, boolean[] line, String title) {
        StringBuilder sb = new StringBuilder(1 << 18);
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 400 400\" stroke=\"#494253\" stroke-width=\"0\">\n");
        sb.append("<title>").append(escape(title)).append("</title>\n");
        List<float[]>[] regionLoops = traceLoops(lab, count);
        int seq = 0;
        for (int k = 0; k < count; k++) {
            if (regionLoops[k].isEmpty()) continue;
            seq++;
            sb.append("  <path id=\"r").append(k).append("\" data-label=\"")
                    .append(ext[k] ? "そとがわ" : "ばしょ " + seq)
                    .append("\" data-paintable=\"true\"");
            if (ext[k]) sb.append(" data-paper=\"true\"");
            sb.append(" fill-rule=\"evenodd\" d=\"");
            appendLoops(sb, regionLoops[k]);
            sb.append("\" fill=\"#FFFFFF\"/>\n");
        }
        int[] lineLab = new int[N * N];
        for (int i = 0; i < lineLab.length; i++) lineLab[i] = line[i] ? 0 : -1;
        List<float[]>[] lineLoops = traceLoops(lineLab, 1);
        sb.append("  <path id=\"lines\" data-label=\"せん\" data-paintable=\"false\" fill-rule=\"evenodd\" d=\"");
        appendLoops(sb, lineLoops[0]);
        sb.append("\" fill=\"#3A3340\"/>\n");
        sb.append("</svg>\n");
        return sb.toString();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    // ------------------------------------------------------------------
    // 輪郭たどり
    // ------------------------------------------------------------------

    /** ラベル画像の各ラベルの輪郭ループ(座標は 400 系に変換済み, [x0,y0,x1,y1...])を求める */
    @SuppressWarnings("unchecked")
    private static List<float[]>[] traceLoops(int[] lab, int k) {
        int n = N;
        int vw = n + 1;
        // まず辺を数える
        int total = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int l = lab[y * n + x];
                if (l < 0) continue;
                if (y == 0 || lab[(y - 1) * n + x] != l) total++;
                if (x == n - 1 || lab[y * n + x + 1] != l) total++;
                if (y == n - 1 || lab[(y + 1) * n + x] != l) total++;
                if (x == 0 || lab[y * n + x - 1] != l) total++;
            }
        }
        int[] sv = new int[total];   // 始点の頂点番号
        int[] ev = new int[total];   // 終点の頂点番号
        int[] el = new int[total];   // ラベル
        long[] keys = new long[total];
        int e = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int l = lab[y * n + x];
                if (l < 0) continue;
                if (y == 0 || lab[(y - 1) * n + x] != l) {
                    sv[e] = y * vw + x;
                    ev[e] = y * vw + x + 1;
                    el[e++] = l;
                }
                if (x == n - 1 || lab[y * n + x + 1] != l) {
                    sv[e] = y * vw + x + 1;
                    ev[e] = (y + 1) * vw + x + 1;
                    el[e++] = l;
                }
                if (y == n - 1 || lab[(y + 1) * n + x] != l) {
                    sv[e] = (y + 1) * vw + x + 1;
                    ev[e] = (y + 1) * vw + x;
                    el[e++] = l;
                }
                if (x == 0 || lab[y * n + x - 1] != l) {
                    sv[e] = (y + 1) * vw + x;
                    ev[e] = y * vw + x;
                    el[e++] = l;
                }
            }
        }
        for (int i = 0; i < total; i++) {
            keys[i] = ((long) el[i] << 44) | ((long) sv[i] << 23) | i;
        }
        Arrays.sort(keys);
        boolean[] used = new boolean[total];

        List<float[]>[] out = new List[k];
        for (int i = 0; i < k; i++) out[i] = new ArrayList<>();
        float scale = 400f / n;

        IntBuf pts = new IntBuf();
        for (int ki = 0; ki < total; ki++) {
            int first = (int) (keys[ki] & ((1L << 23) - 1));
            if (used[first]) continue;
            int label = el[first];
            pts.clear();
            int startV = sv[first];
            int cur = first;
            while (true) {
                used[cur] = true;
                pts.add(sv[cur]);
                int v = ev[cur];
                if (v == startV) break;
                // v から出る未使用の辺を探す
                long lo = ((long) label << 44) | ((long) v << 23);
                int pos = lowerBound(keys, lo);
                int best = -1;
                double bestCross = 1e9;
                int dxIn = (v % vw) - (sv[cur] % vw), dyIn = (v / vw) - (sv[cur] / vw);
                while (pos < total && (keys[pos] >> 23) == (lo >> 23)) {
                    int cand = (int) (keys[pos] & ((1L << 23) - 1));
                    pos++;
                    if (used[cand]) continue;
                    int dxo = (ev[cand] % vw) - (v % vw), dyo = (ev[cand] / vw) - (v / vw);
                    double cross = dxIn * dyo - dyIn * dxo;
                    if (cross < bestCross) {
                        bestCross = cross;
                        best = cand;
                    }
                }
                if (best < 0) break;
                cur = best;
            }
            if (pts.size() < 4) continue;
            float[] loop = simplifyLoop(pts, vw, scale);
            if (loop != null) out[label].add(loop);
        }
        return out;
    }

    private static int lowerBound(long[] a, long key) {
        int lo = 0, hi = a.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a[mid] < key) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /** 頂点列をまっすぐな部分でまとめ、ダグラス・ポイカーで間引く */
    private static float[] simplifyLoop(IntBuf verts, int vw, float scale) {
        int m = verts.size();
        double[] xs = new double[m], ys = new double[m];
        int c = 0;
        for (int i = 0; i < m; i++) {
            int pv = verts.get((i + m - 1) % m), cv = verts.get(i), nv = verts.get((i + 1) % m);
            int d1x = (cv % vw) - (pv % vw), d1y = (cv / vw) - (pv / vw);
            int d2x = (nv % vw) - (cv % vw), d2y = (nv / vw) - (cv / vw);
            if (d1x == d2x && d1y == d2y) continue;
            xs[c] = cv % vw;
            ys[c] = cv / vw;
            c++;
        }
        if (c < 3) return null;
        // 一番遠い2点で輪を二つに割る
        int far = 0;
        double fd = -1;
        for (int i = 1; i < c; i++) {
            double d = (xs[i] - xs[0]) * (xs[i] - xs[0]) + (ys[i] - ys[0]) * (ys[i] - ys[0]);
            if (d > fd) {
                fd = d;
                far = i;
            }
        }
        boolean[] keep = new boolean[c];
        keep[0] = true;
        keep[far] = true;
        double eps = 1.3;
        dp(xs, ys, c, 0, far, eps, keep);
        dp(xs, ys, c, far, c, eps, keep);   // far → c(=0 に戻る)
        int kc = 0;
        for (int i = 0; i < c; i++) if (keep[i]) kc++;
        if (kc < 3) return null;
        float[] out = new float[kc * 2];
        int j = 0;
        for (int i = 0; i < c; i++) {
            if (!keep[i]) continue;
            out[j++] = (float) (xs[i] * scale);
            out[j++] = (float) (ys[i] * scale);
        }
        return out;
    }

    /** a から b までの間（b は c のとき 0 番に戻る）を間引く */
    private static void dp(double[] xs, double[] ys, int c, int a, int b, double eps, boolean[] keep) {
        int[] stack = new int[64];
        int sp = 0;
        stack[sp++] = a;
        stack[sp++] = b;
        while (sp > 0) {
            int hi = stack[--sp];
            int lo = stack[--sp];
            if (hi - lo < 2) continue;
            double ax = xs[lo], ay = ys[lo];
            int hh = hi % c;
            double bx = xs[hh], by = ys[hh];
            double dx = bx - ax, dy = by - ay;
            double len = Math.sqrt(dx * dx + dy * dy);
            double maxd = -1;
            int mi = -1;
            for (int i = lo + 1; i < hi; i++) {
                double d;
                if (len < 1e-9) {
                    d = Math.hypot(xs[i] - ax, ys[i] - ay);
                } else {
                    d = Math.abs(dy * (xs[i] - ax) - dx * (ys[i] - ay)) / len;
                }
                if (d > maxd) {
                    maxd = d;
                    mi = i;
                }
            }
            if (maxd > eps && mi >= 0) {
                keep[mi] = true;
                if (sp + 4 > stack.length) stack = Arrays.copyOf(stack, stack.length * 2);
                stack[sp++] = lo;
                stack[sp++] = mi;
                stack[sp++] = mi;
                stack[sp++] = hi;
            }
        }
    }

    /** 角だけを小さく丸める（長いまっすぐな辺はそのまま残す） */
    private static void appendLoops(StringBuilder sb, List<float[]> loops) {
        final float rad = 5f * 400f / N;
        for (float[] lp : loops) {
            int m = lp.length / 2;
            for (int i = 0; i < m; i++) {
                int pi = (i + m - 1) % m, ni = (i + 1) % m;
                float vx = lp[i * 2], vy = lp[i * 2 + 1];
                float ax = lp[pi * 2] - vx, ay = lp[pi * 2 + 1] - vy;
                float bx = lp[ni * 2] - vx, by = lp[ni * 2 + 1] - vy;
                float la = (float) Math.sqrt(ax * ax + ay * ay), lb = (float) Math.sqrt(bx * bx + by * by);
                float ra = Math.min(rad, la / 2), rb = Math.min(rad, lb / 2);
                float inx = la > 0 ? vx + ax / la * ra : vx, iny = la > 0 ? vy + ay / la * ra : vy;
                float outx = lb > 0 ? vx + bx / lb * rb : vx, outy = lb > 0 ? vy + by / lb * rb : vy;
                if (i == 0) {
                    sb.append('M');
                } else {
                    sb.append('L');
                }
                num(sb, inx);
                sb.append(',');
                num(sb, iny);
                sb.append('Q');
                num(sb, vx);
                sb.append(',');
                num(sb, vy);
                sb.append(' ');
                num(sb, outx);
                sb.append(',');
                num(sb, outy);
            }
            sb.append('Z');
        }
    }

    private static void num(StringBuilder sb, float v) {
        long t = Math.round(v * 10.0);
        if (t < 0) {
            sb.append('-');
            t = -t;
        }
        sb.append(t / 10).append('.').append(t % 10);
    }

    /** 小さな int リスト */
    static final class IntBuf {
        int[] a = new int[256];
        int n;

        void add(int v) {
            if (n == a.length) a = Arrays.copyOf(a, n * 2);
            a[n++] = v;
        }

        int get(int i) {
            return a[i];
        }

        int size() {
            return n;
        }

        void clear() {
            n = 0;
        }
    }
}
