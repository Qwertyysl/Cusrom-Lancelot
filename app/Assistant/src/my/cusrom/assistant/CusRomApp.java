package my.cusrom.assistant;

import android.app.Application;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.util.List;
import my.cusrom.assistant.perf.PerfGuard;
import my.cusrom.assistant.sound.SoundEngine;

/**
 * Proses CusROM Services (android:persistent — sentiasa hidup seperti komponen sistem lain).
 * Memegang enjin bunyi global dan pengawal prestasi/haba.
 */
public class CusRomApp extends Application {
    static final String TAG = "CusRomApp";

    @Override
    public void onCreate() {
        super.onCreate();
        // Proses persistent: satu ralat di sini = app mati berulang kali -> SEMUA ciri hilang
        // (notifikasi cas, Settings, GSF ID). Setiap bahagian diasingkan.
        Handler h = new Handler(Looper.getMainLooper());
        safe("bunyi", () -> {
            SoundEngine eng = SoundEngine.get(this);
            h.postDelayed(() -> safe("bunyi.apply", eng::apply), 3000);
            // audioserver boleh restart -> kesan hilang. Bina semula bila main audio bermula.
            getSystemService(AudioManager.class).registerAudioPlaybackCallback(new AudioManager.AudioPlaybackCallback() {
                @Override
                public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                    safe("bunyi.cb", () -> {
                        if (!configs.isEmpty() && eng.wanted() && !eng.active()) {
                            eng.apply();
                        }
                    });
                }
            }, h);
        });
        safe("prestasi", () -> PerfGuard.get(this).start());
        safe("jenama", () -> hideLineage(this));
        safe("kemas kini", () -> my.cusrom.assistant.update.UpdateCheckService.schedule(this));
        safe("kesihatan", () -> my.cusrom.assistant.health.HealthMeter.start(this));
        safe("papan kekunci", () -> h.postDelayed(() -> safe("kb", () -> my.cusrom.assistant.keyboard.Keyboards.firstRun(this)), 8000));
        safe("pengawal cas", () -> my.cusrom.assistant.charge.ChargeGuard.get(this).start());
        safe("boost cas", () -> my.cusrom.assistant.charge.ChargeBoost.get(this).start());
        safe("cas", () -> { if (BootReceiver.isCharging(this) && BootReceiver.chargeNotifOn(this)) BootReceiver.startCharge(this); });
    }

    /** Komponen LineageOS yang diganti versi CusRom (awan penyumbang, akuarium sotong). */
    static final String[] LINEAGE_HIDE = {
        "org.lineageos.lineageparts/org.lineageos.lineageparts.contributors.ContributorsCloudFragment",
        "org.lineageos.lineageparts/org.lineageos.lineageparts.egg.octo.Ocquarium",
        // logo Lineage bila "Versi CusRom" diketik 3x (bentuk logo dilukis dalam kod, tak boleh di-overlay)
        "org.lineageos.lineageparts/org.lineageos.lineageparts.logo.PlatLogoActivity",
    };

    static void hideLineage(android.content.Context c) {
        android.content.pm.PackageManager pm = c.getPackageManager();
        for (String f : LINEAGE_HIDE) {
            android.content.ComponentName cn = android.content.ComponentName.unflattenFromString(f);
            try {
                if (pm.getComponentEnabledSetting(cn) != android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                    pm.setComponentEnabledSetting(cn, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            android.content.pm.PackageManager.DONT_KILL_APP);
            } catch (IllegalArgumentException missing) {
                // komponen tiada dalam build ini
            }
        }
    }

    static void safe(String what, Runnable r) {
        try { r.run(); } catch (Throwable t) { Log.e(TAG, "gagal: " + what, t); }
    }
}
