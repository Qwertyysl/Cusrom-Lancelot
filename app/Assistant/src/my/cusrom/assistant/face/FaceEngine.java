package my.cusrom.assistant.face;

import android.graphics.Bitmap;
import android.graphics.PointF;
import android.media.FaceDetector;
import my.cusrom.assistant.R;

/**
 * Enjin face unlock tanpa model luar. Kerja piksel (langkah 2-4) dalam FacePixels: Rust, atau Java
 * yang sama hasilnya bila pustaka tiada.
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
    public static final int FEAT = FacePixels.FEAT;

    /** Hasil pengesanan: ciri LBP (null jika tiada muka yang sesuai) + mesej status (R.string; 0 bila OK). */
    public static final class Result {
        public final float[] feature;
        public final int status;
        Result(float[] f, int s) { feature = f; status = s; }
    }

    /**
     * @param px piksel ARGB kelabu (FacePixels.upright), saiz w*h, sudah diputar tegak.
     */
    // Dikongsi antara bingkai (dicipta semula hanya bila saiz berubah): FaceDetector memperuntuk
    // penimbal besar setiap kali dicipta — kos ketara pada setiap bingkai imbasan.
    private static FaceDetector sDet;
    private static Bitmap sBmp;
    private static int sW, sH;

    public static synchronized Result extract(int[] px, int w, int h) {
        // FaceDetector perlukan lebar genap & Bitmap RGB_565
        int ew = w & ~1;
        if (sDet == null || sW != ew || sH != h) {
            if (sBmp != null) sBmp.recycle();
            sDet = new FaceDetector(ew, h, 1);
            sBmp = Bitmap.createBitmap(ew, h, Bitmap.Config.RGB_565);
            sW = ew; sH = h;
        }
        sBmp.setPixels(px, 0, w, 0, 0, ew, h);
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
        return new Result(FacePixels.features(px, w, h, left, top, side), 0);
    }
}
