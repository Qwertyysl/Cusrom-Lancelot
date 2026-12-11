package my.cusrom.assistant.update;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.format.Formatter;
import android.util.Log;
import my.cusrom.assistant.R;

/**
 * Pemberitahuan kemajuan muat turun OTA. Muat turun sendiri berjalan dalam system_server
 * (OtaDownloader) yang tidak boleh memapar pemberitahuan untuk Assistant, jadi servis ini memerhati
 * keadaan enjin (cusrom_ota_state) dan memapar: menyemak, memuat turun (peratus, saiz, butang
 * Batal), mengesahkan; kemudian "sedia dipasang" atau "gagal". Berhenti sendiri bila selesai.
 */
public final class OtaProgressService extends Service {
    static final String TAG = "CusRomOta";
    static final String CH = "cusrom_ota_progress", CH_DONE = "cusrom_ota_done";
    static final int NID = 43, NID_DONE = 44;
    static final String ACT_CANCEL = "my.cusrom.assistant.OTA_CANCEL";

    private final Handler h = new Handler(Looper.getMainLooper());
    private ContentObserver obs;
    private long started, lastDone, lastAt;
    private long speed;
    private boolean seenActive;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            update();
            h.postDelayed(this, 1000);
        }
    };

    /** Mula (atau sambung) pemerhati; selamat dipanggil berulang kali. */
    public static void ensure(Context c) {
        try {
            c.startForegroundService(new Intent(c, OtaProgressService.class));
        } catch (Exception e) {
            Log.w(TAG, "servis kemajuan", e);
        }
    }

    /** Dipanggil semasa boot / servis pembantu bersambung: muat turun masih berjalan? */
    public static void resumeIfActive(Context c) {
        if (active(OtaEngine.state(c).state)) ensure(c);
    }

    static boolean active(String s) {
        return "checking".equals(s) || "downloading".equals(s) || "verifying".equals(s);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, getString(R.string.update_n_channel), NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        NotificationChannel done = new NotificationChannel(CH_DONE, getString(R.string.update_n_channel_done), NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(done);
        started = SystemClock.elapsedRealtime();
        try {
            startForeground(NID, build(getString(R.string.update_n_checking), null, 0, 0, true, null),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } catch (Exception e) {
            Log.w(TAG, "foreground", e);
        }
        obs = new ContentObserver(h) {
            @Override public void onChange(boolean self) { update(); }
        };
        getContentResolver().registerContentObserver(Settings.Global.getUriFor(OtaEngine.KEY_STATE), false, obs);
        h.post(tick);
        Log.i(TAG, "pemberitahuan kemajuan dimulakan");
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && ACT_CANCEL.equals(i.getAction())) {
            Log.i(TAG, "batal dari pemberitahuan");
            OtaEngine.send(this, "cancel");
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (obs != null) getContentResolver().unregisterContentObserver(obs);
        super.onDestroy();
    }

    private void update() {
        OtaEngine.State s = OtaEngine.state(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        switch (s.state) {
            case "checking":
                seenActive = true;
                nm.notify(NID, build(getString(R.string.update_n_checking), null, 0, 0, true, null));
                return;
            case "downloading": {
                seenActive = true;
                long now = SystemClock.elapsedRealtime();
                if (s.speed > 0 || s.conns > 0) {
                    speed = s.speed;            // enjin baharu melapor kelajuan sendiri
                } else {
                    if (lastAt > 0 && now - lastAt >= 900 && s.done >= lastDone) {
                        long inst = (s.done - lastDone) * 1000 / Math.max(1, now - lastAt);
                        speed = speed == 0 ? inst : (speed * 3 + inst) / 4;
                    }
                    if (lastAt == 0 || now - lastAt >= 900) { lastAt = now; lastDone = s.done; }
                }
                int pct = s.total > 0 ? (int) (s.done * 100 / s.total) : 0;
                String sp = speed > 0 ? Formatter.formatShortFileSize(this, speed) + "/s" : "";
                StringBuilder text = new StringBuilder(Formatter.formatShortFileSize(this, s.done) + " / "
                        + (s.total > 0 ? Formatter.formatShortFileSize(this, s.total) : "?"));
                if (speed > 0 && s.total > s.done) text.append(" · ").append(UpdateActivity.eta(this, (s.total - s.done) / speed));
                if (s.conns > 1) text.append(" · ").append(getString(R.string.update_conns, s.conns));
                // bar kemajuan menyembunyikan teks dalam paparan kecil: kelajuan diletak di subteks kepala
                Notification n = build(getString(R.string.update_n_downloading, pct), text.toString(), 100, pct, s.total <= 0, sp);
                nm.notify(NID, n);
                return;
            }
            case "verifying":
                seenActive = true;
                nm.notify(NID, build(getString(R.string.update_n_verifying), null, 0, 0, true, null));
                return;
            default:
                break;
        }
        // Keadaan lama (sedia/gagal dari muat turun sebelum ini) diabaikan sehingga enjin mula
        // bekerja; jika enjin tidak bermula dalam 15 s, berhenti senyap.
        if (!seenActive) {
            if (SystemClock.elapsedRealtime() - started > 15000) stop();
            return;
        }
        switch (s.state) {
            case "ready":
                finish(getString(R.string.update_n_ready), getString(R.string.update_n_ready_sub));
                return;
            case "failed":
                finish(getString(R.string.update_n_failed), s.msg.isEmpty() ? null
                        : OtaEngine.netError(s.msg) ? getString(R.string.update_net_error) : s.msg);
                return;
            default:
                stop();   // dibatalkan / idle
        }
    }

    private Notification build(String title, String text, int max, int progress, boolean indeterminate, String sub) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, UpdateActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent cancel = PendingIntent.getService(this, 1,
                new Intent(this, OtaProgressService.class).setAction(ACT_CANCEL), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_m_download)
                .setContentTitle(title)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setContentIntent(open)
                .setProgress(indeterminate ? 0 : max, progress, indeterminate)
                .addAction(new Notification.Action.Builder(null, getString(android.R.string.cancel), cancel).build());
        if (text != null) b.setContentText(text);
        if (sub != null && !sub.isEmpty()) b.setSubText(sub);
        b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    private void finish(String title, String text) {
        stopForeground(STOP_FOREGROUND_REMOVE);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, UpdateActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CH_DONE)
                .setSmallIcon(R.drawable.ic_m_update)
                .setContentTitle(title)
                .setContentIntent(open)
                .setAutoCancel(true);
        if (text != null) b.setContentText(text);
        getSystemService(NotificationManager.class).notify(NID_DONE, b.build());
        Log.i(TAG, "pemberitahuan akhir: " + title);
        stopSelf();
        h.removeCallbacksAndMessages(null);
    }

    private void stop() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        h.removeCallbacksAndMessages(null);
    }
}
