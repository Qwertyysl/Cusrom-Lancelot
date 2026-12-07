package my.cusrom.assistant.sound;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import my.cusrom.assistant.ui.Ui;

/** Graf lengkung EQ akhir (sama seperti yang dihantar ke DynamicsProcessing). Garis tengah = 0 dB. */
public class EqGraph extends View {
    private float[] eq = new float[SoundEngine.FREQ.length];
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            grid = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final float RANGE = 15f;

    public EqGraph(Context c, int lineColor, int gridColor) {
        super(c);
        float d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(3 * d);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(lineColor);
        fill.setColor(Ui.alpha(lineColor, 0.18f));
        grid.setColor(gridColor);
        grid.setStrokeWidth(d);
        label.setColor(gridColor);
        label.setTextSize(10 * getResources().getDisplayMetrics().scaledDensity);
        label.setTextAlign(Paint.Align.CENTER);
    }

    public void set(float[] v) { eq = v.clone(); invalidate(); }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), lh = label.getTextSize() * 1.6f, gh = h - lh;
        float mid = gh / 2f;
        c.drawLine(0, mid, w, mid, grid);
        int n = eq.length;
        float step = w / n;
        Path p = new Path(), f = new Path();
        for (int i = 0; i < n; i++) {
            float x = step * (i + 0.5f), y = mid - eq[i] / RANGE * (gh / 2f - 4);
            if (i == 0) { p.moveTo(x, y); f.moveTo(x, mid); f.lineTo(x, y); }
            else { p.lineTo(x, y); f.lineTo(x, y); }
            c.drawText(SoundEngine.FREQ_LABEL[i], x, h - lh * 0.25f, label);
        }
        f.lineTo(step * (n - 0.5f), mid);
        f.close();
        c.drawPath(f, fill);
        c.drawPath(p, line);
    }
}
