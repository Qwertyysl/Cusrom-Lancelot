package my.cusrom.camera;

import android.graphics.Bitmap;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import java.nio.ByteBuffer;

/**
 * Panorama jalur: semasa telefon dipusing ke kanan, giroskop memberi sudut pusingan; untuk setiap
 * bingkai, jalur tengah selebar (sudut x piksel per radian) dibaca dari pratonton (sudah bergaya)
 * dan disambung ke kanan. Berhenti bila ditekan, 180 darjah, atau lebar maksimum.
 */
final class Pano implements GlRender.StripSink, SensorEventListener {
    interface Host { void onPanoProgress(float frac); void onPanoDone(Bitmap result); }

    static final int MAX_W = 9000;
    private final SensorManager sm;
    private final Sensor gyro;
    private final Host host;
    private final android.os.Handler main;
    private volatile boolean running;
    private float pxPerRad;
    private double owed;        // piksel terkumpul belum dibaca
    private double total;       // sudut terkumpul (rad)
    private long lastTs;
    private int x;
    private Bitmap out;
    private int[] col;

    Pano(SensorManager sm, Host host, android.os.Handler main) {
        this.sm = sm; this.host = host; this.main = main;
        gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
    }

    boolean supported() { return gyro != null; }
    boolean running() { return running; }

    /** hfovPortrait = sudut pandangan mendatar pemidang potret (rad), viewW/viewH = piksel pratonton. */
    void start(double hfovPortrait, int viewW, int viewH) {
        pxPerRad = (float) (viewW / Math.max(0.3, hfovPortrait));
        out = Bitmap.createBitmap(MAX_W, viewH, Bitmap.Config.ARGB_8888);
        col = new int[64 * viewH];
        x = 0; owed = 0; total = 0; lastTs = 0;
        running = true;
        sm.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME);
    }

    void stop() {
        if (!running) return;
        running = false;
        sm.unregisterListener(this);
        Bitmap res = null;
        synchronized (this) {
            if (out != null && x > out.getHeight() / 2) res = Bitmap.createBitmap(out, 0, 0, x, out.getHeight());
            if (out != null) out.recycle();
            out = null;
        }
        final Bitmap r = res;
        main.post(() -> host.onPanoDone(r));
    }

    @Override public void onSensorChanged(SensorEvent e) {
        if (!running) return;
        if (lastTs != 0) {
            double dt = (e.timestamp - lastTs) / 1e9;
            double d = -e.values[1] * dt;   // pusing ke kanan = putaran negatif paksi Y
            if (d > 0) { owed += d * pxPerRad; total += d; }
        }
        lastTs = e.timestamp;
        if (total >= Math.PI) main.post(this::stop);
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }

    @Override public int want() {
        if (!running) return 0;
        int w = (int) Math.min(64, owed);
        return w >= 2 ? w : 0;
    }

    @Override public void strip(ByteBuffer rgba, int w, int h) {
        synchronized (this) {
            if (out == null || !running) return;
            owed -= w;
            if (x + w > MAX_W) { main.post(this::stop); return; }
            if (col.length < w * h) col = new int[w * h];
            // glReadPixels: baris dari bawah; tukar ke ARGB dan balikkan
            for (int yy = 0; yy < h; yy++) {
                int src = (h - 1 - yy) * w * 4;
                for (int xx = 0; xx < w; xx++) {
                    int i = src + xx * 4;
                    int r = rgba.get(i) & 255, g = rgba.get(i + 1) & 255, b = rgba.get(i + 2) & 255;
                    col[yy * w + xx] = 0xff000000 | (r << 16) | (g << 8) | b;
                }
            }
            out.setPixels(col, 0, w, x, 0, w, h);
            x += w;
        }
        final float f = x / (float) MAX_W;
        main.post(() -> host.onPanoProgress(f));
    }
}
