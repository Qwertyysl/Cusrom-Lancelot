package my.cusrom.assistant.pocket;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;

/**
 * Mod poket. LineageOS sudah menghalang skrin hidup dalam poket (semak sensor jarak semasa bangun).
 * Ini menambah lapisan kedua: jika skrin TETAP hidup (cth notifikasi/jam penggera) dan sensor jarak
 * tertutup, lapisan hitam menghalang sentuhan tak sengaja sehingga phone dikeluarkan.
 * Sensor hanya didengar sementara skrin hidup; tidak aktif semasa panggilan.
 */
public final class Pocket implements SensorEventListener {
    private static final long ARM_WINDOW_MS = 4000;   // hanya kesan poket dalam 4 s selepas skrin hidup
    private final AccessibilityService svc;
    private final SensorManager sm;
    private final Sensor prox;
    private final WindowManager wm;
    private final Handler h = new Handler(Looper.getMainLooper());
    private View shield;
    private boolean listening;
    private long screenOnAt;

    public Pocket(AccessibilityService s) {
        svc = s;
        sm = s.getSystemService(SensorManager.class);
        prox = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY, true);
        wm = s.getSystemService(WindowManager.class);
    }

    public void onScreenOn() {
        if (!Features.on(svc, "pocket", false) || prox == null) return;
        if (svc.getSystemService(AudioManager.class).getMode() != AudioManager.MODE_NORMAL) return;  // panggilan
        screenOnAt = System.currentTimeMillis();
        if (!listening) {
            sm.registerListener(this, prox, SensorManager.SENSOR_DELAY_NORMAL);
            listening = true;
        }
        h.postDelayed(() -> { if (shield == null) stop(); }, ARM_WINDOW_MS);
    }

    public void onScreenOff() {
        stop();
        hide();
    }

    private void stop() {
        if (listening) { sm.unregisterListener(this); listening = false; }
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        boolean near = e.values[0] < Math.min(prox.getMaximumRange(), 3f);
        if (near && shield == null && System.currentTimeMillis() - screenOnAt < ARM_WINDOW_MS) show();
        else if (!near && shield != null) { hide(); stop(); }
    }

    private void show() {
        LinearLayout v = new LinearLayout(svc);
        v.setBackgroundColor(Color.BLACK);
        v.setGravity(Gravity.CENTER);
        TextView t = new TextView(svc);
        t.setText(svc.getString(R.string.pocket_shield));
        t.setTextColor(svc.getColor(android.R.color.system_accent1_200));
        t.setGravity(Gravity.CENTER);
        v.addView(t);
        v.setOnTouchListener((x, ev) -> true);   // telan semua sentuhan
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.OPAQUE);
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        try { wm.addView(v, p); shield = v; } catch (Exception ignored) { }
    }

    private void hide() {
        if (shield != null) { try { wm.removeView(shield); } catch (Exception ignored) { } shield = null; }
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }
}
