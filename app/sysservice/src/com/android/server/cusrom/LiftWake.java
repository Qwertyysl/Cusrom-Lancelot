package com.android.server.cusrom;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.TriggerEvent;
import android.hardware.TriggerEventListener;
import android.media.AudioManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Slog;

/**
 * Angkat untuk bangunkan: skrin hidup bila phone diangkat. Guna sensor gerak isyarat sensorhub
 * MTK (pick-up, kemudian tilt / wake gesture) yang berjalan dalam pemproses sensor dan
 * membangunkan SoC sendiri, jadi tiada kos bateri semasa tidur. Tiada sensor = ciri tidak aktif
 * (tiada fallback pecutan yang memaksa CPU berjaga).
 *
 * Sensor hanya didaftar semasa skrin mati. Sebelum membangunkan: sensor jarak disemak (poket/beg),
 * dan diabaikan semasa panggilan serta 1.5 s pertama selepas skrin mati (gerakan meletak phone).
 */
final class LiftWake {
    private static final String TAG = "CusRomLift";
    /** Suis pengguna (Assistant). Lalai hidup. */
    static final String KEY = "cusrom_lift_wake";
    /** Ditulis servis: nama sensor yang digunakan, kosong jika peranti tiada sensor sesuai. */
    static final String KEY_SENSOR = "cusrom_lift_sensor";
    // Jenis @hide dalam android.hardware.Sensor. Tilt detector tidak digunakan: ia mencetus pada
    // sebarang perubahan orientasi (phone dibawa berjalan), bukan angkatan.
    private static final int TYPE_WAKE_GESTURE = 23, TYPE_PICK_UP_GESTURE = 25;
    private static final long SETTLE_MS = 1500;
    private static final long PROX_WAIT_MS = 400;

    private final Context c;
    private final Handler h;
    private final SensorManager sm;
    private final PowerManager pm;
    private Sensor gesture, prox;
    private PowerManager.WakeLock wl;
    private boolean on, armed, checking;
    private long offAt;

    LiftWake(Context c, Handler h) {
        this.c = c;
        this.h = h;
        sm = c.getSystemService(SensorManager.class);
        pm = c.getSystemService(PowerManager.class);
    }

