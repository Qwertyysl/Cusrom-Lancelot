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
    private TextView soundSub, gameSub, batSub, faceSub, lockSub, dnsSub, themeSub, gestSub;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Assistant", greeting());
        Ui.Grid g = Ui.grid(root);
        soundSub = Ui.tile(g, R.drawable.ic_m_sound, "Sound", null, Ui.TONE_PRIMARY, () -> go(SoundActivity.class));
        gameSub = Ui.tile(g, R.drawable.ic_m_game, "Game Space", null, Ui.TONE_SECONDARY, () -> go(GameSpaceActivity.class));
        batSub = Ui.tile(g, R.drawable.ic_m_battery, "Bateri", null, Ui.TONE_TERTIARY, () -> go(BatteryHealthActivity.class));
        faceSub = Ui.tile(g, R.drawable.ic_m_face, "Face unlock", null, Ui.TONE_SURFACE, () -> go(FaceActivity.class));
        gestSub = Ui.tile(g, R.drawable.ic_m_gesture, "Gerak isyarat", null, Ui.TONE_SURFACE, () -> go(GestureActivity.class));
        lockSub = Ui.tile(g, R.drawable.ic_m_lock, "Kunci app", null, Ui.TONE_PRIMARY, () -> go(AppLockActivity.class));
        dnsSub = Ui.tile(g, R.drawable.ic_m_shield, "DNS peribadi", null, Ui.TONE_SECONDARY, () -> go(DnsActivity.class));
        themeSub = Ui.tile(g, R.drawable.ic_m_palette, "Fon & ikon", null, Ui.TONE_TERTIARY, () -> go(ThemeActivity.class));

        Ui.section(root, "Sistem");
        LinearLayout s = Ui.group(root);
        Ui.toggle(s, R.drawable.ic_bolt, "Paparan cas", "Watt, voltan & arus semasa mengecas",
                BootReceiver.chargeNotifOn(this), on -> {
                    BootReceiver.prefs(this).edit().putBoolean(BootReceiver.KEY_CHARGE_NOTIF, on).apply();
                    if (on && BootReceiver.isCharging(this)) BootReceiver.startCharge(this);
                    else if (!on) stopService(new Intent(this, ChargeService.class));
                });
        Ui.nav(s, R.drawable.ic_m_update, "Kemas kini CusRom", "Muat turun & pasang terus dari phone",
                () -> open(new Intent().setClassName("org.lineageos.updater", "org.lineageos.updater.UpdatesActivity")));
        Ui.nav(s, R.drawable.ic_m_pin, "Auto-confirm PIN", "Buka terus selepas digit terakhir (4 digit ke atas)",
                () -> open(new Intent("android.settings.SECURITY_SETTINGS")));
        Ui.nav(s, R.drawable.ic_m_battery, "Kawalan cas", "Had cas 80% untuk panjangkan hayat bateri",
                () -> open(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY)));
        Ui.note(root, "App tersembunyi: tekan lama skrin utama › Tetapan Home › App tersembunyi.");
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean snd = SoundEngine.prefs(this).getBoolean("enabled", true);
        soundSub.setText(snd ? (String) SoundEngine.SPEAKER[SoundEngine.prefs(this).getInt("sp_preset", 0)][0] : "Mati");
        gameSub.setText(Features.on(this, "game_enabled", true) ? "Aktif automatik" : "Mati");
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int lvl = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
        int hp = HealthMeter.healthPct(this);
        batSub.setText(lvl + "%" + (hp > 0 ? " · kesihatan " + hp + "%" : ""));
        faceSub.setText(!FaceStore.enrolled(this) ? "Belum didaftar" : FaceStore.enabled(this) ? "Aktif" : "Mati");
        gestSub.setText(Settings.Secure.getInt(getContentResolver(), "cusrom_three_finger_screenshot", 1) == 1
                ? "Screenshot 3 jari" : "Mod poket");
        int locked = Features.set(this, "locked").size();
        lockSub.setText(locked == 0 ? "Tiada app dikunci" : locked + " app dikunci");
        dnsSub.setText(Dns.label(this));
        themeSub.setText("Fon & bentuk ikon");
    }

    private String greeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h < 12 ? "Selamat pagi" : h < 15 ? "Selamat tengah hari" : h < 19 ? "Selamat petang" : "Selamat malam";
    }

    private void go(Class<?> c) { startActivity(new Intent(this, c)); }

    private void open(Intent i) {
        try { startActivity(i); } catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }
}
