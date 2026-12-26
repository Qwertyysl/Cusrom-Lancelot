package my.cusrom.assistant.face;

import java.nio.ByteBuffer;

/**
 * Kerja piksel imbasan muka dalam Rust (app/rust/assistant, libcusassistant.so). OK = false bila
 * pustaka gagal dimuat: FacePixels menggunakan kod Java yang sama hasilnya.
 */
final class Rs {
    static final boolean OK;

    static {
        boolean ok = false;
        try {
            System.loadLibrary("cusassistant");
            ok = true;
        } catch (Throwable t) {
            // UnsatisfiedLinkError: ABI lain atau pustaka tiada
        }
        OK = ok;
    }

    private Rs() { }

    static native boolean upright(ByteBuffer y, int stride, int step, int w, int h, int rot, int[] out);
    static native boolean features(int[] px, int w, int h, float left, float top, float side, float[] out);
}
