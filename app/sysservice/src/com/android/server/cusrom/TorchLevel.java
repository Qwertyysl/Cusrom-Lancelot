package com.android.server.cusrom;

import android.content.Context;
import android.database.ContentObserver;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemProperties;
import android.provider.Settings;
import android.util.Slog;
import java.io.BufferedReader;
import java.io.FileReader;

/**
 * Kecerahan lampu suluh (kernel CusRom: PWM perisian pada pin EN pemacu LED191).
 * Assistant menulis tahap pilihan (1..10) ke Settings.Global; servis ini sahaja menetapkan
 * sys.cusrom.torch_level, dan init menulisnya ke parameter kernel. Tahap direndahkan HANYA semasa
 * lampu suluh hidup dan dikembalikan penuh (10) bila ia mati / kamera mengambil alih, supaya
 * flash kamera sentiasa penuh. Servis ini tidak mati di tengah, jadi pemulihan sentiasa berlaku.
 * Semasa malap, wakelock separa dipegang: PWM dijalankan oleh thread kernel yang berhenti bila SoC tidur.
 */
final class TorchLevel {
    private static final String TAG = "CusRomTorch";
    static final String KEY = "cusrom_torch_level10";
    /** Diagnostik untuk log kongsi Assistant: nilai parameter kernel terkini. */
    static final String KEY_STATE = "cusrom_torch_kstate";
    private static final String PROP = "sys.cusrom.torch_level";
    private static final String NODE = "/sys/power/state_cusrom_torch";
    private static final int FULL = 10;

    private final Context c;
    private final Handler h;
    /** ID kamera yang lampu suluhnya hidup (HAL mungkin melapor beberapa ID). */
    private final java.util.Set<String> onIds = new java.util.HashSet<>();
    private boolean on;
    private final Runnable dump = this::dump;
    private PowerManager.WakeLock wl;

    TorchLevel(Context c, Handler h) { this.c = c; this.h = h; }

    void start() {
        if (!"1".equals(SystemProperties.get("ro.cusrom.torch_pwm", "0"))) {
            Slog.i(TAG, "kernel tanpa PWM lampu suluh: kecerahan tidak tersedia");
            return;
        }
        SystemProperties.set(PROP, String.valueOf(FULL));
        wl = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CusRom:torch_pwm");
        wl.setReferenceCounted(false);
        c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new ContentObserver(h) {
                    @Override public void onChange(boolean self) { apply(); }
                });
        CameraManager cm = c.getSystemService(CameraManager.class);
        cm.registerTorchCallback(new CameraManager.TorchCallback() {
            @Override public void onTorchModeChanged(String id, boolean enabled) {
                if (enabled) onIds.add(id); else onIds.remove(id);
                on = !onIds.isEmpty();
                apply();
            }
            @Override public void onTorchModeUnavailable(String id) {
                // kamera dibuka: flash/lampu video mesti penuh
                onIds.remove(id);
                on = !onIds.isEmpty();
                apply();
            }
        }, h);
        Slog.i(TAG, "kawalan kecerahan lampu suluh aktif");
    }

    private int last = -1;
    private boolean lastOn;

    private void apply() {
        int lvl = Settings.Global.getInt(c.getContentResolver(), KEY, FULL);
        int want = on ? Math.max(1, Math.min(FULL, lvl)) : FULL;
        // kamera dibuka = panggilan balik untuk setiap id kamera: tulis prop & log hanya bila berubah
        if (want == last && on == lastOn) return;
        last = want;
        lastOn = on;
        try {
            SystemProperties.set(PROP, String.valueOf(want));
            Slog.i(TAG, "tahap " + want + (on ? " (hidup)" : " (mati: penuh)"));
        } catch (Throwable t) { Slog.w(TAG, "set " + want, t); }
        try {
            if (want < FULL) { if (!wl.isHeld()) wl.acquire(); }
            else if (wl.isHeld()) wl.release();
        } catch (Throwable t) { Slog.w(TAG, "wakelock", t); }
        h.removeCallbacks(dump);
        h.postDelayed(dump, 400);
    }

    private void dump() {
        String s;
        try (BufferedReader r = new BufferedReader(new FileReader(NODE))) { s = r.readLine(); }
        catch (Throwable t) { s = "tidak dapat dibaca: " + t.getClass().getSimpleName(); }
        if (s == null) s = "-";
        Slog.i(TAG, "kernel: " + s);
        try { Settings.Global.putString(c.getContentResolver(), KEY_STATE, s); } catch (Throwable ignored) { }
    }
}
