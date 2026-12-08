package my.cusrom.assistant.face;

import android.graphics.Bitmap;
import android.graphics.PointF;
import android.media.FaceDetector;
import my.cusrom.assistant.R;

/**
 * Enjin face unlock — Java tulen, tanpa kod native, tanpa model luar.
 *
 *  1. Cari muka: android.media.FaceDetector (terbina dalam Android) -> titik tengah mata + jarak mata.
 *  2. Jajar & potong: segi empat sama berdasarkan kedudukan mata, sampel ke 64x64 kelabu,
 *     ratakan histogram (kurangkan kesan cahaya).
 *  3. Ciri: LBP seragam (59 bin) dalam grid 8x8 = 3776 nilai (kaedah LBPH, Ahonen et al. 2006).
 *  4. Padan: jarak chi-kuasa-dua ke templat berdaftar; lulus jika < ambang.
 *
 * Kelemahan yang diketahui: tiada pengesanan "hidup" (gambar boleh menipu). Ini face unlock
 * KELAS LEMAH — sesuai untuk kegunaan peribadi, bukan untuk app bank/keystore.
 */
public final class FaceEngine {
    public static final int SIZE = 64;
    private static final int GRID = 8;
    private static final int BINS = 59;
    public static final int FEAT = GRID * GRID * BINS;
    private static final int[] UNIFORM = buildUniformTable();

    /** Hasil pengesanan: ciri LBP (null jika tiada muka yang sesuai) + mesej status (R.string; 0 bila OK). */
    public static final class Result {
        public final float[] feature;
        public final int status;
        Result(float[] f, int s) { feature = f; status = s; }
    }

    /**
     * @param gray piksel kelabu 0..255, saiz w*h, sudah diputar tegak.
     */
    // Dikongsi antara bingkai (dicipta semula hanya bila saiz berubah): FaceDetector memperuntuk
    // penimbal besar setiap kali dicipta — kos ketara pada setiap bingkai imbasan.
    private static FaceDetector sDet;
    private static Bitmap sBmp;
    private static int[] sArgb;
    private static int sW, sH;

    public static synchronized Result extract(int[] gray, int w, int h) {
        // FaceDetector perlukan lebar genap & Bitmap RGB_565
        int ew = w & ~1;
        if (sDet == null || sW != ew || sH != h) {
            if (sBmp != null) sBmp.recycle();
            sDet = new FaceDetector(ew, h, 1);
            sBmp = Bitmap.createBitmap(ew, h, Bitmap.Config.RGB_565);
            sArgb = new int[ew * h];
            sW = ew; sH = h;
        }
        int[] argb = sArgb;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < ew; x++) {
                int g = gray[y * w + x];
                argb[y * ew + x] = 0xFF000000 | (g << 16) | (g << 8) | g;
            }
        }
        sBmp.setPixels(argb, 0, ew, 0, 0, ew, h);
        FaceDetector.Face[] faces = new FaceDetector.Face[1];
        int n = sDet.findFaces(sBmp, faces);
        if (n < 1 || faces[0] == null) return new Result(null, R.string.face_st_none);
        FaceDetector.Face f = faces[0];
        if (f.confidence() < 0.4f) return new Result(null, R.string.face_st_unclear);
        float d = f.eyesDistance();
        if (d < w * 0.10f) return new Result(null, R.string.face_st_closer);
        PointF m = new PointF();
        f.getMidPoint(m);
        float side = 2.3f * d;
        float left = m.x - side / 2f;
        float top = m.y - 0.85f * d;
        if (left < -side * 0.1f || top < -side * 0.1f || left + side > w * 1.1f || top + side > h * 1.1f)
            return new Result(null, R.string.face_st_center);
        int[] crop = sample(gray, w, h, left, top, side);
        equalize(crop);
        return new Result(lbph(crop), 0);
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
                float v = g[y0 * w + x0] * (1 - fx) * (1 - fy) + g[y0 * w + x1] * fx * (1 - fy)
                        + g[y1 * w + x0] * (1 - fx) * fy + g[y1 * w + x1] * fx * fy;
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
    static float[] lbph(int[] p) {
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

    /** Jarak chi-kuasa-dua (lebih kecil = lebih serupa). */
    public static float distance(float[] a, float[] b) {
        float d = 0;
        for (int i = 0; i < a.length; i++) {
            float s = a[i] + b[i];
            if (s > 0) { float t = a[i] - b[i]; d += t * t / s; }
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
