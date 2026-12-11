package com.android.server.cusrom;

import android.provider.DeviceConfig;
import android.util.Slog;

/**
 * Recents: ikon + nama app di atas setiap kad (flag Trebuchet launcher_overview /
 * enable_overview_icon_menu, read-write). Ditetapkan setiap but; aconfig menggunakan nilai
 * ini selepas but semula, jadi kesannya kelihatan dari but kedua. Jika flag itu read-only
 * dalam build asas, tetapan ini diabaikan tanpa kesan.
 */
final class RecentsFlag {
    private static final String TAG = "CusRomRecents";
    private static final String NS = "launcher_overview";
    private static final String FLAG = "com.android.launcher3.enable_overview_icon_menu";

    private RecentsFlag() { }

    static void apply() {
        try {
            String now = DeviceConfig.getProperty(NS, FLAG);
            if ("true".equals(now)) return;
            boolean ok = DeviceConfig.setProperty(NS, FLAG, "true", false);
            Slog.i(TAG, "flag ikon Recents: " + now + " -> true (" + (ok ? "ok" : "gagal") + ")");
        } catch (Throwable t) {
            Slog.w(TAG, "flag ikon Recents", t);
        }
    }
}
