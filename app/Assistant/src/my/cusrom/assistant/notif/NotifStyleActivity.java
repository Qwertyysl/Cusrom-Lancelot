package my.cusrom.assistant.notif;

import android.app.Activity;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.Toast;
import my.cusrom.assistant.R;
import my.cusrom.assistant.cc.Cc;
import my.cusrom.assistant.cc.Glass;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.pc.shell.NotifListener;
import my.cusrom.assistant.ui.Ui;

/**
 * UI/UX: gaya notifikasi timbul (pil CusRom atau heads-up Android), Pusat Kawalan (CusRom gaya
 * iOS di leret kanan atas, atau panel Android standard) dan cip kelajuan rangkaian bar status.
 * Bertukar serta-merta.
 */
public class NotifStyleActivity extends Activity {
    private Ui.Row island, pill, android, ccCusrom, ccAndroid, ccGlass, ccSolid;
    private LinearLayout islandTypes;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.uiux_title), getString(R.string.uiux_page_sub));

        Ui.section(root, getString(R.string.cc_style));
        LinearLayout c = Ui.group(root);
        ccCusrom = Ui.choice(c, getString(R.string.cc_style_cusrom), getString(R.string.cc_style_cusrom_sub), () -> setCc(true));
        ccAndroid = Ui.choice(c, getString(R.string.cc_style_android), getString(R.string.cc_style_android_sub), () -> setCc(false));
        LinearLayout look = Ui.group(root);
        ccGlass = Ui.choice(look, getString(R.string.cc_look_glass), getString(R.string.cc_look_glass_sub), () -> setGlass(true));
        ccSolid = Ui.choice(look, getString(R.string.cc_look_solid), getString(R.string.cc_look_solid_sub), () -> setGlass(false));
        LinearLayout c2 = Ui.group(root);
        Ui.nav(c2, R.drawable.ic_m_edit, getString(R.string.cc_open), getString(R.string.cc_open_sub), () -> {
            if (Cc.openEditor()) finish();
            else Toast.makeText(this, R.string.cc_need_helper, Toast.LENGTH_LONG).show();
        });
        Ui.nav(c2, R.drawable.ic_m_refresh, getString(R.string.cc_reset_layout), null, () -> {
            Cc.resetLayout(this);
            Toast.makeText(this, R.string.cc_reset_done, Toast.LENGTH_SHORT).show();
        });
        Ui.note(root, getString(R.string.cc_note));

        // SystemUI menetapkan nilai ini bila lapisan jam kaca sudah dimuat
        if (Settings.Global.getInt(getContentResolver(), "cusrom_lock_capable", 0) == 1) {
            Ui.section(root, getString(R.string.lockscr_title));
            Ui.nav(Ui.group(root), R.drawable.ic_m_lock, getString(R.string.lockscr_title), getString(R.string.lockscr_sub),
                    () -> startActivity(new android.content.Intent(this, my.cusrom.assistant.lock.LockScreenActivity.class)));
        }

        Ui.section(root, getString(R.string.w3_title));
        Ui.nav(Ui.group(root), R.drawable.ic_m_palette, getString(R.string.w3_title), getString(R.string.w3_sub),
                () -> startActivity(new android.content.Intent(this, my.cusrom.assistant.wall.Wall3dActivity.class)));

        Ui.section(root, getString(R.string.pill_title));
        LinearLayout g = Ui.group(root);
        island = Ui.choice(g, getString(R.string.pill_style_island), getString(R.string.pill_style_island_sub), () -> set("island"));
        pill = Ui.choice(g, getString(R.string.pill_style_cusrom), getString(R.string.pill_style_cusrom_sub), () -> set("cusrom"));
        android = Ui.choice(g, getString(R.string.pill_style_android), getString(R.string.pill_style_android_sub), () -> set("android"));
        Ui.note(root, getString(R.string.pill_note));

        // jenis aktiviti pulau (media sentiasa; notifikasi ikut gaya di atas)
        Ui.section(root, getString(R.string.island_types));
        islandTypes = Ui.group(root);
        typeToggle(R.drawable.ic_m_call, R.string.island_call, "call");
        typeToggle(R.drawable.ic_m_timer, R.string.island_timer, "timer");
        typeToggle(R.drawable.ic_m_download, R.string.island_download, "download");
        typeToggle(R.drawable.ic_m_bell, R.string.island_apps, "apps");
        typeToggle(R.drawable.ic_m_bolt, R.string.island_charge, "charge");

        Ui.section(root, getString(R.string.sb_title));
        LinearLayout s = Ui.group(root);
        Ui.toggle(s, R.drawable.ic_m_wifi, getString(R.string.sb_speed), getString(R.string.sb_speed_sub),
                SpeedChip.enabled(this), on -> {
                    Features.prefs(this).edit().putBoolean(SpeedChip.KEY, on).apply();
                    SpeedChip.syncTraffic(this, false);   // mati: teks kelajuan LineageOS dipulihkan
                    MediaPill.refresh();
                });
        Ui.toggle(s, R.drawable.ic_m_cell, getString(R.string.sb_4g), getString(R.string.sb_4g_sub),
                Settings.Global.getInt(getContentResolver(), "cusrom_4g_icon", 1) == 1, on -> {
                    // servis sistem menulis tetapan operator untuk setiap SIM (dalam ~2 s)
                    try { Settings.Global.putInt(getContentResolver(), "cusrom_4g_icon", on ? 1 : 0); }
                    catch (Exception e) { Log.w("CusRomNotif", "ikon 4G", e); }
                });
        Ui.note(root, getString(R.string.sb_speed_note));
        refresh();
    }

    private void typeToggle(int icon, int title, String type) {
        Ui.toggle(islandTypes, icon, getString(title), null, HeadsUpGate.islandType(this, type), on -> {
            Features.prefs(this).edit().putBoolean("island_" + type, on).apply();
            MediaPill.refresh();
            CallUi.refresh();
        });
    }

    private void setCc(boolean on) {
        Cc.setEnabled(this, on);
        refresh();
    }

    private void setGlass(boolean on) {
        Glass.setEnabled(this, on);
        refresh();
    }

    private void set(String v) {
        Features.prefs(this).edit().putString(HeadsUpGate.KEY_STYLE, v).commit();
        HeadsUpGate.syncBatteryPct(this);
        if (!"android".equals(v)) NotifListener.ensureAccess(this);
        Pill.dropAll();
        HeadsUpGate.sync(this);
        MediaPill.refresh();
        CallUi.refresh();
        refresh();
    }

    private void refresh() {
        boolean p = HeadsUpGate.pillStyle(this), isl = HeadsUpGate.islandStyle(this);
        island.mark(isl);
        pill.mark(p && !isl);
        android.mark(!p);
        islandTypes.setAlpha(isl ? 1f : 0.5f);
        boolean cc = Cc.enabled(this);
        ccCusrom.mark(cc);
        ccAndroid.mark(!cc);
        boolean glass = Glass.enabled(this);
        ccGlass.mark(glass);
        ccSolid.mark(!glass);
    }
}
