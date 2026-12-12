package my.cusrom.camera;

import android.content.Context;
import android.content.SharedPreferences;

/** Tetapan Kamera CusRom (satu tempat). */
final class Prefs {
    static final int FLASH_AUTO = 0, FLASH_ON = 1, FLASH_OFF = 2;
    static final int NIGHT_OFF = 0, NIGHT_AUTO = 1, NIGHT_ON = 2;
    static final int RATIO_43 = 0, RATIO_169 = 1, RATIO_11 = 2;

    private final SharedPreferences p;
    Prefs(Context c) { p = c.getSharedPreferences("cam", Context.MODE_PRIVATE); }

    int gi(String k, int d) { return p.getInt(k, d); }
    void i(String k, int v) { p.edit().putInt(k, v).apply(); }
    boolean gb(String k, boolean d) { return p.getBoolean(k, d); }
    void b(String k, boolean v) { p.edit().putBoolean(k, v).apply(); }
    String gs(String k, String d) { return p.getString(k, d); }
    void s(String k, String v) { p.edit().putString(k, v).apply(); }

    int flash() { return gi("flash", FLASH_AUTO); }
    int night() { return gi("night", NIGHT_AUTO); }
    int timer() { return gi("timer", 0); }
    int ratio() { return gi("ratio", RATIO_43); }
    boolean grid() { return gb("grid", false); }
    boolean mirror() { return gb("mirror", true); }
    boolean keep() { return gb("keep", true); }
    boolean location() { return gb("location", false); }
    String look() { return gs("look", "none"); }
    /** Kekuatan gaya 0..100 (setiap gaya). */
    int strength(String look) { return gi("str_" + look, 80); }
    int grain(Looks.Look k) { return gi("grain_" + k.id, Math.round(k.grain * 100)); }
    int halation(Looks.Look k) { return gi("hal_" + k.id, Math.round(k.halation * 100)); }
    /** Saiz foto pilihan bagi nisbah (WxH), kosong = terbesar. */
    String photoSize(int ratio) { return gs("psize_" + ratio, ""); }
    /** 0 = 1080p30, 1 = 720p30, 2 = 1080p60 */
    int videoQ() { return gi("videoq", 0); }
    /** HDR+ (MFNR + HDR HAL MediaTek), lalai hidup. */
    boolean hdr() { return gb("hdr", true); }
    /** Kekuatan kabur potret 0..100 (slider f/nombor). */
    int portraitBlur() { return gi("pblur", Math.round(Portrait.DEFAULT_STRENGTH * 100)); }

    /** Ikut binaan ROM: saiz tinggi diuji semula selepas kemas kini. */
    static String hiBadKey(String id) { return "hibad_" + id + "_" + android.os.Build.VERSION.INCREMENTAL; }

    /** Kamera yang HAL-nya menolak saiz resolusi tinggi: hadkan senarai kepada saiz biasa. */
    void fixSizes(java.util.List<Cam.Info> l) {
        for (Cam.Info i : l) if (gb(hiBadKey(i.id), false) && i.jpegStd.length > 0) { i.jpeg = i.jpegStd; i.hiBad = true; }
    }
}
