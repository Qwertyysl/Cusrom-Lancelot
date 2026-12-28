package my.cusrom.assistant.cc;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * Latar jubin suis. Peralihan mati ke hidup ikut gaya: iOS mengembang dari tengah, Pixel berubah bentuk
 * dari bujur ke segi bucu bulat, Kapsul merebak dari titik sentuhan dengan cahaya.
 */
final class Isi extends Drawable {
    interface Step { void at(float p); }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), g = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();
    private final int look = Gaya.cur;
    private int off, on;
    private float radOff, radOn, v, goal, x = -1, y = -1, glow, gx, gy;
    private ValueAnimator anim, light;

    void colors(int off, int on, float radOff, float radOn) {
        this.off = off;
        this.on = on;
        this.radOff = radOff;
        this.radOn = radOn;
        invalidateSelf();
    }

    /** Titik sentuhan terakhir (negatif = tengah). */
    void origin(float x, float y) { this.x = x; this.y = y; }

    void set(boolean on, boolean animate, Step step) {
        float to = on ? 1f : 0f;
        if (goal == to && anim != null && anim.isRunning()) return;   // segar semula tidak memotong animasi
        goal = to;
        if (anim != null) anim.cancel();
        if (!animate || v == to) {
            v = to;
            step.at(to);
            invalidateSelf();
            return;
        }
        anim = ValueAnimator.ofFloat(v, to);
        anim.setDuration(look == Gaya.KAPSUL ? 460 : on ? 440 : 280);
        anim.setInterpolator(look != Gaya.KAPSUL && on ? Tile.POP : Tile.EASE);
        anim.addUpdateListener(a -> {
            v = (float) a.getAnimatedValue();
            step.at(Math.max(0f, Math.min(1f, v)));
            invalidateSelf();
        });
        anim.start();
    }

    /** Cahaya lembut merebak dari jari (gaya Kapsul). */
    void light(float x, float y) {
        if (light != null) light.cancel();
        gx = x;
        gy = y;
        light = ValueAnimator.ofFloat(0f, 1f);
        light.setDuration(620);
        light.addUpdateListener(a -> { glow = (float) a.getAnimatedValue(); invalidateSelf(); });
        light.start();
    }

    private static int mix(int a, int b, float t) {
        int o = 0;
        for (int s = 0; s < 32; s += 8) {
            int m = (a >>> s) & 255, n = (b >>> s) & 255;
            o |= Math.round(m + (n - m) * t) << s;
        }
        return o;
    }

    @Override public void draw(Canvas c) {
        r.set(getBounds());
        if (r.isEmpty()) return;
        float t = Math.max(0f, Math.min(1f, v)), rad = radOff;
        if (look == Gaya.PIXEL) {
            rad = Math.max(0, radOff + (radOn - radOff) * v);
            p.setColor(mix(off, on, t));
            c.drawRoundRect(r, rad, rad, p);
        } else if (look == Gaya.KAPSUL) {
            p.setColor(t >= 1f ? on : off);
            c.drawRoundRect(r, rad, rad, p);
            if (t > 0f && t < 1f) {
                float cx = r.left + (x < 0 ? r.width() / 2 : x), cy = r.top + (y < 0 ? r.height() / 2 : y);
                float dx = Math.max(cx - r.left, r.right - cx), dy = Math.max(cy - r.top, r.bottom - cy);
                cut(c, rad);
                p.setColor(on);
                c.drawCircle(cx, cy, (float) Math.sqrt(dx * dx + dy * dy) * t, p);
                c.restore();
            }
        } else {
            p.setColor(t >= 1f && v <= 1f ? on : off);
            c.drawRoundRect(r, rad, rad, p);
            if (v > 0f && (t < 1f || v > 1f)) {
                float s = Math.min(1f, 0.3f + 0.7f * v), ix = r.width() * (1 - s) / 2, iy = r.height() * (1 - s) / 2;
                r.inset(ix, iy);
                float k = Math.min(rad, Math.min(r.width(), r.height()) / 2);
                p.setColor((on & 0x00FFFFFF) | Math.round(255 * Math.min(1f, t * 1.6f)) << 24);
                c.drawRoundRect(r, k, k, p);
                r.set(getBounds());
            }
        }
        if (glow > 0f && glow < 1f) {
            float q = Math.max(1f, Math.max(r.width(), r.height()) * (0.35f + glow));
            int a = Math.round(110 * (1 - glow) * Math.min(1f, glow * 6)) << 24;
            g.setShader(new RadialGradient(gx, gy, q, 0x00FFFFFF | a, 0x00FFFFFF, Shader.TileMode.CLAMP));
            cut(c, rad);
            c.drawRect(r, g);
            c.restore();
        }
    }

    private void cut(Canvas c, float rad) {
        clip.reset();
        clip.addRoundRect(r, rad, rad, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter f) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
