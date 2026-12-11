package com.android.server.cusrom;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Slog;
import java.lang.reflect.Method;

/**
 * Bila gaya pulau Live Activity dipilih, pemasa dan jam randik Clock dipapar oleh pulau CusRom.
 * Clock meminta "promoted ongoing" (Live updates Android 16+), jadi SystemUI turut memapar cipnya
 * sendiri. Servis ini menutup kebenaran promosi untuk Clock semasa pulau aktif, dan memulihkannya
 * bila pengguna kembali ke gaya lain, hanya jika kita yang menutupnya: keadaan asal dibaca dengan
 * appCanBePromoted dahulu, dan pakej yang memang sudah ditutup oleh pengguna tidak dicatat atau
 * disentuh (jadi pilihan "Live updates" pengguna tidak ditukar).
 *
 * Panggilan INotificationManager.setCanBePromoted dibuat dari system_server (uid sistem),
 * fromUser=true: sama seperti suis "Live updates" dalam tetapan notifikasi app.
 */
final class IslandPromote {
    private static final String TAG = "CusRomIsland";
    static final String KEY = "cusrom_island_live";
    /** Pakej yang promosinya kita tutup (untuk dipulihkan). */
    private static final String KEY_DONE = "cusrom_island_promo_off";
    private static final String[] PKGS = {"com.android.deskclock"};

    private final Context c;
    private final Handler h;

    IslandPromote(Context c, Handler h) { this.c = c; this.h = h; }

    void start() {
        c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new ContentObserver(h) {
                    @Override public void onChange(boolean self) { apply(); }
                });
        apply();
    }

    private void apply() {
        boolean on = Settings.Global.getInt(c.getContentResolver(), KEY, 0) == 1;
        String done = Settings.Global.getString(c.getContentResolver(), KEY_DONE);
        try {
            Object nm = service();
            if (nm == null) return;
            Method set = null, can = null;
            for (Method m : nm.getClass().getMethods()) {
                if (m.getName().equals("setCanBePromoted") && m.getParameterCount() == 4) set = m;
                else if (m.getName().equals("appCanBePromoted") && m.getParameterCount() == 2) can = m;
            }
            if (set == null) { Slog.w(TAG, "setCanBePromoted tiada"); return; }
            StringBuilder now = new StringBuilder();
            for (String pkg : PKGS) {
                int uid;
                try { uid = c.getPackageManager().getPackageUid(pkg, 0); }
                catch (Exception e) { continue; }
                boolean ours = done != null && (("," + done + ",").contains("," + pkg + ","));
                if (on && !ours) {
                    // keadaan asal: jika pengguna sudah menutup Live updates, biarkan dan jangan catat
                    if (can != null && !Boolean.TRUE.equals(can.invoke(nm, pkg, uid))) {
                        Slog.i(TAG, "promosi sudah ditutup oleh pengguna: " + pkg);
                        continue;
                    }
                    set.invoke(nm, pkg, uid, false, true);
                    Slog.i(TAG, "promosi ditutup: " + pkg);
                    now.append(now.length() > 0 ? "," : "").append(pkg);
                } else if (on) {
                    now.append(now.length() > 0 ? "," : "").append(pkg);
                } else if (ours) {
                    set.invoke(nm, pkg, uid, true, true);
                    Slog.i(TAG, "promosi dipulihkan: " + pkg);
                }
            }
            Settings.Global.putString(c.getContentResolver(), KEY_DONE, now.length() > 0 ? now.toString() : null);
        } catch (Throwable t) {
            Slog.w(TAG, "promosi", t);
        }
    }

    private static Object service() throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, Context.NOTIFICATION_SERVICE);
        if (b == null) return null;
        Class<?> stub = Class.forName("android.app.INotificationManager$Stub");
        return stub.getMethod("asInterface", IBinder.class).invoke(null, b);
    }
}
