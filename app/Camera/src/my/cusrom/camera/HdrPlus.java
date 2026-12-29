package my.cusrom.camera;

/**
 * HDR gaya Pixel (HDR+): beberapa bingkai yang sengaja digelapkan (EV negatif, supaya langit dan
 * lampu tidak terbakar) dipuratakan untuk membuang hingar, kemudian bayang diangkat semula dengan
 * pemetaan nada setempat. Dikira oleh Rust (Rs, app/rust/core/src/hdr.rs) dan diuji sepadan dengan
 * rujukan asalnya oleh app/rust/parity. Pustaka tiada = memori tidak cukup: foto biasa disimpan.
 *
 * Langkah:
 * 1. tambah: setiap bingkai (Y penuh, U/V separuh) dijajarkan ke bingkai pertama (anjakan global,
 *    kasar 1/8 kemudian halus) dan piksel yang bergerak diganti nilai rujukan (tiada bayang berganda);
 * 2. linear: purata dinyahgamma (sRGB) dengan ketepatan jumlah bingkai;
 * 3. grid kecerahan: purata log2 luminans setiap sel 32 px, dilicinkan;
 * 4. nada setiap sel: dedahan dipulihkan (2^ev), kawasan gelap dicerahkan lagi ke arah kelabu
 *    tengah (had 4x), kemudian lengkung filmik (putih kekal putih, terang digulung lembut);
 * 5. gandaan setiap piksel: sel berjiran ditimbang ikut jarak DAN beza kecerahan piksel dengan sel
 *    (upsampling bilateral bersama: tiada halo di tepi langit/bangunan), dicampur gandaan piksel itu
 *    sendiri supaya lampu kecil dalam kawasan gelap tidak terbakar;
 * 6. RGB linear x gandaan, kembali ke sRGB dengan kontras S ringan; kroma dilicinkan 3x3.
 */
final class HdrPlus implements AutoCloseable {
    /** n baris ARGB bermula di y. */
    interface Rows { void rows(int y, int n, int[] argb); }

    final int w, h;
    private int n;
    private final Rs.Handle nat;
    /** Ringkasan untuk log (diisi oleh finish). */
    String note = "";

    HdrPlus(int w, int h) {
        this.w = w; this.h = h;
        nat = new Rs.Handle(Rs.OK ? Rs.hdrNew(w, h) : 0, Rs::hdrFree);
    }

    /** Anggaran memori (bait) termasuk satu bingkai masuk. */
    static long bytesNeeded(int w, int h) { return (long) w * h * 5; }

    int frames() { return n; }

    /** Baris bingkai semasa (JPEG dinyahkod): y dan rows genap, piksel rapat. */
    void argb(int y, int rows, int[] px) { Rs.check(Rs.hdrRows(nat.h, y, px, rows * w)); }

    /** Bingkai semasa terus dari bitmap; false = format lain (guna argb()). */
    boolean frame(android.graphics.Bitmap b) { return Rs.hdrFrame(nat.h, b); }

    /** Bingkai semasa lengkap: gabungkan. */
    void commit() { Rs.check(Rs.hdrAdd(nat.h)); n++; }

    /** Hasil ditulis terus ke bitmap w x h; false = format lain, guna finish(ev, out). */
    boolean finish(double ev, android.graphics.Bitmap out) {
        Rs.check(Rs.hdrFinish(nat.h, ev));
        if (!Rs.hdrRenderFrame(nat.h, out)) return false;
        note = Rs.hdrNote(nat.h);
        return true;
    }

    /** ev = berapa stop bingkai digelapkan (cth. 1). Hasil ARGB baris demi baris. */
    void finish(double ev, Rows out) {
        Rs.check(Rs.hdrFinish(nat.h, ev));
        int[] px = new int[w * 128];
        for (int y = 0; y < h; y += 128) {
            int rows = Math.min(128, h - y);
            Rs.check(Rs.hdrRender(nat.h, y, px, rows * w));
            out.rows(y, rows, px);
        }
        note = Rs.hdrNote(nat.h);
    }

    @Override public void close() { nat.close(); }
}
