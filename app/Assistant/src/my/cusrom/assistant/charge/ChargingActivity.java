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
        LinearLayout root = Ui.page(this, getString(R.string.charging_title), getString(R.string.charging_sub));
        Ui.Pal p = Ui.pal(this);
        ChargeGuard g = ChargeGuard.get(this);
        boolean ccOk = LineageHealth.supported();

        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        LinearLayout r = Ui.hrow(hero);
        watt = Ui.stat(r, getString(R.string.charging_power_in), "–", p.onPrimaryC);
        tempV = Ui.stat(r, getString(R.string.charging_batt_temp), "–", p.onPrimaryC);
        state = Ui.text(this, "", 14, Ui.alpha(p.onPrimaryC, 0.85f), false);
        state.setPadding(0, Ui.dp(this, 12), 0, 0);
        hero.addView(state);

        // Boost cas: kurangkan beban & haba semasa mengecas (lihat ChargeBoost)
        Ui.section(root, getString(R.string.boost_sec));
        LinearLayout bo = Ui.group(root);
        Ui.toggle(bo, R.drawable.ic_bolt, getString(R.string.boost_title), getString(R.string.boost_sub),
                ChargeBoost.on(this), on -> {
                    ChargeBoost.prefs(this).edit().putBoolean(ChargeBoost.KEY_ON, on).apply();
                    ChargeBoost.get(this).refresh();
                    h.postDelayed(this::refresh, 300);
                });
        // Cas perlahan selepas 80%: kernel hadkan arus 1 A (tampalan 0007); tersorok jika kernel tiada
        if (slowSupported()) {
            Ui.toggle(bo, R.drawable.ic_m_battery, getString(R.string.slow_charge_title),
                    getString(R.string.slow_charge_sub), slowOn(), on -> {
                        try {
                            Settings.Global.putInt(getContentResolver(), KEY_SLOW, on ? 1 : 0);
                        } catch (Exception e) {
                            android.util.Log.w("CusRomCharge", "cas perlahan", e);
                        }
                        h.postDelayed(this::refresh, 300);
                    });
        }

        // Bypass charging kini khas mod game: tetapan di Game Space
        Ui.section(root, getString(R.string.charging_sec_play));
        LinearLayout bg = Ui.group(root);
        Ui.nav(bg, R.drawable.ic_m_plug, getString(R.string.bypass_title), getString(R.string.bypass_nav_sub),
                () -> startActivity(new Intent(this, my.cusrom.assistant.game.GameSpaceActivity.class)));

        Ui.section(root, getString(R.string.charging_sec_temp));
        LinearLayout tg = Ui.group(root);
        Switch tempSw = Ui.toggle(tg, R.drawable.ic_m_thermo, getString(R.string.charging_temp_title),
                !ccOk ? getString(R.string.charging_unavailable) : getString(R.string.charging_temp_sub, ChargeGuard.HYST),
                ChargeGuard.prefs(this).getBoolean(ChargeGuard.KEY_TEMP, false), on -> {
                    ChargeGuard.prefs(this).edit().putBoolean(ChargeGuard.KEY_TEMP, on).apply();
                    g.refresh();
                    refresh();
                });
        int stop = ChargeGuard.prefs(this).getInt(ChargeGuard.KEY_STOP, ChargeGuard.DEF_STOP);
        SeekBar tempBar = Ui.slider(tg, getString(R.string.charging_temp_limit), 9, stop - 36, v -> (v + 36) + "°C", (v, done) -> {
            if (!done) return;
            ChargeGuard.prefs(this).edit().putInt(ChargeGuard.KEY_STOP, v + 36).apply();
            g.refresh();
            refresh();
        });
        if (!ccOk) {
            // kawalan cas tiada: jangan biar pilihan kelihatan berfungsi sedangkan ia senyap-senyap gagal
            disableRow(tempSw);
            tempBar.setEnabled(false);
            ((View) tempBar.getParent()).setAlpha(0.5f);
        }

        Ui.section(root, getString(R.string.section_other));
        LinearLayout o = Ui.group(root);
        Ui.toggle(o, R.drawable.ic_bolt, getString(R.string.charging_display), getString(R.string.charging_display_sub),
                BootReceiver.chargeNotifOn(this), on -> {
                    BootReceiver.prefs(this).edit().putBoolean(BootReceiver.KEY_CHARGE_NOTIF, on).apply();
                    if (on && BootReceiver.isCharging(this)) BootReceiver.startCharge(this);
                    else if (!on) stopService(new Intent(this, ChargeService.class));
                });
        Ui.nav(o, R.drawable.ic_m_battery, getString(R.string.charging_limit_nav), getString(R.string.charging_limit_nav_sub),
                () -> {
                    try { startActivity(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY)); }
                    catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
                });

        Ui.note(root, getString(R.string.charging_note));
    }

    /** Sama dengan SlowCharge dalam servis sistem CusRom. */
    static final String KEY_SLOW = "cusrom_slow_charge";
    static final int SLOW_LEVEL = 80;

    static boolean slowSupported() {
        return "1".equals(my.cusrom.assistant.about.ContributorsActivity.prop("ro.cusrom.slow_charge"));
    }

    private boolean slowOn() {
        return Settings.Global.getInt(getContentResolver(), KEY_SLOW, 0) == 1;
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
        String st = getString(!plugged ? R.string.charging_state_unplugged
                : reason == 1 ? R.string.charging_state_hot
                : reason == 2 ? R.string.charging_state_paused
                : R.string.charging_state_on, lvl);
        if (plugged && ua != Integer.MIN_VALUE && ua != 0) st += " · " + Math.abs(ua) / 1000 + " mA";
        if (plugged && ChargeBoost.get(this).engaged()) st += " · " + getString(R.string.boost_active);
        if (plugged && reason == 0 && slowSupported() && slowOn() && lvl >= SLOW_LEVEL)
            st += " · " + getString(R.string.slow_charge_active);
        state.setText(st);
    }
}
