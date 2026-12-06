package my.cusrom.battery.face;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.util.List;
import my.cusrom.battery.R;

/** Servis latar depan (jenis kamera) yang mengimbas muka selama maksimum 4 saat. */
public class FaceScanService extends Service implements CameraFrames.Listener {
    private static final String CH = "face_scan";
    private static final long MAX_MS = 4000;
    private static final int NEED_MATCHES = 2;  // 2 bingkai berturut-turut mesti padan
    private static volatile FaceScanService sRunning;

    private final Handler main = new Handler(Looper.getMainLooper());
    private CameraFrames cam;
    private List<float[]> templates;
    private float threshold;
    private int streak;
    private long started;
    private boolean flip;

    public static void stop(Context c) {
        FaceScanService s = sRunning;
        if (s != null) s.main.post(s::finish);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, "Face unlock", NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        Notification n = new Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle("Mengimbas muka…").setOngoing(true).build();
        try {
            startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
        } catch (Exception e) {
            Log.w(FaceTrustAgent.TAG, "FGS kamera ditolak", e);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (sRunning != null && sRunning != this) return START_NOT_STICKY;
        if (cam != null) return START_NOT_STICKY; // sudah mengimbas
        sRunning = this;
        templates = FaceStore.load(this);
        threshold = FaceStore.threshold(this);
        flip = getSharedPreferences("face", MODE_PRIVATE).getBoolean("flip", false);
        streak = 0;
        started = SystemClock.elapsedRealtime();
        cam = new CameraFrames(this, this);
        cam.start(null);
        main.postDelayed(this::finish, MAX_MS);
        return START_NOT_STICKY;
    }

    @Override
    public void onFrame(int[] gray, int w, int h) {
        if (!FaceTrustAgent.isLocked()) { main.post(this::finish); return; }
        if (flip) rotate180(gray);
        FaceEngine.Result r = FaceEngine.extract(gray, w, h);
        if (r.feature == null) { streak = 0; return; }
        float d = FaceStore.bestDistance(templates, r.feature);
        boolean ok = d < threshold;
        Log.d(FaceTrustAgent.TAG, String.format("jarak=%.3f ambang=%.3f %s", d, threshold, ok ? "PADAN" : "-"));
        streak = ok ? streak + 1 : 0;
        if (streak >= NEED_MATCHES) {
            Log.i(FaceTrustAgent.TAG, "padan dalam " + (SystemClock.elapsedRealtime() - started) + " ms");
            FaceTrustAgent.onFaceMatched();
            main.post(this::finish);
        }
    }

    static void rotate180(int[] g) {
        for (int i = 0, j = g.length - 1; i < j; i++, j--) { int t = g[i]; g[i] = g[j]; g[j] = t; }
    }

    @Override
    public void onError(String msg) {
        Log.w(FaceTrustAgent.TAG, "kamera: " + msg);
        main.post(this::finish);
    }

    private void finish() {
        main.removeCallbacksAndMessages(null);
        if (cam != null) { cam.stop(); cam = null; }
        if (sRunning == this) sRunning = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() { if (cam != null) { cam.stop(); cam = null; } super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }
}
