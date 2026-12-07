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
import my.cusrom.assistant.helper.Features;

/**
 * CusRom Sound — pemproses bunyi global (sesi 0 / output mix) menggunakan kesan
 * DynamicsProcessing asli Android (libdynproc dalam vendor). Rantaian:
 *   gandaan masuk -> EQ 10 jalur -> pemampat 3 jalur (MBC) -> limiter (anti-pecah)
 * Nota: sebarang kesan perisian pada sesi 0 membuang laluan audio FAST untuk trek baharu
 * (AudioFlinger EffectChain::isFastCompatible) — kos latensi untuk semua app.
 * Profil bertukar automatik ikut laluan: speaker phone vs fon kepala/Bluetooth.
 */
public final class SoundEngine {
    static final String TAG = "CusRomSound";
    /**
     * Pinggir ATAS setiap jalur (javadoc DynamicsProcessing: "topmost frequency"), oktaf dari 44 Hz.
     * Dipilih supaya tiada jalur kosong pada bingkai 10 ms (FFT 512 @48 kHz = bin 93.75 Hz).
     */
    public static final float[] FREQ = {44, 88, 177, 354, 707, 1414, 2828, 5657, 11314, 24000};
    public static final String[] FREQ_LABEL = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};
    /** Bingkai biasa 20 ms (resolusi bass lebih halus); profil game 10 ms (latensi & masa tindak balas pemampat). */
    static final float FRAME_NORMAL_MS = 20f, FRAME_GAME_MS = 10f;

    /** Pratetap: {id (log sahaja), gandaan masuk dB, EQ x10 dB}. Nama paparan: SPEAKER_NAMES/HEADPHONE_NAMES. */
    public static final Object[][] SPEAKER = {
        {"cusrom", 0f, new float[]{-12, -12, -6, 1, 1, 0, 2, 3, 1, 0}},
        {"music", 0f, new float[]{-12, -12, -5, 2, 1, -0.5f, 1, 2.5f, 2, 1}},
        {"movies", 0f, new float[]{-12, -12, -6, 1, 1.5f, 2, 3, 2, 0, -1}},
        {"game", 0f, new float[]{-12, -12, -8, -3, 0, 1, 3, 4, 2, -1}},
        {"voice", 0f, new float[]{-12, -12, -9, -3, 1, 3, 3, 1, -1, -3}},
    };
    public static final Object[][] HEADPHONE = {
        {"balanced", 0f, new float[]{1, 1, 1, 0.5f, 0, 0, 0.5f, 1, 1, 0.5f}},
        {"bass", -2f, new float[]{5, 5, 3.5f, 1.5f, 0, 0, 0, 0.5f, 1, 0.5f}},
        {"clear", 0f, new float[]{0, 0, 0, -0.5f, 0, 1, 2, 3, 2, 1}},
        {"flat", 0f, new float[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0}},
    };
    /** Profil game "tapak kaki": potong bass/dentuman, naikkan 1.4-11 kHz (klik langkah & transien). */
    static final float[] GAME_STEP_SPEAKER = {-12, -12, -8, -3, 0, 1, 3, 4, 2, -1};
    static final float[] GAME_STEP_HEAD = {0, -1, -2, -1.5f, -0.5f, 0.5f, 2.5f, 3.5f, 1.5f, 0};

    /** Mod bunyi Game Space (Features "game_audio"). */
    public static final int GAME_AUDIO_NORMAL = 0, GAME_AUDIO_STEPS = 1, GAME_AUDIO_IMMERSIVE = 2, GAME_AUDIO_OFF = 3;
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
    private float builtFrame;
    /** Game Space: game sedang di depan (dalam memori sahaja; proses mati = kembali biasa). */
    private volatile boolean gameActive;
    /** Ralat terakhir semasa membina kesan (dipaparkan di halaman Bunyi), null = tiada. */
    public volatile String lastError;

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

    /** Dipanggil oleh Game Space bila game mula/tamat. */
    public void setGame(boolean on) {
        if (gameActive == on) return;
        gameActive = on;
        apply();
    }

    private int gameAudio() {
        return gameActive ? Features.prefs(ctx).getInt("game_audio", GAME_AUDIO_NORMAL) : GAME_AUDIO_NORMAL;
    }

    /** Patutkah kesan berjalan sekarang (hidup & bukan mod game "tanpa kesan"). */
    public boolean wanted() {
        return prefs(ctx).getBoolean("enabled", true) && gameAudio() != GAME_AUDIO_OFF;
    }

    /** Jalur "bass" yang boleh dihasilkan: fon kepala 44-177 Hz, speaker 177-707 Hz. Kejelasan 1.4-5.7 kHz. */
    public static int[] bassBands(boolean hp) { return hp ? new int[]{1, 2} : new int[]{3, 4}; }
    public static final int[] CLARITY_BANDS = {6, 7};

    /** Nilai asal pratetap untuk gelangsar (dB): {bass, kejelasan, kekuatan}. */
    public static float[] presetLevels(boolean hp, int idx) {
        Object[][] presets = hp ? HEADPHONE : SPEAKER;
        idx = Math.max(0, Math.min(idx, presets.length - 1));
        float[] eq = (float[]) presets[idx][2];
        return new float[]{snap(mean(eq, bassBands(hp))), snap(mean(eq, CLARITY_BANDS)), snap((Float) presets[idx][1])};
    }

    /** Ikut grid gelangsar 0.5 dB supaya kedudukan asal tepat "Lalai". */
    private static float snap(float v) { return Math.round(v * 2f) / 2f; }

    private static float mean(float[] v, int[] idx) {
        float s = 0;
        for (int i : idx) s += v[i];
        return s / idx.length;
    }

    /**
     * Satu sumber kebenaran untuk enjin, gelangsar & graf: lengkung EQ akhir (dB x10) dan gandaan masuk.
     * Offset pengguna (dB) disimpan sebagai k+"bass_db", k+"clarity_db", k+"loud_db"; sifar = nilai pratetap.
     */
    public static float[] curve(SharedPreferences p, boolean hp, int game, float[] inGainOut) {
        String k = hp ? "hp_" : "sp_";
        Object[][] presets = hp ? HEADPHONE : SPEAKER;
        int idx = Math.min(p.getInt(k + "preset", 0), presets.length - 1);
        if (game == GAME_AUDIO_IMMERSIVE) idx = hp ? 1 /* bass */ : 2 /* filem */;
        float inGain = (Float) presets[idx][1];
        float[] eq = ((float[]) presets[idx][2]).clone();
        boolean steps = game == GAME_AUDIO_STEPS;
        if (steps) { eq = (hp ? GAME_STEP_HEAD : GAME_STEP_SPEAKER).clone(); inGain = hp ? -1f : 0f; }
        for (int i = 0; i < eq.length; i++) eq[i] += p.getFloat(k + "eq" + i, 0f);
        if (!steps) {
            float b = p.getFloat(k + "bass_db", 0f), c = p.getFloat(k + "clarity_db", 0f);
            for (int i : bassBands(hp)) eq[i] += b;
            for (int i : CLARITY_BANDS) eq[i] += c;
        }
        for (int i = 0; i < eq.length; i++) eq[i] = clamp(eq[i], -15, 12);
        if (inGainOut != null) inGainOut[0] = inGain + p.getFloat(k + "loud_db", 0f);
        return eq;
    }

    public int currentGame() { return gameAudio(); }

    /** Bina semula & kenakan konfigurasi ikut tetapan semasa. Selamat dipanggil berulang. */
    public synchronized void apply() {
        SharedPreferences p = prefs(ctx);
        headphone = detectHeadphone();
        if (!wanted()) { Log.i(TAG, "dimatikan (tetapan/mod game)"); release(); return; }
        int game = gameAudio();
        boolean steps = game == GAME_AUDIO_STEPS;
        float[] g = new float[1];
        float[] eq = curve(p, headphone, game, g);
        float frame = game == GAME_AUDIO_NORMAL ? FRAME_NORMAL_MS : FRAME_GAME_MS;

        try {
            if (dp != null && builtFrame != frame) release();   // saiz bingkai tetap dalam Config: bina semula
            if (dp == null) {
                DynamicsProcessing.Config cfg = new DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                        true, FREQ.length, true, 3, false, 0, true)
                        .setPreferredFrameDuration(frame).build();
                dp = new DynamicsProcessing(Integer.MAX_VALUE, 0, cfg);
                builtFrame = frame;
            }
            dp.setInputGainAllChannelsTo(clamp(g[0], -6, 4));   // limiter RMS: elak pecah

            DynamicsProcessing.Eq pre = new DynamicsProcessing.Eq(true, true, FREQ.length);
            for (int i = 0; i < FREQ.length; i++) {
                pre.setBand(i, new DynamicsProcessing.EqBand(true, FREQ[i], eq[i]));
            }
            dp.setPreEqAllChannelsTo(pre);

            // MbcBand(enabled, cutoff, attack, release, ratio, threshold, knee, noiseGate, expander, preGain, postGain)
            DynamicsProcessing.Mbc mbc = new DynamicsProcessing.Mbc(true, true, 3);
            if (steps && !headphone) {
                // naikkan bunyi perlahan (langkah) & tekan dentuman: tengah/tinggi dimampat + gandaan solek
                mbc.setBand(0, new DynamicsProcessing.MbcBand(true, 354, 2, 100, 4f, -30, 6, -70, 1.5f, 0, 0));
                mbc.setBand(1, new DynamicsProcessing.MbcBand(true, 2828, 2, 80, 2.5f, -30, 10, -70, 1.5f, 0, 6));
                mbc.setBand(2, new DynamicsProcessing.MbcBand(true, 24000, 2, 80, 2.5f, -30, 10, -70, 1.5f, 0, 6));
            } else if (steps) {
                // fon kepala: nisbah lembut — MBC per saluran, nisbah tinggi mengecilkan beza kiri/kanan
                mbc.setBand(0, new DynamicsProcessing.MbcBand(true, 354, 2, 100, 2f, -24, 8, -70, 1.5f, 0, 0));
                mbc.setBand(1, new DynamicsProcessing.MbcBand(true, 2828, 2, 100, 1.8f, -28, 10, -70, 1.5f, 0, 3));
                mbc.setBand(2, new DynamicsProcessing.MbcBand(true, 24000, 2, 100, 1.8f, -28, 10, -70, 1.5f, 0, 3.5f));
            } else {
                // rendah dipadatkan (bass penuh tanpa pecah), tengah/tinggi lembut
                mbc.setBand(0, new DynamicsProcessing.MbcBand(true, 354, 5, 80, 3f, -24, 6, -90, 1, 0, headphone ? 1 : 3));
                mbc.setBand(1, new DynamicsProcessing.MbcBand(true, 2828, 3, 60, 2f, -20, 6, -90, 1, 0, 1));
                mbc.setBand(2, new DynamicsProcessing.MbcBand(true, 24000, 1, 40, 1.8f, -18, 6, -90, 1, 0, 0.5f));
            }
            dp.setMbcAllChannelsTo(mbc);

            // Limiter(inUse, enabled, linkGroup, attack, release, ratio, threshold, postGain).
            // Pengesan RMS blok (bukan puncak): siling -4/-3 dB beri ruang supaya puncak tembakan tak clip.
            dp.setLimiterAllChannelsTo(headphone
                    ? new DynamicsProcessing.Limiter(true, true, 0, 1, 60, 10f, -3f, 0)
                    : new DynamicsProcessing.Limiter(true, true, 0, 1, 60, 20f, -4f, 0));
            dp.setEnabled(true);
            lastError = null;
        } catch (Throwable t) {
            Log.w(TAG, "DynamicsProcessing gagal", t);
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            release();
            return;
        }
        // log berasingan: ralat di sini tidak boleh mematikan kesan
        try {
            Log.i(TAG, (headphone ? "fon kepala" : "speaker") + " pratetap=" + p.getInt(headphone ? "hp_preset" : "sp_preset", 0)
                    + " game=" + game + " bingkai=" + dp.getConfig().getPreferredFrameDuration() + "ms aktif=" + dp.getEnabled());
        } catch (Throwable ignored) { }
    }


    public synchronized boolean active() { return dp != null && dp.getEnabled(); }

    public synchronized void release() {
        if (dp != null) { try { dp.release(); } catch (Throwable ignored) { } dp = null; }
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
