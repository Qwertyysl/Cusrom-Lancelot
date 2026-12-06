package my.cusrom.battery;

import android.app.Application;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Handler;
import android.os.Looper;
import java.util.List;
import my.cusrom.battery.perf.PerfGuard;
import my.cusrom.battery.sound.SoundEngine;

/**
 * Proses CusROM Services (android:persistent — sentiasa hidup seperti komponen sistem lain).
 * Memegang enjin bunyi global dan pengawal prestasi/haba.
 */
public class CusRomApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Handler h = new Handler(Looper.getMainLooper());
        SoundEngine eng = SoundEngine.get(this);
        h.postDelayed(eng::apply, 3000);
        // audioserver boleh restart -> kesan hilang. Bina semula bila main audio bermula.
        getSystemService(AudioManager.class).registerAudioPlaybackCallback(new AudioManager.AudioPlaybackCallback() {
            @Override
            public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                if (!configs.isEmpty() && SoundEngine.prefs(CusRomApp.this).getBoolean("enabled", true)
                        && !eng.active()) {
                    eng.apply();
                }
            }
        }, h);
        PerfGuard.get(this).start();
    }
}
