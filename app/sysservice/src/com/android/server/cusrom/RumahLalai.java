package com.android.server.cusrom;

import android.app.role.RoleManager;
import android.content.Context;
import android.os.Handler;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Slog;
import java.util.function.Consumer;

/**
 * Jadikan launcher CusRom skrin utama lalai, sekali sahaja. Dua launcher sistem tanpa lalai menyebabkan Android bertanya setiap
 * kali Home ditekan; selepas ini pilihan pengguna dalam Tetapan kekal dan tidak disentuh lagi.
 */
final class RumahLalai {
    private static final String TAG = "CusRomRumah", KEY = "cusrom_home_set", PAKEJ = "my.cusrom.launcher";
    private final Context c;
    private final Handler h;
    private int cuba;

    RumahLalai(Context c, Handler h) { this.c = c; this.h = h; }

    void start() { if (Settings.Global.getInt(c.getContentResolver(), KEY, 0) == 0) h.post(this::pasang); }

    private void lagi(String sebab) {
        Slog.i(TAG, sebab);
        if (++cuba < 20) h.postDelayed(this::pasang, 3000);
    }

    private void pasang() {
        try { c.getPackageManager().getPackageInfo(PAKEJ, 0); }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return; }
        if (!c.getSystemService(UserManager.class).isUserUnlocked()) { lagi("tunggu pengguna dibuka kunci"); return; }
        try {
            Consumer<Boolean> siap = ok -> {
                if (!ok) { lagi("peranan ditolak"); return; }
                Settings.Global.putInt(c.getContentResolver(), KEY, 1);
                Slog.i(TAG, "launcher CusRom jadi lalai");
            };
            RoleManager.class.getMethod("addRoleHolderAsUser", String.class, String.class, int.class, UserHandle.class, java.util.concurrent.Executor.class, Consumer.class)
                    .invoke(c.getSystemService(RoleManager.class), RoleManager.ROLE_HOME, PAKEJ, 0, Process.myUserHandle(), (java.util.concurrent.Executor) h::post, siap);
        } catch (ReflectiveOperationException | RuntimeException e) { lagi("gagal: " + (e.getCause() != null ? e.getCause() : e)); }
    }
}
