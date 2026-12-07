package my.cusrom.assistant;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.provider.SearchIndexablesProvider;

/**
 * Indeks carian Settings (SettingsIntelligence): semua ciri CusRom boleh dicari dari bar carian
 * Settings sama seperti tetapan asal Android. Cara sama LineageParts/Settings sendiri.
 * Indeks dibina semula automatik bila versionCode app berubah.
 */
public class SearchProvider extends SearchIndexablesProvider {
    // SearchIndexablesContract.INDEXABLES_RAW_COLUMNS — SettingsIntelligence baca ikut INDEKS lajur
    static final String[] RAW = {"rank", "title", "summaryOn", "summaryOff", "entries", "keywords",
            "screenTitle", "className", "iconResId", "intentAction", "intentTargetPackage",
            "intentTargetClass", "key", "user_id", "payload_type", "payload"};
    static final String[] XML = {"rank", "xmlResId", "className", "iconResId", "intentAction",
            "intentTargetPackage", "intentTargetClass"};
    static final String PKG = "my.cusrom.assistant";

    /** {kunci, tajuk, ringkasan, kata kunci, kelas aktiviti (pakej:kelas jika luar)} */
    static final String[][] ITEMS = {
        {"cusrom_hub", "Assistant", "Semua ciri CusRom",
            "assistant cusrom rom tetapan ciri custom features settings", ".HubActivity"},
        {"cusrom_gesture", "Screenshot 3 jari", "Leret tiga jari ke bawah untuk screenshot",
            "screenshot tangkap skrin 3 jari tiga jari leret gerak isyarat gesture", ".gesture.GestureActivity"},
        {"cusrom_sound", "CusRom Sound", "Penala speaker & fon kepala",
            "bunyi audio sound equalizer eq bass treble speaker pembesar suara fon kepala headphone dolby kuat", ".sound.SoundActivity"},
        {"cusrom_game", "Game Space", "FPS, mod prestasi, Jangan Ganggu semasa game",
            "game permainan gaming fps prestasi performance mod game space jangan ganggu", ".game.GameSpaceActivity"},
        {"cusrom_dns", "DNS peribadi pratetap", "AdGuard, Bancuh, Tiarap, Cloudflare, Quad9, Google",
            "dns private peribadi adguard bancuh tiarap tiar cloudflare quad9 google iklan ads sekat", ".dns.DnsActivity"},
        {"cusrom_health", "Kesihatan bateri", "Kapasiti sebenar, kitaran cas, suhu",
            "bateri battery health kesihatan kapasiti capacity kitaran cycle suhu haus mah", ".health.BatteryHealthActivity"},
        {"cusrom_charge", "Paparan cas (watt)", "Notifikasi watt, voltan & arus semasa mengecas",
            "cas charging charge watt voltan arus pengecas laju notifikasi", ".charge.ChargingActivity"},
        {"cusrom_bypass", "Bypass charging", "Main sambil cas tanpa mengecas bateri",
            "bypass charging main sambil cas game pengecasan bateri panas pass through", ".charge.ChargingActivity"},
        {"cusrom_tempguard", "Had cas ikut suhu", "Henti cas bila bateri panas",
            "suhu temperature panas had limit cas charging haba", ".charge.ChargingActivity"},
        {"cusrom_boost", "Charging boost", "Cas lebih laju (2.4 A)",
            "charging boost cas laju fast charge arus pengecas", ".charge.ChargingActivity"},
        {"cusrom_pc", "Mod PC", "Tetingkap desktop, bar tugas, tetikus & papan kekunci",
            "pc mode desktop komputer tetingkap window freeform taskbar bar tugas tetikus mouse dex miracast tv", ".pc.PcModeActivity"},
        {"cusrom_keyboard", "Papan kekunci", "HeliBoard atau Gboard",
            "papan kekunci keyboard gboard heliboard taip typing ime input", ".keyboard.KeyboardActivity"},
        {"cusrom_theme", "Fon & bentuk ikon", "Inter, Manrope, Lexend, Nunito, Outfit",
            "fon font tulisan typeface ikon icon bentuk shape tema theme", ".theme.ThemeActivity"},
        {"cusrom_applock", "Kunci app", "Cap jari / PIN untuk app pilihan",
            "kunci app lock kata laluan password cap jari fingerprint privasi", ".lock.AppLockActivity"},
        {"cusrom_pocket", "Mod poket", "Halang sentuhan dalam poket",
            "poket pocket sentuhan touch tak sengaja proximity", ".gesture.GestureActivity"},
        {"cusrom_face", "Face unlock", "Buka kunci dengan wajah",
            "face unlock muka wajah buka kunci kamera depan", ".face.FaceActivity"},
        {"cusrom_contributors", "Penyumbang CusRom", "Pembina & projek sumber terbuka asas",
            "penyumbang contributors kredit credits pembina tentang about", ".about.ContributorsActivity"},
        {"cusrom_update", "Kemas kini CusRom", "Muat turun & pasang versi terbaru terus dari phone",
            "kemas kini update ota versi rom terbaru naik taraf", ".update.UpdateActivity"},
    };

    @Override public boolean onCreate() { return true; }

    @Override
    public Cursor queryXmlResources(String[] projection) {
        return new MatrixCursor(XML);
    }

    @Override
    public Cursor queryRawData(String[] projection) {
        MatrixCursor c = new MatrixCursor(RAW);
        for (String[] it : ITEMS) {
            String pkg = PKG, cls = it[4];
            if (cls.contains(":")) { pkg = cls.substring(0, cls.indexOf(':')); cls = cls.substring(cls.indexOf(':') + 1); }
            else cls = PKG + cls;
            c.addRow(new Object[]{0, it[1], it[2], it[2], null, it[3], "Assistant", cls,
                    R.drawable.ic_cusrom, "android.intent.action.MAIN", pkg, cls, it[0], -1, 0, null});
        }
        return c;
    }

    @Override
    public Cursor queryNonIndexableKeys(String[] projection) {
        return new MatrixCursor(new String[]{"key"});
    }
}
