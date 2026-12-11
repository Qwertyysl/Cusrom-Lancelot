package my.cusrom.assistant;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.os.BatteryManager;
import android.provider.Settings;
import android.util.Log;

/** Mula paparan cas bila pengecas dipasang / selepas boot, dan set animasi lalai sekali. */
public class BootReceiver extends BroadcastReceiver {
    static final String TAG = "CusRomAssistant";
    /** Disimpan dalam Settings.Global supaya tak berulang walaupun data app dipadam. */
    /**
     * Versi 2: analisa pada peranti mendapati skala kekal 1.0 walaupun kunci v1 sudah ditanda
     * (kemungkinan dipulihkan oleh restore Google selepas boot pertama). Kunci baharu = digunakan
     * sekali lagi; pilihan pengguna selepas itu dihormati.
     */
    static final String KEY_ANIM_DONE = "cusrom_anim_default_applied_v2";
    static final float ANIM_SCALE = 0.75f;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        String a = intent.getAction();
        if ("my.cusrom.assistant.GSF_ID".equals(a)) {
            String id = gsfId(ctx);
            Log.i(TAG, "GSF ID: " + id);
            setResultData(id);   // dibaca oleh 'am broadcast' (lancelot-tool)
            return;
        }
        if (Intent.ACTION_BOOT_COMPLETED.equals(a)) {
            applyAnimationOnce(ctx);
            applyBatteryPercentOnce(ctx);
            my.cusrom.assistant.notif.HeadsUpGate.syncBatteryPct(ctx);   // gaya pulau: peratus dalam ikon
            androidPanelsOnce(ctx);
            my.cusrom.assistant.helper.Features.sync(ctx);   // pembantu Game Space/Kunci app/Mod poket
            my.cusrom.assistant.update.OtaEngine.onBoot(ctx);   // sorok Updater selepas OTA pertama berjaya
        }
        if (isCharging(ctx) && chargeNotifOn(ctx)) startCharge(ctx);
    }

    public static final String KEY_CHARGE_NOTIF = "charge_notif";

    public static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("main", Context.MODE_PRIVATE);
    }

    public static boolean chargeNotifOn(Context c) {
        try { return prefs(c).getBoolean(KEY_CHARGE_NOTIF, true); } catch (Exception e) { return true; }
    }

    public static void startCharge(Context ctx) {
        try {
            ctx.startForegroundService(new Intent(ctx, ChargeService.class));
        } catch (Exception e) {
            Log.w(TAG, "Tak dapat mula paparan cas", e);
        }
    }

    /** ID Google Services Framework (perpuluhan) — untuk google.com/android/uncertified. */
    static String gsfId(Context ctx) {
        try (Cursor c = ctx.getContentResolver().query(
                Uri.parse("content://com.google.android.gsf.gservices"),
                null, null, new String[] {"android_id"}, null)) {
            if (c != null && c.moveToFirst() && c.getColumnCount() >= 2) {
                String v = c.getString(1);
                if (v != null && !v.isEmpty()) return v;
            }
        } catch (Exception e) {
            Log.w(TAG, "GSF ID tak dapat dibaca", e);
        }
        return "TIADA (buka Play Store sekali & log masuk akaun Google dulu)";
    }

    public static boolean isCharging(Context ctx) {
        Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    static final String KEY_PANELS_DONE = "cusrom_ls_nc_removed_v1";

    /**
     * Sekali: skrin kunci & Pusat Pemberitahuan gaya iOS telah dibuang dari ROM (Pusat Kawalan
     * kekal). Bendera lama dikosongkan dan privasi pemberitahuan skrin kunci yang disorok oleh
     * skrin kunci lama dipulihkan ke nilai asal pengguna.
     */
    static void androidPanelsOnce(Context ctx) {
        ContentResolver cr = ctx.getContentResolver();
        try {
            if (Settings.Global.getInt(cr, KEY_PANELS_DONE, 0) == 1) return;
            Settings.Global.putInt(cr, "cusrom_lockscreen", 0);
            Settings.Global.putInt(cr, "cusrom_nc", 0);
            Settings.Global.putInt(cr, "cusrom_nc_ready", 0);
            android.content.SharedPreferences p = my.cusrom.assistant.helper.Features.prefs(ctx);
            if (p.contains("ls_priv_saved")) {
                Settings.Secure.putInt(cr, "lock_screen_allow_private_notifications", p.getInt("ls_priv_saved", 1));
            }
            p.edit().remove("ls_priv_saved").remove("ls_fail").remove("ls_clock_size").remove("ls_notif_hidden").apply();
            Settings.Global.putInt(cr, KEY_PANELS_DONE, 1);
            Log.i(TAG, "Skrin kunci & pusat pemberitahuan lama dibuang: gaya Android");
        } catch (Exception e) {
            Log.w(TAG, "Pembersihan skrin kunci lama", e);
        }
    }

    static final String KEY_PCT_DONE = "cusrom_battery_pct_default_applied";

    /**
     * Papar peratus bateri SEBELAH ikon (sekali sahaja; pilihan pengguna selepas itu dihormati).
     * LineageOS: lineagesettings/system status_bar_show_battery_percent (0 sembunyi, 1 dalam ikon, 2 sebelah).
     * AOSP: Settings.System status_bar_show_battery_percent = 1 (sandaran).
     */
    static void applyBatteryPercentOnce(Context ctx) {
        ContentResolver cr = ctx.getContentResolver();
        try {
            if (Settings.Global.getInt(cr, KEY_PCT_DONE, 0) == 1) return;
            try {
                ContentValues v = new ContentValues();
                v.put("name", "status_bar_show_battery_percent");
                v.put("value", "2");
                cr.insert(Uri.parse("content://lineagesettings/system"), v);
            } catch (Exception e) {
                Log.w(TAG, "Tetapan Lineage tak dapat ditulis", e);
            }
            try {
                Settings.System.putInt(cr, "status_bar_show_battery_percent", 1);
            } catch (Exception e) {
                Log.w(TAG, "Tetapan AOSP tak dapat ditulis", e);
            }
            Settings.Global.putInt(cr, KEY_PCT_DONE, 1);
            Log.i(TAG, "Peratus bateri dipaparkan");
        } catch (SecurityException e) {
            Log.w(TAG, "Tiada kebenaran", e);
        }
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
