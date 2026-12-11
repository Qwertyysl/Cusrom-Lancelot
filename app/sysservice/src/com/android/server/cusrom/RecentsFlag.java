package com.android.server.cusrom;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.provider.DeviceConfig;
import android.provider.Settings;
import android.util.Slog;

/**
 * Recents (percubaan): ikon + nama app di atas setiap kad (flag Trebuchet launcher_overview /
 * enable_overview_icon_menu). Assistant menulis pilihan (0/1) ke Settings.Global; servis ini
 * menetapkan flag itu ikut pilihan. aconfig menggunakan nilai ini selepas but semula, jadi kesannya
 * kelihatan dari but seterusnya. Jika flag itu tiada atau read-only dalam build asas, tiada kesan.
 */
final class RecentsFlag {
    private static final String TAG = "CusRomRecents";
    static final String KEY = "cusrom_recents_icons";
    private static final String NS = "launcher_overview";
    private static final String FLAG = "com.android.launcher3.enable_overview_icon_menu";

    private final Context c;
    private final Handler h;

    RecentsFlag(Context c, Handler h) { this.c = c; this.h = h; }

    void start() {
        c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new ContentObserver(h) {
                    @Override public void onChange(boolean self) { apply(); }
                });
        apply();
    }

    private void apply() {
        try {
            String want = Settings.Global.getInt(c.getContentResolver(), KEY, 1) == 1 ? "true" : "false";
            String now = DeviceConfig.getProperty(NS, FLAG);
            if (want.equals(now)) return;
            boolean ok = DeviceConfig.setProperty(NS, FLAG, want, false);
            Slog.i(TAG, "flag ikon Recents: " + now + " -> " + want + " (" + (ok ? "ok" : "gagal") + ")");
        } catch (Throwable t) {
            Slog.w(TAG, "flag ikon Recents", t);
        }
    }
}
