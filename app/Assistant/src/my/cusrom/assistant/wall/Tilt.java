package my.cusrom.assistant.wall;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.view.Surface;

/**
 * Condong telefon -1..1 daripada graviti. Kedudukan pegangan semasa perlahan-lahan menjadi titik tengah, jadi
 * kesannya sama sama ada telefon dipegang tegak atau di atas meja.
 */
final class Tilt implements SensorEventListener {
    interface Listener { void moved(); }

    private final SensorManager sm;
    private final Sensor sensor;
    private final Handler h;
    private final Listener l;
    private final float[] g = new float[2], rest = new float[2];
    private final boolean raw;
    private boolean on, first;
    private long last;
    /** Surface.ROTATION_*. */
    int turn;
    float x, y;

    Tilt(Context c, Handler h, Listener l) {
        sm = c.getSystemService(SensorManager.class);
        Sensor s = sm.getDefaultSensor(Sensor.TYPE_GRAVITY);
        raw = s == null;   // tanpa penderia graviti: pecutan yang ditapis
        sensor = raw ? sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) : s;
        this.h = h;
        this.l = l;
    }

    void start() {
        if (on || sensor == null) return;
        on = first = true;
        sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME, h);
    }

    void stop() {
        if (!on) return;
        on = false;
        sm.unregisterListener(this);
    }

    @Override public void onSensorChanged(SensorEvent e) {
        float a = e.values[0] / 9.81f, b = e.values[1] / 9.81f;
        float dt = first ? 0 : Math.min(0.2f, (e.timestamp - last) / 1e9f);
        last = e.timestamp;
        if (first) { first = false; g[0] = rest[0] = a; g[1] = rest[1] = b; }
        float k = raw ? 1 - (float) Math.exp(-dt / 0.12f) : 1, r = 1 - (float) Math.exp(-dt / 4f);
        g[0] += (a - g[0]) * k;
        g[1] += (b - g[1]) * k;
        rest[0] += (g[0] - rest[0]) * r;
        rest[1] += (g[1] - rest[1]) * r;
        float u = soft(g[0] - rest[0]), v = soft(g[1] - rest[1]);
        // paksi telefon -> paksi skrin (y ke bawah)
        switch (turn) {
            case Surface.ROTATION_90: x = -v; y = -u; break;
            case Surface.ROTATION_180: x = -u; y = v; break;
            case Surface.ROTATION_270: x = v; y = u; break;
            default: x = u; y = -v;
        }
        l.moved();
    }

    /** ~20 darjah = penuh, dengan hujung yang lembut. */
    private static float soft(float v) { v /= 0.34f; return v / (float) Math.sqrt(1 + v * v) * 1.2f > 1 ? 1 : Math.max(-1, v / (float) Math.sqrt(1 + v * v) * 1.2f); }

    @Override public void onAccuracyChanged(Sensor s, int a) { }
}
