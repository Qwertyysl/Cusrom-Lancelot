package my.cusrom.assistant.face;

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
import my.cusrom.assistant.R;

/** Servis latar depan (jenis kamera) yang mengimbas muka selama maksimum 4 saat. */
public class FaceScanService extends Service implements CameraFrames.Listener {
    private static final String CH = "face_scan";
    private static final long MAX_MS = 3000;
    /** Selepas 3 imbasan gagal (muka dikesan, tak padan), berhenti & tunjuk PIN sehingga dikunci semula. */
    static final int MAX_FAILS = 3;
    static volatile int sFails;
    private static final int NEED_MATCHES = 2;  // 2 bingkai berturut-turut mesti padan
    private static volatile FaceScanService sRunning;

    private final Handler main = new Handler(Looper.getMainLooper());
    private CameraFrames cam;
    private List<float[]> templates;
    private float threshold;
    private int streak;
    private long started;
    /** Masa pencetus (FaceTrustAgent.startScan) untuk garis masa imbasan. */
    static volatile long sTrigger;
    private long tCam, tFrame, tFace;
    private int frames;
    private boolean flip;

    public static void stop(Context c) {
        FaceScanService s = sRunning;
        if (s != null) s.main.post(s::finish);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, getString(R.string.face_name), NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        Notification n = new Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle(getString(R.string.face_scanning)).setOngoing(true).build();
        try {
            startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
        } catch (Exception e) {
            Log.w(FaceTrustAgent.TAG, "FGS kamera ditolak", e);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (sRunning != null && sRunning != this) return START_NOT_STICKY;
        if (scanning) return START_NOT_STICKY; // sudah mengimbas
        sRunning = this;
        templates = FaceStore.load(this);
        threshold = FaceStore.threshold(this);
        flip = getSharedPreferences("face", MODE_PRIVATE).getBoolean("flip", false);
        streak = 0;
        started = SystemClock.elapsedRealtime();
        tCam = tFrame = tFace = 0;
        frames = 0;
        if (sFails >= MAX_FAILS) { Log.i(FaceTrustAgent.TAG, "gagal berulang — tunggu skrin dimatikan"); finish(); return START_NOT_STICKY; }
        scanning = true;
        matched = false;
        faceFrames = 0;
        // Kamera dibuka TERUS; sensor jarak disemak serentak dan membatalkan imbasan jika tertutup
        // (poket/beg). Dahulu kamera menunggu sensor sehingga 300 ms.
        openCamera();
        proximityGuard();
        return START_NOT_STICKY;
    }

    private android.hardware.SensorEventListener prox;

    private void proximityGuard() {
        android.hardware.SensorManager sm = getSystemService(android.hardware.SensorManager.class);
        android.hardware.Sensor ps = sm == null ? null : sm.getDefaultSensor(android.hardware.Sensor.TYPE_PROXIMITY, true);
        if (ps == null) return;
        final boolean[] done = {false};
        prox = new android.hardware.SensorEventListener() {
            @Override public void onSensorChanged(android.hardware.SensorEvent e) {
                if (done[0]) return;
                done[0] = true;
                sm.unregisterListener(this);
                if (e.values[0] < Math.min(ps.getMaximumRange(), 3f)) {
                    Log.i(FaceTrustAgent.TAG, "sensor jarak tertutup — tidak imbas");
                    main.post(FaceScanService.this::finish);
                }
            }
            @Override public void onAccuracyChanged(android.hardware.Sensor s, int a) { }
        };
        sm.registerListener(prox, ps, android.hardware.SensorManager.SENSOR_DELAY_FASTEST, main);
        main.postDelayed(() -> { if (!done[0]) { done[0] = true; sm.unregisterListener(prox); } }, 300);
    }

    private volatile boolean matched, scanning;
    private int faceFrames;
    /** Imbasan tanpa muka dalam kitaran kunci ini (had berasingan; tidak buka PIN). */
    static volatile int sNoFace;
    static final int MAX_NO_FACE = 3;

    private void openCamera() {
        if (sRunning != this) return;
        cam = new CameraFrames(this, this).fast();
        cam.start(null);
        FaceLockUi.scanning(this);
        main.postDelayed(this::finish, MAX_MS);
    }

    @Override
    public void onOpened() { tCam = SystemClock.elapsedRealtime(); }

    @Override
    public void onFrame(int[] px, int w, int h) {
        if (matched) return;   // bingkai yang sudah beratur semasa kunci dibuka: jangan kira muka sekali lagi
        if (!FaceTrustAgent.isLocked()) { main.post(this::finish); return; }
        frames++;
        if (tFrame == 0) tFrame = SystemClock.elapsedRealtime();
        if (flip) rotate180(px);
        FaceEngine.Result r = FaceEngine.extract(px, w, h);
        if (r.feature == null) { streak = 0; return; }
        if (tFace == 0) tFace = SystemClock.elapsedRealtime();
        faceFrames++;
        float d = FaceStore.bestDistance(templates, r.feature);
        boolean ok = d < threshold;
        Log.d(FaceTrustAgent.TAG, String.format("jarak=%.3f ambang=%.3f %s", d, threshold, ok ? "PADAN" : "-"));
        streak = ok ? streak + 1 : 0;
        if (streak >= NEED_MATCHES) {
            Log.i(FaceTrustAgent.TAG, "padan dalam " + (SystemClock.elapsedRealtime() - started) + " ms");
            matched = true;
            sFails = 0;
            FaceLockUi.matched();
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

    /** Garis masa imbasan (ms dari pencetus) — dalam logcat sahaja. */
    private void saveTimeline() {
        if (!scanning) return;
        long t0 = sTrigger > 0 && sTrigger <= started ? sTrigger : started, end = SystemClock.elapsedRealtime();
        String s = "svc " + (started - t0) + " · cam " + (tCam == 0 ? "-" : (tCam - t0)) + " · frame "
                + (tFrame == 0 ? "-" : (tFrame - t0)) + " · face " + (tFace == 0 ? "-" : (tFace - t0))
                + " · " + (matched ? "OK " : "end ") + (end - t0) + " ms · " + frames + "f/" + faceFrames;
        Log.i(FaceTrustAgent.TAG, "garis masa: " + s);
        getSharedPreferences("face", MODE_PRIVATE).edit().remove("timeline").apply();
    }

    private void finish() {
        main.removeCallbacksAndMessages(null);
        saveTimeline();
        scanning = false;
        if (prox != null) {
            try { getSystemService(android.hardware.SensorManager.class).unregisterListener(prox); } catch (Exception ignored) { }
            prox = null;
        }
        // Hanya kira percubaan bila muka DIKESAN tetapi tak padan: telefon terjaga di atas meja
        // (tiada muka) tidak dikira, jadi pad PIN tidak timbul sendiri.
        boolean failedWithFace = false;
        if (cam != null) {
            cam.stop(); cam = null;
            // >= 2 bingkai bermuka: satu bingkai palsu (corak/bayang) tidak dikira cubaan
            if (!matched && faceFrames >= 2 && FaceTrustAgent.isLocked()) { sFails++; failedWithFace = true; }
            else if (!matched) sNoFace++;
        }
        if (sRunning == this) sRunning = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        if (failedWithFace) FaceLockUi.failed(sFails >= MAX_FAILS);
        else if (!matched) FaceLockUi.idle();
        if (failedWithFace) FaceTrustAgent.onScanFailed(sFails);
    }

    @Override public void onDestroy() { if (cam != null) { cam.stop(); cam = null; } super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }
}
