package com.android.server.cusrom;

import android.app.role.RoleManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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

    void start() { if (Settings.Global.getInt(c.getContentResolver(), KEY, 0) == 0) mula(); }

    /** Peranan hanya boleh ditukar selepas telefon dibuka kunci kali pertama; dengan PIN itu boleh mengambil masa. */
    private void mula() {
        if (c.getSystemService(UserManager.class).isUserUnlocked()) { h.post(this::pasang); return; }
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) { c.unregisterReceiver(this); pasang(); }
        }, new IntentFilter(Intent.ACTION_USER_UNLOCKED), null, h, Context.RECEIVER_NOT_EXPORTED);
    }

    private void lagi(String sebab) {
        Slog.i(TAG, sebab);
        if (++cuba < 20) h.postDelayed(this::pasang, 3000);
    }

    private void pasang() {
        try { c.getPackageManager().getPackageInfo(PAKEJ, 0); }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return; }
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
