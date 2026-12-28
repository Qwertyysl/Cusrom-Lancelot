package my.cusrom.assistant.cc;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * Gelangsar gaya iOS: seret naik/turun (atau kiri/kanan bila jubin melebar) untuk ubah nilai.
 * Seretan relatif (nilai tidak melompat ke jari), isi putih, ikon bertukar gelap bila ditutup isi.
 */
final class CcSlider extends View {
    interface Listener { void onValue(float v, boolean done); }

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();
    private final my.cusrom.glass.GlassKit.Rim rim = new my.cusrom.glass.GlassKit.Rim(Glass.dark);
    private final int touchSlop;
    private Drawable icon;
    private float value, startValue, downX, downY;
    private boolean dragging;
    private Listener listener;
    private long lastSend;
    private Runnable longPress;
    private boolean held;
    private final Runnable fireLong = () -> {
        if (dragging || longPress == null) return;
        held = true;   // nilai tidak berubah; lepas jari selepas ini tidak menghantar apa-apa
        animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        longPress.run();
    };

    CcSlider(Context c) {
        super(c);
        touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
        setFocusable(true);
    }

    void setIcon(Drawable d) { icon = d; invalidate(); }
    void setListener(Listener l) { listener = l; }

    /** Tekan lama tanpa melepasi touch slop (bukan seretan). */
    void setLongPress(Runnable r) { longPress = r; }

    void setValue(float v) {
        if (dragging) return;
        value = clamp(v);
        invalidate();
    }

    float value() { return value; }

    private boolean vertical() { return getHeight() >= getWidth(); }

    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }

    @Override protected void onDraw(Canvas cv) {
        track.setColor(Cc.OFF);
        fill.setColor(Cc.ON);
        int w = getWidth(), h = getHeight();
        float rad = Math.min(w, h) / 2f;
        if (getParent() instanceof Tile && getParent().getParent() instanceof CcGrid)
            rad = Math.min(rad, ((CcGrid) getParent().getParent()).cell / 2f);   // sama dengan Tile.radius()
        r.set(0, 0, w, h);
        clip.reset();
        clip.addRoundRect(r, rad, rad, Path.Direction.CW);
        cv.save();
        cv.clipPath(clip);
        cv.drawRect(r, track);
        if (vertical()) cv.drawRect(0, h - h * value, w, h, fill);
        else cv.drawRect(0, 0, w * value, h, fill);
        cv.restore();
        if (Glass.active) rim.draw(cv, 0, 0, w, h, rad);
        if (icon != null) {
            int s = Cc.dp(getContext(), 26);
            int x, y;
            boolean covered;
            if (vertical()) {
                x = (w - s) / 2;
                y = h - s - Cc.dp(getContext(), 20);
                covered = h * value >= h - y - s / 2f;
            } else {
                x = Cc.dp(getContext(), 20);
                y = (h - s) / 2;
                covered = w * value >= x + s / 2f;
            }
            icon.setBounds(x, y, x + s, y + s);
            icon.setTint(covered ? Cc.ON_FG : Cc.FG);
            icon.draw(cv);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // menegak: gelangsar memiliki seretan atas/bawah (leret tutup panel tidak berlaku di sini);
                // mendatar: tuntut sentuhan hanya selepas gerakan jelas ke tepi
                if (vertical()) getParent().requestDisallowInterceptTouchEvent(true);
                downX = e.getX();
                downY = e.getY();
                startValue = value;
                dragging = false;
                held = false;
                if (longPress != null) postDelayed(fireLong, ViewConfiguration.getLongPressTimeout());
                animate().scaleX(1.04f).scaleY(1.04f).setDuration(120).start();
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (held) return true;
                float d = vertical() ? (downY - e.getY()) / getHeight() : (e.getX() - downX) / getWidth();
                if (!dragging && Math.abs(vertical() ? e.getY() - downY : e.getX() - downX) > touchSlop) {
                    if (!vertical() && Math.abs(e.getX() - downX) <= Math.abs(e.getY() - downY)) return true;
                    dragging = true;
                    removeCallbacks(fireLong);
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) {
                    value = clamp(startValue + d);
                    invalidate();
                    long now = System.currentTimeMillis();
                    if (listener != null && now - lastSend > 40) {
                        lastSend = now;
                        listener.onValue(value, false);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(fireLong);
                animate().scaleX(1f).scaleY(1f).setDuration(160).start();
                if (dragging && !held && listener != null) listener.onValue(value, true);
                dragging = false;
                held = false;
                return true;
            default:
                return true;
        }
    }
}
