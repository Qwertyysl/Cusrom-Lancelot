package my.cusrom.assistant.update;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.ui.Ui;

/**
 * Butang utama Kemas kini yang berubah bentuk mengikut keadaan: butang biasa (Muat turun / Pasang),
 * bar kemajuan dalam butang (memuat turun, dijeda, memasang) atau jalur bergerak (mengesahkan).
 * Teks dilukis dua kali dengan klip supaya kekal jelas di atas bahagian terisi dan tidak terisi.
 */
public final class ProgressButton extends TextView {
    public static final int NORMAL = 0, PROGRESS = 1, BUSY = 2;
    /** Ikon kecil di hujung kanan semasa PROGRESS: tiada, jeda (dua bar), sambung (segi tiga). */
    public static final int ICON_NONE = 0, ICON_PAUSE = 1, ICON_PLAY = 2;

    private final Ui.Pal p;
    private final GradientDrawable normalBg;
    private int mode = NORMAL, icon = ICON_NONE;
    private float shown, target;     // pecahan 0..1 (dipaparkan, sasaran)
    private ValueAnimator anim;
    private float modeIn = 1f;       // peralihan ke mod kemajuan (0..1)
    private ValueAnimator modeAnim;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();

    private ProgressButton(Context c) {
        super(c);
        p = Ui.pal(c);
        normalBg = new GradientDrawable();
        normalBg.setCornerRadius(Ui.dp(c, 24));
        normalBg.setColor(p.primary);
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(Ui.dp(c, 24));
        mask.setColor(0xFFFFFFFF);
        setBackground(normalBg);
        setForeground(new RippleDrawable(ColorStateList.valueOf(Ui.alpha(p.onPrimary, 0.14f)), null, mask));
        setTextSize(15);
        setTextColor(p.onPrimary);
        setTypeface(Ui.medium());
        setGravity(Gravity.CENTER);
        setSingleLine(true);
        setMinHeight(Ui.dp(c, 48));
        setPadding(Ui.dp(c, 24), 0, Ui.dp(c, 24), 0);
        txt.setTypeface(Ui.medium());
        txt.setTextAlign(Paint.Align.CENTER);
    }

    public static ProgressButton add(LinearLayout parent, String label, Runnable onClick) {
        ProgressButton b = new ProgressButton(parent.getContext());
        b.setText(label);
        b.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(parent.getContext(), 10);
        parent.addView(b, lp);
        return b;
    }

    /** Butang biasa (diisi warna utama). */
    public void normal(CharSequence label) {
        setMode(NORMAL);
        setText(label);
        icon = ICON_NONE;
    }

    /** Bar kemajuan dalam butang. frac 0..1. */
    public void progress(CharSequence label, float frac, int icon) {
        boolean first = mode != PROGRESS;
        setMode(PROGRESS);
        this.icon = icon;
        setText(label);
        frac = Math.max(0f, Math.min(1f, frac));
        if (first) { shown = frac; target = frac; if (anim != null) anim.cancel(); invalidate(); return; }
        if (frac == target) return;
        target = frac;
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(shown, frac);
        anim.setDuration(450);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> { shown = (float) a.getAnimatedValue(); invalidate(); });
        anim.start();
    }

    /** Jalur bergerak (tempoh tidak diketahui, contohnya mengesahkan). */
    public void busy(CharSequence label) {
        setMode(BUSY);
        icon = ICON_NONE;
        setText(label);
        postInvalidateOnAnimation();
    }

    private void setMode(int m) {
        if (mode == m) return;
        boolean wasNormal = mode == NORMAL;
        mode = m;
        setBackground(m == NORMAL ? normalBg : null);
        if (m != NORMAL && wasNormal) {
            // butang "mengecut" ke dalam trek: isian bermula dari lebar penuh ke kemajuan sebenar
            if (modeAnim != null) modeAnim.cancel();
            modeAnim = ValueAnimator.ofFloat(0f, 1f);
            modeAnim.setDuration(380);
            modeAnim.setInterpolator(new DecelerateInterpolator());
            modeAnim.addUpdateListener(a -> { modeIn = (float) a.getAnimatedValue(); invalidate(); });
            modeAnim.start();
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (mode == NORMAL) { super.onDraw(c); return; }
        // TextView satu baris + teks di tengah: susun atur sangat lebar dan paparan ditatal ke tengahnya
        // (getScrollX() besar), View.draw() sudah anjak kanvas. Batalkan anjakan itu, jika tidak bar
        // dan teks dilukis jauh di luar butang (butang kelihatan kosong).
        c.save();
        c.translate(getScrollX(), getScrollY());
        drawProgress(c);
        c.restore();
    }

    private void drawProgress(Canvas c) {
        int w = getWidth(), h = getHeight();
        float rad = h / 2f;
        r.set(0, 0, w, h);
        clip.reset();
        clip.addRoundRect(r, rad, rad, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        fill.setColor(p.secondaryC);
        c.drawRect(r, fill);
        // bahagian terisi
        float x0, x1;
        if (mode == BUSY) {
            long t = android.os.SystemClock.uptimeMillis() % 1400;
            float ph = t / 1400f;
            float seg = w * 0.35f;
            x0 = -seg + (w + seg) * ph;
            x1 = x0 + seg;
            postInvalidateOnAnimation();
        } else {
            x0 = 0;
            x1 = w * (shown + (1f - shown) * (1f - modeIn));
        }
        fill.setColor(p.primary);
        c.drawRect(x0, 0, x1, h, fill);
        c.restore();

        // teks: warna di luar isian, kemudian warna kontras di dalam isian
        txt.setTextSize(getTextSize());
        CharSequence label = getText();
        String s = label == null ? "" : label.toString();
        float iconW = icon == ICON_NONE ? 0 : Ui.dp(getContext(), 22);
        float cx = (w - iconW) / 2f;
        float cy = h / 2f - (txt.descent() + txt.ascent()) / 2f;
        // (Region.Op.UNION tidak dibenarkan sejak API 28: kawasan luar dilukis dua kali)
        drawLayer(c, s, cx, cy, h, p.onSecondaryC, 0, Math.max(0, x0));
        drawLayer(c, s, cx, cy, h, p.onSecondaryC, Math.max(0, x1), w);
        drawLayer(c, s, cx, cy, h, p.onPrimary, x0, x1);
    }

    private void drawLayer(Canvas c, String s, float cx, float cy, int h, int color, float a, float b) {
        if (b <= a) return;
        int w = getWidth();
        c.save();
        c.clipRect(a, 0, b, h);
        txt.setColor(isEnabled() ? color : Ui.alpha(color, 0.75f));
        c.drawText(s, cx, cy, txt);
        if (icon != ICON_NONE) {
            float ix = w - Ui.dp(getContext(), 30), iy = h / 2f, sz = Ui.dp(getContext(), 6);
            if (icon == ICON_PAUSE) {
                float bw = Ui.dp(getContext(), 3);
                c.drawRect(ix - sz * 0.75f, iy - sz, ix - sz * 0.75f + bw, iy + sz, txt);
                c.drawRect(ix + sz * 0.75f - bw, iy - sz, ix + sz * 0.75f, iy + sz, txt);
            } else {
                Path tri = new Path();
                tri.moveTo(ix - sz * 0.7f, iy - sz);
                tri.lineTo(ix + sz, iy);
                tri.lineTo(ix - sz * 0.7f, iy + sz);
                tri.close();
                c.drawPath(tri, txt);
            }
        }
        c.restore();
    }
}
