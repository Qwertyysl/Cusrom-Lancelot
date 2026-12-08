package com.android.server.cusrom;

import android.content.Context;
import android.database.ContentObserver;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.SystemProperties;
import android.provider.Settings;
import android.util.Slog;
import java.io.BufferedReader;
import java.io.FileReader;

/**
 * Kecerahan lampu suluh (kernel CusRom: PWM perisian pada pin EN pemacu LED191).
 * Assistant menulis tahap pilihan (1..5) ke Settings.Global; servis ini sahaja menetapkan
 * sys.cusrom.torch_level, dan init menulisnya ke parameter kernel. Tahap direndahkan HANYA semasa
 * lampu suluh hidup dan dikembalikan penuh (5) bila ia mati / kamera mengambil alih, supaya
 * flash kamera sentiasa penuh. Servis ini tidak mati di tengah, jadi pemulihan sentiasa berlaku.
 */
final class TorchLevel {
    private static final String TAG = "CusRomTorch";
    static final String KEY = "cusrom_torch_level";
    /** Diagnostik untuk log kongsi Assistant: nilai parameter kernel terkini. */
    static final String KEY_STATE = "cusrom_torch_kstate";
    private static final String PROP = "sys.cusrom.torch_level";
    private static final String PARAMS = "/sys/module/flashlights_led191/parameters/";
    private static final int FULL = 5;

    private final Context c;
    private final Handler h;
    private volatile boolean on;
    private final Runnable dump = this::dump;

    TorchLevel(Context c, Handler h) { this.c = c; this.h = h; }

    void start() {
        if (!"1".equals(SystemProperties.get("ro.cusrom.torch_pwm", "0"))) {
            Slog.i(TAG, "kernel tanpa PWM lampu suluh: kecerahan tidak tersedia");
            return;
        }
        SystemProperties.set(PROP, String.valueOf(FULL));
        c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new ContentObserver(h) {
                    @Override public void onChange(boolean self) { apply(); }
                });
        CameraManager cm = c.getSystemService(CameraManager.class);
        cm.registerTorchCallback(new CameraManager.TorchCallback() {
            @Override public void onTorchModeChanged(String id, boolean enabled) {
                on = enabled;
                apply();
            }
            @Override public void onTorchModeUnavailable(String id) {
                // kamera dibuka: flash/lampu video mesti penuh
                on = false;
                apply();
            }
        }, h);
        Slog.i(TAG, "kawalan kecerahan lampu suluh aktif");
    }

    private void apply() {
        int lvl = Settings.Global.getInt(c.getContentResolver(), KEY, FULL);
        int want = on ? Math.max(1, Math.min(FULL, lvl)) : FULL;
        try {
            SystemProperties.set(PROP, String.valueOf(want));
            Slog.i(TAG, "tahap " + want + (on ? " (hidup)" : " (mati: penuh)"));
        } catch (Throwable t) { Slog.w(TAG, "set " + want, t); }
        h.removeCallbacks(dump);
        h.postDelayed(dump, 400);
    }

    private void dump() {
        StringBuilder b = new StringBuilder();
        for (String p : new String[]{"torch_level", "torch_pwm_active", "torch_last_duty", "torch_last_timeout"}) {
            String v;
            try (BufferedReader r = new BufferedReader(new FileReader(PARAMS + p))) { v = r.readLine(); }
            catch (Throwable t) { v = "?"; }
            b.append(p.replace("torch_", "")).append('=').append(v).append(' ');
        }
        String s = b.toString().trim();
        Slog.i(TAG, "kernel: " + s);
        try { Settings.Global.putString(c.getContentResolver(), KEY_STATE, s); } catch (Throwable ignored) { }
    }
}
