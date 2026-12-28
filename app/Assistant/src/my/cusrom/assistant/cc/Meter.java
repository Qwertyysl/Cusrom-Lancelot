package my.cusrom.assistant.cc;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;

/** Jubin maklumat langsung: bateri (paras cecair) dan RAM (gelang digunakan / jumlah). */
final class Meter extends Tile {
    private final boolean ram;
    private final Runnable open;
    private Lukis art;
    private TextView t1, t2;

    Meter(Cc cc, String id, int w, int h, Runnable open) {
        super(cc, id, w, h, 1);
        ram = "ram".equals(id);
        this.open = open;
        build();
    }

    @Override String label() { return getContext().getString(ram ? R.string.cc_t_ram : R.string.cc_t_batt); }

    @Override void build() {
        removeAllViews();
        Context c = getContext();
        FrameLayout box = new FrameLayout(c);
        box.setClipToOutline(true);
        art = new Lukis(c);
        box.addView(art, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        boolean wide = w >= 2;
        col.setGravity(wide ? Gravity.CENTER_VERTICAL : Gravity.CENTER);
        t1 = text(c, "", wide ? 17 : 13, Cc.FG, true);
        t2 = wide ? text(c, "", 12, Cc.DIM, false) : null;
        if (!wide) t1.setGravity(Gravity.CENTER);
        col.addView(t1, new LinearLayout.LayoutParams(-1, -2));
        if (wide) col.addView(t2, new LinearLayout.LayoutParams(-1, -2));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, -1);
        if (wide) { p.setMarginStart(dp(62)); p.setMarginEnd(dp(8)); }
        box.addView(col, p);
        box.setClickable(true);
        pressable(box, 1.05f);
        box.setOnClickListener(v -> { if (!cc.panelEditing()) { cc.tapped(this, 1f); cc.safe(open); } });
        addView(box, new FrameLayout.LayoutParams(-1, -1));
        refresh();
    }

    @Override void refresh() {
        if (art == null) return;
        Context c = getContext();
        paint((View) art.getParent(), Cc.OFF, radius());
        String a, b;
        if (ram) {
            ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
            c.getSystemService(ActivityManager.class).getMemoryInfo(m);
            float gb = 1024f * 1024f * 1024f, used = (m.totalMem - m.availMem) / gb, all = m.totalMem / gb;
            a = c.getString(R.string.cc_gb, used);
            b = c.getString(R.string.cc_ram_of, all);
            art.set(used / all, false);
            if (t2 == null) a = Math.round(used / all * 100) + "%";
        } else {
            Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int lv = i == null ? 0 : i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
            int st = i == null ? 0 : i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
            boolean chg = st == BatteryManager.BATTERY_STATUS_CHARGING;
            a = lv + "%";
            b = c.getString(chg ? R.string.cc_charging : R.string.cc_t_batt);
            art.set(lv / 100f, chg);
        }
        t1.setText(a);
        if (t2 != null) t2.setText(b);
        ((View) art.getParent()).setContentDescription(label() + ", " + a + (t2 == null ? "" : ", " + b));
    }

    private final class Lukis extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF r = new RectF();
        private final android.graphics.drawable.Drawable icon;
        private float v, goal;
        private boolean wave;

        Lukis(Context c) {
            super(c);
            icon = c.getDrawable(R.drawable.ic_m_bolt).mutate();
        }

        void set(float to, boolean wave) {
            if (to == goal && wave == this.wave) return;
            goal = to;
            this.wave = wave;
            postInvalidateOnAnimation();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
            boolean moving = Math.abs(goal - v) > 0.002f, wide = Meter.this.w >= 2;
            v = moving ? v + (goal - v) * 0.09f : goal;
            if (ram) {
                float s = wide ? Math.min(h - 24 * d, 46 * d) : Math.min(w, h) - 14 * d, k = (wide ? 6 : 5) * d;
                float cx = wide ? 34 * d : w / 2;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(k);
                p.setStrokeCap(Paint.Cap.ROUND);
                r.set(cx - s / 2 + k / 2, h / 2 - s / 2 + k / 2, cx + s / 2 - k / 2, h / 2 + s / 2 - k / 2);
                p.setColor((Cc.FG & 0x00FFFFFF) | 0x26000000);
                c.drawArc(r, 0, 360, false, p);
                p.setColor(goal > 0.88f ? 0xFFE0483E : Cc.ACCENT);
                c.drawArc(r, -90, 360 * v, false, p);
            } else {
                int green = goal <= 0.2f && !wave ? 0xE0483E : 0x2EA866;
                float t = (SystemClock.uptimeMillis() % 100000L) / 1000f;
                p.setStyle(Paint.Style.FILL);
                for (int i = wave ? 1 : 0; i >= 0; i--) {
                    path.rewind();
                    path.moveTo(0, 0);
                    float x = v > 0.985f ? w + 12 * d : w * v + i * 7 * d, a = wave ? 4 * d : 0;
                    path.lineTo(x, 0);
                    for (float y = 0; y <= h + 6 * d; y += 6 * d)
                        path.lineTo(x + (float) Math.sin(y / d * 0.08f + t * (2 + i) + i * 2) * a, y);
                    path.lineTo(0, h);
                    path.close();
                    p.setColor(green | (i == 0 ? 0x80000000 : 0x40000000));
                    c.drawPath(path, p);
                }
                if (wide) {
                    int s = Math.round(26 * d), l = Math.round(21 * d), q = Math.round((h - s) / 2);
                    icon.setBounds(l, q, l + s, q + s);
                    icon.setTint(Cc.FG);
                    icon.draw(c);
                }
            }
            if (moving) postInvalidateOnAnimation();
            else if (wave && !cc.panelEditing()) postInvalidateDelayed(40);
        }
    }
}
