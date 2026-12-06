package my.cusrom.battery;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import my.cusrom.battery.dns.DnsActivity;
import my.cusrom.battery.face.FaceActivity;
import my.cusrom.battery.health.BatteryHealthActivity;
import my.cusrom.battery.theme.ThemeActivity;
import my.cusrom.battery.ui.Ui;

/** Settings › CusROM — pintu masuk ke semua ciri CusROM (setiap ciri juga ada di halaman Settings asalnya). */
public class HubActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "CusROM");
        Ui.header(root, "Keselamatan");
        item(root, "Face unlock", new Intent(this, FaceActivity.class));
        item(root, "Auto-confirm PIN (4 digit ke atas)", new Intent("android.settings.SECURITY_SETTINGS"));
        Ui.header(root, "Rangkaian");
        item(root, "DNS peribadi pratetap", new Intent(this, DnsActivity.class));
        Ui.header(root, "Paparan");
        item(root, "Fon & bentuk ikon", new Intent(this, ThemeActivity.class));
        Ui.header(root, "Bateri");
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
