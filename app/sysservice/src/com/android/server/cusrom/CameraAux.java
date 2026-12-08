package com.android.server.cusrom;

import android.os.Handler;
import android.os.SystemProperties;
import android.util.Slog;

/**
 * LineageOS hanya dedahkan kamera tambahan (ultra-lebar, makro: ID >= 2) kepada pakej dalam
 * vendor.camera.aux.packagelist (Camera.shouldExposeAuxCamera). Pada lancelot senarai itu hanya
 * Aperture. Tambah Kamera CusRom ke senarai yang sedia ada (tidak membuang pakej lain).
 * Disemak semula beberapa kali kerana nilai asal mungkin ditetapkan selepas servis ini bermula.
 */
final class CameraAux {
    private static final String TAG = "CusRomCamAux";
    private static final String PROP = "vendor.camera.aux.packagelist";
    private static final String PKG = "my.cusrom.camera";
    private final Handler h;
    private int tries;

    CameraAux(Handler h) { this.h = h; }

    void start() { h.post(this::ensure); }

    private void ensure() {
        String cur = SystemProperties.get(PROP, "");
        boolean has = false;
        for (String p : cur.split(",")) if (PKG.equals(p.trim())) has = true;
        if (cur.isEmpty()) {
            // kosong = semua pakej dibenarkan (shouldExposeAuxCamera); jangan sempitkan
            Slog.i(TAG, PROP + " kosong: semua app boleh guna kamera tambahan");
        } else if (!has) {
            String next = cur + "," + PKG;
            try {
                SystemProperties.set(PROP, next);
                Slog.i(TAG, "senarai aux: " + next);
            } catch (Throwable t) {
                Slog.w(TAG, "tidak boleh tetapkan " + PROP + " (" + t + ")");
                return;
            }
        }
        // ulang semak: 10 s, 60 s, 5 min (jika ditulis semula oleh proses lain)
        long[] at = {10_000, 60_000, 300_000};
        if (tries < at.length) h.postDelayed(this::ensure, at[tries++]);
    }
}
