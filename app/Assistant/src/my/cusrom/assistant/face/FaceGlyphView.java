package my.cusrom.assistant.face;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

/**
 * Ikon skrin kunci gaya Face ID, dilukis sendiri (tiada emoji / imej):
 *  LOCK  = mangga tertutup
 *  SCAN  = muka dalam bulatan, lengkok bercahaya berputar di sekeliling bulatan
 *  OPEN  = mangga terbuka (rantai terangkat & condong), "pop" kecil
 *  FAIL  = muka bergegar kiri-kanan, kemudian kembali ke mangga tertutup
 * Peralihan: pudar silang + skala (250 ms).
 */
public class FaceGlyphView extends View {
    public static final int LOCK = 0, SCAN = 1, OPEN = 2, FAIL = 3;

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float d;
    private int state = LOCK, prev = LOCK;
    private float mix = 1f, spin, shake;
    private ValueAnimator mixAnim, spinAnim, shakeAnim;

    public FaceGlyphView(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeWidth(1.8f * d);
        stroke.setColor(0xFFFFFFFF);
        fill.setColor(0xFFFFFFFF);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        glow.setStrokeWidth(2.2f * d);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        int g = 0xFF3DD6C4;
        try { g = c.getColor(android.R.color.system_accent1_200); } catch (Exception ignored) { }
        accent = g;
    }

    /** Warna aksen tema sistem (Monet) untuk lengkung imbasan. */
    private final int accent;

    public int state() { return state; }

    public void set(int s) {
        if (s == state) return;
        prev = state;
        state = s;
        if (mixAnim != null) mixAnim.cancel();
        mixAnim = ValueAnimator.ofFloat(0f, 1f).setDuration(250);
        mixAnim.setInterpolator(new DecelerateInterpolator());
        mixAnim.addUpdateListener(a -> { mix = (float) a.getAnimatedValue(); invalidate(); });
        mixAnim.start();
        if (s == SCAN) startSpin(); else stopSpin();
        if (s == FAIL) startShake();
    }

    private void startSpin() {
        if (spinAnim != null) return;
        spinAnim = ValueAnimator.ofFloat(0f, 360f).setDuration(1100);
        spinAnim.setRepeatCount(ValueAnimator.INFINITE);
        spinAnim.setInterpolator(new LinearInterpolator());
        spinAnim.addUpdateListener(a -> { spin = (float) a.getAnimatedValue(); invalidate(); });
        spinAnim.start();
    }

    private void stopSpin() {
        if (spinAnim != null) { spinAnim.cancel(); spinAnim = null; }
    }

    private void startShake() {
        if (shakeAnim != null) shakeAnim.cancel();
        shakeAnim = ValueAnimator.ofFloat(0f, 1f).setDuration(420);
        shakeAnim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            shake = (float) (Math.sin(t * Math.PI * 6) * (1 - t) * 4 * d);
            invalidate();
        });
        shakeAnim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopSpin();
        if (mixAnim != null) mixAnim.cancel();
        if (shakeAnim != null) shakeAnim.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, s = Math.min(getWidth(), getHeight()) / 2f - 6 * d;   // 6 dp: ruang gegaran (4 dp) + garis
        if (mix < 1f) draw(c, prev, cx, cy, s, 1f - mix, 1f - 0.15f * mix);
        draw(c, state, cx, cy, s, mix, 0.85f + 0.15f * mix + (state == OPEN ? popScale() : 0f));
    }

    private float popScale() { return (float) Math.sin(mix * Math.PI) * 0.08f; }

    private void draw(Canvas c, int st, float cx, float cy, float s, float alpha, float scale) {
        if (alpha <= 0.01f) return;
        int a = Math.round(alpha * 255);
        stroke.setAlpha(a);
        fill.setAlpha(a);
        c.save();
        c.translate(cx + (st == FAIL ? shake : 0f), cy);
        c.scale(scale, scale);
        switch (st) {
            case SCAN: case FAIL: face(c, s, a, st == FAIL); break;
            case OPEN: lock(c, s * 0.62f, true); break;
            default: lock(c, s * 0.62f, false);
        }
        c.restore();
    }

    /** Muka dalam bulatan: mata, hidung "L", senyum; lengkok putar semasa imbas. */
    private void face(Canvas c, float s, int a, boolean fail) {
        r.set(-s, -s, s, s);
        stroke.setColor(fail ? 0xFFFF6B5B : 0xFFFFFFFF);
        stroke.setAlpha(fail ? a : Math.round(a * 0.45f));
        c.drawOval(r, stroke);
        if (!fail) {
            glow.setColor(accent);
            glow.setAlpha(a);
            c.drawArc(r, spin - 90, 70, false, glow);
            stroke.setAlpha(a);
        }
        float e = s * 0.30f;
        c.drawLine(-e, -s * 0.30f, -e, -s * 0.12f, stroke);   // mata kiri
        c.drawLine(e, -s * 0.30f, e, -s * 0.12f, stroke);     // mata kanan
        c.drawLine(0, -s * 0.22f, 0, s * 0.08f, stroke);       // hidung
        c.drawLine(0, s * 0.08f, -s * 0.09f, s * 0.08f, stroke);
        r.set(-s * 0.42f, -s * 0.02f, s * 0.42f, s * 0.50f);   // senyum
        c.drawArc(r, 30, 120, false, stroke);
        stroke.setColor(0xFFFFFFFF);
    }

    /** Mangga: badan bulat-segi + rantai; terbuka = rantai terangkat & condong ke kanan. */
    private void lock(Canvas c, float s, boolean open) {
        float bw = s * 1.5f, bh = s * 1.15f, top = -s * 0.15f;
        r.set(-bw / 2, top, bw / 2, top + bh);
        c.drawRoundRect(r, s * 0.22f, s * 0.22f, fill);
        float sw = s * 0.95f, lift = open ? s * 0.42f : 0f;
        c.save();
        if (open) c.rotate(18, sw / 2, top);
        r.set(-sw / 2, top - s * 0.95f - lift, sw / 2, top + s * 0.40f - lift);
        stroke.setStrokeWidth(s * 0.22f);
        c.drawArc(r, 180, 180, false, stroke);
        float legTop = top - s * 0.275f - lift, legBot = top + (open ? -lift + s * 0.05f : s * 0.1f);
        c.drawLine(-sw / 2, legTop, -sw / 2, legBot, stroke);
        c.drawLine(sw / 2, legTop, sw / 2, top + s * 0.1f - (open ? lift : 0), stroke);
        c.restore();
        stroke.setStrokeWidth(1.8f * d);
    }
}
