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
        LinearLayout root = Ui.page(this, getString(R.string.pc_title), getString(R.string.pc_sub));
        Ui.Pal p = Ui.pal(this);
        boolean want = PcMode.on(this);

        boolean tab = PcMode.tabletOn(this);
        LinearLayout hero = Ui.hero(root, Ui.TONE_TERTIARY);
        TextView h = Ui.text(this, getString(tab ? R.string.tab_on : R.string.tab_off), 22, p.onTertiaryC, false);
        hero.addView(h);
        TextView hs = Ui.text(this, getString(R.string.tab_hero_desc), 14, Ui.alpha(p.onTertiaryC, 0.85f), false);
        hs.setPadding(0, Ui.dp(this, 8), 0, 0);
        hero.addView(hs);

        Ui.section(root, getString(R.string.tab_title));
        LinearLayout g = Ui.group(root);
        Ui.toggle(g, R.drawable.ic_m_desktop, getString(R.string.tab_enable), getString(R.string.tab_enable_sub),
                tab, on -> {
                    PcMode.setTablet(this, on);
                    h.setText(on ? R.string.tab_on : R.string.tab_off);
                });
        String[] sizes = new String[PcMode.TABLET_LABEL.length];
        for (int k = 0; k < sizes.length; k++) sizes[k] = getString(PcMode.TABLET_LABEL[k]);
        Ui.chips(g, getString(R.string.tab_size_title), sizes, PcMode.prefs(this).getInt("tablet_size", 0), i -> {
            PcMode.prefs(this).edit().putInt("tablet_size", i).apply();
            if (PcMode.tabletOn(this)) PcMode.setTablet(this, true);
        });

        // Desktop CusRom gaya Windows: bar tugas, dulang, menu Mula, pemberitahuan
        Ui.section(root, getString(R.string.pcs_sec));
        LinearLayout wg = Ui.group(root);
        Ui.toggle(wg, R.drawable.ic_m_start, getString(R.string.pcs_enable), getString(R.string.pcs_enable_sub),
                my.cusrom.assistant.pc.shell.Shell.enabled(this), on -> {
                    my.cusrom.assistant.helper.Features.put(this, my.cusrom.assistant.pc.shell.Shell.KEY, on);
                    my.cusrom.assistant.pc.shell.Shell.refresh();
                });
        boolean leftPos = my.cusrom.assistant.helper.Features.on(this, my.cusrom.assistant.pc.shell.Shell.KEY_LEFT, false);
        Ui.chips(wg, getString(R.string.pcs_pos), new String[]{getString(R.string.pcs_pos_center), getString(R.string.pcs_pos_left)},
                leftPos ? 1 : 0, i -> {
                    my.cusrom.assistant.helper.Features.prefs(this).edit()
                            .putBoolean(my.cusrom.assistant.pc.shell.Shell.KEY_LEFT, i == 1).apply();
                    my.cusrom.assistant.pc.shell.Shell.refresh();
                });
        boolean access = getSystemService(android.app.NotificationManager.class).isNotificationListenerAccessGranted(
                new android.content.ComponentName(this, my.cusrom.assistant.pc.shell.NotifListener.class));
        Ui.nav(wg, R.drawable.ic_m_bell, getString(R.string.pcs_access),
                getString(access ? R.string.pcs_access_ok : R.string.pcs_access_need),
                () -> open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        Ui.nav(wg, R.drawable.ic_m_palette, getString(R.string.iconpack_nav), getString(R.string.pcs_iconpack_sub),
                () -> open(new Intent(this, my.cusrom.assistant.theme.IconPackActivity.class)));
        Ui.note(root, getString(R.string.pcs_note));

        Ui.section(root, getString(R.string.pc_desk_title));
        LinearLayout dg = Ui.group(root);
        Ui.toggle(dg, R.drawable.ic_m_desktop, getString(R.string.pc_desk_enable), getString(R.string.pc_desk_sub),
                want, on -> {
                    PcMode.setDesktop(this, on);
                    askReboot(on);
                });

        Ui.section(root, getString(R.string.pc_sec_display));
        LinearLayout d = Ui.group(root);
        Ui.nav(d, R.drawable.ic_m_phone, getString(R.string.pc_cast), getString(R.string.pc_cast_sub),
                () -> open(new Intent("android.settings.CAST_SETTINGS")));
        Ui.nav(d, R.drawable.ic_m_keyboard, getString(R.string.pc_input), getString(R.string.pc_input_sub),
                () -> open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));

        Ui.note(root, getString(R.string.pc_note));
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
     * Tanpa reboot: servis CusRom (system_server) set prop, kemudian mula semula SystemUI +
     * launcher sahaja ("ui"), atau mula semula lembut ("soft"). Jika servis tiada, reboot biasa.
     */
    private void askReboot(boolean on) {
        boolean svc = Settings.Global.getInt(getContentResolver(), "cusrom_pc_service", 0) == 1;
        AlertDialog.Builder d = new AlertDialog.Builder(this)
                .setTitle(on ? R.string.pc_dlg_on : R.string.pc_dlg_off)
                .setNegativeButton(R.string.pc_later, null);
        if (svc) {
            d.setMessage(R.string.pc_dlg_msg2)
                    .setPositiveButton(R.string.pc_apply_now, (x, y) -> request("ui"))
                    .setNeutralButton(R.string.pc_apply_soft, (x, y) -> request("soft"));
        } else {
            d.setMessage(R.string.pc_dlg_msg)
                    .setPositiveButton(R.string.pc_restart, (x, y) -> PcMode.reboot(this));
        }
        d.show();
    }

    private void request(String mode) {
        Settings.Global.putString(getContentResolver(), "cusrom_pc_apply", mode + ":" + System.currentTimeMillis());
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }
}
