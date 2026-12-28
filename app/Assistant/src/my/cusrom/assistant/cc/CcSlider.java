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
    private final int touchSlop;
    private Drawable icon;
    private float value, startValue, downX, downY;
    private boolean dragging;
    private Listener listener;
    private long lastSend;
    private Runnable longPress;
    private boolean held, pressed;
    /** Ikon berputar mengikut paras (kecerahan). */
    boolean spin;
    private float over;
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
        fill.setColor(Gaya.fill());
        int w = getWidth(), h = getHeight();
        float rad = Math.min(w, h) / 2f;
        if (getParent() instanceof Tile && getParent().getParent() instanceof CcGrid)
            rad = Math.min(rad, ((CcGrid) getParent().getParent()).cell / 2f);   // sama dengan Tile.radius()
        if (Gaya.cur == Gaya.PIXEL) {
            split(cv, w, h, Math.min(rad, Cc.dp(getContext(), 22)));
            drawIcon(cv, w, h);
            return;
        }
        r.set(0, 0, w, h);
        clip.reset();
        clip.addRoundRect(r, rad, rad, Path.Direction.CW);
        cv.save();
        cv.clipPath(clip);
        cv.drawRect(r, track);
        if (vertical()) cv.drawRect(0, h - h * value, w, h, fill);
        else cv.drawRect(0, 0, w * value, h, fill);
        cv.restore();
        drawIcon(cv, w, h);
    }

    /** Material 3: bahagian terisi, pemegang nipis dan baki, dipisahkan celah. */
    private void split(Canvas cv, int w, int h, float rad) {
        float d = getResources().getDisplayMetrics().density, len = vertical() ? h : w, in = 5 * d;
        float gap = 5 * d, bar = (pressed ? 2.5f : 4) * d, room = gap * 2 + bar, a = (len - room) * value;
        cv.save();
        if (vertical()) {   // lukis sebagai melintang yang diputar: bawah = mula
            cv.translate(0, h);
            cv.rotate(-90);
        }
        float th = vertical() ? w : h;
        if (a > 1) part(cv, 0, a, th, Math.min(rad, a / 2), Math.min(in, a / 2), fill);
        if (len - a - room > 1) part(cv, a + room, len, th, Math.min(in, (len - a - room) / 2), Math.min(rad, (len - a - room) / 2), track);
        r.set(a + gap, 0, a + gap + bar, th);
        cv.drawRoundRect(r, bar / 2, bar / 2, fill);
        cv.restore();
    }

    private void part(Canvas cv, float l, float e, float th, float ra, float rb, Paint p) {
        r.set(l, 0, e, th);
        clip.reset();
        clip.addRoundRect(r, new float[]{ra, ra, rb, rb, rb, rb, ra, ra}, Path.Direction.CW);
        cv.drawPath(clip, p);
    }

    private void drawIcon(Canvas cv, int w, int h) {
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
            icon.setTint(covered ? Gaya.fillFg() : Cc.FG);
            cv.save();
            float k = 0.86f + 0.26f * value;
            cv.scale(k, k, x + s / 2f, y + s / 2f);
            if (spin) cv.rotate(value * 120, x + s / 2f, y + s / 2f);
            icon.draw(cv);
            cv.restore();
        }
    }

    /** Ditarik melepasi hujung: bar menegang seperti getah (iOS dan Kapsul). */
    private void stretch(float o) {
        if (Gaya.cur == Gaya.PIXEL || (o == 0 && over == 0)) return;
        over = o;
        // hujung bergerak paling banyak 18dp (menegak) atau 13dp (melintang), walaupun gelangsar panjang: kekal dalam kad dan skrin
        float len = vertical() ? getHeight() : getWidth(), room = Cc.dp(getContext(), vertical() ? 18 : 13);
        float most = Math.max(0f, Math.min(0.09f, (room - 0.02f * len) / (1.02f * len)));
        float z = Math.min(most, Math.abs(o) * 0.14f), a = 1.04f * (1 + z), b = 1.04f * (1 - z * 0.55f);
        animate().cancel();
        setScaleX(vertical() ? b : a);
        setScaleY(vertical() ? a : b);
        if (vertical()) setTranslationY(-Math.signum(o) * z * getHeight() / 2);
        else setTranslationX(Math.signum(o) * z * getWidth() / 2);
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
                pressed = true;
                over = 0;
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
                    stretch(startValue + d - value);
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
                pressed = false;
                invalidate();
                animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).setDuration(over != 0 ? 420 : 200)
                        .setInterpolator(over != 0 ? Tile.SPRING : Tile.EASE).start();
                if (dragging && !held && listener != null) listener.onValue(value, true);
                dragging = false;
                held = false;
                return true;
            default:
                return true;
        }
    }
}
