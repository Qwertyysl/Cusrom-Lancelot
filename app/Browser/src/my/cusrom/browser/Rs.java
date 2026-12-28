package my.cusrom.browser;

import java.lang.ref.Cleaner;

/**
 * Enjin penapis dalam Rust (app/rust/browser, libcusbrowser.so). OK = false bila pustaka gagal
 * dimuat: Filters menggunakan enjin Java sebagai sandaran. Hanya Filters yang memanggil kelas ini.
 */
final class Rs {
    static final boolean OK;
    static final Cleaner CLEANER;

    static {
        boolean ok = false;
        Cleaner c = null;
        try {
            System.loadLibrary("cusbrowser");
            c = Cleaner.create();
            ok = true;
        } catch (Throwable t) {
            // UnsatisfiedLinkError: ABI lain atau pustaka tiada
        }
        CLEANER = c;
        OK = ok;
    }

    private Rs() { }

    static native long builderNew();
    static native void builderText(long b, String s);
    static native boolean builderFile(long b, String path);
    /** Pembina dimiliki oleh panggilan ini; jangan digunakan lagi. 0 = gagal. */
    static native long build(long b);
    static native void free(long h);
    static native int count(long h, int what);
    static native int decide(long h, String url, String host, String pageHost);
    static native boolean hostListed(long h, String host);
    /** Enjin siap dari fail `save`; 0 jika tiada, rosak atau dibuat daripada senarai lain. */
    static native long restore(String path, long key);
    static native boolean save(long h, String path, long key);
    static native String hideCss(long h, String host, boolean generic);
}
