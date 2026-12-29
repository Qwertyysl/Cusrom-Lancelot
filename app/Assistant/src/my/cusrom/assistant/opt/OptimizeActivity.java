package my.cusrom.assistant.opt;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** CusRom Optimize: skor kesihatan + kosongkan cache + tutup app latar (manual). */
public class OptimizeActivity extends Activity {
    private Ring ring;
    private TextView ramV, storV, batV, run;
    private View3 bars;
    private Ui.Row cacheRow, bgRow;
    private Switch cacheSw, bgSw;
    private boolean busy;
    private long cache = -1;

    /** Tiga bar kemajuan kecil di bawah nilai RAM/Storan/Bateri. */
    private static final class View3 { android.view.View ram, stor, bat; }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.opt_title), null);
        Ui.Pal p = Ui.pal(this);

        FrameLayout rf = new FrameLayout(this);
        ring = new Ring(this, true);
        rf.addView(ring, new FrameLayout.LayoutParams(Ui.dp(this, 188), Ui.dp(this, 188), Gravity.CENTER));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 212));
        rlp.topMargin = Ui.dp(this, 8);
        root.addView(rf, rlp);

        LinearLayout stats = new LinearLayout(this);
        bars = new View3();
        ramV = stat(stats, getString(R.string.opt_ram), p, 0);
        storV = stat(stats, getString(R.string.opt_storage), p, 1);
        batV = stat(stats, getString(R.string.opt_battery), p, 2);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = Ui.dp(this, 8);
        root.addView(stats, slp);

        Ui.section(root, getString(R.string.opt_clean));
        LinearLayout g = Ui.group(root);
        cacheSw = Ui.toggle(g, R.drawable.ic_m_clean, getString(R.string.opt_cache), getString(R.string.opt_scanning), true, on -> { });
        cacheRow = rowOf(cacheSw);
        bgSw = Ui.toggle(g, R.drawable.ic_m_memory, getString(R.string.opt_bg), "", true, on -> { });
        bgRow = rowOf(bgSw);
        Ui.nav(Ui.group(root), R.drawable.ic_m_speed, getString(R.string.opt_apps), getString(R.string.opt_apps_sub),
                () -> startActivity(new Intent(this, ProcessesActivity.class)));
        // Mampatan app cache: hanya bila kernel & Android menyokongnya (diterbit servis CusRom)
        if ("1".equals(android.provider.Settings.Global.getString(getContentResolver(), "cusrom_compaction_ok"))) {
            boolean on = "1".equals(android.provider.Settings.Global.getString(getContentResolver(), "cusrom_compaction"));
            Ui.toggle(Ui.group(root), R.drawable.ic_m_memory, getString(R.string.mem_compact),
                    getString(R.string.mem_compact_sub), on, v -> {
                        try {
                            android.provider.Settings.Global.putString(getContentResolver(), "cusrom_compaction", v ? "1" : "0");
                        } catch (Exception e) {
                            android.widget.Toast.makeText(this, R.string.mem_compact_fail, android.widget.Toast.LENGTH_SHORT).show();
                        }
                    });
        }

        Ui.section(root, getString(R.string.smooth_section));
        Ui.toggle(Ui.group(root), R.drawable.ic_m_speed, getString(R.string.smooth_title),
                getString(R.string.smooth_sub), Smooth.on(), this::setSmooth);

        run = Ui.button(root, getString(R.string.opt_run), Ui.BTN_FILLED, this::runNow);
        ((LinearLayout.LayoutParams) run.getLayoutParams()).topMargin = Ui.dp(this, 20);
        run.setMinHeight(Ui.dp(this, 56));
    }

    private void setSmooth(boolean on) {
        if (my.cusrom.assistant.pc.PcMode.tabletOn(this)) {
            android.widget.Toast.makeText(this, R.string.smooth_tablet, android.widget.Toast.LENGTH_LONG).show();
            recreate();
            return;
        }
        if (!Smooth.set(this, on)) {
            android.widget.Toast.makeText(this, R.string.mem_compact_fail, android.widget.Toast.LENGTH_SHORT).show();
            recreate();   // suis kembali kepada keadaan sebenar
        }
    }

    /** Baris segmen yang memegang suis (untuk kemas kini subtajuk). */
    private static Ui.Row rowOf(Switch sw) {
        LinearLayout l = (LinearLayout) sw.getParent();
        Ui.Row r = new Ui.Row();
        r.view = l;
        LinearLayout txt = null;
        for (int i = 0; i < l.getChildCount(); i++) if (l.getChildAt(i) instanceof LinearLayout) txt = (LinearLayout) l.getChildAt(i);
        if (txt != null) { r.title = (TextView) txt.getChildAt(0); r.sub = (TextView) txt.getChildAt(1); }
        return r;
    }

    private TextView stat(LinearLayout parent, String label, Ui.Pal p, int idx) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 14));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(p.surface);
        bg.setCornerRadius(Ui.dp(this, 22));
        box.setBackground(bg);
        box.addView(Ui.text(this, label, 13, p.onSurfaceVar, false));
        TextView v = Ui.text(this, "–", 18, p.onSurface, true);
        v.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 8));
        box.addView(v);
        FrameLayout track = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable tg = new android.graphics.drawable.GradientDrawable();
        tg.setColor(p.surfaceHi); tg.setCornerRadius(Ui.dp(this, 3));
        track.setBackground(tg);
        android.view.View fill = new android.view.View(this);
        android.graphics.drawable.GradientDrawable fg = new android.graphics.drawable.GradientDrawable();
        fg.setColor(p.primary); fg.setCornerRadius(Ui.dp(this, 3));
        fill.setBackground(fg);
        track.addView(fill, new FrameLayout.LayoutParams(0, -1));
        box.addView(track, new LinearLayout.LayoutParams(-1, Ui.dp(this, 6)));
        if (idx == 0) bars.ram = fill; else if (idx == 1) bars.stor = fill; else bars.bat = fill;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (idx > 0) lp.leftMargin = Ui.dp(this, 8);
        parent.addView(box, lp);
        return v;
    }

    private static void fill(android.view.View f, float frac) {
        f.post(() -> {
            android.view.View track = (android.view.View) f.getParent();
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) f.getLayoutParams();
            lp.width = Math.round(track.getWidth() * Math.max(0f, Math.min(1f, frac)));
            f.setLayoutParams(lp);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        Optimizer.Snapshot s = Optimizer.quick(this);
        s.cache = cache;
        show(s);
        new Thread(() -> {
            long cb = Optimizer.cacheBytes(this);
            int bg = Optimizer.backgroundApps(this).size();
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                cache = cb;
                Optimizer.Snapshot s2 = Optimizer.quick(this);
                s2.cache = cb;
                show(s2);
                cacheRow.sub.setText(Optimizer.size(cb));
                bgRow.sub.setText(getString(R.string.opt_bg_sub, bg));
            });
        }, "opt-scan").start();
    }

    private void show(Optimizer.Snapshot s) {
        int sc = s.score();
        ring.set(sc, getString(sc >= 90 ? R.string.opt_excellent : sc >= 75 ? R.string.opt_good : sc >= 55 ? R.string.opt_fair : R.string.opt_poor));
        float ramUsed = 1f - s.ramAvail / (float) Math.max(1, s.ramTotal);
        ramV.setText(Math.round(ramUsed * 100) + "%");
        fill(bars.ram, ramUsed);
        float st = 1f - s.storFree / (float) Math.max(1, s.storTotal);
        storV.setText(Optimizer.size(s.storFree));
        fill(bars.stor, st);
        batV.setText(s.battLevel + "% · " + s.tempC + "°");
        fill(bars.bat, s.battLevel / 100f);
    }

    private void runNow() {
        if (busy) return;
        boolean doCache = cacheSw.isChecked(), doBg = bgSw.isChecked();
        if (!doCache && !doBg) return;
        busy = true;
        run.setText(R.string.opt_running);
        new Thread(() -> {
            long freed = 0;
            if (doBg) freed += Optimizer.killBackground(this);
            if (doCache) freed += Optimizer.clearCache(this);
            final long f = freed;
            runOnUiThread(() -> {
                busy = false;
                if (isDestroyed()) return;
                run.setText(getString(R.string.opt_done, Optimizer.size(f)));
                cache = -1;
                refresh();
            });
        }, "opt-run").start();
    }
}
