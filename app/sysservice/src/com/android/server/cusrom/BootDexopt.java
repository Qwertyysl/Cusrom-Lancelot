package com.android.server.cusrom;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Resources;
import android.os.BatteryManager;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.util.Slog;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Optimumkan app selepas setiap boot (termasuk boot pertama selepas flash ROM), dengan
 * pemberitahuan kemajuan. Sama seperti kerja malam ART ("bg-dexopt": speed-profile, guna profil
 * terbenam/awan), cuma dijalankan segera supaya app tidak berjalan lambat (JIT/verify) sehingga
 * phone dicas semalaman.
 *
 * Dipanggil ART Service sendiri (ArtManagerLocal.dexoptPackages, API LineageOS 24 disahkan dari
 * sumber libartservice): pakej yang sudah dioptimumkan dilangkau dengan cepat, jadi boot biasa
 * hampir tiada kos. Pemberitahuan hanya muncul bila sekurang-kurangnya satu app benar-benar
 * dikompil. Teks dari sumber Assistant (EN/MS ikut bahasa sistem).
 *
 * Keselamatan: thread sendiri (bukan handler servis), bermula 90 s selepas boot, dilangkau jika
 * kerja latar ART sedang berjalan atau bateri rendah tanpa pengecas; semua ralat ditangkap
 * (Throwable) supaya tidak boleh menjatuhkan system_server. Kelas/kaedah tiada = log sahaja.
 */
final class BootDexopt {
    static final String TAG = "CusRomDexopt";
    static final String CHANNEL = "cusrom_dexopt";
    static final int NOTIF_ID = 0x0C05D0;
    static final String ASSIST = "my.cusrom.assistant";
    static final long DELAY_MS = 90_000;
    static final int PASS_MAIN = 1;   // ArtFlags.PASS_MAIN
    static final int MIN_BATTERY = 20;

    private final Context ctx;
    private NotificationManager nm;
    private Resources res;
    private int performed;
    private long lastPost;

    BootDexopt(Context c) { ctx = c; }

    /** App yang melukis UI sistem: dikompil penuh (seperti SystemUI), bukan hanya kaedah dalam profil. */
    static final Set<String> FULL = Set.of("com.android.launcher3", "my.cusrom.launcher", "my.cusrom.files", ASSIST);

    void start() {
        try { compileUiFully(); } catch (Throwable t) { Slog.w(TAG, "tapis kompil UI", t); }
        Thread t = new Thread(this::run, "cusrom-dexopt");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    /**
     * ART mengompil Launcher sebagai "speed-profile"; selepas flash ROM profilnya belum ada, jadi hasilnya
     * hanya "verify" dan animasi berjalan melalui JIT. Callback ini terpakai pada semua dexopt (but, malam,
     * pasang), termasuk work() di bawah.
     */
    private void compileUiFully() throws Exception {
        Object art = manager("com.android.server.art.ArtManagerLocal");
        Method set = art == null ? null : find(art.getClass(), "setAdjustCompilerFilterCallback", 2);
        if (set == null) {
            Slog.w(TAG, "setAdjustCompilerFilterCallback tiada");
            return;
        }
        Class<?> type = set.getParameterTypes()[1];
        Object cb = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (self, m, args) -> {
            switch (m.getName()) {
                case "onAdjustCompilerFilter":
                    return FULL.contains(args[0]) && "speed-profile".equals(args[1]) ? "speed" : args[1];
                case "equals": return self == args[0];
                case "hashCode": return System.identityHashCode(self);
                default: return TAG;
            }
        });
        set.invoke(art, (Executor) Runnable::run, cb);
    }

    private void run() {
        try {
            SystemClock.sleep(DELAY_MS);
            work();
        } catch (Throwable t) {
            Slog.w(TAG, "optimumkan app gagal", t);
            cancelNotif();
        }
    }

    private void work() throws Throwable {
        if (lowBattery()) {
            Slog.i(TAG, "dilangkau: bateri rendah tanpa pengecas");
            return;
        }
        Object art = manager("com.android.server.art.ArtManagerLocal");
        Object pml = manager("com.android.server.pm.PackageManagerLocal");
        if (art == null || pml == null) {
            Slog.w(TAG, "ART Service tiada (" + (art == null ? "ArtManagerLocal" : "PackageManagerLocal") + ")");
            return;
        }
        Method running = find(art.getClass(), "getRunningBackgroundDexoptJob", 0);
        if (running != null && running.invoke(art) != null) {
            Slog.i(TAG, "dilangkau: kerja latar ART sedang berjalan");
            return;
        }
        Method dexopt = find(art.getClass(), "dexoptPackages", 5);
        if (dexopt == null) {
            Slog.w(TAG, "dexoptPackages tiada");
            return;
        }
        Method snapM = find(pml.getClass(), "withFilteredSnapshot", 0);
        if (snapM == null) {
            Slog.w(TAG, "withFilteredSnapshot tiada");
            return;
        }
        Map<Integer, Consumer<Object>> cbs = new HashMap<>();
        cbs.put(PASS_MAIN, this::progress);
        Executor direct = Runnable::run;
        long t0 = SystemClock.elapsedRealtime();
        try (AutoCloseable snap = (AutoCloseable) snapM.invoke(pml)) {
            dexopt.invoke(art, snap, "bg-dexopt", new CancellationSignal(), direct, cbs);
        }
        long secs = (SystemClock.elapsedRealtime() - t0) / 1000;
        Slog.i(TAG, "selesai: " + performed + " app dikompil dalam " + secs + " s");
        if (performed > 0) done();
    }

