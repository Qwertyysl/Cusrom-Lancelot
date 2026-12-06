package my.cusrom.battery;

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
    static final String PKG = "my.cusrom.battery";

    /** {kunci, tajuk, ringkasan, kata kunci, kelas aktiviti (pakej:kelas jika luar)} */
    static final String[][] ITEMS = {
        {"cusrom_hub", "CusRom", "Semua ciri CusRom",
            "cusrom rom tetapan ciri custom features settings", ".HubActivity"},
        {"cusrom_sound", "CusRom Sound", "Penala speaker & fon kepala",
            "bunyi audio sound equalizer eq bass treble speaker pembesar suara fon kepala headphone dolby kuat", ".sound.SoundActivity"},
        {"cusrom_game", "Game Space", "FPS, mod prestasi, Jangan Ganggu semasa game",
            "game permainan gaming fps prestasi performance mod game space jangan ganggu", ".game.GameSpaceActivity"},
        {"cusrom_dns", "DNS peribadi pratetap", "AdGuard, Bancuh, Tiarap, Cloudflare, Quad9, Google",
            "dns private peribadi adguard bancuh tiarap tiar cloudflare quad9 google iklan ads sekat", ".dns.DnsActivity"},
        {"cusrom_health", "Kesihatan bateri", "Kapasiti sebenar, kitaran cas, suhu",
            "bateri battery health kesihatan kapasiti capacity kitaran cycle suhu haus", ".health.BatteryHealthActivity"},
        {"cusrom_charge", "Paparan cas (watt)", "Notifikasi watt, voltan & arus semasa mengecas",
            "cas charging charge watt voltan arus pengecas laju notifikasi", ".HubActivity"},
        {"cusrom_theme", "Fon & bentuk ikon", "Inter, Manrope, Lexend, Nunito, Outfit",
            "fon font tulisan typeface ikon icon bentuk shape tema theme", ".theme.ThemeActivity"},
        {"cusrom_applock", "Kunci app", "Cap jari / PIN untuk app pilihan",
            "kunci app lock kata laluan password cap jari fingerprint privasi", ".lock.AppLockActivity"},
        {"cusrom_pocket", "Mod poket", "Halang sentuhan dalam poket",
            "poket pocket sentuhan touch tak sengaja proximity", ".pocket.PocketActivity"},
        {"cusrom_face", "Face unlock", "Buka kunci dengan wajah",
            "face unlock muka wajah buka kunci kamera depan", ".face.FaceActivity"},
        {"cusrom_update", "Kemas kini CusRom", "Muat turun & pasang versi terbaru terus dari phone",
            "kemas kini update ota versi rom terbaru naik taraf",
            "org.lineageos.updater:org.lineageos.updater.UpdatesActivity"},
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
            c.addRow(new Object[]{0, it[1], it[2], it[2], null, it[3], "CusRom", cls,
                    R.drawable.ic_cusrom, "android.intent.action.MAIN", pkg, cls, it[0], -1, 0, null});
        }
        return c;
    }

    @Override
    public Cursor queryNonIndexableKeys(String[] projection) {
        return new MatrixCursor(new String[]{"key"});
    }
}