    void start() {
        logSensors();
        for (int t : new int[]{TYPE_PICK_UP_GESTURE, TYPE_WAKE_GESTURE}) {
            Sensor s = sm.getDefaultSensor(t, true);
            if (s != null) { gesture = s; break; }
        }
        prox = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY, true);
        if (prox == null) prox = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        Settings.Global.putString(c.getContentResolver(), KEY_SENSOR, gesture == null ? "" : gesture.getName());
        if (gesture == null) {
            Slog.i(TAG, "tiada sensor angkat (pick-up/wake gesture) yang membangunkan SoC: ciri tidak aktif");
            return;
        }
        Slog.i(TAG, "sensor: " + gesture.getName() + " jenis " + gesture.getType()
                + " mod " + gesture.getReportingMode());
        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CusRom:lift");
        wl.setReferenceCounted(false);
        c.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(KEY), false,
                new ContentObserver(h) {
                    @Override public void onChange(boolean self) { read(); update(); }
                });
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) offAt = SystemClock.elapsedRealtime();
                update();
            }
        }, f, null, h);
        read();
        update();
    }

    private void read() {
        on = Settings.Secure.getInt(c.getContentResolver(), KEY, 1) == 1;
    }

    /** Daftar sensor bila skrin mati dan ciri hidup; lepaskan selainnya. */
    private void update() {
        boolean want = on && !pm.isInteractive();
        if (want == armed) return;
        armed = want;
        if (want) arm(); else disarm();
    }

    private final TriggerEventListener trigger = new TriggerEventListener() {
        @Override public void onTrigger(TriggerEvent e) {
            // one-shot: sensor mati sendiri selepas mencetus; daftar semula di thread kita.
            // Wakelock pendek supaya SoC tidak tidur semula sebelum kerja di thread itu berjalan.
            wl.acquire(1000);
            h.post(() -> { lifted(); if (armed) arm(); });
        }
    };

    private final SensorEventListener cont = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent e) { wl.acquire(1000); h.post(LiftWake.this::lifted); }
        @Override public void onAccuracyChanged(Sensor s, int a) { }
    };

    private void arm() {
        try {
            boolean ok = gesture.getReportingMode() == Sensor.REPORTING_MODE_ONE_SHOT
                    ? sm.requestTriggerSensor(trigger, gesture)
                    : sm.registerListener(cont, gesture, SensorManager.SENSOR_DELAY_NORMAL, h);
            if (!ok) Slog.w(TAG, "sensor enggan didaftar");
        } catch (Throwable t) {
            Slog.w(TAG, "daftar sensor", t);
        }
    }

    private void disarm() {
        try {
            sm.cancelTriggerSensor(trigger, gesture);
            sm.unregisterListener(cont);
        } catch (Throwable t) {
            Slog.w(TAG, "lepas sensor", t);
        }
    }

    private void lifted() {
        if (!armed || checking || pm.isInteractive()) { Slog.i(TAG, "angkat: abai (skrin hidup)"); return; }
        if (SystemClock.elapsedRealtime() - offAt < SETTLE_MS) { Slog.i(TAG, "angkat: abai (baru diletak)"); return; }
        AudioManager am = c.getSystemService(AudioManager.class);
        if (am != null && am.getMode() != AudioManager.MODE_NORMAL) { Slog.i(TAG, "angkat: abai (panggilan)"); return; }
        if (prox == null) { wake(); return; }
        // Semak sensor jarak sebelum skrin hidup: tertutup = dalam poket/beg, jangan bangun.
        checking = true;
        wl.acquire(PROX_WAIT_MS + 500);
        final boolean[] done = new boolean[1];
        SensorEventListener pl = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent e) {
                if (done[0]) return;
                done[0] = true;
                sm.unregisterListener(this);
                boolean near = e.values[0] < Math.min(prox.getMaximumRange(), 3f);
                finish(!near);
            }
            @Override public void onAccuracyChanged(Sensor s, int a) { }
        };
        sm.registerListener(pl, prox, SensorManager.SENSOR_DELAY_FASTEST, h);
        h.postDelayed(() -> {
            if (done[0]) return;
            done[0] = true;
            sm.unregisterListener(pl);
            finish(true);                    // tiada bacaan: anggap terbuka
        }, PROX_WAIT_MS);
    }

    private void finish(boolean wake) {
        checking = false;
        if (wake) wake(); else Slog.i(TAG, "diangkat tetapi sensor jarak tertutup: diabaikan");
        wl.release();
    }

    private void wake() {
        if (pm.isInteractive()) return;
        int reason = 4;                                   // WAKE_REASON_GESTURE
        try { reason = PowerManager.class.getField("WAKE_REASON_LIFT").getInt(null); } catch (Throwable ignored) { }
        try {
            pm.getClass().getMethod("wakeUp", long.class, int.class, String.class)
                    .invoke(pm, SystemClock.uptimeMillis(), reason, "cusrom:lift");
            Slog.i(TAG, "angkat: skrin dihidupkan");
        } catch (Throwable t) {
            Slog.w(TAG, "bangun", t);
        }
    }

    /** Senarai sensor dalam log (untuk kongsi log) supaya keupayaan peranti diketahui. */
    private void logSensors() {
        try {
            StringBuilder b = new StringBuilder("sensor peranti:");
            for (Sensor s : sm.getSensorList(Sensor.TYPE_ALL)) {
                b.append("\n  ").append(s.getType()).append(' ').append(s.getStringType())
                        .append(" \"").append(s.getName()).append('"')
                        .append(s.isWakeUpSensor() ? " bangun" : "")
                        .append(" mod=").append(s.getReportingMode());
            }
            Slog.i(TAG, b.toString());
        } catch (Throwable t) {
            Slog.w(TAG, "senarai sensor", t);
        }
    }
}
