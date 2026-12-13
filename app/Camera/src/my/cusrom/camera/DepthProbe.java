package my.cusrom.camera;

import android.app.Activity;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.WindowManager;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * Probe sekali guna untuk peta kedalaman VSDOF MediaTek pada kamera logik (utama + sensor depth).
 * Tiada UI: dilancarkan melalui adb sahaja (dilindungi kebenaran DUMP), tulis log tag CamDepth
 * dan simpan peta kedalaman sebagai PGM dalam files/probe. Tidak menyentuh laluan kamera biasa.
 */
public class DepthProbe extends Activity {
    private static final String TAG = "CamDepth";
    private static final int Y8 = 0x20203859;
    private static final int PW = 1440, PH = 1080;

    private HandlerThread th;
    private Handler h;
    private volatile boolean stop;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        th = new HandlerThread("probe"); th.start();
        h = new Handler(th.getLooper());
        new Thread(() -> {
            try { run(); } catch (Throwable t) { Log.e(TAG, "probe gagal", t); }
            Log.i(TAG, "SELESAI");
            runOnUiThread(this::finish);
        }, "probe-main").start();
    }

    @Override protected void onDestroy() {
        stop = true;
        th.quitSafely();
        super.onDestroy();
    }

    private void run() throws Exception {
        CameraManager cm = getSystemService(CameraManager.class);
        String id = null;
        for (String c : cm.getCameraIdList()) {
            CameraCharacteristics ch = cm.getCameraCharacteristics(c);
            int[] caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
            Integer f = ch.get(CameraCharacteristics.LENS_FACING);
            boolean logical = false;
            if (caps != null) for (int x : caps) if (x == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) logical = true;
            Log.i(TAG, "kamera " + c + " arah=" + f + " logik=" + logical
                    + (logical ? " fizikal=" + ch.getPhysicalCameraIds() : ""));
            if (logical && f != null && f == CameraCharacteristics.LENS_FACING_BACK && id == null) id = c;
        }
        if (id == null) { Log.w(TAG, "tiada kamera logik belakang"); return; }
        CameraCharacteristics ch = cm.getCameraCharacteristics(id);
        android.util.Size[] ys = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP).getOutputSizes(Y8);
        Log.i(TAG, "guna " + id + " Y8=" + Arrays.toString(ys));
        dumpVendor(ch);
        if (ys == null || ys.length == 0) { Log.w(TAG, "tiada saiz Y8"); return; }
        android.util.Size dz = ys[0];
        for (android.util.Size s : ys) if (s.getWidth() * 3 == s.getHeight() * 4) { dz = s; break; }

        // A: tiada tag vendor. B/C: mod VSDOF dengan mod pratonton 0/1. D: C + saiz pratonton.
        String[] names = {"A-biasa", "B-vsdof-p0", "C-vsdof-p1", "D-vsdof-p1-saiz"};
        for (int v = 0; v < names.length && !stop; v++) variant(cm, id, dz, v, names[v]);
    }

    private void dumpVendor(CameraCharacteristics ch) {
        for (CameraCharacteristics.Key<?> k : ch.getKeys()) {
            String n = k.getName();
            if (!n.contains("vsdof") && !n.contains("stereo") && !n.contains("multicam")) continue;
            Object o = ch.get(k);
            Log.i(TAG, "ciri " + n + " = " + str(o));
        }
    }

    private void variant(CameraManager cm, String id, android.util.Size dz, int v, String name) throws Exception {
        Log.i(TAG, "=== " + name + " kedalaman=" + dz);
        ImageReader prev = ImageReader.newInstance(PW, PH, ImageFormat.YUV_420_888, 3);
        ImageReader depth = ImageReader.newInstance(dz.getWidth(), dz.getHeight(), Y8, 3);
        final int[] nPrev = {0}, nDepth = {0};
        final float[] sharp = new float[2];
        final File dir = new File(getExternalFilesDir(null), "probe");
        dir.mkdirs();
        prev.setOnImageAvailableListener(r -> {
            try (Image im = r.acquireLatestImage()) {
                if (im == null) return;
                nPrev[0]++;
                if (nPrev[0] == 40) lumaSharp(im, sharp);
            }
        }, h);
        depth.setOnImageAvailableListener(r -> {
            try (Image im = r.acquireLatestImage()) {
                if (im == null) return;
                nDepth[0]++;
                if (nDepth[0] == 1 || nDepth[0] == 40) {
                    byte[] px = plane(im);
                    stats(name + " kedalaman#" + nDepth[0], px, im.getWidth(), im.getHeight());
                    if (nDepth[0] == 40) pgm(new File(dir, name + ".pgm"), px, im.getWidth(), im.getHeight());
                }
            }
        }, h);

        CameraDevice dev = open(cm, id);
        if (dev == null) { prev.close(); depth.close(); return; }
        try {
            CaptureRequest.Builder rb = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            rb.addTarget(prev.getSurface());
            rb.addTarget(depth.getSurface());
            if (v >= 1) {
                set(rb, "com.mediatek.multicamfeature.multiCamFeatureMode", 1);
                set(rb, "com.mediatek.vsdoffeature.vsdofFeaturePreviewMode", v == 1 ? 0 : 1);
                set(rb, "com.mediatek.stereofeature.doflevel", 10);
                if (v == 3) setArr(rb, "com.mediatek.vsdoffeature.vsdofFeaturePreviewSize", new int[]{PW, PH});
            }
            List<OutputConfiguration> outs = new ArrayList<>();
            outs.add(new OutputConfiguration(prev.getSurface()));
            outs.add(new OutputConfiguration(depth.getSurface()));
            final CameraCaptureSession[] ses = {null};
            final CountDownLatch cfg = new CountDownLatch(1);
            Executor ex = h::post;
            SessionConfiguration sc = new SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outs, ex,
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) { ses[0] = s; cfg.countDown(); }
                        @Override public void onConfigureFailed(CameraCaptureSession s) { cfg.countDown(); }
                    });
            sc.setSessionParameters(rb.build());
            dev.createCaptureSession(sc);
            if (!cfg.await(5, TimeUnit.SECONDS) || ses[0] == null) { Log.w(TAG, name + ": sesi GAGAL dikonfigurasi"); return; }
            Log.i(TAG, name + ": sesi OK");
            final int[] nRes = {0};
            ses[0].setRepeatingRequest(rb.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest rq, TotalCaptureResult r) {
                    nRes[0]++;
                    if (nRes[0] == 45) logResult(name, r);
                }
            }, h);
            for (int i = 0; i < 40 && !stop; i++) Thread.sleep(100);
            Log.i(TAG, name + ": bingkai pratonton=" + nPrev[0] + " kedalaman=" + nDepth[0] + " hasil=" + nRes[0]
                    + String.format(" tajam(tengah/tepi)=%.1f/%.1f", sharp[0], sharp[1]));
            try { ses[0].stopRepeating(); } catch (Exception ignored) { }
            ses[0].close();
        } catch (Exception e) {
            Log.w(TAG, name + ": ralat", e);
        } finally {
            dev.close();
            Thread.sleep(400);
            prev.close(); depth.close();
        }
    }

    private CameraDevice open(CameraManager cm, String id) throws InterruptedException {
        final CameraDevice[] d = {null};
        final CountDownLatch l = new CountDownLatch(1);
        try {
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice c) { d[0] = c; l.countDown(); }
                @Override public void onDisconnected(CameraDevice c) { c.close(); l.countDown(); }
                @Override public void onError(CameraDevice c, int e) { Log.w(TAG, "buka ralat " + e); c.close(); l.countDown(); }
            }, h);
        } catch (Exception e) { Log.w(TAG, "buka " + id, e); return null; }
        l.await(5, TimeUnit.SECONDS);
        return d[0];
    }

    private static void set(CaptureRequest.Builder rb, String key, int val) {
        try { rb.set(new CaptureRequest.Key<>(key, Integer.class), val); }
        catch (Exception e) { Log.w(TAG, "tag " + key + " ditolak: " + e); }
    }

    private static void setArr(CaptureRequest.Builder rb, String key, int[] val) {
        try { rb.set(new CaptureRequest.Key<>(key, int[].class), val); }
        catch (Exception e) { Log.w(TAG, "tag " + key + " ditolak: " + e); }
    }

    private static void logResult(String name, TotalCaptureResult r) {
        StringBuilder b = new StringBuilder(name).append(" hasil:");
        for (CaptureResult.Key<?> k : r.getKeys()) {
            String n = k.getName();
            if (!n.contains("vsdof") && !n.contains("stereo") && !n.contains("multicam")
                    && !n.contains("logicalMultiCamera") && !n.contains("bokeh")) continue;
            Object o;
            try { o = r.get(k); } catch (Exception e) { o = "?"; }
            b.append(' ').append(n).append('=').append(str(o));
        }
        Log.i(TAG, b.toString());
    }

    private static String str(Object o) {
        if (o instanceof int[]) return Arrays.toString((int[]) o);
        if (o instanceof byte[]) return Arrays.toString((byte[]) o);
        if (o instanceof float[]) return Arrays.toString((float[]) o);
        return String.valueOf(o);
    }

    private static byte[] plane(Image im) {
        Image.Plane p = im.getPlanes()[0];
        ByteBuffer bb = p.getBuffer();
        int w = im.getWidth(), hh = im.getHeight(), rs = p.getRowStride(), ps = p.getPixelStride();
        byte[] out = new byte[w * hh];
        for (int y = 0; y < hh; y++) for (int x = 0; x < w; x++) out[y * w + x] = bb.get(y * rs + x * ps);
        return out;
    }

    private static void stats(String tag, byte[] px, int w, int hh) {
        int mn = 255, mx = 0; long sum = 0; int[] hist = new int[8];
        for (byte b : px) { int v = b & 255; mn = Math.min(mn, v); mx = Math.max(mx, v); sum += v; hist[v >> 5]++; }
        // purata tengah vs tepi: tahu sama ada dekat = cerah atau gelap
        long c = 0, cn = 0, e = 0, en = 0;
        for (int y = 0; y < hh; y++) for (int x = 0; x < w; x++) {
            int v = px[y * w + x] & 255;
            boolean mid = x > w / 3 && x < 2 * w / 3 && y > hh / 3 && y < 2 * hh / 3;
            boolean edge = x < w / 8 || x > w * 7 / 8 || y < hh / 8;
            if (mid) { c += v; cn++; } else if (edge) { e += v; en++; }
        }
        Log.i(TAG, tag + " " + w + "x" + hh + " min=" + mn + " maks=" + mx + " purata=" + (sum / px.length)
                + " tengah=" + (cn > 0 ? c / cn : -1) + " tepi=" + (en > 0 ? e / en : -1) + " hist=" + Arrays.toString(hist));
    }

    /** Ketajaman Laplacian luma pratonton di tengah vs tepi (tahu sama ada HAL sudah kaburkan latar). */
    private static void lumaSharp(Image im, float[] out) {
        byte[] y = plane(im);
        int w = im.getWidth(), hh = im.getHeight();
        double c = 0, e = 0; int cn = 0, en = 0;
        for (int yy = 2; yy < hh - 2; yy += 2) for (int x = 2; x < w - 2; x += 2) {
            int i = yy * w + x;
            int l = 4 * (y[i] & 255) - (y[i - 1] & 255) - (y[i + 1] & 255) - (y[i - w] & 255) - (y[i + w] & 255);
            double a = Math.abs(l);
            boolean mid = x > w / 3 && x < 2 * w / 3 && yy > hh / 3 && yy < 2 * hh / 3;
            boolean edge = x < w / 8 || x > w * 7 / 8 || yy < hh / 8;
            if (mid) { c += a; cn++; } else if (edge) { e += a; en++; }
        }
        out[0] = cn > 0 ? (float) (c / cn) : 0;
        out[1] = en > 0 ? (float) (e / en) : 0;
    }

    private static void pgm(File f, byte[] px, int w, int hh) {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(("P5\n" + w + " " + hh + "\n255\n").getBytes());
            o.write(px);
            Log.i(TAG, "simpan " + f);
        } catch (Exception e) { Log.w(TAG, "simpan " + f, e); }
    }
}
