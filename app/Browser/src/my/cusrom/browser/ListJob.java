package my.cusrom.browser;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Kemas kini senarai penapis setiap hari (permintaan bersyarat). */
public final class ListJob extends JobService {
    static final int ID = 7101;

    @Override
    public boolean onStartJob(JobParameters p) {
        // Tugas berkala berjalan serta-merta selepas dijadualkan (pasang baru, selepas force stop):
        // jangan muat turun semula senarai yang baru sahaja diambil.
        long age = System.currentTimeMillis()
                - new Store(this).p.getLong("lists_checked", 0);
        if (age >= 0 && age < Shield.DAY - 3600L * 1000) return false;
        Shield.refresh(getApplicationContext());
        // refresh() beratur di executor IO; tamatkan kerja selepas ia siap.
        Shield.IO.execute(() -> jobFinished(p, false));
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) { return true; }
}
