package my.cusrom.assistant;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Calendar;
import my.cusrom.assistant.dns.Dns;
import my.cusrom.assistant.dns.DnsActivity;
import my.cusrom.assistant.face.FaceActivity;
import my.cusrom.assistant.face.FaceStore;
import my.cusrom.assistant.game.GameSpaceActivity;
import my.cusrom.assistant.gesture.GestureActivity;
import my.cusrom.assistant.health.BatteryHealthActivity;
import my.cusrom.assistant.health.HealthMeter;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.lock.AppLockActivity;
import my.cusrom.assistant.sound.SoundActivity;
import my.cusrom.assistant.sound.SoundEngine;
import my.cusrom.assistant.theme.ThemeActivity;
import my.cusrom.assistant.ui.Ui;

/** Assistant — pintu masuk semua ciri CusRom (gaya Material 3 Expressive). */
public class HubActivity extends Activity {
    private TextView soundSub, gameSub, batSub, faceSub, lockSub, dnsSub, themeSub, gestSub, chgSub, pcSub, kbSub, hzSub;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.app_name), greeting());
        healthStrip(root);
        Ui.Grid g = Ui.grid(root);
        soundSub = Ui.tile(g, R.drawable.ic_m_sound, getString(R.string.sound_title), null, Ui.TONE_PRIMARY, () -> go(SoundActivity.class));
        gameSub = Ui.tile(g, R.drawable.ic_m_game, getString(R.string.game_space), null, Ui.TONE_SECONDARY, () -> go(GameSpaceActivity.class));
        batSub = Ui.tile(g, R.drawable.ic_m_battery, getString(R.string.battery_title), null, Ui.TONE_TERTIARY, () -> go(BatteryHealthActivity.class));
        chgSub = Ui.tile(g, R.drawable.ic_bolt, getString(R.string.charging_title), null, Ui.TONE_PRIMARY, () -> go(my.cusrom.assistant.charge.ChargingActivity.class));
        pcSub = Ui.tile(g, R.drawable.ic_m_desktop, getString(R.string.pc_title), null, Ui.TONE_SECONDARY, () -> go(my.cusrom.assistant.pc.PcModeActivity.class));
        hzSub = Ui.tile(g, R.drawable.ic_m_sun, getString(R.string.screen_title), null, Ui.TONE_TERTIARY, () -> go(my.cusrom.assistant.screen.ScreenActivity.class));
        kbSub = Ui.tile(g, R.drawable.ic_m_keyboard, getString(R.string.keyboard_title), null, Ui.TONE_SURFACE, () -> go(my.cusrom.assistant.keyboard.KeyboardActivity.class));
        faceSub = Ui.tile(g, R.drawable.ic_m_face, getString(R.string.face_name), null, Ui.TONE_SURFACE, () -> go(FaceActivity.class));
        gestSub = Ui.tile(g, R.drawable.ic_m_gesture, getString(R.string.gesture_title), null, Ui.TONE_SURFACE, () -> go(GestureActivity.class));
        lockSub = Ui.tile(g, R.drawable.ic_m_lock, getString(R.string.applock_title), null, Ui.TONE_PRIMARY, () -> go(AppLockActivity.class));
        dnsSub = Ui.tile(g, R.drawable.ic_m_shield, getString(R.string.dns_title), null, Ui.TONE_SECONDARY, () -> go(DnsActivity.class));
        themeSub = Ui.tile(g, R.drawable.ic_m_palette, getString(R.string.theme_title_short), null, Ui.TONE_TERTIARY, () -> go(ThemeActivity.class));

        Ui.section(root, getString(R.string.hub_section_system));
        LinearLayout s = Ui.group(root);
        Ui.nav(s, R.drawable.ic_m_photo, getString(R.string.kunci_title), getString(R.string.kunci_sub),
                () -> go(my.cusrom.assistant.lock.GayaActivity.class));
        Ui.nav(s, R.drawable.ic_m_bell, getString(R.string.uiux_title), getString(R.string.uiux_entry_sub),
                () -> go(my.cusrom.assistant.notif.NotifStyleActivity.class));
        Ui.nav(s, R.drawable.ic_m_update, getString(R.string.update_title), getString(R.string.update_entry_sub),
                () -> go(my.cusrom.assistant.update.UpdateActivity.class));
        Ui.nav(s, R.drawable.ic_m_phone, getString(R.string.callrec_title), getString(R.string.callrec_entry_sub),
                () -> go(my.cusrom.assistant.call.CallRecordActivity.class));
        Ui.nav(s, R.drawable.ic_m_pin, getString(R.string.hub_pin_title), getString(R.string.hub_pin_sub),
                () -> open(new Intent("android.settings.SECURITY_SETTINGS")));
        Ui.nav(s, R.drawable.ic_m_info, getString(R.string.log_share), getString(R.string.log_share_sub),
                () -> my.cusrom.assistant.about.LogShare.share(this));
        Ui.toggle(s, R.drawable.ic_m_info, getString(R.string.blackbox_title), getString(R.string.blackbox_sub),
                android.provider.Settings.Global.getInt(getContentResolver(), "cusrom_blackbox", 1) == 1,
                on -> android.provider.Settings.Global.putInt(getContentResolver(), "cusrom_blackbox", on ? 1 : 0));
        Ui.note(root, getString(R.string.hub_hidden_note));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshHealth();
        boolean snd = SoundEngine.prefs(this).getBoolean("enabled", true);
        int sp = Math.max(0, Math.min(SoundEngine.prefs(this).getInt("sp_preset", 0), SoundEngine.SPEAKER.length - 1));
        soundSub.setText(snd ? getString(SoundEngine.SPEAKER_NAMES[sp]) : getString(R.string.state_off));
        gameSub.setText(Features.on(this, "game_enabled", true) ? getString(R.string.hub_game_auto) : getString(R.string.state_off));
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int lvl = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
        int hp = HealthMeter.healthPct(this);
        batSub.setText(hp > 0 ? getString(R.string.hub_bat_level_health, lvl, hp) : lvl + "%");
        faceSub.setText(getString(!FaceStore.enrolled(this) ? R.string.face_not_enrolled
                : FaceStore.enabled(this) ? R.string.state_on : R.string.state_off));
        gestSub.setText(Settings.Secure.getInt(getContentResolver(), "cusrom_three_finger_screenshot", 1) == 1
                ? getString(R.string.gesture_3f_title) : getString(R.string.pocket_title));
        int locked = Features.set(this, "locked").size();
        lockSub.setText(locked == 0 ? getString(R.string.hub_lock_none) : getString(R.string.hub_lock_count, locked));
        dnsSub.setText(Dns.label(this));
        themeSub.setText(getString(R.string.theme_title));
        int rs = my.cusrom.assistant.charge.ChargeGuard.get(this).reason();
        boolean bp = my.cusrom.assistant.charge.ChargeGuard.prefs(this).getBoolean("bypass", false);
        chgSub.setText(getString(rs == 1 ? R.string.hub_chg_hot : rs == 2 ? R.string.hub_chg_paused
                : bp ? R.string.hub_chg_ready : R.string.hub_chg_default));
        pcSub.setText(getString((my.cusrom.assistant.pc.PcMode.on(this) || my.cusrom.assistant.pc.PcMode.tabletOn(this)) ? R.string.state_on : R.string.state_off));
        hzSub.setText(getString(R.string.hz_n, my.cusrom.assistant.screen.Hz.chosen(this)));
        String kb = my.cusrom.assistant.keyboard.Keyboards.current(this);
        kbSub.setText(kb.equals(my.cusrom.assistant.keyboard.Keyboards.HELI) ? "HeliBoard"
                : kb.equals(my.cusrom.assistant.keyboard.Keyboards.GBOARD) ? "Gboard" : getString(R.string.kb_choose));
    }

    private my.cusrom.assistant.opt.Ring healthRing;
    private TextView healthSub;

    /** Jalur kesihatan (Laman utama A): skor kecil + RAM/cache + butang Optimumkan. */
    private void healthStrip(LinearLayout root) {
        Ui.Pal p = Ui.pal(this);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(p.surface);
        bg.setCornerRadius(Ui.dp(this, 28));
        row.setBackground(Ui.ripple(this, bg, p.onSurface));
        row.setOnClickListener(v -> go(my.cusrom.assistant.opt.OptimizeActivity.class));
        healthRing = new my.cusrom.assistant.opt.Ring(this, false);
        row.addView(healthRing, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 8), 0);
        txt.addView(Ui.text(this, getString(R.string.opt_health), 16, p.onSurface, true));
        healthSub = Ui.text(this, "", 13, p.onSurfaceVar, false);
        txt.addView(healthSub);
        row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));
        TextView btn = Ui.text(this, getString(R.string.opt_title), 14, p.onPrimary, true);
        btn.setGravity(android.view.Gravity.CENTER);
        btn.setMinHeight(Ui.dp(this, 40));
        btn.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        android.graphics.drawable.GradientDrawable bb = new android.graphics.drawable.GradientDrawable();
        bb.setColor(p.primary);
        bb.setCornerRadius(Ui.dp(this, 20));
        btn.setBackground(Ui.ripple(this, bb, p.onPrimary));
        btn.setOnClickListener(v -> go(my.cusrom.assistant.opt.OptimizeActivity.class));
        row.addView(btn, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 12);
        lp.bottomMargin = Ui.dp(this, 4);
        root.addView(row, lp);
    }

    private void refreshHealth() {
        my.cusrom.assistant.opt.Optimizer.Snapshot s = my.cusrom.assistant.opt.Optimizer.quick(this);
        int ram = Math.round(100f * (1f - s.ramAvail / (float) Math.max(1, s.ramTotal)));
        healthRing.set(s.score(), null);
        healthSub.setText(getString(R.string.opt_health_sub, ram, "…"));
        new Thread(() -> {
            long cb = my.cusrom.assistant.opt.Optimizer.cacheBytes(this);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                s.cache = cb;
                healthRing.set(s.score(), null);
                healthSub.setText(getString(R.string.opt_health_sub, ram, my.cusrom.assistant.opt.Optimizer.size(cb)));
            });
        }, "hub-health").start();
    }

    private String greeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return getString(h < 12 ? R.string.greet_morning : h < 15 ? R.string.greet_noon
                : h < 19 ? R.string.greet_afternoon : R.string.greet_night);
    }

    private void go(Class<?> c) { startActivity(new Intent(this, c)); }

    private void open(Intent i) {
        try { startActivity(i); } catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }
}
