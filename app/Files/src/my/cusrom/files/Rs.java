package my.cusrom.files;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Enjin Rust (app/rust/fail). Laluan dihantar sebagai bait UTF-8 dipisah NUL. */
final class Rs {
    static final int SALIN = 0, PINDAH = 1, PADAM = 2, ZIP = 3, UNZIP = 4, CARI = 5;
    static final int IMBAS = 0, JALAN = 1, KEMAS = 2, SIAP = 3, BATAL = 4, PENUH = 5, RALAT = 6;

    static { System.loadLibrary("cusfail"); }

    private Rs() { }

    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static byte[] b(List<String> s) { return b(String.join("\0", s)); }

    /** Pilihan pertembungan: 0 simpan kedua-dua, 1 ganti, 2 langkau; carian: 1 = termasuk yang tersorok. */
    static native long mula(int apa, byte[] dari, byte[] ke, int pilih);
    /** {tahap, bait, jumlah bait, fail, jumlah fail, gagal, dilangkau, ditemui, perubahan yang tidak boleh diundur} */
    static native boolean status(long id, long[] o);
    /** 0 fail semasa, 1 ralat pertama, 2 hasil. */
    static native byte[] teks(long id, int apa);
    /** 0 sambung, 1 jeda, 2 batal, 3 lupakan. */
    static native void kawal(long id, int apa);
    static native byte[] isi(byte[] folder, boolean sorok, int susun);
    /** {item, fail, bait}; bait -1 = terlalu banyak. */
    static native boolean ukur(byte[] folder, int had, long[] o);
}
