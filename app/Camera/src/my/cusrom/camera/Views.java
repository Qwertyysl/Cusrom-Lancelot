package my.cusrom.camera;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Paparan kecil yang dilukis sendiri. */
final class Views {

    /** Butang rana: gelang putih + teras (putih foto, merah video; segi empat semasa merakam). */
    static final class Shutter extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), core = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float morph; // 0 = bulat, 1 = segi empat kecil (merakam)
        private boolean video;
        private float press = 1;
        private final RectF r = new RectF();

        Shutter(Context c) {
            super(c);
            ring.setStyle(Paint.Style.STROKE);
            ring.setColor(0xFFFFFFFF);
            core.setColor(0xFFFFFFFF);
            setFocusable(true);
        }

        void setVideo(boolean v) { video = v; core.setColor(v ? 0xFFFF3B30 : 0xFFFFFFFF); invalidate(); }

        void setRecording(boolean rec) {
            ValueAnimator a = ValueAnimator.ofFloat(morph, rec ? 1 : 0);
            a.setDuration(220);
            a.addUpdateListener(v -> { morph = (float) v.getAnimatedValue(); invalidate(); });
            a.start();
        }

        void flash() {
            ValueAnimator a = ValueAnimator.ofFloat(0.82f, 1f);
            a.setDuration(180);
            a.addUpdateListener(v -> { press = (float) v.getAnimatedValue(); invalidate(); });
            a.start();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
            float stroke = w * 0.055f;
            ring.setStrokeWidth(stroke);
            c.drawCircle(cx, cy, w / 2 - stroke / 2, ring);
            float full = (w / 2 - stroke - w * 0.05f) * press;
            float half = full + (w * 0.2f - full) * morph;
            float rad = half + (w * 0.05f - half) * morph;
            r.set(cx - half, cy - half, cx + half, cy + half);
            c.drawRoundRect(r, rad, rad, core);
        }
    }

    /** Garis pertiga. */
    static final class Grid extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Grid(Context c) { super(c); p.setColor(0x73FFFFFF); p.setStrokeWidth(Math.max(1, c.getResources().getDisplayMetrics().density)); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            for (int i = 1; i < 3; i++) {
                c.drawLine(w * i / 3, 0, w * i / 3, h, p);
                c.drawLine(0, h * i / 3, w, h * i / 3, p);
            }
        }
    }

    /** Petak fokus kuning, pudar selepas seketika. */
    static final class Focus extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float x = -1, y;
        Focus(Context c) { super(c); p.setStyle(Paint.Style.STROKE); p.setColor(Ui.YELLOW); p.setStrokeWidth(c.getResources().getDisplayMetrics().density * 1.5f); }
        void show(float fx, float fy) {
            x = fx; y = fy;
            setAlpha(1); setScaleX(1); invalidate();
            animate().cancel();
            animate().alpha(0).setStartDelay(1200).setDuration(400).start();
        }
        @Override protected void onDraw(Canvas c) {
            if (x < 0) return;
            float s = getResources().getDisplayMetrics().density * 36;
            c.drawRect(x - s, y - s, x + s, y + s, p);
        }
    }
}
