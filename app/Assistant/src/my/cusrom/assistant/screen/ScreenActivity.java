package my.cusrom.assistant.screen;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;
import my.cusrom.assistant.R;
import my.cusrom.assistant.opt.OptimizeActivity;
import my.cusrom.assistant.ui.Ui;

/** Assistant › Skrin: kadar segar semula 60 / 75 / 90 Hz, auto atau paksa, dengan ujian 15 saat sebelum disimpan. */
public class ScreenActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Ui.Row[] hz = new Ui.Row[3];
    private Ui.Row auto, paksa;
    private TextView besar, ukur, status;
    private AlertDialog ujian;
    private final Runnable detik = this::detik;
    private long mula;
    private int diuji;
    private final ContentObserver obs = new ContentObserver(h) {
        @Override public void onChange(boolean self) { segar(); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.screen_title), getString(R.string.screen_sub));
        Ui.Pal p = Ui.pal(this);

        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        LinearLayout r = Ui.hrow(hero);
        besar = Ui.stat(r, getString(R.string.hz_now), "–", p.onPrimaryC);
        ukur = Ui.stat(r, getString(R.string.hz_measured), "–", p.onPrimaryC);
        status = Ui.text(this, "", 14, Ui.alpha(p.onPrimaryC, 0.85f), false);
        status.setPadding(0, Ui.dp(this, 12), 0, 0);
        hero.addView(status);

        Ui.section(root, getString(R.string.hz_section));
        LinearLayout g = Ui.group(root);
        hz[0] = Ui.choice(g, getString(R.string.hz_60), getString(R.string.hz_60_sub), () -> pilih(60));
        hz[1] = Ui.choice(g, getString(R.string.hz_75), getString(R.string.hz_75_sub), () -> pilih(75));
        hz[2] = Ui.choice(g, getString(R.string.hz_90), getString(R.string.hz_90_sub), () -> pilih(90));

        Ui.section(root, getString(R.string.hz_mode));
        LinearLayout m = Ui.group(root);
        auto = Ui.choice(m, getString(R.string.hz_auto), getString(R.string.hz_auto_sub), () -> cara(0));
        paksa = Ui.choice(m, getString(R.string.hz_force), getString(R.string.hz_force_sub), () -> cara(1));

        Ui.section(root, getString(R.string.section_other));
        LinearLayout o = Ui.group(root);
        Ui.nav(o, R.drawable.ic_m_info, getString(R.string.hz_risk), getString(R.string.hz_risk_sub),
                () -> new AlertDialog.Builder(this).setTitle(R.string.hz_risk).setMessage(R.string.hz_risk_full)
                        .setPositiveButton(android.R.string.ok, null).show());
        Ui.nav(o, R.drawable.ic_m_speed, getString(R.string.smooth_title), getString(R.string.hz_smooth_sub),
                () -> startActivity(new Intent(this, OptimizeActivity.class)));
        getContentResolver().registerContentObserver(Settings.Global.getUriFor(Hz.STATE), false, obs);
    }

    @Override protected void onResume() { super.onResume(); segar(); }

    @Override
    protected void onDestroy() {
        getContentResolver().unregisterContentObserver(obs);
        h.removeCallbacks(detik);
        if (ujian != null) ujian.dismiss();   // kernel menamatkan ujian sendiri
        super.onDestroy();
    }

    private void segar() {
        String s = Hz.state(this);
        boolean ok = Hz.supported(this), sibuk = !"sedia".equals(Hz.word(s, "fasa"));
        int now = Hz.chosen(this);
        boolean f = Hz.forced(this);
        for (int i = 0; i < 3; i++) {
            hz[i].check.setVisibility(now == Hz.RATES[i] ? View.VISIBLE : View.INVISIBLE);
            boleh(hz[i], ok && !sibuk);
        }
        auto.check.setVisibility(now > 60 && !f ? View.VISIBLE : View.INVISIBLE);
        paksa.check.setVisibility(now > 60 && f ? View.VISIBLE : View.INVISIBLE);
        boleh(auto, ok && now > 60);
        boleh(paksa, ok && now > 60);
        besar.setText(getString(R.string.hz_n, now));
        float u = Hz.number(s, "measured");
        ukur.setText(u > 0 ? String.format(Locale.US, "%.1f Hz", u) : "–");
        String n = Hz.word(s, "nota");
        status.setText(!ok ? R.string.hz_unsupported
                : sibuk ? R.string.hz_busy
                : "but".equals(n) ? R.string.hz_note_boot
                : "panel".equals(n) ? R.string.hz_note_panel
                : "kernel".equals(n) || "android".equals(n) ? R.string.hz_note_fail
                : now == 60 ? R.string.hz_state_stock : f ? R.string.hz_state_force : R.string.hz_state_auto);
    }

    private static void boleh(Ui.Row r, boolean on) {
        r.view.setEnabled(on);
        r.view.setClickable(on);
        r.view.setAlpha(on ? 1f : 0.5f);
    }

    private void cara(int f) {
        Hz.put(this, Hz.FORCE, String.valueOf(f));
        segar();
    }

    private void pilih(int v) {
        if (v == Hz.chosen(this)) return;
        if (v == 60) {
            Hz.put(this, Hz.KEY, "0");
            segar();
            return;
        }
        new AlertDialog.Builder(this).setTitle(getString(R.string.hz_try_title, v))
                .setMessage(v == 90 ? R.string.hz_try_90 : R.string.hz_try_75)
                .setPositiveButton(R.string.hz_try_go, (d, w) -> uji(v))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void uji(int v) {
        if (!Hz.put(this, Hz.TEST, v + ":" + SystemClock.elapsedRealtime())) {
            android.widget.Toast.makeText(this, R.string.hz_note_fail, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        diuji = v;
        mula = SystemClock.elapsedRealtime();
        ujian = new AlertDialog.Builder(this).setTitle(getString(R.string.hz_testing, v)).setMessage(" ")
                .setCancelable(false)
                .setPositiveButton(R.string.hz_good, (d, w) -> tamat(true))
                .setNegativeButton(R.string.hz_bad, (d, w) -> tamat(false)).create();
        ujian.show();
        ujian.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        h.post(detik);
    }

    /** Butang "elok" hanya selepas kedua-dua bahagian ujian (kadar tinggi, kemudian turun naik ke 60) dilihat. */
    private void detik() {
        if (ujian == null) return;
        int lalu = (int) ((SystemClock.elapsedRealtime() - mula) / 1000);
        String s = Hz.state(this);
        if (lalu > 3 && "sedia".equals(Hz.word(s, "fasa")) && "kernel".equals(Hz.word(s, "nota"))) { tamat(false); return; }
        if (lalu >= 40) { tamat(false); return; }   // tiada jawapan = skrin mungkin tidak boleh dilihat
        Button b = ujian.getButton(AlertDialog.BUTTON_POSITIVE);
        b.setEnabled(lalu >= Hz.TEST_S);
        ujian.setMessage(lalu < Hz.TEST_S ? getString(R.string.hz_test_body, Hz.TEST_S - lalu)
                : getString(R.string.hz_test_ask, diuji, 40 - lalu));
        h.postDelayed(detik, 500);
    }

    private void tamat(boolean elok) {
        h.removeCallbacks(detik);
        if (ujian != null) ujian.dismiss();
        ujian = null;
        Hz.put(this, Hz.TEST, "tamat:" + SystemClock.elapsedRealtime());
        if (elok && !"panel".equals(Hz.word(Hz.state(this), "nota"))) Hz.put(this, Hz.KEY, String.valueOf(diuji));
        segar();
    }
}
