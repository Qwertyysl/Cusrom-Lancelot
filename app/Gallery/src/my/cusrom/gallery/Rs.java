package my.cusrom.gallery;

import android.graphics.Bitmap;
import android.util.Log;

/** Enjin Rust (app/rust/gallery). OK = false pada ABI lain: suntingan warna dan buang latar tidak ditawarkan. */
final class Rs {
    static final boolean OK;

    static {
        boolean ok = false;
        try { System.loadLibrary("cusgallery"); ok = true; } catch (Throwable t) { Log.w(Media.TAG, "pustaka", t); }
        OK = ok;
    }

    private Rs() { }

    /** 14 nilai: lihat cusrom_core::edit::Params. */
    static native boolean edit(Bitmap b, float[] v);
    static native boolean find(byte[] model, Bitmap b, byte[] mask, int id);
    /** Hentikan `find` dengan nombor `id` atau lebih kecil. */
    static native void stopFind(int id);
    static native long tone(Bitmap b, byte[] mask);
    static native void toneFree(long t);
    static native boolean cut(Bitmap full, byte[] mask, long tone);
    static native boolean box(byte[] mask, int w, int[] out);
}
