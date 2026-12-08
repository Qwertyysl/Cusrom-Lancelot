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

/** Assistant › Mod PC: susun atur tablet + tetingkap desktop (satu suis), tetikus & papan kekunci, paparan wayarles. */
public class PcModeActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.pc_title), getString(R.string.pc_sub));
        Ui.Pal p = Ui.pal(this);
        // Mod PC = Mod Tablet (susun atur tablet + bar tugas Launcher3) + tetingkap desktop, satu suis
        boolean on0 = PcMode.on(this) || PcMode.tabletOn(this);
        // dari dua suis lama: Mod Tablet sahaja hidup -> tetingkap desktop ikut (berkesan pada mula semula UI seterusnya)
        if (PcMode.tabletOn(this) && !PcMode.on(this)) PcMode.setDesktop(this, true);
        LinearLayout hero = Ui.hero(root, Ui.TONE_TERTIARY);
        TextView h = Ui.text(this, getString(on0 ? R.string.pc_on : R.string.pc_off), 22, p.onTertiaryC, false);
        hero.addView(h);
        TextView hs = Ui.text(this, getString(R.string.pc_hero_desc2), 14, Ui.alpha(p.onTertiaryC, 0.85f), false);
        hs.setPadding(0, Ui.dp(this, 8), 0, 0);
        hero.addView(hs);

        Ui.section(root, getString(R.string.pc_title));
        LinearLayout g = Ui.group(root);
        Ui.toggle(g, R.drawable.ic_m_desktop, getString(R.string.pc_enable), getString(R.string.pc_enable_sub2),
                on0, on -> {
                    h.setText(on ? R.string.pc_on : R.string.pc_off);
                    apply(on);
                });
        String[] sizes = new String[PcMode.TABLET_LABEL.length];
        for (int k = 0; k < sizes.length; k++) sizes[k] = getString(PcMode.TABLET_LABEL[k]);
        Ui.chips(g, getString(R.string.tab_size_title), sizes, PcMode.prefs(this).getInt("tablet_size", 0), i -> {
            PcMode.prefs(this).edit().putInt("tablet_size", i).apply();
            if (PcMode.tabletOn(this)) PcMode.setTablet(this, true);
        });

        Ui.section(root, getString(R.string.pc_sec_display));
        LinearLayout d = Ui.group(root);
        Ui.nav(d, R.drawable.ic_m_phone, getString(R.string.pc_cast), getString(R.string.pc_cast_sub),
                () -> open(new Intent("android.settings.CAST_SETTINGS")));
        Ui.nav(d, R.drawable.ic_m_keyboard, getString(R.string.pc_input), getString(R.string.pc_input_sub),
                () -> open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));

        Ui.note(root, getString(R.string.pc_note2));
    }

    /** android.os.SystemProperties.get (API tersembunyi; app dikecualikan dalam sysconfig). */
    static String prop(String k) {
        try {
            return (String) Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class).invoke(null, k);
        } catch (Throwable t) {
            return "?";
        }
    }

    /**
     * Servis CusRom ada: tulis kedua-dua tetapan dan terus mula semula SystemUI + pelancar ("ui").
     * Tanpa servis: tanya dahulu (sebelum ketumpatan berubah, yang membina semula halaman ini).
     */
    private void apply(boolean on) {
        if (Settings.Global.getInt(getContentResolver(), "cusrom_pc_service", 0) == 1) {
            PcMode.setDesktop(this, on);
            PcMode.setTablet(this, on);
            request("ui");
            return;
        }
        PcMode.setDesktop(this, on);
        new AlertDialog.Builder(this)
                .setTitle(on ? R.string.pc_dlg_on : R.string.pc_dlg_off)
                .setMessage(R.string.pc_dlg_msg)
                .setNegativeButton(R.string.pc_later, (x, y) -> PcMode.setTablet(this, on))
                .setPositiveButton(R.string.pc_restart, (x, y) -> { PcMode.setTablet(this, on); PcMode.reboot(this); })
                .setOnCancelListener(x -> PcMode.setTablet(this, on))
                .show();
    }

    private void request(String mode) {
        Settings.Global.putString(getContentResolver(), "cusrom_pc_apply", mode + ":" + System.currentTimeMillis());
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }
}
