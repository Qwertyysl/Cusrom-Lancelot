package my.cusrom.assistant.face;

import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import my.cusrom.assistant.R;

/**
 * Kamera depan (Camera2) -> bingkai kelabu tegak (Y-plane, diputar ikut orientasi sensor).
 * Pratonton pilihan (TextureView) untuk skrin pendaftaran.
 */
public final class CameraFrames {
    public interface Listener {
        void onFrame(int[] gray, int w, int h);
        void onError(String msg);
        /** Kamera dibuka (untuk ukur masa). */
        default void onOpened() { }
    }

    private static final String TAG = "CusRomFace";
    private static final int W = 640, H = 480;

    private final Context ctx;
    private final Listener listener;
    private final Object lock = new Object();
    private HandlerThread thread;
    private Handler handler;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    /** stop() sudah dipanggil: kamera yang terbuka lewat mesti terus ditutup. */
    private volatile boolean stopped;
    /** openCamera() sedang menunggu panggilan balik (thread pengendali belum boleh dihentikan). */
    private boolean opening;
    private int rotation;
    private volatile boolean busy;
    private android.util.Range<Integer> fpsRange;
    private long minGapMs, lastFrame;
    private byte[] row;

    /** Hadkan pemprosesan bingkai (jimat CPU/bateri). 0 = setiap bingkai. */
    public CameraFrames maxFps(int fps) { minGapMs = fps <= 0 ? 0 : 1000L / fps; return this; }

    /** Imbasan buka kunci: julat FPS hingga 30 (bingkai lebih kerap, AE stabil lebih cepat). */
    private boolean fast;
    public CameraFrames fast() { fast = true; return this; }

    public CameraFrames(Context ctx, Listener l) { this.ctx = ctx; this.listener = l; }

