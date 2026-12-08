package my.cusrom.assistant.opt;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import my.cusrom.assistant.ui.Ui;

/** Cincin skor (0..100) warna tema sistem, nombor di tengah. */
public final class Ring extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG),
            num = new Paint(Paint.ANTI_ALIAS_FLAG), lab = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private int score = -1;
    private String label = "";
    private final boolean big;

    public Ring(Context c, boolean big) {
        super(c);
        this.big = big;
        Ui.Pal p = Ui.pal(c);
        float sw = Ui.dp(c, big ? 14 : 5);
        track.setStyle(Paint.Style.STROKE); track.setStrokeWidth(sw); track.setColor(p.surfaceHi);
        arc.setStyle(Paint.Style.STROKE); arc.setStrokeWidth(sw); arc.setStrokeCap(Paint.Cap.ROUND); arc.setColor(p.primary);
        num.setColor(p.onSurface); num.setTextAlign(Paint.Align.CENTER);
        num.setTypeface(Typeface.create(Typeface.DEFAULT, big ? 400 : 500, false));
        num.setTextSize(Ui.dp(c, big ? 54 : 16));
        lab.setColor(p.onSurfaceVar); lab.setTextAlign(Paint.Align.CENTER); lab.setTextSize(Ui.dp(c, 14));
    }

    public void set(int score, String label) { this.score = score; this.label = label == null ? "" : label; invalidate(); }

    @Override protected void onDraw(Canvas c) {
        float sw = arc.getStrokeWidth(), s = Math.min(getWidth(), getHeight()) - sw;
        float l = (getWidth() - s) / 2f, t = (getHeight() - s) / 2f;
        r.set(l, t, l + s, t + s);
        c.drawArc(r, 0, 360, false, track);
        if (score >= 0) c.drawArc(r, -90, 360f * score / 100f, false, arc);
        String n = score < 0 ? "–" : String.valueOf(score);
        float cy = getHeight() / 2f;
        if (big && !label.isEmpty()) {
            c.drawText(n, getWidth() / 2f, cy + num.getTextSize() * 0.25f, num);
            c.drawText(label, getWidth() / 2f, cy + num.getTextSize() * 0.25f + lab.getTextSize() * 1.6f, lab);
        } else {
            c.drawText(n, getWidth() / 2f, cy - (num.descent() + num.ascent()) / 2f, num);
        }
    }
}
