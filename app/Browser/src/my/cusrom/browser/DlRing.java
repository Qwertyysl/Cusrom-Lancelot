package my.cusrom.browser;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Cincin kemajuan muat turun di sekeliling butang Menu dalam bar. Kemajuan gabungan semua
 * muat turun aktif; saiz tidak diketahui = lengkok berpusing. Tersorok bila tiada yang aktif.
 */
final class DlRing extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private float frac = -1;     // -1 = tidak tentu
    private float shown;         // 0..1 untuk animasi muncul/hilang
    private boolean want;
    private long t0 = System.currentTimeMillis();
    private static final int TRACK_ALPHA = 70;

    DlRing(Context c, int color, int trackColor) {
        super(c);
        float w = Pal.dp(c, 2.5f);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(w);
        track.setColor(trackColor);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeWidth(w);
        arc.setStrokeCap(Paint.Cap.ROUND);
        arc.setColor(color);
        setClickable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Kemas kini dari senarai muat turun. */
    void update() {
        long done = 0, total = 0;
        boolean any = false, unknown = false;
        for (DlService.Item it : DlService.snapshot()) {
            if (!it.active()) continue;
            any = true;
            if (it.total > 0) { done += it.done; total += it.total; } else unknown = true;
        }
        want = any;
        frac = !any ? frac : (unknown || total <= 0) ? -1 : Math.min(1f, done / (float) total);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float target = want ? 1 : 0;
        if (shown != target) {
            shown += (target - shown) * 0.18f;
            if (Math.abs(target - shown) < 0.02f) shown = target;
        }
        if (shown <= 0) return;
        float s = Math.min(getWidth(), getHeight()), pad = Pal.dp(getContext(), 7);
        float rad = (s / 2 - pad) * (0.85f + 0.15f * shown);
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        r.set(cx - rad, cy - rad, cx + rad, cy + rad);
        int a = (int) (255 * shown);
        track.setAlpha((int) (TRACK_ALPHA * shown));
        c.drawOval(r, track);
        arc.setAlpha(a);
        if (frac < 0) {
            float t = (System.currentTimeMillis() - t0) % 1100 / 1100f;
            c.drawArc(r, t * 360 - 90, 90, false, arc);
        } else {
            c.drawArc(r, -90, Math.max(6, frac * 360), false, arc);
        }
        if (frac < 0 || shown != target) postInvalidateOnAnimation();
    }
}
