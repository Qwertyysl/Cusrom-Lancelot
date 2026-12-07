package my.cusrom.assistant.sound;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.audiofx.DynamicsProcessing;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import my.cusrom.assistant.R;

/**
 * CusRom Sound — pemproses bunyi global (sesi 0 / output mix) menggunakan kesan
 * DynamicsProcessing asli Android (libdynproc dalam vendor). Rantaian:
 *   gandaan masuk -> EQ 10 jalur -> pemampat 3 jalur (MBC) -> limiter (anti-pecah)
 * Profil bertukar automatik ikut laluan: speaker phone vs fon kepala/Bluetooth.
 */
public final class SoundEngine {
    static final String TAG = "CusRomSound";
    public static final float[] FREQ = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 20000};
    public static final String[] FREQ_LABEL = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};

    /** Pratetap: {id (log sahaja), gandaan masuk dB, EQ x10 dB}. Nama paparan: SPEAKER_NAMES/HEADPHONE_NAMES. */
    public static final Object[][] SPEAKER = {
        {"cusrom", 3f, new float[]{-12, -6, 1, 2, 0, 0, 2, 3, 1.5f, 0}},
        {"music", 3f, new float[]{-12, -5, 2, 2.5f, 0, -0.5f, 1, 2.5f, 2, 1}},
        {"movies", 4f, new float[]{-12, -6, 0, 1, 1, 2, 3, 2, 0, -1}},
        {"game", 3f, new float[]{-12, -6, 0, 0, 0, 1, 3, 4, 2, 0}},
        {"voice", 4f, new float[]{-12, -9, -3, 0, 2, 3, 3, 1, -1, -3}},
    };
    public static final Object[][] HEADPHONE = {
        {"balanced", 0f, new float[]{1, 1, 0.5f, 0, 0, 0, 0.5f, 1, 1, 0.5f}},
        {"bass", 0f, new float[]{5, 4, 3, 1, 0, 0, 0, 0.5f, 1, 0.5f}},
        {"clear", 0f, new float[]{0, 0, 0, -1, 0, 1, 2, 3, 2, 1}},
        {"flat", 0f, new float[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0}},
    };
    /** Nama paparan pratetap (R.string), indeks sepadan dengan SPEAKER / HEADPHONE. */
    public static final int[] SPEAKER_NAMES = {
        R.string.snd_cusrom_speaker, R.string.snd_music, R.string.snd_movies, R.string.snd_game, R.string.snd_voice,
    };
    public static final int[] HEADPHONE_NAMES = {
        R.string.snd_balanced, R.string.sound_bass, R.string.snd_clear, R.string.snd_flat,
    };

    private static SoundEngine sInstance;
    private final Context ctx;
    private final AudioManager am;
    private DynamicsProcessing dp;
    private boolean headphone;

    public static synchronized SoundEngine get(Context c) {
        if (sInstance == null) sInstance = new SoundEngine(c.getApplicationContext());
        return sInstance;
    }

    private SoundEngine(Context c) {
        ctx = c;
        am = c.getSystemService(AudioManager.class);
        am.registerAudioDeviceCallback(new AudioDeviceCallback() {
            @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { apply(); }
            @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { apply(); }
        }, new Handler(Looper.getMainLooper()));
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("sound", Context.MODE_PRIVATE);
    }

    public boolean isHeadphone() { return headphone; }

    private boolean detectHeadphone() {
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            switch (d.getType()) {
                case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                case AudioDeviceInfo.TYPE_USB_HEADSET:
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                case AudioDeviceInfo.TYPE_BLE_HEADSET:
                case AudioDeviceInfo.TYPE_BLE_SPEAKER:
                    return true;
                default:
            }
        }
        return false;
    }

    /** Bina semula & kenakan konfigurasi ikut tetapan semasa. Selamat dipanggil berulang. */
    public synchronized void apply() {
        SharedPreferences p = prefs(ctx);
        headphone = detectHeadphone();
        if (!p.getBoolean("enabled", true)) { release(); return; }
        String k = headphone ? "hp_" : "sp_";
        Object[][] presets = headphone ? HEADPHONE : SPEAKER;
        int idx = Math.min(p.getInt(k + "preset", 0), presets.length - 1);
        float inGain = (Float) presets[idx][1];
        float[] eq = ((float[]) presets[idx][2]).clone();
        for (int i = 0; i < eq.length; i++) eq[i] += p.getFloat(k + "eq" + i, 0f);  // tambahan pengguna
        float bass = p.getFloat(k + "bass", 0.5f);      // 0..1
        float loud = p.getFloat(k + "loud", 0.5f);      // 0..1
        float clarity = p.getFloat(k + "clarity", 0.5f);

        try {
            if (dp == null) {
                DynamicsProcessing.Config cfg = new DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                        true, FREQ.length, true, 3, false, 0, true).build();
                dp = new DynamicsProcessing(Integer.MAX_VALUE, 0, cfg);
            }
            dp.setInputGainAllChannelsTo(inGain + (loud - 0.5f) * 6f);   // -3..+3 dB di sekeliling pratetap

            DynamicsProcessing.Eq pre = new DynamicsProcessing.Eq(true, true, FREQ.length);
            for (int i = 0; i < FREQ.length; i++) {
                float g = eq[i];
                if (i == 2 || i == 3) g += (bass - 0.5f) * 6f;            // 125/250 Hz: bass yang speaker mampu
                if (i == 6 || i == 7) g += (clarity - 0.5f) * 5f;         // 2k/4k: kejelasan suara
                pre.setBand(i, new DynamicsProcessing.EqBand(true, FREQ[i], clamp(g, -15, 12)));
            }
            dp.setPreEqAllChannelsTo(pre);

            // Pemampat 3 jalur: rendah dipadatkan (bass terasa penuh tanpa pecah), tengah/tinggi lembut
            DynamicsProcessing.Mbc mbc = new DynamicsProcessing.Mbc(true, true, 3);
            mbc.setBand(0, new DynamicsProcessing.MbcBand(true, 300, 5, 80, 3f, -24, 6, -90, 1, 0, headphone ? 1 : 3));
            mbc.setBand(1, new DynamicsProcessing.MbcBand(true, 3000, 3, 60, 2f, -20, 6, -90, 1, 0, 1));
            mbc.setBand(2, new DynamicsProcessing.MbcBand(true, 20000, 1, 40, 1.8f, -18, 6, -90, 1, 0, 0.5f));
            dp.setMbcAllChannelsTo(mbc);

            // Limiter: siling -1 dBFS supaya kuat tetapi tak pecah/clip pada speaker kecil
            dp.setLimiterAllChannelsTo(new DynamicsProcessing.Limiter(true, true, 0, 1, 60, 10f, -1f, 0));
            dp.setEnabled(true);
            Log.i(TAG, (headphone ? "fon kepala" : "speaker") + " pratetap=" + presets[idx][0]);
        } catch (Throwable t) {
            Log.w(TAG, "DynamicsProcessing gagal", t);
            release();
        }
    }

    public synchronized boolean active() { return dp != null && dp.getEnabled(); }

    public synchronized void release() {
        if (dp != null) { try { dp.release(); } catch (Throwable ignored) { } dp = null; }
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
