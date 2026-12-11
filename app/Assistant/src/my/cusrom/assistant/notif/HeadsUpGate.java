package my.cusrom.assistant.notif;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.helper.SystemHelperService;
import my.cusrom.assistant.pc.shell.NotifListener;

/**
 * Pemilik tunggal Settings.Global heads_up_notifications_enabled (SystemUI membacanya serta-merta).
 * Heads-up sistem dimatikan HANYA bila pendengar pemberitahuan bersambung, servis pembantu hidup
 * (ia memegang tetingkap pil) DAN gaya notifikasi = pil CusRom.
 * Selain itu sentiasa dihidupkan semula. Servis sistem juga menetapkannya 1 setiap boot (gagal-buka).
 */
public final class HeadsUpGate {
    static final String TAG = "CusRomPill";
    public static final String KEY_STYLE = "notif_style";   // "island" (lalai) | "cusrom" (pil lama) | "android"
    private static final String GLOBAL = "heads_up_notifications_enabled";

    private HeadsUpGate() { }

    public static boolean pillStyle(Context c) {
        return !"android".equals(Features.prefs(c).getString(KEY_STYLE, "island"));
    }

    /** Live Activity Island: pulau di notch untuk notifikasi, panggilan, pemasa dan lain-lain. */
    public static boolean islandStyle(Context c) {
        return "island".equals(Features.prefs(c).getString(KEY_STYLE, "island"));
    }

    /** Jenis aktiviti pulau (lalai hidup): call, timer, download, charge. */
    public static boolean islandType(Context c, String type) {
        return Features.prefs(c).getBoolean("island_" + type, true);
    }

    /** Pil yang memaparkan pemberitahuan sekarang. */
    public static boolean pillOwns(Context c) {
        return pillStyle(c) && NotifListener.connected() && SystemHelperService.get() != null;
    }

    public static void sync(Context c) {
        boolean ours = NotifListener.connected() && SystemHelperService.get() != null
                && pillStyle(c);
        int want = ours ? 0 : 1;
        try {
            if (Settings.Global.getInt(c.getContentResolver(), GLOBAL, 1) != want) {
                Settings.Global.putInt(c.getContentResolver(), GLOBAL, want);
                Log.i(TAG, "heads-up sistem " + (want == 1 ? "hidup" : "mati"));
            }
        } catch (Exception e) { Log.w(TAG, "heads-up", e); }
    }

    // ------------------------------------------------------------------ peratus bateri
    private static final String PCT = "status_bar_show_battery_percent";
    /** Nilai peratus bateri pengguna sebelum gaya pulau (dipulihkan bila tukar gaya); -1 = tiada. */
    private static final String KEY_PCT_SAVED = "cusrom_pct_before_island";

    /**
     * Gaya pulau (Live Activity): peratus bateri DALAM ikon (status bar sempit di sebelah pulau).
     * Gaya lain: nilai pengguna sebelum itu dipulihkan. LineageOS: 0 sembunyi, 1 dalam ikon, 2 sebelah.
     */
    /** Settings.Global: 1 = gaya pulau aktif; sysservice menutup "Live updates" Android untuk Clock. */
    public static final String KEY_ISLAND_LIVE = "cusrom_island_live";

    public static void syncBatteryPct(Context c) {
        android.content.ContentResolver cr = c.getContentResolver();
        try {
            int want = islandStyle(c) ? 1 : 0;
            if (Settings.Global.getInt(cr, KEY_ISLAND_LIVE, 0) != want) Settings.Global.putInt(cr, KEY_ISLAND_LIVE, want);
        } catch (Exception e) {
            Log.w(TAG, "pulau live", e);
        }
        try {
            int cur = linPct(cr);
            int saved = Settings.Global.getInt(cr, KEY_PCT_SAVED, -1);
            if (islandStyle(c)) {
                if (cur == 1) return;
                if (saved < 0) Settings.Global.putInt(cr, KEY_PCT_SAVED, cur < 0 ? 2 : cur);
                setLinPct(cr, 1);
                Log.i(TAG, "pulau: peratus bateri dalam ikon");
            } else if (saved >= 0) {
                setLinPct(cr, saved);
                Settings.Global.putInt(cr, KEY_PCT_SAVED, -1);
                Log.i(TAG, "peratus bateri dipulihkan: " + saved);
            }
        } catch (Exception e) {
            Log.w(TAG, "peratus bateri", e);
        }
    }

    private static int linPct(android.content.ContentResolver cr) {
        try (android.database.Cursor q = cr.query(android.net.Uri.parse("content://lineagesettings/system"),
                new String[]{"value"}, "name=?", new String[]{PCT}, null)) {
            if (q != null && q.moveToFirst()) return Integer.parseInt(q.getString(0));
        } catch (Exception ignored) { }
        return -1;
    }

    private static void setLinPct(android.content.ContentResolver cr, int v) {
        android.content.ContentValues cv = new android.content.ContentValues();
        cv.put("name", PCT);
        cv.put("value", String.valueOf(v));
        cr.insert(android.net.Uri.parse("content://lineagesettings/system"), cv);
    }
}
