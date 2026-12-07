package my.cusrom.assistant.charge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.util.Log;

/**
 * Pengawal cas CusRom (berjalan dalam proses persistent Assistant):
 *  - Had ikut suhu: bila bateri mencecah suhu had, cas dijeda sehingga sejuk semula.
 *  - Bypass charging (kunci "bypass"): KHAS mod game — cas dihentikan pada paras semasa hanya
 *    bila game di depan (dikesan Game Space). Ini BUKAN pass-through sebenar — bergantung pada HAL kesihatan,
 *    bateri mungkin turun sedikit (~1%) lalu dicas semula (kitaran kecil).
 * Kedua-duanya meminjam kawalan cas LineageOS (mod LIMIT pada paras semasa); tetapan asal
 * pengguna disimpan & dipulihkan bila pengawal dilepaskan. Jika kawalan cas tiada/gagal,
 * pengawal tidak aktif dan tiada status "ditahan" dipaparkan.
 */
public final class ChargeGuard extends BroadcastReceiver {
    static final String TAG = "CusRomCharge";
    public static final String KEY_TEMP = "temp_guard", KEY_STOP = "temp_stop", KEY_BYPASS = "bypass";
    public static final int DEF_STOP = 40, HYST = 3;

    private static ChargeGuard sInstance;
    private final Context ctx;
    private boolean hot;
    /** Sebab pengawal aktif sekarang (untuk paparan): 0 tiada, 1 panas, 2 bypass. */
    private int reason;
    private int heldAt = -1;
    /** Percubaan terakhir mengaktifkan kawalan cas gagal (elak cuba & pulih berulang setiap tick). */
    private boolean failed;
    /** Game di depan (Game Space). Bypass charging hanya aktif semasa bermain. */
    private volatile boolean game;
    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());

    private ChargeGuard(Context c) { ctx = c.getApplicationContext(); }

    public static synchronized ChargeGuard get(Context c) {
        if (sInstance == null) sInstance = new ChargeGuard(c);
        return sInstance;
    }

    public static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("charge", Context.MODE_PRIVATE);
    }

    /**
     * Prop untuk kernel dengan tampalan bypass sebenar (input_suspend tidak putuskan USB). Tampalan
     * itu sudah dibuang, jadi kini sentiasa false; dikekalkan untuk tampalan masa depan.
     */
    public static boolean kernelBypass() {
        return "1".equals(my.cusrom.assistant.about.ContributorsActivity.prop("ro.cusrom.bypass_charging"));
    }

    public void start() {
        // pulihkan tetapan jika proses mati semasa pengawal aktif
        if (prefs(ctx).getBoolean("engaged", false)) release();
        ctx.registerReceiver(this, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    public int reason() { return reason; }

    /**
     * Dipanggil Game Space. Tamat ditangguh 1.5 s supaya tetingkap sementara (dialog kebenaran,
     * pemilih) tidak menghidup-matikan kawalan cas berulang kali.
     */
    public void setGame(boolean on) {
        h.removeCallbacksAndMessages(null);
        if (on) { if (!game) { game = true; refresh(); } }
        else h.postDelayed(() -> { game = false; refresh(); }, 1500);
    }

    public boolean inGame() { return game; }
    public boolean hot() { return hot; }

    /** Panggil selepas pengguna menukar pilihan. */
    public void refresh() {
        failed = false;   // pengguna menukar pilihan -> cuba sekali lagi
        Intent i = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i != null) onReceive(ctx, i);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        try {
            evaluate(i);
        } catch (Throwable t) {
            Log.e(TAG, "evaluate", t);
        }
    }

    private void evaluate(Intent i) {
        SharedPreferences p = prefs(ctx);
        boolean plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100
                / Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
        float temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;

        int stop = p.getInt(KEY_STOP, DEF_STOP);
        if (p.getBoolean(KEY_TEMP, false)) {
            hot = hot ? temp > stop - HYST : temp >= stop;
        } else {
            hot = false;
        }
        boolean bypass = p.getBoolean(KEY_BYPASS, false) && game;
        int want = !plugged ? 0 : hot ? 1 : bypass ? 2 : 0;

        if (want == 0) {
            if (p.getBoolean("engaged", false)) release();
            reason = 0;
            heldAt = -1;
            failed = false;
            return;
        }
        if (failed) return;   // sudah gagal untuk keadaan ini; tunggu cabut pengecas / tukar pilihan
        if (!p.getBoolean("engaged", false)) {
            // kawalan cas tiada: jangan simpan nilai -1 sebagai tetapan asal pengguna
            if (!LineageHealth.supported()) {
                Log.w(TAG, "kawalan cas LineageOS tiada/tidak disokong — pengawal tidak aktif");
                failed = true;
                reason = 0;
                heldAt = -1;
                return;
            }
            // simpan tetapan kawalan cas asal pengguna sekali sahaja
            p.edit().putBoolean("engaged", true)
                    .putBoolean("u_enabled", LineageHealth.enabled())
                    .putInt("u_mode", LineageHealth.mode())
                    .putInt("u_limit", LineageHealth.limit()).commit();
        }
        if (reason != want || heldAt < 0) {
            int at = Math.max(level, 1);
            boolean okMode = LineageHealth.setMode(LineageHealth.MODE_LIMIT);
            boolean okLimit = okMode && LineageHealth.setLimit(at);
            boolean okEnabled = okLimit && LineageHealth.setEnabled(true);
            if (!okEnabled) {
                Log.w(TAG, "kawalan cas gagal: setMode=" + okMode + " setLimit=" + okLimit
                        + " setEnabled=" + okEnabled + " -> pulihkan tetapan asal");
                if (p.getBoolean("engaged", false)) release();
                failed = true;
                reason = 0;
                heldAt = -1;
                return;
            }
            heldAt = at;
            Log.i(TAG, (want == 1 ? "panas " + temp + "°C" : "bypass charging (game)") + " -> tahan pada " + heldAt + "%");
        }
        reason = want;
    }

    private void release() {
        SharedPreferences p = prefs(ctx);
        int mode = p.getInt("u_mode", LineageHealth.MODE_NONE);
        int lim = p.getInt("u_limit", 80);
        if (mode >= 0) LineageHealth.setMode(mode);
        if (lim >= 0) LineageHealth.setLimit(lim);
        LineageHealth.setEnabled(p.getBoolean("u_enabled", false));
        p.edit().putBoolean("engaged", false).commit();
        Log.i(TAG, "dilepaskan, tetapan asal dipulihkan");
    }
}
