package my.cusrom.assistant.charge;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;
import my.cusrom.assistant.BootReceiver;
import my.cusrom.assistant.ChargeService;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** Assistant › Pengecasan: main sambil cas (bypass), had ikut suhu, charging boost. */
public class ChargingActivity extends Activity {
    private TextView watt, state, tempV;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); h.postDelayed(this, 2000); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Pengecasan", "Bypass, had suhu & charging boost");
        Ui.Pal p = Ui.pal(this);
        ChargeGuard g = ChargeGuard.get(this);
        boolean ccOk = LineageHealth.supported();
        boolean kb = ChargeGuard.kernelBypass();

        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        LinearLayout r = Ui.hrow(hero);
        watt = Ui.stat(r, "Kuasa masuk", "–", p.onPrimaryC);
        tempV = Ui.stat(r, "Suhu bateri", "–", p.onPrimaryC);
        state = Ui.text(this, "", 14, Ui.alpha(p.onPrimaryC, 0.85f), false);
        state.setPadding(0, Ui.dp(this, 12), 0, 0);
        hero.addView(state);

        Ui.section(root, "Main sambil cas");
        LinearLayout bg = Ui.group(root);
        Ui.toggle(bg, R.drawable.ic_m_plug, "Bypass charging",
                !ccOk ? "Kawalan cas tidak disokong dalam build ini"
                      : kb ? "Kuasa USB terus ke sistem, bateri ditahan pada paras semasa"
                           : "Bateri ditahan pada paras semasa (kernel lama: tanpa bypass penuh)",
                ChargeGuard.prefs(this).getBoolean(ChargeGuard.KEY_BYPASS, false), on -> {
                    ChargeGuard.prefs(this).edit().putBoolean(ChargeGuard.KEY_BYPASS, on).apply();
                    g.refresh();
                    refresh();
                });

        Ui.section(root, "Had ikut suhu");
        LinearLayout tg = Ui.group(root);
        Ui.toggle(tg, R.drawable.ic_m_thermo, "Henti cas bila panas",
                "Sambung semula bila suhu turun " + ChargeGuard.HYST + "°C",
                ChargeGuard.prefs(this).getBoolean(ChargeGuard.KEY_TEMP, true), on -> {
                    ChargeGuard.prefs(this).edit().putBoolean(ChargeGuard.KEY_TEMP, on).apply();
                    g.refresh();
                    refresh();
                });
        int stop = ChargeGuard.prefs(this).getInt(ChargeGuard.KEY_STOP, ChargeGuard.DEF_STOP);
        Ui.slider(tg, "Suhu had", 9, stop - 36, v -> (v + 36) + "°C", (v, done) -> {
            if (!done) return;
            ChargeGuard.prefs(this).edit().putInt(ChargeGuard.KEY_STOP, v + 36).apply();
            g.refresh();
            refresh();
        });

        Ui.section(root, "Charging boost");
        LinearLayout cb = Ui.group(root);
        Ui.value(cb, "Arus cas maksimum", kb ? "2.4 A (asal 2.0 A)" : "Asal kernel");
        Ui.value(cb, "Status", kb ? "Aktif · kernel ProjectSiKucing" : "Tiada dalam kernel ini");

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

        Ui.note(root, "Bypass: semasa main game sambil cas, pengecas membekal kuasa terus kepada sistem "
                + "dan bateri tidak dicas — kurang panas & bateri tidak haus. Gunakan pengecas sekurang-"
                + "kurangnya 10 W supaya bekalan mencukupi.\n\nCharging boost menaikkan had arus pengecas "
                + "dinding kepada 2.4 A. Perlindungan haba kernel & had suhu di atas masih aktif, jadi arus "
                + "diturunkan sendiri bila panas.\n\nSemasa bypass atau had suhu aktif, tetapan kawalan cas "
                + "LineageOS dipinjam sementara dan dipulihkan bila dilepaskan.");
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
                : reason == 2 ? "Bypass aktif · bateri ditahan pada " + lvl + "%"
                : "Mengecas · " + lvl + "%");
    }
}
