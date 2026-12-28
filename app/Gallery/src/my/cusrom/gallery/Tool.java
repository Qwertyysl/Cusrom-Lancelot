package my.cusrom.gallery;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;
import my.cusrom.glass.GlassKit;

/** Rangka editor: bar atas, kanvas dan panel alat; panel di bawah (potret) atau di kanan (landskap). */
abstract class Tool extends Activity {
    protected U u;
    protected final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private LinearLayout main, side;
    protected LinearLayout top;
    protected FrameLayout stage, panel;
    protected LinearLayout tabs;
    private FrameLayout busy;
    private TextView busyText;
    private ProgressBar busyBar;
    private boolean wide;

    /** Ada perubahan yang belum disimpan. */
    protected abstract boolean dirty();
    protected abstract void fillTop();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        u = new U(this, true);
        U.edge(this, false);
        if (!GlassKit.page(this, 0xFF121214, true)) getWindow().setBackgroundDrawable(new ColorDrawable(0xFF0E0E10));
        root = new FrameLayout(this);
        top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        stage = new FrameLayout(this);
        panel = new FrameLayout(this);
        tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER);
        tabs.setPadding(u.dp(6), u.dp(4), u.dp(6), u.dp(4));
        tabs.setBackground(u.pane(u.card, u.dp(28)));
        busy = new FrameLayout(this);
        busy.setBackgroundColor(0xB0000000);
        busy.setClickable(true);
        busy.setVisibility(View.GONE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        busyBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        busyBar.setProgressTintList(android.content.res.ColorStateList.valueOf(u.accent));
        busyBar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(u.accent));
        busyText = u.label("", 16, 0xFFFFFFFF, false);
        busyText.setGravity(Gravity.CENTER);
        busyText.setPadding(0, 0, 0, u.dp(14));
        box.addView(busyText);
        box.addView(busyBar, new LinearLayout.LayoutParams(u.dp(200), u.dp(12)));
        busy.addView(box, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        arrange();
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, i) -> { android.graphics.Insets k = U.bars(i); main.setPadding(k.left, k.top, k.right, k.bottom + u.dp(8)); return i; });
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::leave);
    }

    private static void detach(View v) { if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v); }

    private void arrange() {
        wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        for (View v : new View[] {top, stage, panel, tabs, busy}) detach(v);
        root.removeAllViews();
        main = new LinearLayout(this);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.gravity = Gravity.CENTER_HORIZONTAL;
        tl.topMargin = u.dp(8);
        if (wide) {
            side = new LinearLayout(this);
            side.setOrientation(LinearLayout.VERTICAL);
            side.addView(top, new LinearLayout.LayoutParams(-1, u.dp(56)));
            FrameLayout mid = new FrameLayout(this);
            mid.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
            side.addView(mid, new LinearLayout.LayoutParams(-1, 0, 1));
            side.addView(tabs, tl);
            main.addView(stage, new LinearLayout.LayoutParams(0, -1, 1));
            main.addView(side, new LinearLayout.LayoutParams(Math.min(u.dp(360), getResources().getDisplayMetrics().widthPixels / 2), -1));
        } else {
            main.setOrientation(LinearLayout.VERTICAL);
            main.addView(top, new LinearLayout.LayoutParams(-1, u.dp(56)));
            main.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
            main.addView(panel, new LinearLayout.LayoutParams(-1, -2));
            main.addView(tabs, tl);
        }
        root.addView(main);
        root.addView(busy, new FrameLayout.LayoutParams(-1, -1));
        root.requestApplyInsets();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (wide != (c.orientation == Configuration.ORIENTATION_LANDSCAPE)) arrange();
    }

    protected void leave() {
        if (busy.getVisibility() == View.VISIBLE) { cancel(); return; }
        if (!dirty()) { finish(); return; }
        u.ask(getString(R.string.discard_q), getString(R.string.discard_sub), R.string.discard, this::finish);
    }

    /** Kembali ditekan semasa kerja berjalan. */
    protected void cancel() { }

    /** p < 0 = tanpa peratus; s = 0 menutup. */
    protected void busy(int s, float p) {
        busy.setVisibility(s == 0 ? View.GONE : View.VISIBLE);
        if (s == 0) return;
        busyText.setText(getString(s) + (p >= 0 ? "  " + Math.round(p * 100) + "%" : ""));
        busyBar.setIndeterminate(p < 0);
        busyBar.setMax(1000);
        if (p >= 0) busyBar.setProgress(Math.round(p * 1000));
    }

    protected LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(u.dp(12), u.dp(8), u.dp(12), u.dp(4));
        return l;
    }

    /** Baris yang boleh ditatal ke sisi. */
    protected LinearLayout strip(LinearLayout into) {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.setFillViewport(true);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER);
        h.addView(r);
        into.addView(h, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    protected static LinearLayout.LayoutParams gap(Tool t) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, t.u.dp(40));
        p.setMargins(t.u.dp(4), t.u.dp(4), t.u.dp(4), t.u.dp(4));
        return p;
    }

    protected interface Value { void set(float v, boolean end); }

    /** Peluncur lo..hi dengan nilai dalam peratus (atau darjah); sifar mudah dijumpai. */
    protected View slider(int name, float lo, float hi, float v, String unit, Value to) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(u.dp(6), u.dp(4), u.dp(6), u.dp(4));
        SeekBar s = new SeekBar(this);
        s.setMax(1000);
        s.setProgressTintList(android.content.res.ColorStateList.valueOf(u.accent));
        s.setThumbTintList(android.content.res.ColorStateList.valueOf(u.accent));
        s.setContentDescription(getString(name));
        TextView t = u.label("", 13, u.text, false);
        t.setGravity(Gravity.END);
        t.setMinWidth(u.dp(48));
        final boolean deg = "°".equals(unit);
        final java.util.function.Consumer<Float> show = x -> t.setText(deg ? String.format(java.util.Locale.ROOT, "%.1f°", x) : Math.round(x * 100) + unit);
        s.setProgress(Math.round((v - lo) / (hi - lo) * 1000));
        show.accept(v);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private float at(int p) {
                float x = lo + (hi - lo) * p / 1000;
                return lo < 0 && Math.abs(x) < (hi - lo) * 0.015f ? 0 : x;
            }
            @Override public void onProgressChanged(SeekBar b, int p, boolean user) { if (user) { show.accept(at(p)); to.set(at(p), false); } }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { to.set(at(b.getProgress()), true); }
        });
        r.addView(s, new LinearLayout.LayoutParams(0, u.dp(40), 1));
        r.addView(t);
        return r;
    }

    protected TextView save(View.OnClickListener l) {
        TextView t = u.pill(getString(R.string.save), true, l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, u.dp(40));
        p.setMarginEnd(u.dp(12));
        p.setMarginStart(u.dp(8));
        t.setLayoutParams(p);
        return t;
    }

    protected View space() { View v = new View(this); v.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1)); return v; }
}
