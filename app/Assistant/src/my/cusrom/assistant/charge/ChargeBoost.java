package my.cusrom.assistant.charge;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;
import android.util.Log;

/**
 * Boost cas: semasa mengecas, kurangkan beban dan haba supaya had terma pengecas (MTK menurunkan
 * arus input bila panas) lambat dicetuskan. Tidak menaikkan had perkakasan: lancelot (SMB1351)
 * sudah membenarkan sehingga 3 A dengan pengecas HVDCP/QC; kelajuan sebenar ikut pengecas & kabel.
 *
 * Bila dicucuk & hidup: tutup app latar (killBackgroundProcesses, berulang setiap 15 min), jeda
 * segerak automatik, matikan imbasan Wi-Fi/Bluetooth sentiasa. Semua dipulihkan bila dicabut,
 * dimatikan, atau selepas proses mati (bendera "engaged").
 */
public final class ChargeBoost extends BroadcastReceiver {
    static final String TAG = "CusRomBoost";
    public static final String KEY_ON = "boost_on";
    private static final String P_ENGAGED = "engaged", P_SYNC = "sync", P_WIFI = "wifi_scan", P_BLE = "ble_scan";
    private static final long REPEAT = 15 * 60_000L;
    private static ChargeBoost inst;

    private final Context ctx;
    private final Handler h;
    private boolean engaged;

    public static synchronized ChargeBoost get(Context c) {
        if (inst == null) inst = new ChargeBoost(c.getApplicationContext());
        return inst;
    }

    private ChargeBoost(Context c) {
        ctx = c;
        HandlerThread t = new HandlerThread("charge-boost");
        t.start();
        h = new Handler(t.getLooper());
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("charge_boost", Context.MODE_PRIVATE);
    }

    public static boolean on(Context c) { return prefs(c).getBoolean(KEY_ON, false); }

    public void start() {
        // proses mati semasa boost: pulihkan dahulu
        if (prefs(ctx).getBoolean(P_ENGAGED, false)) h.post(this::release);
        IntentFilter f = new IntentFilter(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        ctx.registerReceiver(this, f);
        refresh();
    }

    public boolean engaged() { return engaged; }

    /** Panggil selepas pengguna menukar pilihan. */
    public void refresh() { h.post(this::evaluate); }

    @Override public void onReceive(Context c, Intent i) { refresh(); }

    private void evaluate() {
        try {
            Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            boolean plugged = b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            boolean want = plugged && on(ctx);
            if (want && !engaged) engage();
            else if (!want && engaged) release();
            else if (!want && prefs(ctx).getBoolean(P_ENGAGED, false)) release();
        } catch (Throwable t) { Log.w(TAG, "nilai", t); }
    }

    private void engage() {
        ContentResolver cr = ctx.getContentResolver();
        SharedPreferences.Editor e = prefs(ctx).edit();
        // simpan nilai asal SEKALI (jangan tindih dengan nilai boost jika engage berulang)
        if (!prefs(ctx).getBoolean(P_ENGAGED, false)) {
            try { e.putBoolean(P_SYNC, ContentResolver.getMasterSyncAutomatically()); } catch (Throwable ignored) { }
            e.putInt(P_WIFI, Settings.Global.getInt(cr, "wifi_scan_always_enabled", 0));
            e.putInt(P_BLE, Settings.Global.getInt(cr, "ble_scan_always_enabled", 0));
        }
        e.putBoolean(P_ENGAGED, true).commit();
        engaged = true;
        try { ContentResolver.setMasterSyncAutomatically(false); } catch (Throwable t) { Log.w(TAG, "segerak", t); }
        try { Settings.Global.putInt(cr, "wifi_scan_always_enabled", 0); } catch (Throwable t) { Log.w(TAG, "wifi", t); }
        try { Settings.Global.putInt(cr, "ble_scan_always_enabled", 0); } catch (Throwable t) { Log.w(TAG, "ble", t); }
        h.removeCallbacks(clean);
        h.post(clean);
        Log.i(TAG, "boost hidup");
    }

    private final Runnable clean = new Runnable() {
        @Override public void run() {
            if (!engaged) return;
            try {
                long freed = my.cusrom.assistant.opt.Optimizer.killBackground(ctx);
                Log.i(TAG, "app latar ditutup, " + freed / (1024 * 1024) + " MB");
            } catch (Throwable t) { Log.w(TAG, "tutup app", t); }
            h.postDelayed(this, REPEAT);
        }
    };

    private void release() {
        h.removeCallbacks(clean);
        SharedPreferences p = prefs(ctx);
        if (p.getBoolean(P_ENGAGED, false)) {
            ContentResolver cr = ctx.getContentResolver();
            try { ContentResolver.setMasterSyncAutomatically(p.getBoolean(P_SYNC, true)); } catch (Throwable t) { Log.w(TAG, "segerak", t); }
            try { Settings.Global.putInt(cr, "wifi_scan_always_enabled", p.getInt(P_WIFI, 0)); } catch (Throwable t) { Log.w(TAG, "wifi", t); }
            try { Settings.Global.putInt(cr, "ble_scan_always_enabled", p.getInt(P_BLE, 0)); } catch (Throwable t) { Log.w(TAG, "ble", t); }
            p.edit().putBoolean(P_ENGAGED, false).commit();
            Log.i(TAG, "boost mati, tetapan dipulihkan");
        }
        engaged = false;
    }
}
