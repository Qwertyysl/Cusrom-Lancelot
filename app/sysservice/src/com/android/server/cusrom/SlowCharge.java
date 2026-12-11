package com.android.server.cusrom;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.SystemProperties;
import android.provider.Settings;
import android.util.Slog;

/**
 * Cas perlahan selepas 80% (kernel CusRom, tampalan 0007): pada paras itu ke atas arus cas bateri
 * dihadkan 1 A, dilepaskan semula 3% di bawahnya. Assistant menulis pilihan (0/1) ke Settings.Global;
 * servis ini sahaja menetapkan sys.cusrom.slow_charge, dan init menulisnya ke nod kernel. Nilai kernel
 * hilang bila but semula, jadi ia ditetapkan semula setiap kali servis bermula.
 */
final class SlowCharge {
    private static final String TAG = "CusRomSlowCharge";
    static final String KEY = "cusrom_slow_charge";
    private static final String PROP = "sys.cusrom.slow_charge";
    static final int LEVEL = 80;

    private final Context c;
    private final Handler h;

    SlowCharge(Context c, Handler h) { this.c = c; this.h = h; }

    void start() {
        if (!"1".equals(SystemProperties.get("ro.cusrom.slow_charge", "0"))) {
            Slog.i(TAG, "kernel tanpa cas perlahan: pilihan tidak tersedia");
            return;
        }
        c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new ContentObserver(h) {
                    @Override public void onChange(boolean self) { apply(); }
                });
        apply();
    }

    private void apply() {
        boolean on = Settings.Global.getInt(c.getContentResolver(), KEY, 0) == 1;
        String want = on ? String.valueOf(LEVEL) : "0";
        SystemProperties.set(PROP, want);
        Slog.i(TAG, "cas perlahan " + (on ? "hidup dari " + LEVEL + "%" : "mati"));
    }
}
