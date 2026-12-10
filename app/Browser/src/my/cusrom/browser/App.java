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
        // Muat turun hanya kali pertama; selepas itu tugas mingguan (Wi-Fi) yang kemas kini.
        Shield.load(this, Shield.updated(this) == 0);
        SafeSearch.youtube(new Store(this).on(Store.ADULT));
        JobScheduler js = getSystemService(JobScheduler.class);
        if (js != null && js.getPendingJob(ListJob.ID) == null) {
            js.schedule(new JobInfo.Builder(ListJob.ID, new ComponentName(this, ListJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .setPeriodic(Shield.WEEK)
                    .setPersisted(true)
                    .build());
        }
    }
}
