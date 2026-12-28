package my.cusrom.assistant.torch;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/**
 * Kawalan lampu suluh gaya bar menegak: seret ke atas/bawah untuk kecerahan, ketik ikon untuk
 * hidup/mati, sentuh luar untuk tutup. Dibuka dengan tekan lama jubin Lampu suluh.
 */
public class TorchActivity extends Activity {
    private Torch t;
    private Bar bar;
    private TextView label;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        t = Torch.get(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0x99000000);
        root.setOnClickListener(v -> finish());
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setClickable(true);
        bar = new Bar(this);
        col.addView(bar, new LinearLayout.LayoutParams(Ui.dp(this, 120),
                Math.min(Ui.dp(this, 320), getResources().getDisplayMetrics().heightPixels - Ui.dp(this, 120))));
        label = Ui.text(this, "", 15, 0xFFFFFFFF, true);
        label.setGravity(Gravity.CENTER);
        label.setPadding(Ui.dp(this, 24), Ui.dp(this, 20), Ui.dp(this, 24), 0);
        col.addView(label, new LinearLayout.LayoutParams(Ui.dp(this, 300), -2));
        root.addView(col, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
        refresh();
    }

    private final Runnable upd = this::refresh;

    @Override protected void onResume() { super.onResume(); t.addListener(upd); refresh(); }
    @Override protected void onPause() { t.removeListener(upd); super.onPause(); }

    private void refresh() {
        if (!t.available()) label.setText(R.string.torch_none);
        else if (!t.adjustable()) label.setText(t.isOn() ? R.string.torch_on_only : R.string.torch_off_only);
        else label.setText(t.isOn() ? getString(R.string.torch_level, t.level() * 100 / t.max()) : getString(R.string.torch_off));
        bar.invalidate();
    }

    /** Bar menegak: isian = kecerahan (atau penuh/kosong jika tidak boleh laras). */
    private final class Bar extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                ic = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF r = new RectF();
        private float downY;
        private boolean moved;

        Bar(Context c) {
            super(c);
            bg.setColor(0x40FFFFFF);
            fill.setColor(0xFFFFFFFF);
            ic.setStyle(Paint.Style.STROKE);
            ic.setStrokeWidth(Ui.dp(c, 2.5f));
            ic.setStrokeCap(Paint.Cap.ROUND);
            ic.setStrokeJoin(Paint.Join.ROUND);
            setContentDescription(getString(R.string.torch_title));
        }

        private float frac() {
            if (!t.isOn()) return 0f;
            return t.adjustable() ? t.level() / (float) t.max() : 1f;
        }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            float rad = Ui.dp(getContext(), 40);
            r.set(0, 0, w, h);
            clip.reset();
            clip.addRoundRect(r, rad, rad, Path.Direction.CW);
            cv.save();
            cv.clipPath(clip);
            cv.drawRect(r, bg);
            float top = h * (1f - frac());
            cv.drawRect(0, top, w, h, fill);
            cv.restore();
            // ikon lampu suluh ringkas di bawah bar
            ic.setColor(frac() > 0.18f ? 0xFF1D1B20 : 0xFFFFFFFF);
            float cx = w / 2f, by = h - Ui.dp(getContext(), 34), s = Ui.dp(getContext(), 1);
            Path p = new Path();
            p.moveTo(cx - 9 * s, by - 14 * s); p.lineTo(cx + 9 * s, by - 14 * s);
            p.lineTo(cx + 5 * s, by - 4 * s); p.lineTo(cx + 5 * s, by + 12 * s);
            p.lineTo(cx - 5 * s, by + 12 * s); p.lineTo(cx - 5 * s, by - 4 * s); p.close();
            cv.drawPath(p, ic);
            cv.drawLine(cx, by + 1 * s, cx, by + 5 * s, ic);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downY = e.getY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(e.getY() - downY) > Ui.dp(getContext(), 8)) moved = true;
                    if (moved) apply(e.getY());
                    return true;
                case MotionEvent.ACTION_UP:
                    if (moved) apply(e.getY());
                    else t.toggle();   // ketik = hidup/mati pada tahap terakhir
                    performClick();
                    return true;
            }
            return super.onTouchEvent(e);
        }

        @Override public boolean performClick() { return super.performClick(); }

        private void apply(float y) {
            float f = Math.max(0f, Math.min(1f, 1f - y / getHeight()));
            if (!t.adjustable()) { t.set(f > 0.5f, 1); return; }
            int lvl = Math.round(f * t.max());
            if (lvl <= 0) t.set(false, t.level());
            else if (!t.isOn() || lvl != t.level()) t.set(true, lvl);
            invalidate();
        }
    }
}
