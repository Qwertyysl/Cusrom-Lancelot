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
        Handler h = new Handler(Looper.getMainLooper());
        new RumahLalai(c, h).start();
        h.postDelayed(() -> System.exit(0), 12000);
        Looper.loop();
    }
}
