package com.android.server.cusrom;

/**
 * Enjin muat turun dalam Rust (app/rust/muat). Pemegang `h` sah dari mula() hingga lepas(). OK = false jika pustaka
 * tiada atau tidak dapat dimuat: ChunkDownloader memakai enjin Java.
 */
final class MuatRust {
    static final boolean OK;
    static final String SEBAB;

    static {
        String e = null;
        try {
            System.load(System.getProperty("cusmuat", "/system/lib64/libcusmuat.so"));
        } catch (Throwable t) {
            e = String.valueOf(t.getMessage());
        }
        OK = e == null;
        SEBAB = e;
    }

    private MuatRust() { }

    static native long mula(String url, String tmp, String parts, long size, long spanWaitMs);
    /** tamat (0/1), siap, bait/s, sambungan aktif, nombor kemas kini. */
    static native long[] keadaan(long h);
    /** Baris log baharu; huruf pertama 'i' atau 'w'. */
    static native String log(long h);
    static native String gambaran(long h);
    /** "" = siap atau dibatalkan, "!..." = Java patut ambil alih, lain = ralat. */
    static native String hasil(long h);
    static native void batal(long h);
    static native void lepas(long h);
}
