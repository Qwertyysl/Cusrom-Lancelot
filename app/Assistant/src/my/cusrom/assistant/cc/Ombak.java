package my.cusrom.assistant.cc;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

/** Bar kedudukan media Material 3: beralun semasa bermain, mendatar bila dijeda. */
final class Ombak extends Drawable implements Runnable {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float d;
    private boolean play;
    private float amp;
    private int color = -1;

    Ombak(float density) {
        d = density;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(4 * d);
    }

    void play(boolean on) {
        if (on == play) return;
        play = on;
        unscheduleSelf(this);
        if (on) run(); else { amp = 0; invalidateSelf(); }
    }

    @Override public void run() {
        if (!play) return;
        amp = Math.min(1f, amp + 0.12f);
        invalidateSelf();
        scheduleSelf(this, SystemClock.uptimeMillis() + 33);   // 30 bingkai sesaat mencukupi
    }

    @Override public void setTintList(ColorStateList t) { if (t != null) color = t.getDefaultColor(); invalidateSelf(); }
    @Override protected boolean onLevelChange(int l) { invalidateSelf(); return true; }
    @Override public int getIntrinsicHeight() { return Math.round(18 * d); }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        float y = b.exactCenterY(), l = b.left + 2 * d, r = b.right - 2 * d, x = l + (r - l) * getLevel() / 10000f;
        p.setColor(color);
        float end = x - 7 * d, t = (SystemClock.uptimeMillis() % 100000L) / 1000f, a = 3.2f * d * amp;
        if (end > l) {
            path.rewind();
            for (float q = l; ; q = Math.min(end, q + 3 * d)) {
                float v = y + (float) Math.sin((q - l) / d * 0.19f - t * 4.6f) * a;
                if (q == l) path.moveTo(q, v); else path.lineTo(q, v);
                if (q >= end) break;
            }
            c.drawPath(path, p);
        }
        p.setColor((color & 0x00FFFFFF) | 0x55000000);
        if (x + 7 * d < r) c.drawLine(x + 7 * d, y, r, y, p);
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter f) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
