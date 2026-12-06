package my.cusrom.battery;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.provider.Settings;
import android.util.Log;

/** Mula paparan cas bila pengecas dipasang / selepas boot, dan set animasi lalai sekali. */
public class BootReceiver extends BroadcastReceiver {
    static final String TAG = "CusRomBattery";
    /** Disimpan dalam Settings.Global supaya tak berulang walaupun data app dipadam. */
    static final String KEY_ANIM_DONE = "cusrom_anim_default_applied";
    static final float ANIM_SCALE = 0.75f;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        String a = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a)) {
            applyAnimationOnce(ctx);
        }
        if (isCharging(ctx)) {
            try {
                ctx.startForegroundService(new Intent(ctx, ChargeService.class));
            } catch (Exception e) {
                Log.w(TAG, "Tak dapat mula paparan cas", e);
            }
        }
    }

    static boolean isCharging(Context ctx) {
        Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    /** Animasi 0.75x — hanya sekali (boot pertama). Pilihan pengguna selepas itu dihormati. */
    static void applyAnimationOnce(Context ctx) {
        ContentResolver cr = ctx.getContentResolver();
        try {
            if (Settings.Global.getInt(cr, KEY_ANIM_DONE, 0) == 1) return;
            Settings.Global.putFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE, ANIM_SCALE);
            Settings.Global.putFloat(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, ANIM_SCALE);
            Settings.Global.putFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, ANIM_SCALE);
            Settings.Global.putInt(cr, KEY_ANIM_DONE, 1);
            Log.i(TAG, "Animasi lalai diset ke " + ANIM_SCALE + "x");
        } catch (SecurityException e) {
            Log.w(TAG, "Tiada kebenaran WRITE_SECURE_SETTINGS", e);
        }
    }
}
