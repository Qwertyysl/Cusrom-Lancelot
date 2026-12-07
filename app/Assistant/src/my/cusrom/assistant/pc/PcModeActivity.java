package my.cusrom.assistant.pc;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** Assistant › Mod PC: tetingkap desktop, bar tugas, tetikus & papan kekunci, paparan wayarles. */
public class PcModeActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Mod PC", "Tetingkap desktop seperti komputer");
        Ui.Pal p = Ui.pal(this);
        boolean ok = PcMode.eligible();
        boolean want = PcMode.on(this), live = PcMode.live();

        LinearLayout hero = Ui.hero(root, Ui.TONE_TERTIARY);
        TextView h = Ui.text(this, want ? (live ? "Mod PC aktif" : "Mod PC akan aktif selepas mula semula")
                : "Mod PC mati", 22, p.onTertiaryC, false);
        hero.addView(h);
        TextView hs = Ui.text(this, "Buka app dalam tetingkap yang boleh diubah saiz, bar tugas di bawah, "
                + "dan sokongan penuh tetikus & papan kekunci.", 14, Ui.alpha(p.onTertiaryC, 0.85f), false);
        hs.setPadding(0, Ui.dp(this, 8), 0, 0);
        hero.addView(hs);

        Ui.section(root, "Mod PC");
        LinearLayout g = Ui.group(root);
        Ui.toggle(g, R.drawable.ic_m_desktop, "Hidupkan mod PC",
                ok ? "Perlu mula semula sekali selepas ditukar" : "Perlukan build CusRom yang lebih baharu",
                want, on -> {
                    PcMode.set(this, on);
                    askReboot(on);
                });
        Ui.chips(g, "Saiz paparan dalam mod PC", PcMode.DENSITY_LABEL, PcMode.prefs(this).getInt("density", 2), i -> {
            PcMode.prefs(this).edit().putInt("density", i).apply();
            if (PcMode.on(this)) PcMode.applyDensity(this, i);
        });

        Ui.section(root, "Paparan & peranti");
        LinearLayout d = Ui.group(root);
        Ui.nav(d, R.drawable.ic_m_phone, "Pancar skrin ke TV", "Miracast / paparan wayarles",
                () -> open(new Intent("android.settings.CAST_SETTINGS")));
        Ui.nav(d, R.drawable.ic_m_keyboard, "Tetikus & papan kekunci", "Bluetooth atau USB OTG",
                () -> open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));

        Ui.note(root, "Cara guna: sambung tetikus & papan kekunci (Bluetooth atau kabel OTG), pusingkan phone "
                + "melintang atau pancar ke TV. Dalam mod PC, tarik pemegang di atas app ke bawah atau tekan "
                + "butang 'Desktop' untuk buka dalam tetingkap; tarik sudut tetingkap untuk ubah saiz.\n\n"
                + "Saiz 'PC' mengecilkan paparan supaya pelancar masuk susun atur tablet dengan bar tugas. "
                + "Pilih 'Asal' jika tulisan terlalu kecil.\n\nRedmi 9 tiada output video melalui USB-C, jadi "
                + "paparan luaran adalah melalui Miracast (TV/dongle yang menyokong paparan wayarles).");
    }

    private void askReboot(boolean on) {
        new AlertDialog.Builder(this)
                .setTitle(on ? "Mod PC dihidupkan" : "Mod PC dimatikan")
                .setMessage("Mula semula phone sekarang supaya semua app menggunakan tetapan baharu?")
                .setPositiveButton("Mula semula", (x, y) -> PcMode.reboot(this))
                .setNegativeButton("Nanti", null)
                .show();
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }
}
