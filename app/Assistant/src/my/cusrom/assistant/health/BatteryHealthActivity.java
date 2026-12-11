package my.cusrom.assistant.health;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.util.List;
import java.util.Locale;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** Bateri › Kesihatan bateri — kiraan coulomb sebenar + Qmax pengawal MediaTek. */
public class BatteryHealthActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private BatteryManager bm;
    private TextView level, temp, volt, amp, status, liveTv, gaugeTv;
    private final Runnable tick = new Runnable() {
        @Override public void run() { refreshNow(); h.postDelayed(this, 2000); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        bm = getSystemService(BatteryManager.class);
        LinearLayout root = Ui.page(this, getString(R.string.health_title), null);
        Ui.Pal p = Ui.pal(this);

        HealthMeter.Estimate est = HealthMeter.estimate(this);
        int measured = HealthMeter.measuredMah(this);
        int pct = HealthMeter.healthPct(this);
        int errPct = Math.max(1, Math.round(est.errMah * 100f / HealthMeter.DESIGN_MAH));
        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        TextView big = Ui.text(this, pct > 0 ? pct + "%" : getString(R.string.health_learning), pct > 0 ? 56 : 32, p.onPrimaryC, false);
        if (pct > 0) {
            // julat ralat kecil di sebelah nombor besar
            LinearLayout br = new LinearLayout(this);
            br.setGravity(android.view.Gravity.BOTTOM);
            br.addView(big);
            TextView pm = Ui.text(this, "±" + errPct, 20, Ui.alpha(p.onPrimaryC, 0.75f), false);
            pm.setPadding(Ui.dp(this, 6), 0, 0, Ui.dp(this, 12));
            br.addView(pm);
            hero.addView(br);
        } else hero.addView(big);
        hero.addView(Ui.text(this, pct > 0 ? getString(R.string.health_verdict_fmt, getString(verdict(pct)))
                : getString(R.string.health_title), 16, p.onPrimaryC, true));
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(pct > 0 ? pct : Math.min(100, est.span * 100 / HealthMeter.READY_SPAN));
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(p.primary));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.alpha(p.onPrimaryC, 0.15f)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 10));
        blp.topMargin = Ui.dp(this, 16);
        hero.addView(bar, blp);
        TextView desc = Ui.text(this, pct > 0
                ? String.format(Locale.US, getString(R.string.health_desc_fmt),
                    measured, HealthMeter.DESIGN_MAH, est.errMah, est.span, est.count)
                : String.format(Locale.US, getString(R.string.health_desc_learn),
                    Math.min(est.span, HealthMeter.READY_SPAN), HealthMeter.READY_SPAN),
                14, Ui.alpha(p.onPrimaryC, 0.8f), false);
        desc.setPadding(0, Ui.dp(this, 12), 0, 0);
        hero.addView(desc);
        liveTv = Ui.text(this, "", 14, p.onPrimaryC, true);
        liveTv.setPadding(0, Ui.dp(this, 8), 0, 0);
        hero.addView(liveTv);

        // Cas perlahan selepas 80% (kernel CusRom, tampalan 0007); tersorok jika kernel tiada
        if (my.cusrom.assistant.charge.ChargingActivity.slowSupported()) {
            Ui.section(root, getString(R.string.slow_charge_sec));
            LinearLayout sc = Ui.group(root);
            Ui.toggle(sc, R.drawable.ic_m_battery, getString(R.string.slow_charge_title),
                    getString(R.string.slow_charge_sub),
                    my.cusrom.assistant.charge.ChargingActivity.slowOn(this),
                    on -> my.cusrom.assistant.charge.ChargingActivity.setSlow(this, on));
        }

        Ui.section(root, getString(R.string.health_sec_sources));
        LinearLayout g = Ui.group(root);
        Ui.value(g, getString(R.string.health_assistant_meas), measured > 0 ? measured + " mAh" : getString(R.string.health_none_yet));
        gaugeTv = Ui.value(g, getString(R.string.health_qmax), "…");
        Ui.value(g, getString(R.string.health_design), HealthMeter.DESIGN_MAH + " mAh");
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int cycles = bi == null ? -1 : bi.getIntExtra("android.os.extra.CYCLE_COUNT", -1);
        Ui.value(g, getString(R.string.health_cycles), cycles >= 0 ? String.valueOf(cycles) : "-");

        Ui.section(root, getString(R.string.health_sec_now));
        LinearLayout now = Ui.group(root);
        level = Ui.value(now, getString(R.string.health_level), "-");
        amp = Ui.value(now, getString(R.string.health_current), "-");
        volt = Ui.value(now, getString(R.string.health_voltage), "-");
        temp = Ui.value(now, getString(R.string.health_temp), "-");
        status = Ui.value(now, getString(R.string.health_status), "-");

        // ---- tidur: kadar susut semasa skrin mati (>= 30 min). Terkini sahaja; tekan untuk sejarah.
        List<long[]> sl = HealthMeter.sleeps(this);
        if (!sl.isEmpty()) {
            Ui.section(root, getString(R.string.health_sec_sleep));
            LinearLayout sg = Ui.group(root);
            long[] last = sl.get(sl.size() - 1);
            Ui.value(sg, sleepLabel(last), sleepValue(last));
            if (sl.size() > 1) {
                // purata semua sesi terus di bawah terkini (sentiasa kelihatan, bukan dalam sejarah)
                long mins = 0, drop = 0;
                for (long[] r : sl) { mins += r[1]; drop += Math.max(0, r[2] - r[3]); }
                Ui.value(sg, getString(R.string.health_sleep_avg), mins > 0
                        ? String.format(Locale.US, getString(R.string.health_sleep_rate), drop * 60.0 / mins) : "-");
                LinearLayout hist = new LinearLayout(this);
                hist.setOrientation(LinearLayout.VERTICAL);
                hist.setVisibility(android.view.View.GONE);
                for (int i = sl.size() - 2; i >= 0; i--) Ui.value(hist, sleepLabel(sl.get(i)), sleepValue(sl.get(i)));
                Ui.Row more = Ui.nav(sg, 0, getString(R.string.health_sleep_history, sl.size() - 1), null, null);
                more.view.setOnClickListener(v -> {
                    boolean show = hist.getVisibility() != android.view.View.VISIBLE;
                    hist.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
                    more.title.setText(getString(show ? R.string.health_sleep_hide : R.string.health_sleep_history,
                            sl.size() - 1));
                });
                sg.addView(hist);
            }
            Ui.nav(sg, 0, getString(R.string.health_sleep_clear), null, () ->
                    new android.app.AlertDialog.Builder(this)
                            .setMessage(R.string.health_sleep_clear_q)
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.health_sleep_clear, (d, w) -> {
                                HealthMeter.clearSleeps(this);
                                recreate();
                            })
                            .show());
        }
        // ---- pembetulan peratus oleh gauge (bukan kehabisan sebenar)
        List<long[]> co = HealthMeter.corrections(this);
        if (!co.isEmpty()) {
            Ui.section(root, getString(R.string.health_sec_corr));
            LinearLayout cg = Ui.group(root);
            for (int i = co.size() - 1; i >= 0; i--) {
                long[] r = co.get(i);
                Ui.row(cg, 0, String.format(Locale.US, getString(R.string.health_corr_title), r[1], r[2]),
                        String.format(Locale.US, getString(R.string.health_corr_sub),
                                DateFormat.format("d MMM, HH:mm", r[0]).toString(), r[3], r[4]), null);
            }
            Ui.note(root, getString(R.string.health_corr_note));
        }

        List<HealthMeter.Session> ss = HealthMeter.sessions(this);
        if (!ss.isEmpty()) {
            Ui.section(root, getString(R.string.health_sec_history));
            LinearLayout hist = Ui.group(root);
            for (int i = ss.size() - 1; i >= Math.max(0, ss.size() - 20); i--) {
                HealthMeter.Session s = ss.get(i);
                Ui.row(hist, 0, s.cap + " mAh  ·  " + Math.min(100, Math.round(s.cap * 100f / HealthMeter.DESIGN_MAH)) + "%",
                        String.format(Locale.US, getString(R.string.health_hist_sub),
                                DateFormat.format("d MMM, HH:mm", s.t).toString(), s.from, s.to, s.in), null);
            }
            Ui.button(root, getString(R.string.health_reset), Ui.BTN_TEXT, () -> { HealthMeter.reset(this); recreate(); });
        }

        Ui.note(root, getString(R.string.health_method_note));

        new Thread(() -> {
            int[] gq = GaugeInfo.learned();
            runOnUiThread(() -> gaugeTv.setText(gq[0] > 0
                    ? gq[0] + " mAh (" + Math.min(100, Math.round(gq[0] * 100f / HealthMeter.DESIGN_MAH)) + "%)"
                    : getString(R.string.health_no_data)));
        }, "gauge").start();
    }

    private void refreshNow() {
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bi == null) return;
        level.setText(bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) + "%");
        temp.setText(String.format(Locale.US, "%.1f °C", bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f));
        volt.setText(String.format(Locale.US, "%.2f V", bi.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000f));
        int ua = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        boolean plugged = bi.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        amp.setText(ua == Integer.MIN_VALUE ? "-" : (plugged ? "+" : "−") + Math.abs(ua) / 1000 + " mA");
        status.setText(healthName(bi.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)));
        HealthMeter m = HealthMeter.get();
        int[] live = m == null ? null : m.live();
        liveTv.setText(live == null ? "" : String.format(Locale.US,
                getString(R.string.health_live), live[0], live[1], live[2]));
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { h.removeCallbacks(tick); super.onPause(); }

    /** @return R.string penilaian kesihatan. */
    static int verdict(int pct) {
        if (pct >= 90) return R.string.health_v_excellent;
        if (pct >= 80) return R.string.health_v_good;
        if (pct >= 70) return R.string.health_v_fair;
        return R.string.health_v_replace;
    }

    /** @return R.string status kesihatan sistem (TextView.setText(int)). */
    private static int healthName(int h) {
        switch (h) {
            case BatteryManager.BATTERY_HEALTH_GOOD: return R.string.hs_good;
            case BatteryManager.BATTERY_HEALTH_OVERHEAT: return R.string.hs_overheat;
            case BatteryManager.BATTERY_HEALTH_DEAD: return R.string.hs_dead;
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: return R.string.hs_overvolt;
            case BatteryManager.BATTERY_HEALTH_COLD: return R.string.hs_cold;
            default: return R.string.hs_unknown;
        }
    }

    private String sleepLabel(long[] r) {
        return DateFormat.format("d MMM, HH:mm", r[0]) + " · "
                + String.format(Locale.US, getString(R.string.duration_hm_short), r[1] / 60, r[1] % 60);
    }

    private static String sleepValue(long[] r) { return r[2] + "% → " + r[3] + "%"; }
}
