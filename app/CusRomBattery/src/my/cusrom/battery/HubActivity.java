package my.cusrom.battery;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import my.cusrom.battery.dns.DnsActivity;
import my.cusrom.battery.face.FaceActivity;
import my.cusrom.battery.game.GameSpaceActivity;
import my.cusrom.battery.lock.AppLockActivity;
import my.cusrom.battery.pocket.PocketActivity;
import my.cusrom.battery.sound.SoundActivity;
import my.cusrom.battery.health.BatteryHealthActivity;
import my.cusrom.battery.theme.ThemeActivity;
import my.cusrom.battery.ui.Ui;

/** Settings › CusROM — pintu masuk ke semua ciri CusROM (setiap ciri juga ada di halaman Settings asalnya). */
public class HubActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "CusROM");
        Ui.header(root, "Sistem");
        item(root, "Kemas kini CusRom (terus dari phone)", new Intent().setClassName(
                "org.lineageos.updater", "org.lineageos.updater.UpdatesActivity"));
        Ui.header(root, "Keselamatan");
        item(root, "Face unlock", new Intent(this, FaceActivity.class));
        item(root, "Auto-confirm PIN (4 digit ke atas)", new Intent("android.settings.SECURITY_SETTINGS"));
        item(root, "Kunci app", new Intent(this, AppLockActivity.class));
        Ui.header(root, "Bunyi & game");
        item(root, "CusRom Sound", new Intent(this, SoundActivity.class));
        item(root, "Game Space", new Intent(this, GameSpaceActivity.class));
        Ui.header(root, "Rangkaian");
        item(root, "DNS peribadi pratetap", new Intent(this, DnsActivity.class));
        Ui.header(root, "Paparan");
        item(root, "Fon & bentuk ikon", new Intent(this, ThemeActivity.class));
        item(root, "Mod poket", new Intent(this, PocketActivity.class));
        Ui.header(root, "Bateri");
        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setText("Paparan cas (watt, voltan, arus)");
        sw.setTextSize(16);
        int pad = Ui.dp(this, 16);
        sw.setPadding(pad, pad / 2, pad, pad / 2);
        sw.setChecked(BootReceiver.chargeNotifOn(this));
        sw.setOnCheckedChangeListener((v, on) -> {
            BootReceiver.prefs(this).edit().putBoolean(BootReceiver.KEY_CHARGE_NOTIF, on).apply();
            if (on && BootReceiver.isCharging(this)) BootReceiver.startCharge(this);
            else if (!on) stopService(new Intent(this, ChargeService.class));
        });
        root.addView(sw);
        item(root, "Kesihatan bateri", new Intent(this, BatteryHealthActivity.class));
        item(root, "Kawalan cas", new Intent(Intent.ACTION_POWER_USAGE_SUMMARY));
        Ui.note(root, "App tersembunyi & dilindungi: tekan lama skrin utama › Tetapan Home.");
    }

    private void item(LinearLayout root, String label, Intent i) {
        Button btn = new Button(this, null, android.R.attr.borderlessButtonStyle);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(16);
        btn.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        btn.setOnClickListener(v -> {
            try { startActivity(i); }
            catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
        });
        root.addView(btn);
    }

    @Override public boolean onNavigateUp() { finish(); return true; }
}
