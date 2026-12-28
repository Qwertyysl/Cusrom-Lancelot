package my.cusrom.assistant.torch;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Lampu suluh dengan pancaran yang mengembang ke atas: seret ke atas = lebih terang, dan pancaran menjadi lebih
 * panjang serta lebih lebar. Ketik = hidup/mati. LED telefon ini satu sahaja, jadi bentuk pancaran ialah paparan kecerahan.
 */
public final class Pancar extends View {
    public interface Dengar { void nilai(float v, boolean tamat); void ketik(); }

    private static final int CAHAYA = 0xFFFFD27A, PANGKAL = 0xFFFFF3D6;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), badan = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final float d;
    private final int slop;
    private final int alas, lampu;
    private Shader cahaya;
    private int tahap = 1, lepas = -1;
    private float v, mula, downX, downY;
    private boolean tarik;
    private ValueAnimator gerak;
    private Dengar dengar;

    /** @param alas warna laluan yang belum terisi; @param lampu warna badan lampu */
    public Pancar(Context c, int alas, int lampu) {
        super(c);
        this.alas = alas;
        this.lampu = lampu;
        d = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        p.setPathEffect(new CornerPathEffect(16 * d));
        setFocusable(true);
        setClickable(true);
    }

    public void dengar(Dengar l) { dengar = l; }
    public void tahap(int n) { tahap = Math.max(1, n); invalidate(); }

    /** Nilai daripada luar (butang, jubin): bergerak ke sana kecuali jari sedang menarik. */
    public void nilai(float ke, boolean animasi) {
        if (tarik) return;
        ke = Math.max(0, Math.min(1, ke));
        if (gerak != null) gerak.cancel();
        if (!animasi || !isAttachedToWindow()) { v = ke; invalidate(); return; }
        if (Math.abs(ke - v) < 0.001f) return;
        gerak = ValueAnimator.ofFloat(v, ke);
        gerak.setDuration(360);
        gerak.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0.9f, 0.25f, 1f));
        gerak.addUpdateListener(a -> { v = (float) a.getAnimatedValue(); invalidate(); });
        gerak.start();
    }

    /** Pancaran dengan panjang dan kembang mengikut n (0..1); tepi atas melengkung. */
    private void kon(float n) {
        float cx = getWidth() / 2f, y0 = getHeight() - 74 * d, a = 15 * d, penuh = y0 - 4 * d;
        float panjang = penuh * (0.14f + 0.86f * n), b = a + (getWidth() / 2f - a) * (panjang / penuh) * (0.62f + 0.38f * n);
        float y1 = y0 - panjang, l = b * 0.34f;
        path.rewind();
        path.moveTo(cx - a, y0);
        path.lineTo(cx - b, y1 + l);
        path.quadTo(cx, y1 - l * 0.55f, cx + b, y1 + l);
        path.lineTo(cx + a, y0);
        path.close();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        cahaya = new LinearGradient(0, h - 74 * d, 0, 0, PANGKAL, CAHAYA, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas cv) {
        kon(1);
        p.setShader(null);
        p.setColor(alas);
        cv.drawPath(path, p);
        if (v > 0.004f) {
            kon(v);
            p.setShader(cahaya);
            p.setAlpha(Math.round(255 * Math.min(1, 0.55f + v * 0.45f)));
            cv.drawPath(path, p);
            p.setAlpha(255);
        }
        // badan lampu: kepala lebar, pemegang, suis
        float cx = getWidth() / 2f, y = getHeight() - 68 * d;
        badan.setColor(lampu);
        r.set(cx - 19 * d, y, cx + 19 * d, y + 15 * d);
        cv.drawRoundRect(r, 5 * d, 5 * d, badan);
        path.rewind();
        path.moveTo(cx - 17 * d, y + 18 * d); path.lineTo(cx + 17 * d, y + 18 * d);
        path.lineTo(cx + 11 * d, y + 28 * d); path.lineTo(cx - 11 * d, y + 28 * d);
        path.close();
        cv.drawPath(path, badan);
        r.set(cx - 11 * d, y + 26 * d, cx + 11 * d, y + 66 * d);
        cv.drawRoundRect(r, 5 * d, 5 * d, badan);
        badan.setColor(v > 0.004f ? CAHAYA : alas | 0xFF000000);
        cv.drawCircle(cx, y + 42 * d, 4 * d, badan);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                if (gerak != null) gerak.cancel();
                downX = e.getX(); downY = e.getY();
                mula = v; tarik = false;
                lepas = Math.round(v * tahap);
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!tarik && Math.hypot(e.getX() - downX, e.getY() - downY) > slop) { tarik = true; downY += Math.max(-slop, Math.min(slop, e.getY() - downY)); }
                if (!tarik) return true;
                v = Math.max(0, Math.min(1, mula + (downY - e.getY()) / (getHeight() - 78 * d)));
                invalidate();
                int n = Math.round(v * tahap);
                if (n != lepas) {
                    lepas = n;
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (dengar != null) dengar.nilai(v, false);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                if (!tarik) { performClick(); return true; }
                // terus ke bawah
            case MotionEvent.ACTION_CANCEL:
                if (tarik) {
                    tarik = false;
                    if (dengar != null) dengar.nilai(v, true);
                    nilai(Math.round(v * tahap) / (float) tahap, true);
                }
                return true;
            default: return true;
        }
    }

    @Override public boolean performClick() {
        super.performClick();
        if (dengar != null) dengar.ketik();
        return true;
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo i) {
        super.onInitializeAccessibilityNodeInfo(i);
        i.setClassName(android.widget.SeekBar.class.getName());
        i.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0, 100, v * 100));
        i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
    }
    @Override public boolean performAccessibilityAction(int a, Bundle b) {
        int k = a == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? 1 : a == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ? -1 : 0;
        if (k == 0) return super.performAccessibilityAction(a, b);
        float n = Math.max(0, Math.min(1, Math.round(v * tahap + k) / (float) tahap));
        if (dengar != null) dengar.nilai(n, true);
        nilai(n, true);
        return true;
    }
}