    public void start(SurfaceTexture preview) {
        stopped = false;
        final HandlerThread t = new HandlerThread("face-cam");
        t.start();
        synchronized (lock) { thread = t; opening = false; }
        handler = new Handler(t.getLooper());
        CameraManager cm = ctx.getSystemService(CameraManager.class);
        try {
            String id = null;
            for (String c : cm.getCameraIdList()) {
                Integer facing = cm.getCameraCharacteristics(c).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT) { id = c; break; }
            }
            if (id == null) { listener.onError(ctx.getString(R.string.cam_no_front)); return; }
            // julat FPS sensor paling rendah yang masih >= 15: kurang kuasa kamera & ISP
            android.util.Range<Integer>[] rs = cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if (rs != null && fast) {
                // upper tertinggi <= 30, lower terendah (AE boleh panjangkan dedahan dalam gelap)
                for (android.util.Range<Integer> r : rs)
                    if (r.getUpper() <= 30 && (fpsRange == null || r.getUpper() > fpsRange.getUpper()
                            || (r.getUpper().equals(fpsRange.getUpper()) && r.getLower() < fpsRange.getLower()))) fpsRange = r;
            } else if (rs != null) for (android.util.Range<Integer> r : rs)
                if (r.getUpper() >= 15 && (fpsRange == null || r.getUpper() < fpsRange.getUpper()
                        || (r.getUpper().equals(fpsRange.getUpper()) && r.getLower() < fpsRange.getLower()))) fpsRange = r;
            Integer o = cm.getCameraCharacteristics(id).get(CameraCharacteristics.SENSOR_ORIENTATION);
            rotation = o == null ? 270 : o;
            reader = ImageReader.newInstance(W, H, ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(this::onImage, handler);
            synchronized (lock) { opening = true; }
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    boolean drop;
                    synchronized (lock) {
                        opening = false;
                        drop = stopped;
                        if (!drop) camera = d;
                    }
                    if (drop) { closeLate(d, t); return; }
                    listener.onOpened();
                    createSession(preview);
                }
                @Override public void onDisconnected(CameraDevice d) {
                    boolean late;
                    synchronized (lock) { opening = false; late = stopped; }
                    if (late) closeLate(d, t); else d.close();
                }
                @Override public void onError(CameraDevice d, int e) {
                    boolean late;
                    synchronized (lock) { opening = false; late = stopped; }
                    if (late) { closeLate(d, t); return; }
                    d.close();
                    listener.onError(ctx.getString(R.string.cam_error, e));
                }
            }, handler);
        } catch (SecurityException e) {
            synchronized (lock) { opening = false; }
            listener.onError(ctx.getString(R.string.cam_no_perm));
        } catch (Exception e) {
            synchronized (lock) { opening = false; }
            Log.w(TAG, "start", e);
            listener.onError(ctx.getString(R.string.cam_failed, e.getMessage()));
        }
    }

    /** Kamera dibuka/ralat selepas stop(): tutup peranti, kemudian baru hentikan thread. */
    private static void closeLate(CameraDevice d, HandlerThread t) {
        try { d.close(); } catch (Exception ignored) { }
        t.quitSafely();
    }

    @SuppressWarnings("deprecation")
    private void createSession(SurfaceTexture preview) {
        if (stopped) return;
        try {
            List<Surface> outs = new ArrayList<>();
            outs.add(reader.getSurface());
            Surface pv = null;
            if (preview != null) {
                preview.setDefaultBufferSize(W, H);
                pv = new Surface(preview);
                outs.add(pv);
            }
            final Surface pvFinal = pv;
            camera.createCaptureSession(outs, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    if (stopped) { try { s.close(); } catch (Exception ignored) { } return; }
                    session = s;
                    try {
                        CaptureRequest.Builder b = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        b.addTarget(reader.getSurface());
                        if (pvFinal != null) b.addTarget(pvFinal);
                        b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                        if (fpsRange != null) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange);
                        s.setRepeatingRequest(b.build(), null, handler);
                    } catch (Exception e) { if (!stopped) listener.onError(ctx.getString(R.string.cam_session_failed)); }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) {
                    if (!stopped) listener.onError(ctx.getString(R.string.cam_config_failed));
                }
            }, handler);
        } catch (Exception e) {
            Log.w(TAG, "sesi", e);
            if (!stopped) listener.onError(ctx.getString(R.string.cam_session_failed_fmt, e.getMessage()));
        }
    }

    private void onImage(ImageReader r) {
        if (stopped) return;
        Image img;
        try { img = r.acquireLatestImage(); } catch (IllegalStateException e) { return; }
        if (img == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (busy || now - lastFrame < minGapMs) { img.close(); return; }
        lastFrame = now;
        busy = true;
        try {
            Image.Plane y = img.getPlanes()[0];
            ByteBuffer buf = y.getBuffer();
            int rs = y.getRowStride(), ps = y.getPixelStride();
            int w = img.getWidth(), h = img.getHeight();
            int[] g = new int[w * h];
            if (row == null || row.length < rs) row = new byte[rs];
            for (int r0 = 0; r0 < h; r0++) {           // salin satu baris sekali gus (bukan get() per piksel)
                buf.position(r0 * rs);
                buf.get(row, 0, Math.min(rs, buf.remaining()));
                int base = r0 * w;
                for (int col = 0; col < w; col++) g[base + col] = row[col * ps] & 0xFF;
            }
            img.close();
            // putar supaya muka tegak
            int[] out; int ow, oh;
            switch (rotation) {
                case 90: ow = h; oh = w; out = new int[w * h];
                    for (int row = 0; row < h; row++) for (int col = 0; col < w; col++) out[col * ow + (h - 1 - row)] = g[row * w + col];
                    break;
                case 270: ow = h; oh = w; out = new int[w * h];
                    for (int row = 0; row < h; row++) for (int col = 0; col < w; col++) out[(w - 1 - col) * ow + row] = g[row * w + col];
                    break;
                case 180: ow = w; oh = h; out = new int[w * h];
                    for (int i = 0; i < w * h; i++) out[w * h - 1 - i] = g[i];
                    break;
                default: ow = w; oh = h; out = g;
            }
            listener.onFrame(out, ow, oh);
        } catch (Exception e) {
            Log.w(TAG, "frame", e);
        } finally {
            busy = false;
        }
    }

    public void stop() {
        CameraCaptureSession s;
        CameraDevice c;
        ImageReader r;
        HandlerThread t;
        boolean pending;
        synchronized (lock) {
            stopped = true;
            s = session; c = camera; r = reader; t = thread; pending = opening;
            session = null; camera = null; reader = null; thread = null;
        }
        try { if (s != null) s.close(); } catch (Exception ignored) { }
        try { if (c != null) c.close(); } catch (Exception ignored) { }
        try { if (r != null) r.close(); } catch (Exception ignored) { }
        // openCamera() belum menjawab: thread dihentikan oleh panggilan balik selepas kamera ditutup
        if (t != null && !pending) t.quitSafely();
    }
}
