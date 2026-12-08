package my.cusrom.assistant.game;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import my.cusrom.assistant.R;

/**
 * Rakaman skrin (video sahaja) ke Movies/CusRom. Dimulakan dari jubin Rakam Game Space
 * melalui RecordActivity; dihentikan dari jubin yang sama atau tindakan pada pemberitahuan.
 * Tertib Android 14+: startForeground(mediaProjection) -> getMediaProjection -> registerCallback
 * -> createVirtualDisplay.
 */
public final class ScreenRecorder extends Service {
    static final String TAG = "CusRomRecord";
    private static final String CH = "cusrom_record";
    private static final String ACT_STOP = "my.cusrom.assistant.REC_STOP";
    private static final int NID = 31;
    /** Untuk jubin Game Space: Mula / Berhenti. */
    static volatile boolean running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaProjection mp;
    private VirtualDisplay vd;
    private MediaRecorder rec;
    private ParcelFileDescriptor pfd;
    private Uri out;
    private long startedAt;
    private boolean finishing;

    static void start(Context c, int code, Intent data) {
        c.startForegroundService(new Intent(c, ScreenRecorder.class)
                .putExtra("code", code).putExtra("data", data));
    }

    /** Untuk jubin Pusat Kawalan. */
    public static boolean isRunning() { return running; }

    public static void stopNow(Context c) { stop(c); }

    static void stop(Context c) {
        c.startService(new Intent(c, ScreenRecorder.class).setAction(ACT_STOP));
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || ACT_STOP.equals(i.getAction())) {
            if (mp == null) { stopSelf(); return START_NOT_STICKY; }
            finish(true);
            return START_NOT_STICKY;
        }
        if (mp != null) return START_NOT_STICKY;   // sudah merakam
        finishing = false;
        try {
            startForeground(NID, notif(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } catch (Exception e) {
            Log.w(TAG, "FGS rakaman ditolak", e);
            fail();
            return START_NOT_STICKY;
        }
        try {
            Intent data = i.getParcelableExtra("data", Intent.class);
            mp = getSystemService(MediaProjectionManager.class).getMediaProjection(i.getIntExtra("code", 0), data);
            if (mp == null) throw new IllegalStateException("tiada MediaProjection");
            mp.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() {
                    Log.i(TAG, "unjuran dihentikan oleh sistem");
                    main.post(() -> finish(true));
                }
            }, main);
            begin();
        } catch (Throwable t) {
            Log.w(TAG, "mula rakam", t);
            fail();
        }
        return START_NOT_STICKY;
    }

    private void begin() throws Exception {
        // saiz paparan semasa (ikut putaran) diskala ke sisi pendek 720 px: Helio G80 juga sedang menjalankan game
        DisplayMetrics dm = new DisplayMetrics();
        getSystemService(DisplayManager.class).getDisplay(0).getRealMetrics(dm);
        int w = dm.widthPixels, h = dm.heightPixels;
        float k = Math.min(1f, 720f / Math.min(w, h));
        w = Math.round(w * k) & ~15;
        h = Math.round(h * k) & ~15;

        String name = "CusRom_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/CusRom");
        v.put(MediaStore.Video.Media.IS_PENDING, 1);
        ContentResolver cr = getContentResolver();
        out = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        if (out == null) throw new IllegalStateException("MediaStore insert");
        pfd = cr.openFileDescriptor(out, "rw");

        rec = new MediaRecorder(this);
        rec.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        rec.setVideoSize(w, h);
        rec.setVideoFrameRate(30);
        rec.setVideoEncodingBitRate(6_000_000);
        rec.setOutputFile(pfd.getFileDescriptor());
        rec.prepare();
        vd = mp.createVirtualDisplay("CusRomRecord", w, h, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, rec.getSurface(), null, null);
        rec.start();
        startedAt = SystemClock.elapsedRealtime();
        running = true;
        Log.i(TAG, "merakam " + w + "x" + h + " -> " + name);
        Toast.makeText(this, R.string.rec_started, Toast.LENGTH_SHORT).show();
    }

    /** Tamat rakaman. save=false: buang fail (ralat atau terlalu pendek). */
    private void finish(boolean save) {
        if (finishing) return;
        finishing = true;
        running = false;
        boolean ok = save && rec != null && startedAt > 0;
        try { if (rec != null && startedAt > 0) rec.stop(); }
        catch (RuntimeException e) { ok = false; Log.w(TAG, "rakaman terlalu pendek / gagal", e); }
        try { if (rec != null) rec.release(); } catch (Throwable ignored) { }
        try { if (vd != null) vd.release(); } catch (Throwable ignored) { }
        try { if (mp != null) mp.stop(); } catch (Throwable ignored) { }
        try { if (pfd != null) pfd.close(); } catch (Throwable ignored) { }
        rec = null; vd = null; mp = null; pfd = null;
        if (out != null) {
            try {
                if (ok) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Video.Media.IS_PENDING, 0);
                    getContentResolver().update(out, v, null, null);
                    Log.i(TAG, "disimpan: " + out + " (" + (SystemClock.elapsedRealtime() - startedAt) / 1000 + " s)");
                } else {
                    getContentResolver().delete(out, null, null);
                }
            } catch (Throwable t) { Log.w(TAG, "simpan", t); ok = false; }
            out = null;
        }
        if (save) Toast.makeText(this, ok ? R.string.rec_saved : R.string.rec_failed, Toast.LENGTH_SHORT).show();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void fail() {
        finish(false);
        Toast.makeText(this, R.string.rec_failed, Toast.LENGTH_SHORT).show();
    }

    private Notification notif() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, getString(R.string.rec_channel), NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, ScreenRecorder.class).setAction(ACT_STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_m_record)
                .setContentTitle(getString(R.string.rec_ongoing)).setOngoing(true)
                .setUsesChronometer(true).setWhen(System.currentTimeMillis())
                .setContentIntent(stop)
                .addAction(new Notification.Action.Builder(null, getString(R.string.rec_stop), stop).build())
                .build();
    }

    @Override public void onDestroy() {
        if (!finishing) finish(false);
        running = false;
        super.onDestroy();
    }
}
