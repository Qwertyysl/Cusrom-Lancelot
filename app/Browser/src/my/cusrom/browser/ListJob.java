package my.cusrom.browser;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Kemas kini senarai penapis seminggu sekali melalui Wi-Fi. */
public final class ListJob extends JobService {
    static final int ID = 7101;

    @Override
    public boolean onStartJob(JobParameters p) {
        Shield.refresh(getApplicationContext());
        // refresh() beratur di executor IO; tamatkan kerja selepas ia siap.
        Shield.IO.execute(() -> jobFinished(p, false));
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) { return true; }
}
