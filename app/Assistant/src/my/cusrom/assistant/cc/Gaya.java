package my.cusrom.assistant.cc;

import android.content.Context;
import android.provider.Settings;

/**
 * Rupa Pusat Kawalan: tiga gaya atas jubin, tindakan dan mod suai yang sama. Dibaca setiap kali panel
 * dibuka, jadi pertukaran berkuat kuasa serta-merta. Gelap/cerah dan permukaan ikut tema sistem.
 */
public final class Gaya {
    /** Settings.Global: 0 = iOS, 1 = Pixel (Android 17), 2 = Kapsul (HyperOS, MagicOS, One UI). */
    static final String KEY = "cusrom_cc_look";
    public static final int IOS = 0, PIXEL = 1, KAPSUL = 2;
    static int cur;
    private static boolean dark;

    private Gaya() { }

    public static int get(Context c) {
        int v = Settings.Global.getInt(c.getContentResolver(), KEY, IOS);
        return v < IOS || v > KAPSUL ? IOS : v;
    }

    public static void set(Context c, int v) { Settings.Global.putInt(c.getContentResolver(), KEY, v); }

    static void load(Context c, boolean night) {
        cur = get(c);
        dark = night;
    }

    /** Setiap gaya mengingat susunannya sendiri; gaya iOS meneruskan susunan yang sudah disimpan. */
    static String pref(int look) { return look == IOS ? Cc.PREF_LAYOUT : Cc.PREF_LAYOUT + "_" + look; }

    static String layout() {
        switch (cur) {
            case PIXEL:
                return "bright:4:1,wifi:2:1,bt:2:1,data:2:1,torch:1:1,rot:1:1,focus:2:1,air:1:1,dark:1:1,media:4:2,"
                        + "vol:2:1,hot:1:1,cast:1:1,dns:2:1,rec:1:1,saver:1:1";
            case KAPSUL:
                return "wifi:2:1,data:2:1,media:2:2,bright:1:2,vol:1:2,bt:1:1,torch:1:1,rot:1:1,focus:1:1,dark:1:1,"
                        + "air:1:1,game:1:1,rec:1:1,batt:2:1,ram:2:1,dns:2:1,hot:1:1,cast:1:1";
            default:
                return "wifi:2:1,data:1:1,air:1:1,bt:2:1,torch:1:1,rot:1:1,media:2:2,bright:1:2,vol:1:2,focus:2:1,"
                        + "dark:1:1,cast:1:1,hot:1:1,rec:1:1,calc:1:1,camera:1:1,dns:2:1,game:1:1,saver:1:1";
        }
    }

    /** Warna fungsi gaya Kapsul; cukup pekat untuk ikon dan teks putih di atasnya. */
    private static int tone(String id) {
        switch (id) {
            case "wifi": case "bt": case "cast": return 0xFF1467E8;
            case "data": case "hot": case "saver": return 0xFF17803F;
            case "air": case "timer": case "calc": return 0xFFB85A00;
            case "focus": case "game": return 0xFF6A4BE0;
            case "rec": case "rot": return 0xFFD02F36;
            case "dns": return 0xFF08756F;
            case "torch": return 0xFFFFD257;
            default: return Cc.ON;
        }
    }

    static int on(String id) {
        if (cur == PIXEL) return Cc.ON;
        // iOS: satu warna sahaja. Gelap: putih dengan ikon gelap; cerah: warna tema dengan ikon putih
        if (cur == IOS) return dark ? 0xFFFFFFFF : Cc.ON;
        return tone(id);
    }

    static int onFg(String id) {
        if (cur == PIXEL) return Cc.ON_FG;
        if (cur == IOS) return dark ? 0xFF1B1C22 : Cc.ON_FG;
        int t = tone(id);
        return t == Cc.ON ? Cc.ON_FG : "torch".equals(id) ? 0xFF3B2A00 : 0xFFFFFFFF;
    }

    static int fill() { return cur != PIXEL && dark ? 0xFFF4F4F7 : Cc.ON; }

    static int fillFg() { return cur != PIXEL && dark ? (cur == IOS ? 0xFF1B1C22 : 0xFF555B6C) : Cc.ON_FG; }
}
