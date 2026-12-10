package com.android.server.cusrom;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.telephony.CarrierConfigManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.util.Slog;
import java.util.List;

/**
 * Ikon rangkaian 4G pada bar status (pilihan Assistant, lalai hidup). SystemUI memilih ikon 4G bila
 * tetapan operator show_4g_for_lte_data_icon_bool hidup; nilai itu ditulis sebagai ganti kekal untuk
 * setiap SIM aktif (overrideConfig, dibenarkan untuk app sistem). Ditulis semula bila SIM bertukar;
 * tiada tulisan jika nilai sudah betul (siaran CARRIER_CONFIG_CHANGED dari tulisan sendiri tidak berulang).
 */
final class FourGIcon {
    private static final String TAG = CusRomGestureService.TAG;
    static final String KEY = "cusrom_4g_icon";
    private static final String CFG = CarrierConfigManager.KEY_SHOW_4G_FOR_LTE_DATA_ICON_BOOL;

    private final Context c;
    private final Handler h;
    private final Runnable apply = this::apply;

    FourGIcon(Context c, Handler h) {
        this.c = c;
        this.h = h;
    }

    void start() {
        c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new ContentObserver(h) {
                    @Override public void onChange(boolean self) { soon(); }
                });
        IntentFilter f = new IntentFilter(CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED);
        f.addAction("android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED");
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) { soon(); }
        }, f, null, h, Context.RECEIVER_EXPORTED);
        soon();
    }

    private void soon() {
        h.removeCallbacks(apply);
        h.postDelayed(apply, 1500);
    }

    private void apply() {
        try {
            boolean want = Settings.Global.getInt(c.getContentResolver(), KEY, 1) == 1;
            SubscriptionManager sm = c.getSystemService(SubscriptionManager.class);
            CarrierConfigManager cm = c.getSystemService(CarrierConfigManager.class);
            List<SubscriptionInfo> l = sm == null ? null : sm.getActiveSubscriptionInfoList();
            if (l == null || cm == null) return;
            for (SubscriptionInfo s : l) {
                int id = s.getSubscriptionId();
                PersistableBundle cur = cm.getConfigForSubId(id);
                if (cur == null || cur.getBoolean(CFG, false) == want) continue;
                PersistableBundle b = new PersistableBundle();
                b.putBoolean(CFG, want);
                try {
                    cm.getClass().getMethod("overrideConfig", int.class, PersistableBundle.class, boolean.class)
                            .invoke(cm, id, b, true);
                    Slog.i(TAG, "ikon 4G: sub " + id + " = " + want);
                } catch (Throwable t) {
                    Slog.w(TAG, "ikon 4G: sub " + id, t);
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "ikon 4G", t);
        }
    }
}
