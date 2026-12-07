package my.cusrom.assistant.perf;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.PowerManager;
import my.cusrom.assistant.R;

/**
 * Pengawal haba & suhu cas.
 *  - Status haba sistem (Thermal HAL) >= SEDERHANA -> notifikasi amaran (sistem sendiri mengehadkan prestasi).
 *  - Suhu bateri > 42 °C semasa mengecas -> amaran (cas panas memendekkan hayat bateri).
 * Prestasi ikut bateri: mod LOW_POWER power HAL aktif automatik bila Penjimat bateri dihidupkan.
 */
public final class PerfGuard {
    private static final String CH = "thermal";
    private static final int ID_THERMAL = 21, ID_CHARGE = 22;
    private static final int HOT_CHARGE_DECI = 420;
    private static PerfGuard sInstance;
    private final Context ctx;
    private final NotificationManager nm;
    private boolean chargeWarned;

    public static synchronized PerfGuard get(Context c) {
        if (sInstance == null) sInstance = new PerfGuard(c.getApplicationContext());
        return sInstance;
    }

    private PerfGuard(Context c) {
        ctx = c;
        nm = c.getSystemService(NotificationManager.class);
    }

    public void start() {
        PowerManager pm = ctx.getSystemService(PowerManager.class);
        pm.addThermalStatusListener(ctx.getMainExecutor(), this::onThermal);
        ctx.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { onBattery(i); }
        }, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    private void onThermal(int status) {
        if (status < PowerManager.THERMAL_STATUS_MODERATE) { nm.cancel(ID_THERMAL); return; }
        String lvl = ctx.getString(status >= PowerManager.THERMAL_STATUS_SEVERE ? R.string.perf_severe : R.string.perf_moderate);
        notify(ID_THERMAL, ctx.getString(R.string.perf_hot_title, lvl), ctx.getString(R.string.perf_hot_text));
    }

    private void onBattery(Intent i) {
        int plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        if (plugged != 0 && temp >= HOT_CHARGE_DECI) {
            if (!chargeWarned) {
                notify(ID_CHARGE, ctx.getString(R.string.perf_charge_title, temp / 10f), ctx.getString(R.string.perf_charge_text));
                chargeWarned = true;
            }
        } else if (temp < HOT_CHARGE_DECI - 20 || plugged == 0) {
            if (chargeWarned) nm.cancel(ID_CHARGE);
            chargeWarned = false;
        }
    }

    private void notify(int id, String title, String text) {
        // saluran dicipta semula setiap kali: nama ikut bahasa semasa (proses persistent kekal hidup bila bahasa ditukar)
        NotificationChannel ch = new NotificationChannel(CH, ctx.getString(R.string.perf_channel), NotificationManager.IMPORTANCE_DEFAULT);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
        nm.notify(id, new Notification.Builder(ctx, CH).setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle(title).setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text)).setOnlyAlertOnce(true).build());
    }
}
