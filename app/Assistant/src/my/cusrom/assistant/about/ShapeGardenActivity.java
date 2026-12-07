package my.cusrom.assistant.about;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import my.cusrom.assistant.R;

/**
 * Easter egg CusRom: "Taman bentuk". Bentuk Material (bulat, squircle, bunga, pil, 'cookie')
 * jatuh & bergolek ikut graviti sebenar phone (sensor graviti). Ketik untuk tambah bentuk,
 * goncang untuk lambung semua. Sensor & animasi hanya berjalan semasa skrin ini dibuka.
 */
public class ShapeGardenActivity extends Activity {
    private Garden garden;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        garden = new Garden(this);
        setContentView(garden);
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.systemBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override protected void onResume() { super.onResume(); garden.start(); }
    @Override protected void onPause() { garden.stop(); super.onPause(); }

    static final class Shape {
        float x, y, vx, vy, r, rot, vrot;
        int kind, color;
    }

    static final class Garden extends View implements SensorEventListener, Choreographer.FrameCallback {
        static final int MAX = 45;
        final List<Shape> shapes = new ArrayList<>();
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        final Random rnd = new Random();
        final SensorManager sm;
        final int[] palette;
        final float dp;
        final String hint;
        float gx = 0, gy = 9.8f;
        long last;
        boolean running;
        float lastShake;

        Garden(Context c) {
            super(c);
            sm = c.getSystemService(SensorManager.class);
            dp = getResources().getDisplayMetrics().density;
            hint = c.getString(R.string.garden_hint);
            palette = new int[]{
                    c.getColor(android.R.color.system_accent1_200), c.getColor(android.R.color.system_accent2_200),
                    c.getColor(android.R.color.system_accent3_200), c.getColor(android.R.color.system_accent1_400),
                    c.getColor(android.R.color.system_accent3_400), c.getColor(android.R.color.system_accent2_100)};
            setBackgroundColor(c.getColor(android.R.color.system_neutral1_900));
            text.setColor(c.getColor(android.R.color.system_neutral1_500));
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(15 * dp);
            for (int i = 0; i < 12; i++) add(-1, -1);
        }

        void add(float x, float y) {
            if (shapes.size() >= MAX) shapes.remove(0);
            Shape s = new Shape();
            s.r = (26 + rnd.nextInt(26)) * dp;
            s.x = x < 0 ? s.r + rnd.nextFloat() * Math.max(1, getWidth() - 2 * s.r) : x;
            s.y = y < 0 ? -rnd.nextFloat() * 600 * dp : y;
            s.kind = rnd.nextInt(5);
            s.color = palette[rnd.nextInt(palette.length)];
            s.rot = rnd.nextFloat() * 360;
            s.vrot = (rnd.nextFloat() - 0.5f) * 90;
            shapes.add(s);
        }

        void start() {
            running = true;
            Sensor g = sm.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (g == null) g = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (g != null) sm.registerListener(this, g, SensorManager.SENSOR_DELAY_GAME);
            last = 0;
            Choreographer.getInstance().postFrameCallback(this);
        }

        void stop() {
            running = false;
            sm.unregisterListener(this);
            Choreographer.getInstance().removeFrameCallback(this);
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            // paksi skrin: x ke kanan, y ke bawah (sensor: y ke atas)
            gx = -e.values[0];
            gy = e.values[1];
            float mag = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
            if (e.sensor.getType() == Sensor.TYPE_ACCELEROMETER && mag > 22 && System.currentTimeMillis() - lastShake > 600) {
                lastShake = System.currentTimeMillis();
                for (Shape s : shapes) { s.vy -= (800 + rnd.nextInt(600)) * dp; s.vx += (rnd.nextFloat() - 0.5f) * 600 * dp; }
            }
        }

        @Override public void onAccuracyChanged(Sensor s, int a) { }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { add(e.getX(), e.getY()); return true; }
            return super.onTouchEvent(e);
        }

        @Override
        public void doFrame(long nanos) {
            if (!running) return;
            float dt = last == 0 ? 0.016f : Math.min(0.033f, (nanos - last) / 1e9f);
            last = nanos;
            step(dt);
            invalidate();
            Choreographer.getInstance().postFrameCallback(this);
        }

