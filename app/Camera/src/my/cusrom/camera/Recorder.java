package my.cusrom.camera;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.location.Location;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Surface;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** MediaRecorder dengan sumber SURFACE (bingkai dari thread GL, sudah bergaya). */
final class Recorder {
    private static final String TAG = "CusRomCam";
    private final Context c;
    private MediaRecorder mr;
    private ParcelFileDescriptor pfd;
    private Uri uri;
    private boolean own;
    long started;

    Recorder(Context c) { this.c = c; }

    /**
     * w x h = saiz bingkai pengekod (landskap), fps = kadar main balik, capture = kadar tangkapan
     * (0 = sama), hint = orientasi main balik, audio = rakam bunyi.
     */
    Surface start(int w, int h, int fps, double capture, int hint, boolean audio, Location loc, Uri output) throws Exception {
        ContentResolver cr = c.getContentResolver();
        if (output != null) {
            uri = output; own = false;
            pfd = cr.openFileDescriptor(output, "w");
        } else {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.DISPLAY_NAME, "VID_" + stamp + ".mp4");
            v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            v.put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Camera");
            v.put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis());
            v.put(MediaStore.Video.Media.IS_PENDING, 1);
            uri = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (uri == null) throw new IllegalStateException("MediaStore insert");
            own = true;
            pfd = cr.openFileDescriptor(uri, "rw");
        }
        mr = new MediaRecorder(c);
        if (audio) mr.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
        mr.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        mr.setOutputFile(pfd.getFileDescriptor());
        mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        mr.setVideoSize(w, h);
        mr.setVideoFrameRate(fps);
        long px = (long) w * h;
        int rate = capture > fps ? (int) Math.min(capture, 240) : fps;
        mr.setVideoEncodingBitRate((int) Math.min(40_000_000L, px * rate / 30 * 8));
        if (capture > 0 && capture != fps) mr.setCaptureRate(capture);
        if (audio) {
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mr.setAudioSamplingRate(48000);
            mr.setAudioEncodingBitRate(192000);
            mr.setAudioChannels(2);
        }
        mr.setOrientationHint(hint);
        if (loc != null) mr.setLocation((float) loc.getLatitude(), (float) loc.getLongitude());
        mr.prepare();
        Surface s = mr.getSurface();
        mr.start();
        started = System.currentTimeMillis();
        Log.i(TAG, "rakam " + w + "x" + h + " fps=" + fps + " tangkap=" + capture + " hint=" + hint + " audio=" + audio);
        return s;
    }

    /** Henti; pulangkan uri fail (null jika gagal / terlalu pendek). */
    Uri stop() {
        boolean ok = true;
        try { mr.stop(); } catch (RuntimeException e) { ok = false; Log.w(TAG, "henti rakaman", e); }
        mr.release(); mr = null;
        try { pfd.close(); } catch (Exception ignored) { }
        ContentResolver cr = c.getContentResolver();
        if (own) {
            if (ok) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Video.Media.IS_PENDING, 0);
                cr.update(uri, v, null, null);
            } else {
                cr.delete(uri, null, null);
            }
        }
        return ok ? uri : null;
    }

    boolean active() { return mr != null; }
}
