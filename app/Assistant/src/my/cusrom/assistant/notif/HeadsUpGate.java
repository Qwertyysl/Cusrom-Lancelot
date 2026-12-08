package my.cusrom.assistant.notif;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.helper.SystemHelperService;
import my.cusrom.assistant.pc.shell.NotifListener;
import my.cusrom.assistant.pc.shell.Shell;

/**
 * Pemilik tunggal Settings.Global heads_up_notifications_enabled (SystemUI membacanya serta-merta).
 * Heads-up sistem dimatikan HANYA bila pendengar pemberitahuan bersambung, servis pembantu hidup
 * (ia memegang tetingkap pil/toast) DAN (Mod PC aktif ATAU gaya notifikasi = pil CusRom).
 * Selain itu sentiasa dihidupkan semula. Servis sistem juga menetapkannya 1 setiap boot (gagal-buka).
 */
public final class HeadsUpGate {
    static final String TAG = "CusRomPill";
    public static final String KEY_STYLE = "notif_style";   // "cusrom" (lalai) | "android"
    private static final String GLOBAL = "heads_up_notifications_enabled";

    private HeadsUpGate() { }

    public static boolean pillStyle(Context c) {
        return !"android".equals(Features.prefs(c).getString(KEY_STYLE, "cusrom"));
    }

    public static boolean shellActive() {
        Shell s = Shell.get();
        return s != null && s.active();
    }

    /** Pil yang memaparkan pemberitahuan sekarang (bukan Mod PC). */
    public static boolean pillOwns(Context c) {
        return pillStyle(c) && !shellActive() && NotifListener.connected() && SystemHelperService.get() != null;
    }

    public static void sync(Context c) {
        boolean ours = NotifListener.connected() && SystemHelperService.get() != null
                && (shellActive() || pillStyle(c));
        int want = ours ? 0 : 1;
        try {
            if (Settings.Global.getInt(c.getContentResolver(), GLOBAL, 1) != want) {
                Settings.Global.putInt(c.getContentResolver(), GLOBAL, want);
                Log.i(TAG, "heads-up sistem " + (want == 1 ? "hidup" : "mati"));
            }
        } catch (Exception e) { Log.w(TAG, "heads-up", e); }
    }
}
