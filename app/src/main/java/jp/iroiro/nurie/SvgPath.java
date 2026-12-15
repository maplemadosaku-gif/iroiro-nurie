package jp.iroiro.nurie;

import android.graphics.Path;

/** SVG の path データ(d属性)を android.graphics.Path に変換する */
final class SvgPath {
    private final String s;
    private int pos;

    private SvgPath(String s) {
        this.s = s;
    }

    static Path parse(String d, boolean evenOdd) {
        Path p = new Path();
        if (evenOdd) p.setFillType(Path.FillType.EVEN_ODD);
        try {
            new SvgPath(d).run(p);
        } catch (RuntimeException e) {
            // 壊れたデータは、そこまでの形を使う
        }
        return p;
    }

    private void skipSep() {
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (c == ' ' || c == ',' || c == '\n' || c == '\r' || c == '\t') pos++;
            else break;
        }
    }

    private boolean atNumber() {
        skipSep();
        if (pos >= s.length()) return false;
        char c = s.charAt(pos);
        return c == '-' || c == '+' || c == '.' || (c >= '0' && c <= '9');
    }

    private float num() {
        skipSep();
        int st = pos;
        if (pos < s.length() && (s.charAt(pos) == '-' || s.charAt(pos) == '+')) pos++;
        boolean dot = false;
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (c >= '0' && c <= '9') {
                pos++;
            } else if (c == '.' && !dot) {
                dot = true;
                pos++;
            } else if ((c == 'e' || c == 'E') && pos + 1 < s.length()) {
                pos++;
                if (s.charAt(pos) == '-' || s.charAt(pos) == '+') pos++;
            } else {
                break;
            }
        }
        if (st == pos) throw new IllegalStateException("number expected");
        return Float.parseFloat(s.substring(st, pos));
    }

    private float flag() {
        skipSep();
        char c = s.charAt(pos++);
        return c == '1' ? 1f : 0f;
    }

    private void run(Path p) {
        char cmd = 0;
        float cx = 0, cy = 0, sx = 0, sy = 0;
        float lcx = 0, lcy = 0;      // 直前の制御点（S, T 用）
        char prev = 0;
        while (true) {
            skipSep();
            if (pos >= s.length()) break;
            char c = s.charAt(pos);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                cmd = c;
                pos++;
                if (cmd == 'Z' || cmd == 'z') {
                    p.close();
                    cx = sx;
                    cy = sy;
                    prev = 'Z';
                    continue;
                }
            } else if (cmd == 0 || cmd == 'Z' || cmd == 'z') {
                break;
            }
            boolean rel = cmd >= 'a';
            char up = Character.toUpperCase(cmd);
            switch (up) {
                case 'M': {
                    float x = num(), y = num();
                    if (rel) { x += cx; y += cy; }
                    p.moveTo(x, y);
                    cx = sx = x;
                    cy = sy = y;
                    cmd = rel ? 'l' : 'L';
                    prev = 'M';
                    break;
                }
                case 'L': {
                    float x = num(), y = num();
                    if (rel) { x += cx; y += cy; }
                    p.lineTo(x, y);
                    cx = x;
                    cy = y;
                    prev = 'L';
                    break;
                }
                case 'H': {
                    float x = num();
                    if (rel) x += cx;
                    p.lineTo(x, cy);
                    cx = x;
                    prev = 'H';
                    break;
                }
                case 'V': {
                    float y = num();
                    if (rel) y += cy;
                    p.lineTo(cx, y);
                    cy = y;
                    prev = 'V';
                    break;
                }
                case 'C': {
                    float x1 = num(), y1 = num(), x2 = num(), y2 = num(), x = num(), y = num();
                    if (rel) { x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy; }
                    p.cubicTo(x1, y1, x2, y2, x, y);
                    lcx = x2;
                    lcy = y2;
                    cx = x;
                    cy = y;
                    prev = 'C';
                    break;
                }
                case 'S': {
                    float x2 = num(), y2 = num(), x = num(), y = num();
                    if (rel) { x2 += cx; y2 += cy; x += cx; y += cy; }
                    float x1 = cx, y1 = cy;
                    if (prev == 'C') {
                        x1 = 2 * cx - lcx;
                        y1 = 2 * cy - lcy;
                    }
                    p.cubicTo(x1, y1, x2, y2, x, y);
                    lcx = x2;
                    lcy = y2;
                    cx = x;
                    cy = y;
                    prev = 'C';
                    break;
                }
                case 'Q': {
                    float x1 = num(), y1 = num(), x = num(), y = num();
                    if (rel) { x1 += cx; y1 += cy; x += cx; y += cy; }
                    p.quadTo(x1, y1, x, y);
                    lcx = x1;
                    lcy = y1;
                    cx = x;
                    cy = y;
                    prev = 'Q';
                    break;
                }
                case 'T': {
                    float x = num(), y = num();
                    if (rel) { x += cx; y += cy; }
                    float x1 = cx, y1 = cy;
                    if (prev == 'Q') {
                        x1 = 2 * cx - lcx;
                        y1 = 2 * cy - lcy;
                    }
                    p.quadTo(x1, y1, x, y);
                    lcx = x1;
                    lcy = y1;
                    cx = x;
                    cy = y;
                    prev = 'Q';
                    break;
                }
                case 'A': {
                    float rx = num(), ry = num(), rot = num();
                    float fa = flag(), fs = flag();
                    float x = num(), y = num();
                    if (rel) { x += cx; y += cy; }
                    arc(p, cx, cy, rx, ry, rot, fa != 0, fs != 0, x, y);
                    cx = x;
                    cy = y;
                    prev = 'A';
                    break;
                }
                default:
                    return;
            }
        }
    }

    /** 楕円弧を 3次ベジェの列にして追加する */
    private static void arc(Path p, float x0, float y0, float rx, float ry, float rotDeg,
                            boolean large, boolean sweep, float x, float y) {
        if (x0 == x && y0 == y) return;
        rx = Math.abs(rx);
        ry = Math.abs(ry);
        if (rx == 0 || ry == 0) {
            p.lineTo(x, y);
            return;
        }
        double phi = Math.toRadians(rotDeg);
        double cosP = Math.cos(phi), sinP = Math.sin(phi);
        double dx2 = (x0 - x) / 2.0, dy2 = (y0 - y) / 2.0;
        double x1p = cosP * dx2 + sinP * dy2;
        double y1p = -sinP * dx2 + cosP * dy2;
        double rxs = (double) rx * rx, rys = (double) ry * ry;
        double lam = (x1p * x1p) / rxs + (y1p * y1p) / rys;
        if (lam > 1) {
            double sq = Math.sqrt(lam);
            rx *= sq;
            ry *= sq;
            rxs = (double) rx * rx;
            rys = (double) ry * ry;
        }
        double num = rxs * rys - rxs * y1p * y1p - rys * x1p * x1p;
        double den = rxs * y1p * y1p + rys * x1p * x1p;
        double coef = den == 0 ? 0 : Math.sqrt(Math.max(0, num / den));
        if (large == sweep) coef = -coef;
        double cxp = coef * (rx * y1p / ry);
        double cyp = coef * -(ry * x1p / rx);
        double cx = cosP * cxp - sinP * cyp + (x0 + x) / 2.0;
        double cy = sinP * cxp + cosP * cyp + (y0 + y) / 2.0;
        double th1 = Math.atan2((y1p - cyp) / ry, (x1p - cxp) / rx);
        double th2 = Math.atan2((-y1p - cyp) / ry, (-x1p - cxp) / rx);
        double dth = th2 - th1;
        if (sweep && dth < 0) dth += 2 * Math.PI;
        else if (!sweep && dth > 0) dth -= 2 * Math.PI;
        int segs = (int) Math.ceil(Math.abs(dth) / (Math.PI / 2) - 1e-9);
        if (segs < 1) segs = 1;
        double delta = dth / segs;
        double t = 4.0 / 3.0 * Math.tan(delta / 4);
        double a = th1;
        for (int i = 0; i < segs; i++) {
            double cosA = Math.cos(a), sinA = Math.sin(a);
            double cosB = Math.cos(a + delta), sinB = Math.sin(a + delta);
            double e1x = cosA - t * sinA, e1y = sinA + t * cosA;
            double e2x = cosB + t * sinB, e2y = sinB - t * cosB;
            float c1x = (float) (cx + rx * (cosP * e1x) - ry * (sinP * e1y));
            float c1y = (float) (cy + rx * (sinP * e1x) + ry * (cosP * e1y));
            float c2x = (float) (cx + rx * (cosP * e2x) - ry * (sinP * e2y));
            float c2y = (float) (cy + rx * (sinP * e2x) + ry * (cosP * e2y));
            float ex = (float) (cx + rx * (cosP * cosB) - ry * (sinP * sinB));
            float ey = (float) (cy + rx * (sinP * cosB) + ry * (cosP * sinB));
            if (i == segs - 1) {
                ex = x;
                ey = y;
            }
            p.cubicTo(c1x, c1y, c2x, c2y, ex, ey);
            a += delta;
        }
    }
}
