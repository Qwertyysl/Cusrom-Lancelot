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
        LinearLayout root = Ui.page(this, "Kesihatan bateri", null);
        Ui.Pal p = Ui.pal(this);

        int measured = HealthMeter.measuredMah(this);
        int pct = HealthMeter.healthPct(this);
        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        TextView big = Ui.text(this, pct > 0 ? pct + "%" : "Sedang belajar", pct > 0 ? 56 : 32, p.onPrimaryC, false);
        hero.addView(big);
        hero.addView(Ui.text(this, pct > 0 ? "Kesihatan · " + verdict(pct) : "Kesihatan bateri", 16, p.onPrimaryC, true));
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(Math.max(pct, 0));
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(p.primary));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.alpha(p.onPrimaryC, 0.15f)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 10));
        blp.topMargin = Ui.dp(this, 16);
        hero.addView(bar, blp);
        int n = HealthMeter.sessions(this).size();
        TextView desc = Ui.text(this, pct > 0
                ? String.format(Locale.US, "Kapasiti sebenar ≈ %d mAh daripada %d mAh (median %d sesi cas).",
                    measured, HealthMeter.DESIGN_MAH, Math.min(n, 5))
                : "Cas sekali dari bawah 70% hingga 90% atau lebih (contoh 30% → 90%) tanpa cabut. "
                    + "Assistant akan mengira cas yang benar-benar masuk ke bateri.",
                14, Ui.alpha(p.onPrimaryC, 0.8f), false);
        desc.setPadding(0, Ui.dp(this, 12), 0, 0);
        hero.addView(desc);
        liveTv = Ui.text(this, "", 14, p.onPrimaryC, true);
        liveTv.setPadding(0, Ui.dp(this, 8), 0, 0);
        hero.addView(liveTv);

        Ui.section(root, "Sumber ukuran");
        LinearLayout g = Ui.group(root);
        Ui.value(g, "Ukuran Assistant (kiraan coulomb)", measured > 0 ? measured + " mAh" : "Belum ada");
        gaugeTv = Ui.value(g, "Qmax pengawal MediaTek", "…");
        Ui.value(g, "Kapasiti asal", HealthMeter.DESIGN_MAH + " mAh");
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int cycles = bi == null ? -1 : bi.getIntExtra("android.os.extra.CYCLE_COUNT", -1);
        Ui.value(g, "Kitaran cas", cycles >= 0 ? String.valueOf(cycles) : "-");

        Ui.section(root, "Sekarang");
        LinearLayout now = Ui.group(root);
        level = Ui.value(now, "Paras", "-");
        amp = Ui.value(now, "Arus", "-");
        volt = Ui.value(now, "Voltan", "-");
        temp = Ui.value(now, "Suhu", "-");
        status = Ui.value(now, "Status sistem", "-");

        // ---- tidur: kadar susut semasa skrin mati (>= 30 min)
        List<long[]> sl = HealthMeter.sleeps(this);
        if (!sl.isEmpty()) {
            Ui.section(root, "Semasa tidur");
            LinearLayout sg = Ui.group(root);
            long mins = 0, drop = 0;
            for (long[] r : sl) { mins += r[1]; drop += Math.max(0, r[2] - r[3]); }
            Ui.value(sg, "Purata susut skrin mati", mins > 0
                    ? String.format(Locale.US, "%.2f%% / jam", drop * 60.0 / mins) : "-");
            for (int i = sl.size() - 1; i >= Math.max(0, sl.size() - 4); i--) {
                long[] r = sl.get(i);
                Ui.value(sg, DateFormat.format("d MMM, HH:mm", r[0]) + " · " + (r[1] / 60) + " j " + (r[1] % 60) + " min",
                        r[2] + "% → " + r[3] + "%");
            }
        }
        // ---- pembetulan peratus oleh gauge (bukan kehabisan sebenar)
        List<long[]> co = HealthMeter.corrections(this);
        if (!co.isEmpty()) {
            Ui.section(root, "Pembetulan peratus");
            LinearLayout cg = Ui.group(root);
            for (int i = co.size() - 1; i >= 0; i--) {
                long[] r = co.get(i);
                Ui.row(cg, 0, r[1] + "% → " + r[2] + "%  ·  pembetulan gauge",
                        DateFormat.format("d MMM, HH:mm", r[0]) + " · " + r[3] + " s selepas skrin hidup · hanya "
                                + r[4] + " mAh benar-benar keluar", null);
            }
            Ui.note(root, "Selepas rehat panjang, pengawal bateri membaca voltan rehat dan membetulkan "
                    + "anggaran peratusnya. Lompatan ini bukan tenaga yang hilang ketika itu. Ia berlaku lebih "
                    + "kerap bila kapasiti sebenar jauh di bawah 5020 mAh; cas penuh hingga 100% sekali-sekala "
                    + "membantu pengawal mempelajari kapasiti sebenar.");
        }

        List<HealthMeter.Session> ss = HealthMeter.sessions(this);
        if (!ss.isEmpty()) {
            Ui.section(root, "Sejarah ukuran");
            LinearLayout hist = Ui.group(root);
            for (int i = ss.size() - 1; i >= 0; i--) {
                HealthMeter.Session s = ss.get(i);
                Ui.row(hist, 0, s.cap + " mAh  ·  " + Math.min(100, Math.round(s.cap * 100f / HealthMeter.DESIGN_MAH)) + "%",
                        DateFormat.format("d MMM, HH:mm", s.t) + "  ·  " + s.from + "% → " + s.to + "%  ·  " + s.in + " mAh masuk", null);
            }
            Ui.button(root, "Set semula ukuran", Ui.BTN_TEXT, () -> { HealthMeter.reset(this); recreate(); });
        }

        Ui.note(root, "Cara kiraan: semasa mengecas antara 15% dan 90%, arus bersih yang masuk ke bateri "
                + "dijumlahkan setiap kali status bateri berubah. Kapasiti = cas masuk ÷ peratus naik. "
                + "Nilai \"Cas tersimpan\" sistem tidak digunakan kerana kernel MediaTek mengiranya sebagai "
                + "paras × 5020 mAh (tidak menunjukkan kehausan). Qmax pengawal ialah anggaran daemon gauge "
                + "MediaTek; jika ia sama dengan 5020 mAh, daemon belum mempelajarinya.");

        new Thread(() -> {
            int[] gq = GaugeInfo.learned();
            runOnUiThread(() -> gaugeTv.setText(gq[0] > 0
                    ? gq[0] + " mAh (" + Math.min(100, Math.round(gq[0] * 100f / HealthMeter.DESIGN_MAH)) + "%)"
                    : "Tiada data"));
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
                "Sedang mengukur: %d%% → %d%% · %d mAh masuk", live[0], live[1], live[2]));
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { h.removeCallbacks(tick); super.onPause(); }

    static String verdict(int pct) {
        if (pct >= 90) return "sangat baik";
        if (pct >= 80) return "baik";
        if (pct >= 70) return "sederhana";
        return "pertimbang ganti";
    }

    private static String healthName(int h) {
        switch (h) {
            case BatteryManager.BATTERY_HEALTH_GOOD: return "Baik";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT: return "Terlalu panas";
            case BatteryManager.BATTERY_HEALTH_DEAD: return "Rosak";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: return "Voltan lebih";
            case BatteryManager.BATTERY_HEALTH_COLD: return "Terlalu sejuk";
            default: return "Tidak diketahui";
        }
    }
}