    /** Dipanggil ART selepas setiap pakej (semasa = bilangan siap). */
    private void progress(Object p) {
        try {
            int cur = (int) call(p, "getCurrent");
            int total = (int) call(p, "getTotal");
            Object last = call(p, "getLastPackageDexoptResult");
            if (last != null && Boolean.TRUE.equals(call(last, "hasUpdatedArtifacts"))) performed++;
            if (performed == 0 || total <= 0) return;   // belum ada kerja sebenar: senyap
            long now = SystemClock.elapsedRealtime();
            if (cur < total && now - lastPost < 1000) return;
            lastPost = now;
            int pct = Math.min(100, cur * 100 / total);
            Notification.Builder b = builder()
                    .setContentTitle(str("dexopt_title", "Optimising apps"))
                    .setContentText(str("dexopt_progress", cur + " / " + total + " · " + pct + "%", cur, total, pct))
                    .setProgress(total, cur, false)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true);
            post(b.build());
        } catch (Throwable t) {
            Slog.w(TAG, "kemajuan", t);
        }
    }

    private void done() {
        try {
            Notification.Builder b = builder()
                    .setContentTitle(str("dexopt_done", "Apps optimised"))
                    .setContentText(str("dexopt_done_sub", performed + " apps", performed))
                    .setAutoCancel(true)
                    .setTimeoutAfter(15_000);
            post(b.build());
        } catch (Throwable t) {
            Slog.w(TAG, "siap", t);
        }
    }

    private Notification.Builder builder() {
        if (nm == null) {
            nm = ctx.getSystemService(NotificationManager.class);
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    str("dexopt_channel", "App optimisation"), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        return new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setShowWhen(false)
                .setLocalOnly(true);
    }

    private void post(Notification n) {
        nm.notify(NOTIF_ID, n);
    }

    private void cancelNotif() {
        try { if (nm != null) nm.cancel(NOTIF_ID); } catch (Throwable ignored) { }
    }

    /** Teks dari sumber Assistant (bahasa sistem); sandaran Inggeris jika tiada. */
    private String str(String name, String fallback, Object... args) {
        try {
            if (res == null) res = ctx.getPackageManager().getResourcesForApplication(ASSIST);
            int id = res.getIdentifier(name, "string", ASSIST);
            if (id != 0) return args.length == 0 ? res.getString(id) : res.getString(id, args);
        } catch (Throwable ignored) { }
        return fallback;
    }

    private boolean lowBattery() {
        try {
            Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b == null) return false;
            int lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 100);
            int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            boolean plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            return !plugged && scale > 0 && lvl * 100 / scale < MIN_BATTERY;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Pengurus tempatan system_server mengikut nama kelas (LocalManagerRegistry.sManagers). */
    private static Object manager(String cls) throws Exception {
        Class<?> reg = Class.forName("com.android.server.LocalManagerRegistry");
        Field f = reg.getDeclaredField("sManagers");
        f.setAccessible(true);
        Map<?, ?> m = (Map<?, ?>) f.get(null);
        synchronized (m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getKey() instanceof Class && cls.equals(((Class<?>) e.getKey()).getName())) return e.getValue();
            }
        }
        return null;
    }

    private static Method find(Class<?> c, String name, int params) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            for (Method m : k.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == params && !Modifier.isStatic(m.getModifiers())) {
                    m.setAccessible(true);
                    return m;
                }
            }
            for (Class<?> i : k.getInterfaces()) {
                for (Method m : i.getMethods()) {
                    if (m.getName().equals(name) && m.getParameterCount() == params) return m;
                }
            }
        }
        return null;
    }

    /** Panggil kaedah tanpa parameter (kelas AutoValue bukan awam -> setAccessible). */
    private static Object call(Object o, String name) throws Exception {
        Method m = find(o.getClass(), name, 0);
        if (m == null) throw new NoSuchMethodException(name);
        return m.invoke(o);
    }
}
