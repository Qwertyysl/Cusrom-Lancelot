package my.cusrom.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import java.util.Locale;

/**
 * Notifikasi semasa mengecas (nampak juga di skrin kunci):
 *   "⚡ 9.6 W · 72%"
 *   "Penuh dalam 1 j 05 min · 5.02 V · 1.91 A · 34.5°C"
 * Berhenti sendiri bila pengecas dicabut.
 */
public class ChargeService extends Service {
    private static final String CH = "charge";
    private static final int ID = 1;
    private static final long PERIOD_MS = 5000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private NotificationManager nm;
    private BatteryManager bm;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (update()) handler.postDelayed(this, PERIOD_MS);
        }
    };

    private final BroadcastReceiver unplug = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { finish(); }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        bm = getSystemService(BatteryManager.class);
        NotificationChannel ch = new NotificationChannel(CH, getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(getString(R.string.channel_desc));
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
        registerReceiver(unplug, new IntentFilter(Intent.ACTION_POWER_DISCONNECTED), RECEIVER_NOT_EXPORTED);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(ID, build(getString(R.string.charge_charging), ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        handler.removeCallbacks(tick);
        handler.post(tick);
        return START_NOT_STICKY;
    }

    private void finish() {
        handler.removeCallbacks(tick);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tick);
        try { unregisterReceiver(unplug); } catch (IllegalArgumentException ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    /** @return false bila tak lagi mengecas (servis ditamatkan). */
    private boolean update() {
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null || b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0) { finish(); return false; }

        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int pct = level >= 0 && scale > 0 ? level * 100 / scale : -1;
        int mv = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);           // mV
        int temp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);     // 0.1 °C
        boolean full = b.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_FULL;

        int ua = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW); // µA (tanda ikut peranti)
        double amps = ua == Integer.MIN_VALUE ? 0 : Math.abs(ua) / 1_000_000.0;
        double volts = mv / 1000.0;
        double watts = amps * volts;

        String eta;
        if (full || pct >= 100) {
            eta = getString(R.string.charge_full);
        } else {
            long ms = bm.computeChargeTimeRemaining();
            if (ms <= 0) ms = estimateMs(pct, amps);
            eta = ms > 0 ? getString(R.string.charge_full_in, fmt(ms)) : getString(R.string.charge_estimating);
        }
        int held = my.cusrom.assistant.charge.ChargeGuard.get(this).reason();
        if (held != 0) eta = getString(held == 1 ? R.string.charge_held_hot : R.string.charge_held_paused);
        String title = String.format(Locale.US, "⚡ %.1f W · %d%%", watts, pct);
        String text = String.format(Locale.US, "%s · %.2f V · %.2f A · %.1f°C", eta, volts, amps, temp / 10.0);
        nm.notify(ID, build(title, text));
        return true;
    }

    /** Anggaran sandaran dari pembilang cas bila sistem tiada anggaran. */
    private long estimateMs(int pct, double amps) {
        int counter = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER); // µAh
        if (pct <= 0 || amps < 0.05 || counter <= 0) return -1;
        double fullUah = counter * 100.0 / pct;
        double hours = (fullUah - counter) / 1_000_000.0 / amps;
        return (long) (hours * 3_600_000 * 1.15); // +15%: arus berkurang menjelang penuh
    }

    private String fmt(long ms) {
        long m = ms / 60000;
        return m >= 60 ? String.format(Locale.US, getString(R.string.duration_hm), m / 60, m % 60)
                : String.format(Locale.US, getString(R.string.duration_m), m);
    }

    private Notification build(String title, String text) {
        Intent ctl = new Intent(this, my.cusrom.assistant.charge.ChargingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 0, ctl, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_STATUS)
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(null, getString(R.string.action_control), pi).build())
                .build();
    }
}