        void step(float dt) {
            int w = getWidth(), h = getHeight();
            if (w == 0) return;
            float scale = 160 * dp;                       // m/s^2 -> px/s^2
            for (Shape s : shapes) {
                s.vx += gx * scale * dt;
                s.vy += gy * scale * dt;
                s.vx *= 0.995f; s.vy *= 0.995f;
                s.x += s.vx * dt; s.y += s.vy * dt;
                s.rot += s.vrot * dt;
                if (s.x < s.r) { s.x = s.r; s.vx = -s.vx * 0.45f; s.vrot = s.vy * 0.2f / dp; }
                if (s.x > w - s.r) { s.x = w - s.r; s.vx = -s.vx * 0.45f; s.vrot = -s.vy * 0.2f / dp; }
                if (s.y > h - s.r) { s.y = h - s.r; s.vy = -s.vy * 0.45f; s.vrot = s.vx * 0.3f / dp; }
                if (s.y < s.r && s.vy < 0 && gy < 0) { s.y = s.r; s.vy = -s.vy * 0.45f; }
            }
            for (int it = 0; it < 3; it++)                // pelanggaran bulatan ringkas
                for (int i = 0; i < shapes.size(); i++)
                    for (int j = i + 1; j < shapes.size(); j++) {
                        Shape a = shapes.get(i), b = shapes.get(j);
                        float dx = b.x - a.x, dy = b.y - a.y, min = (a.r + b.r) * 0.92f;
                        float d2 = dx * dx + dy * dy;
                        if (d2 >= min * min || d2 == 0) continue;
                        float d = (float) Math.sqrt(d2), push = (min - d) / 2, nx = dx / d, ny = dy / d;
                        a.x -= nx * push; a.y -= ny * push; b.x += nx * push; b.y += ny * push;
                        float rv = (b.vx - a.vx) * nx + (b.vy - a.vy) * ny;
                        if (rv < 0) {
                            float imp = -rv * 0.6f;
                            a.vx -= imp * nx; a.vy -= imp * ny; b.vx += imp * nx; b.vy += imp * ny;
                        }
                    }
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawText("CusRom " + ContributorsActivity.prop("ro.lineage.version"), getWidth() / 2f, getHeight() / 2f, text);
            c.drawText(hint, getWidth() / 2f, getHeight() / 2f + 22 * dp, text);
            for (Shape s : shapes) {
                paint.setColor(s.color);
                c.save();
                c.translate(s.x, s.y);
                c.rotate(s.rot);
                drawShape(c, s);
                c.restore();
            }
        }

        void drawShape(Canvas c, Shape s) {
            float r = s.r;
            switch (s.kind) {
                case 0: c.drawCircle(0, 0, r, paint); break;
                case 1: c.drawRoundRect(new RectF(-r, -r, r, r), r * 0.45f, r * 0.45f, paint); break;   // squircle
                case 2: c.drawRoundRect(new RectF(-r, -r * 0.55f, r, r * 0.55f), r * 0.55f, r * 0.55f, paint); break; // pil
                case 3: {                                                       // bunga 4 kelopak
                    float p = r * 0.52f;
                    for (int k = 0; k < 4; k++) {
                        double a = Math.PI / 2 * k;
                        c.drawCircle((float) Math.cos(a) * p * 0.9f, (float) Math.sin(a) * p * 0.9f, p, paint);
                    }
                    c.drawCircle(0, 0, p, paint);
                    break;
                }
                default: {                                                      // 'cookie' 8 lekuk
                    path.reset();
                    for (int k = 0; k <= 64; k++) {
                        double a = 2 * Math.PI * k / 64;
                        float rr = r * (0.88f + 0.12f * (float) Math.cos(8 * a));
                        float x = (float) Math.cos(a) * rr, y = (float) Math.sin(a) * rr;
                        if (k == 0) path.moveTo(x, y); else path.lineTo(x, y);
                    }
                    path.close();
                    c.drawPath(path, paint);
                }
            }
        }
    }
}
