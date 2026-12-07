package my.cusrom.assistant.charge;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import java.util.Locale;
import my.cusrom.assistant.BootReceiver;
import my.cusrom.assistant.ChargeService;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** Assistant › Pengecasan: jeda cas pada paras semasa, had ikut suhu, paparan cas. */
public class ChargingActivity extends Activity {
    private TextView watt, state, tempV;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); h.postDelayed(this, 2000); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Pengecasan", "Jeda cas & had suhu (aktif manual)");
        Ui.Pal p = Ui.pal(this);
        ChargeGuard g = ChargeGuard.get(this);
        boolean ccOk = LineageHealth.supported();

        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        LinearLayout r = Ui.hrow(hero);
        watt = Ui.stat(r, "Kuasa masuk", "–", p.onPrimaryC);
        tempV = Ui.stat(r, "Suhu bateri", "–", p.onPrimaryC);
        state = Ui.text(this, "", 14, Ui.alpha(p.onPrimaryC, 0.85f), false);
        state.setPadding(0, Ui.dp(this, 12), 0, 0);
        hero.addView(state);

        Ui.section(root, "Main sambil cas");
        LinearLayout bg = Ui.group(root);
        Switch pauseSw = Ui.toggle(bg, R.drawable.ic_m_plug, "Jeda cas pada paras semasa",
                !ccOk ? "Tidak tersedia: kawalan cas LineageOS tiada dalam build ini"
                      : "Cas berhenti pada paras semasa; bateri mungkin turun sedikit lalu dicas semula",
                ChargeGuard.prefs(this).getBoolean(ChargeGuard.KEY_BYPASS, false), on -> {
                    ChargeGuard.prefs(this).edit().putBoolean(ChargeGuard.KEY_BYPASS, on).apply();
                    g.refresh();
                    refresh();
                });

        Ui.section(root, "Had ikut suhu");
        LinearLayout tg = Ui.group(root);
        Switch tempSw = Ui.toggle(tg, R.drawable.ic_m_thermo, "Henti cas bila panas",
                !ccOk ? "Tidak tersedia: kawalan cas LineageOS tiada dalam build ini"
                      : "Sambung semula bila suhu turun " + ChargeGuard.HYST + "°C",
                ChargeGuard.prefs(this).getBoolean(ChargeGuard.KEY_TEMP, false), on -> {
                    ChargeGuard.prefs(this).edit().putBoolean(ChargeGuard.KEY_TEMP, on).apply();
                    g.refresh();
                    refresh();
                });
        int stop = ChargeGuard.prefs(this).getInt(ChargeGuard.KEY_STOP, ChargeGuard.DEF_STOP);
        SeekBar tempBar = Ui.slider(tg, "Suhu had", 9, stop - 36, v -> (v + 36) + "°C", (v, done) -> {
            if (!done) return;
            ChargeGuard.prefs(this).edit().putInt(ChargeGuard.KEY_STOP, v + 36).apply();
            g.refresh();
            refresh();
        });
        if (!ccOk) {
            // kawalan cas tiada: jangan biar pilihan kelihatan berfungsi sedangkan ia senyap-senyap gagal
            disableRow(pauseSw);
            disableRow(tempSw);
            tempBar.setEnabled(false);
            ((View) tempBar.getParent()).setAlpha(0.5f);
        }

        Ui.section(root, "Lain-lain");
        LinearLayout o = Ui.group(root);
        Ui.toggle(o, R.drawable.ic_bolt, "Paparan cas", "Watt, voltan & arus dalam notifikasi",
                BootReceiver.chargeNotifOn(this), on -> {
                    BootReceiver.prefs(this).edit().putBoolean(BootReceiver.KEY_CHARGE_NOTIF, on).apply();
                    if (on && BootReceiver.isCharging(this)) BootReceiver.startCharge(this);
                    else if (!on) stopService(new Intent(this, ChargeService.class));
                });
        Ui.nav(o, R.drawable.ic_m_battery, "Had cas & cas mengikut jadual", "Kawalan cas LineageOS (cth. had 80%)",
                () -> {
                    try { startActivity(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY)); }
                    catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
                });

        Ui.note(root, "Kedua-dua pilihan MATI secara lalai dan hanya berfungsi selepas anda hidupkan.\n\n"
                + "Jeda cas pada paras semasa: cas dihentikan pada paras semasa ketika main sambil cas supaya "
                + "bateri kurang panas. Ini bukan bypass sebenar — bergantung pada peranti, bateri mungkin "
                + "turun sedikit (~1%) lalu dicas semula ke paras asal secara berulang.\n\n"
                + "Had suhu: cas dijeda bila bateri mencapai suhu had dan disambung bila sejuk.\n\n"
                + "Kedua-duanya menggunakan kawalan cas LineageOS sedia ada (tiada perubahan kernel). "
                + "Tetapan had cas anda dipinjam sementara dan dipulihkan bila dimatikan.");
    }

    /** Kelabukan baris pilihan (gaya sama seperti FaceActivity). */
    private static void disableRow(Switch sw) {
        sw.setEnabled(false);
        View row = (View) sw.getParent();
        row.setEnabled(false);
        row.setClickable(false);
        row.setAlpha(0.5f);
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { h.removeCallbacks(tick); super.onPause(); }

    private void refresh() {
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return;
        boolean plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        float t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        int mv = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
        int lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
        int ua = getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        double w = ua == Integer.MIN_VALUE ? 0 : Math.abs(ua) / 1e6 * mv / 1000.0;
        tempV.setText(String.format(Locale.US, "%.1f°C", t));
        watt.setText(plugged ? String.format(Locale.US, "%.1f W", w) : "–");
        int reason = ChargeGuard.get(this).reason();
        state.setText(!plugged ? "Tidak mengecas · " + lvl + "%"
                : reason == 1 ? "Ditahan pada " + lvl + "% — bateri panas, sambung bila sejuk"
                : reason == 2 ? "Cas dijeda · bateri ditahan pada " + lvl + "%"
                : "Mengecas · " + lvl + "%");
    }
}
