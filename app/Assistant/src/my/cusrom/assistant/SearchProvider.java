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

    /**
     * {kunci, tajuk (R.string), ringkasan (R.string), kata kunci, kelas aktiviti (pakej:kelas jika luar)}.
     * Tajuk & ringkasan dibaca ikut bahasa sistem semasa indeks dibina; kata kunci sengaja dwibahasa.
     */
    static final Object[][] ITEMS = {
        {"cusrom_hub", R.string.app_name, R.string.search_hub_sum,
            "assistant cusrom rom tetapan ciri custom features settings", ".HubActivity"},
        {"cusrom_gesture", R.string.gesture_3f_title, R.string.search_gesture_sum,
            "screenshot tangkap skrin 3 jari tiga jari leret gerak isyarat gesture", ".gesture.GestureActivity"},
        {"cusrom_sound", R.string.sound_brand, R.string.sound_settings_sum,
            "bunyi audio sound equalizer eq bass treble speaker pembesar suara fon kepala headphone dolby kuat", ".sound.SoundActivity"},
        {"cusrom_game", R.string.game_space, R.string.game_settings_sum,
            "game permainan gaming fps prestasi performance mod game space jangan ganggu", ".game.GameSpaceActivity"},
        {"cusrom_dns", R.string.dns_settings_title, R.string.dns_presets_list,
            "dns private peribadi adguard bancuh tiarap tiar cloudflare quad9 google iklan ads sekat", ".dns.DnsActivity"},
        {"cusrom_health", R.string.health_title, R.string.health_sum,
            "bateri battery health kesihatan kapasiti capacity kitaran cycle suhu haus mah", ".health.BatteryHealthActivity"},
        {"cusrom_charge", R.string.search_charge_title, R.string.search_charge_sum,
            "cas charging charge watt voltan arus pengecas laju notifikasi", ".charge.ChargingActivity"},
        {"cusrom_bypass", R.string.charge_pause_title, R.string.search_bypass_sum,
            "bypass charging main sambil cas game pengecasan bateri panas pass through", ".charge.ChargingActivity"},
        {"cusrom_tempguard", R.string.search_temp_title, R.string.search_temp_sum,
            "suhu temperature panas had limit cas charging haba", ".charge.ChargingActivity"},
        {"cusrom_pc", R.string.pc_title, R.string.search_pc_sum,
            "pc mode desktop komputer tetingkap window freeform taskbar bar tugas tetikus mouse dex miracast tv", ".pc.PcModeActivity"},
        {"cusrom_keyboard", R.string.keyboard_title, R.string.keyboard_sum,
            "papan kekunci keyboard gboard heliboard taip typing ime input", ".keyboard.KeyboardActivity"},
        {"cusrom_wallpaper", R.string.kunci_title, R.string.kunci_sub,
            "kertas dinding wallpaper gaya style skrin kunci lock screen jam clock foto photo depth", ".lock.GayaActivity"},
        {"cusrom_theme", R.string.theme_title, R.string.theme_fonts_list,
            "fon font tulisan typeface ikon icon bentuk shape tema theme", ".theme.ThemeActivity"},
        {"cusrom_optimize", R.string.opt_title, R.string.opt_apps_sub,
            "optimumkan optimize cache bersih clean ram memori memory app latar background boost pembersih cleaner", ".opt.OptimizeActivity"},
        {"cusrom_screen", R.string.screen_title, R.string.screen_sub,
            "skrin screen display paparan hz 60 75 90 refresh rate kadar segar semula smooth lancar panel", ".screen.ScreenActivity"},
        {"cusrom_iconpack", R.string.iconpack_title, R.string.iconpack_nav_sub,
            "pek ikon icon pack lawnicons arcticons bertema themed monochrome import", ".theme.IconPackActivity"},
        {"cusrom_applock", R.string.applock_title, R.string.applock_sum,
            "kunci app lock kata laluan password cap jari fingerprint privasi", ".lock.AppLockActivity"},
        {"cusrom_pocket", R.string.pocket_title, R.string.pocket_sum,
            "poket pocket sentuhan touch tak sengaja proximity", ".gesture.GestureActivity"},
        {"cusrom_face", R.string.face_name, R.string.search_face_sum,
            "face unlock muka wajah buka kunci kamera depan", ".face.FaceActivity"},
        {"cusrom_contributors", R.string.contributors_title, R.string.search_contrib_sum,
            "penyumbang contributors kredit credits pembina tentang about", ".about.ContributorsActivity"},
        {"cusrom_update", R.string.update_title, R.string.update_entry_sub,
            "kemas kini update ota versi rom terbaru naik taraf lancelot-tool", ".update.UpdateActivity"},
    };

    @Override public boolean onCreate() { return true; }

    @Override
    public Cursor queryXmlResources(String[] projection) {
        return new MatrixCursor(XML);
    }

    @Override
    public Cursor queryRawData(String[] projection) {
        MatrixCursor c = new MatrixCursor(RAW);
        android.content.Context ctx = getContext();
        String screen = ctx.getString(R.string.app_name);
        for (Object[] it : ITEMS) {
            String pkg = PKG, cls = (String) it[4];
            if (cls.contains(":")) { pkg = cls.substring(0, cls.indexOf(':')); cls = cls.substring(cls.indexOf(':') + 1); }
            else cls = PKG + cls;
            String title = ctx.getString((Integer) it[1]), sum = ctx.getString((Integer) it[2]);
            c.addRow(new Object[]{0, title, sum, sum, null, it[3], screen, cls,
                    R.drawable.ic_cusrom, "android.intent.action.MAIN", pkg, cls, it[0], -1, 0, null});
        }
        return c;
    }

    @Override
    public Cursor queryNonIndexableKeys(String[] projection) {
        return new MatrixCursor(new String[]{"key"});
    }
}
