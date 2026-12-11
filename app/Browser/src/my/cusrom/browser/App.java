package my.cusrom.browser;

import android.app.Application;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;

/** Muat penapis dari storan semasa proses bermula; jadual kemas kini mingguan. */
public final class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        // Ranap direkod dengan tag CusBrowser (kongsi log CusRom menapis tag ini), kemudian
        // diserahkan kepada pengendali sistem seperti biasa.
        Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            android.util.Log.e(Glue.TAG, "ranap di thread " + t.getName(), e);
            if (prev != null) prev.uncaughtException(t, e);
        });
        // Muat turun hanya kali pertama; selepas itu semakan bila Browser dibuka + tugas harian.
        Shield.load(this, Shield.updated(this) == 0);
        // Cache HTTP untuk imej kecil yang diambil sendiri oleh penjimat data (shouldInterceptRequest
        // memintas cache WebView): lawatan semula tidak memuat turun imej yang sama lagi.
        java.io.File hc = new java.io.File(getCacheDir(), "saver-http");
        Shield.IO.execute(() -> {
            try { android.net.http.HttpResponseCache.install(hc, 16L * 1024 * 1024); } catch (Exception ignored) { }
        });
        JobScheduler js = getSystemService(JobScheduler.class);
        JobInfo old = js == null ? null : js.getPendingJob(ListJob.ID);
        if (js != null && (old == null || old.getIntervalMillis() != Shield.DAY)) {
            // harian, mana-mana rangkaian: permintaan bersyarat, senarai tidak berubah = beberapa KB sahaja
            js.schedule(new JobInfo.Builder(ListJob.ID, new ComponentName(this, ListJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setRequiresBatteryNotLow(true)
                    .setPeriodic(Shield.DAY)
                    .setPersisted(true)
                    .build());
        }
    }
}
