package my.cusrom.kunci;

import android.os.Bundle;

/** Rupa jam skrin kunci. Medan sama disimpan oleh editor dan dibaca oleh SystemUI. */
public final class Jam {
    /** susun: satu baris, dua baris, dua baris di kiri (majalah), satu baris tinggi. */
    public static final int SATU = 0, DUA = 1, KIRI = 2, TINGGI = 3;
    /** fail dalam assets/jam Assistant; null = serif sistem. */
    static final String[] FON = {"Outfit-VF.ttf", "Nunito-VF.ttf", "Lexend-VF.ttf", null};
    public static final int FONS = FON.length;

    public int susun, fon, tebal = 600, warna = 0xFFFFFFFF;
    /** Saiz berbanding asal susunan, tengah x dan atas blok (pecahan skrin). */
    public float saiz = 1f, x = 0.5f, atas = 0.12f;
    public boolean tarikh = true;

    public static Jam siap(int susun) {
        Jam j = new Jam();
        j.susun = susun;
        switch (susun) {
            case DUA: j.tebal = 700; j.atas = 0.09f; break;
            case KIRI: j.fon = 3; j.tebal = 500; j.x = 0.33f; j.atas = 0.1f; break;
            case TINGGI: j.fon = 1; j.tebal = 700; j.atas = 0.1f; break;
            default: j.tebal = 500;
        }
        return j;
    }

    public Jam salin() { return dari(ke()); }

    public Bundle ke() {
        Bundle b = new Bundle();
        b.putInt("susun", susun);
        b.putInt("fon", fon);
        b.putInt("tebal", tebal);
        b.putInt("warna", warna);
        b.putFloat("saiz", saiz);
        b.putFloat("x", x);
        b.putFloat("atas", atas);
        b.putBoolean("tarikh", tarikh);
        return b;
    }

    /** Nilai luar julat dihadkan: Bundle datang dari proses lain. */
    public static Jam dari(Bundle b) {
        Jam j = new Jam();
        if (b == null) return j;
        j.susun = Math.max(0, Math.min(3, b.getInt("susun")));
        j.fon = Math.max(0, Math.min(FONS - 1, b.getInt("fon")));
        j.tebal = Math.max(100, Math.min(900, b.getInt("tebal", 600)));
        j.warna = b.getInt("warna", 0xFFFFFFFF) | 0xFF000000;
        j.saiz = had(b.getFloat("saiz", 1f), 0.45f, 1.7f, 1f);
        j.x = had(b.getFloat("x", 0.5f), 0f, 1f, 0.5f);
        j.atas = had(b.getFloat("atas", 0.12f), 0f, 0.8f, 0.12f);
        j.tarikh = b.getBoolean("tarikh", true);
        return j;
    }

    private static float had(float v, float a, float b, float lalai) { return Float.isNaN(v) ? lalai : Math.max(a, Math.min(b, v)); }
}
