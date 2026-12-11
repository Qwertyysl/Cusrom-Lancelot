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
}
