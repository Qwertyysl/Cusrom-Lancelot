package my.cusrom.launcher;

import android.graphics.Bitmap;
import java.nio.charset.StandardCharsets;

/** Enjin Rust (app/rust/lancar): susun atur, sentuhan, gerakan, carian, folder dan simpanan. Teks dihantar sebagai bait UTF-8. */
final class Rs {
    static { System.loadLibrary("cuslancar"); }
    private Rs() { }

    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static String s(byte[] b) { return b == null ? "" : new String(b, StandardCharsets.UTF_8); }

    static native void mula(byte[] fail, byte[] apps, byte[] nama);
    static native void apps(byte[] apps, byte[] pakejDibuang);
    static native void saiz(float w, float h, float kiri, float atas, float kanan, float bawah, float ime, boolean tenang);
    static native void keadaan(boolean media, boolean main, float bateri, boolean penggera);
    static native void sentuh(int aksi, float x, float y, double t);
    /** Bilangan nombor dalam o; negatif - 1 = masih bergerak. */
    static native int bingkai(double t, float[] o);
    static native byte[] peristiwa();
    static native boolean kembali(boolean home);
    static native void tanda(int apa);
    static native void cari(byte[] q);
    static native byte[] folder(int id, byte[] nama);
    /** bentuk | tema << 4 | belum disimpan << 8 */
    static native int tetapan();
    static native boolean simpan(byte[] fail);
    static native float[] kawasan();
    static native boolean ikon(Bitmap b, int bentuk);
    static native int plat(Bitmap b);
}
