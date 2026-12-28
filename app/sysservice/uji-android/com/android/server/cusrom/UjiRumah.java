package com.android.server.cusrom;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/** Ujian emulator (bukan dalam ROM): jalankan RumahLalai sebenar sebagai uid sistem. app_process / com.android.server.cusrom.UjiRumah */
public final class UjiRumah {
    public static void main(String[] a) throws Exception {
        Looper.prepareMainLooper();
        Class<?> t = Class.forName("android.app.ActivityThread");
        Context c = (Context) t.getMethod("getSystemContext").invoke(t.getMethod("systemMain").invoke(null));
        // proses ini tidak didaftarkan sebagai app, jadi Tetapan tidak boleh dibuka dengan cara biasa: beri pembekalnya terus
        Object am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Object luar = Class.forName("android.app.IActivityManager").getMethod("getContentProviderExternal", String.class, int.class, android.os.IBinder.class, String.class)
                .invoke(am, "settings", 0, new android.os.Binder(), "uji");
        java.lang.reflect.Field bekal = Class.forName("android.provider.Settings$ContentProviderHolder").getDeclaredField("mContentProvider");
        java.lang.reflect.Field tuan = Class.forName("android.provider.Settings$Global").getDeclaredField("sProviderHolder");
        bekal.setAccessible(true);
        tuan.setAccessible(true);
        bekal.set(tuan.get(null), luar.getClass().getField("provider").get(luar));
        Handler h = new Handler(Looper.getMainLooper());
        new RumahLalai(c, h).start();
        h.postDelayed(() -> System.exit(0), 12000);
        Looper.loop();
    }
}
