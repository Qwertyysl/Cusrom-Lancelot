package my.cusrom.camera;

import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;
import java.util.function.LongConsumer;

/**
 * Matematik imej dalam Rust (app/rust/camera, libcuscamera.so): HDR+, mod malam dan gaya warna.
 * OK = false bila pustaka gagal dimuat: foto biasa disimpan tanpa HDR+, mod malam dan gaya warna.
 */
final class Rs {
    static final boolean OK;
    private static final Cleaner CLEANER;

    static {
        boolean ok = false;
        Cleaner c = null;
        try {
            System.loadLibrary("cuscamera");
            c = Cleaner.create();
            ok = true;
        } catch (Throwable t) {
            // UnsatisfiedLinkError: ABI lain atau pustaka tiada
        }
        CLEANER = c;
        OK = ok;
    }

    private Rs() { }

    /**
     * Pemegang asli yang dibebaskan sekali sahaja: oleh close(), atau bila objek terbiar (burst
     * dibatalkan). Bingkai penuh memakan puluhan MB, jadi close() dipanggil sebaik sahaja selesai.
     */
    static final class Handle implements AutoCloseable {
        final long h;
        private final Cleaner.Cleanable c;
        Handle(long h, LongConsumer free) {
            if (h == 0) throw new OutOfMemoryError("cuscamera");
            this.h = h;
            c = CLEANER.register(this, () -> free.accept(h));
        }
        @Override public void close() { c.clean(); }
    }

    /** Gagal di sisi asli = memori tidak cukup (atau imej tidak sah): pemanggil sudah mengendalikannya. */
    static void check(boolean ok) {
        if (!ok) throw new OutOfMemoryError("cuscamera");
    }

    static native long hdrNew(int w, int h);
    static native void hdrFree(long h);
    static native boolean hdrRows(long h, int y0, int[] argb, int n);
    static native boolean hdrAdd(long h);
    static native boolean hdrFinish(long h, double ev);
    static native boolean hdrRender(long h, int y0, int[] out, int n);
    static native String hdrNote(long h);
    static native boolean hdrFrame(long h, android.graphics.Bitmap b);
    static native boolean hdrRenderFrame(long h, android.graphics.Bitmap out);

    static native long nightNew(int w, int h);
    static native void nightFree(long h);
    static native boolean nightAdd(long h, ByteBuffer y, int yrs, int yps, ByteBuffer u, int urs, int ups,
                                   ByteBuffer v, int vrs, int vps);
    static native boolean nightFinish(long h, float lift);
    static native boolean nightRender(long h, int y0, int[] out, int n);
    static native String nightNote(long h);

    static native long gradeNew(int w, byte[] lut, float mix, float grain, int[] small, int sw, int sh, float hal);
    static native void gradeFree(long h);
    static native boolean gradeRows(long h, int y0, int[] px, int n);
}
