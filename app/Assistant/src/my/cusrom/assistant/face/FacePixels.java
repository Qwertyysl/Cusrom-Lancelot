package my.cusrom.assistant.face;

import java.nio.ByteBuffer;

/** Kerja piksel imbasan muka: Rust (Rs) bila ada, jika tidak kod Java di bawah dengan hasil yang sama. */
final class FacePixels {
    static final int SIZE = 64;
    private static final int GRID = 8;
    private static final int BINS = 59;
    static final int FEAT = GRID * GRID * BINS;
    private static final int[] UNIFORM = buildUniformTable();

    private FacePixels() { }

    /** Satah Y kamera -> piksel ARGB kelabu diputar `rot` darjah (90/270: lebar dan tinggi bertukar). */
    static int[] upright(ByteBuffer buf, int stride, int step, int w, int h, int rot) {
        int[] out = new int[w * h];
        if (Rs.OK && buf.isDirect() && Rs.upright(buf, stride, step, w, h, rot, out)) return out;
        byte[] row = new byte[stride];
        for (int r = 0; r < h; r++) {           // salin satu baris sekali gus (bukan get() per piksel)
            buf.position(r * stride);
            buf.get(row, 0, Math.min(stride, buf.remaining()));
            int at, inc;
            switch (rot) {
                case 90: at = h - 1 - r; inc = h; break;
                case 270: at = (w - 1) * h + r; inc = -h; break;
                case 180: at = w * h - 1 - r * w; inc = -1; break;
                default: at = r * w; inc = 1;
            }
            for (int c = 0; c < w; c++, at += inc) out[at] = 0xFF000000 | (row[c * step] & 0xFF) * 0x010101;
        }
        return out;
    }

    /** Ciri LBPH kawasan muka. */
    static float[] features(int[] px, int w, int h, float left, float top, float side) {
        if (Rs.OK) {
            float[] f = new float[FEAT];
            if (Rs.features(px, w, h, left, top, side, f)) return f;
        }
        int[] crop = sample(px, w, h, left, top, side);
        equalize(crop);
        return lbph(crop);
    }

    /** Sampel bilinear kawasan [left,top,side] ke SIZE x SIZE. */
    private static int[] sample(int[] g, int w, int h, float left, float top, float side) {
        int[] out = new int[SIZE * SIZE];
        float step = side / SIZE;
        for (int y = 0; y < SIZE; y++) {
            float sy = top + (y + 0.5f) * step;
            for (int x = 0; x < SIZE; x++) {
                float sx = left + (x + 0.5f) * step;
                int x0 = clamp((int) sx, 0, w - 1), y0 = clamp((int) sy, 0, h - 1);
                int x1 = clamp(x0 + 1, 0, w - 1), y1 = clamp(y0 + 1, 0, h - 1);
                float fx = sx - (int) sx, fy = sy - (int) sy;
                float v = (g[y0 * w + x0] & 255) * (1 - fx) * (1 - fy) + (g[y0 * w + x1] & 255) * fx * (1 - fy)
                        + (g[y1 * w + x0] & 255) * (1 - fx) * fy + (g[y1 * w + x1] & 255) * fx * fy;
                out[y * SIZE + x] = (int) v;
            }
        }
        return out;
    }

    private static void equalize(int[] p) {
        int[] hist = new int[256];
        for (int v : p) hist[clamp(v, 0, 255)]++;
        int[] cdf = new int[256];
        int acc = 0, min = 0;
        for (int i = 0; i < 256; i++) { acc += hist[i]; cdf[i] = acc; if (min == 0 && acc > 0) min = acc; }
        int n = p.length;
        for (int i = 0; i < n; i++) {
            int v = clamp(p[i], 0, 255);
            p[i] = n == min ? v : (cdf[v] - min) * 255 / (n - min);
        }
    }

    /** LBP seragam 8-jiran radius 1, histogram per sel, dinormalkan. */
    private static float[] lbph(int[] p) {
        float[] feat = new float[FEAT];
        int cell = (SIZE - 2) / GRID; // 7
        for (int y = 1; y < SIZE - 1; y++) {
            for (int x = 1; x < SIZE - 1; x++) {
                int c = p[y * SIZE + x], code = 0;
                code |= (p[(y - 1) * SIZE + x - 1] >= c ? 1 : 0) << 7;
                code |= (p[(y - 1) * SIZE + x] >= c ? 1 : 0) << 6;
                code |= (p[(y - 1) * SIZE + x + 1] >= c ? 1 : 0) << 5;
                code |= (p[y * SIZE + x + 1] >= c ? 1 : 0) << 4;
                code |= (p[(y + 1) * SIZE + x + 1] >= c ? 1 : 0) << 3;
                code |= (p[(y + 1) * SIZE + x] >= c ? 1 : 0) << 2;
                code |= (p[(y + 1) * SIZE + x - 1] >= c ? 1 : 0) << 1;
                code |= (p[y * SIZE + x - 1] >= c ? 1 : 0);
                int cx = Math.min((x - 1) / cell, GRID - 1), cy = Math.min((y - 1) / cell, GRID - 1);
                feat[(cy * GRID + cx) * BINS + UNIFORM[code]] += 1f;
            }
        }
        for (int c = 0; c < GRID * GRID; c++) {
            float s = 0;
            for (int b = 0; b < BINS; b++) s += feat[c * BINS + b];
            if (s > 0) for (int b = 0; b < BINS; b++) feat[c * BINS + b] /= s;
        }
        return feat;
    }

    /**
     * Jarak chi-kuasa-dua (lebih kecil = lebih serupa); tepat jika <= limit. Hasil tambah hanya
     * menaik, jadi ia berhenti awal sebaik melebihi limit. Kekal Java: menyalin templat melalui JNI
     * lebih mahal daripada pengiraannya (diukur).
     */
    static float distance(float[] a, float[] b, float limit) {
        float d = 0;
        for (int i = 0; i < a.length; ) {
            for (int e = Math.min(i + BINS, a.length); i < e; i++) {
                float s = a[i] + b[i];
                if (s > 0) { float t = a[i] - b[i]; d += t * t / s; }
            }
            if (d > limit) break;
        }
        return d;
    }

    private static int[] buildUniformTable() {
        int[] t = new int[256];
        int idx = 0;
        for (int i = 0; i < 256; i++) {
            int transitions = 0;
            for (int b = 0; b < 8; b++) {
                if (((i >> b) & 1) != ((i >> ((b + 1) % 8)) & 1)) transitions++;
            }
            t[i] = transitions <= 2 ? idx++ : -1;
        }
        for (int i = 0; i < 256; i++) if (t[i] < 0) t[i] = BINS - 1; // semua bukan-seragam -> bin terakhir
        return t;
    }

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
