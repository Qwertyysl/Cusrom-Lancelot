package my.cusrom.assistant.notif;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import my.cusrom.assistant.R;
import my.cusrom.assistant.cc.Cc;
import my.cusrom.assistant.cc.Gaya;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.pc.shell.NotifListener;
import my.cusrom.assistant.ui.Ui;
import my.cusrom.assistant.vol.Vol;

/**
 * UI/UX: gaya notifikasi timbul (pil CusRom atau heads-up Android), Pusat Kawalan (CusRom gaya
 * iOS di leret kanan atas, atau panel Android standard) dan cip kelajuan rangkaian bar status.
 * Bertukar serta-merta.
 */
public class NotifStyleActivity extends Activity {
    private Ui.Row island, pill, android, ccCusrom, ccAndroid;
    private final Ui.Row[] looks = new Ui.Row[3], recents = new Ui.Row[4];
    private LinearLayout islandTypes, volOpts;
    private final Ui.Row[] vols = new Ui.Row[7];

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.uiux_title), getString(R.string.uiux_page_sub));

        Ui.section(root, getString(R.string.cc_style));
        LinearLayout c = Ui.group(root);
        ccCusrom = Ui.choice(c, getString(R.string.cc_style_cusrom), getString(R.string.cc_style_cusrom_sub), () -> setCc(true));
        ccAndroid = Ui.choice(c, getString(R.string.cc_style_android), getString(R.string.cc_style_android_sub), () -> setCc(false));
        Ui.section(root, getString(R.string.cc_look));
        LinearLayout lk = Ui.group(root);
        int[][] ls = {{R.string.cc_look_ios, R.string.cc_look_ios_sub}, {R.string.cc_look_pixel, R.string.cc_look_pixel_sub},
                {R.string.cc_look_pill, R.string.cc_look_pill_sub}};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            looks[i] = Ui.choice(lk, getString(ls[i][0]), getString(ls[i][1]), () -> { Gaya.set(this, k); refresh(); });
        }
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

        Ui.section(root, getString(R.string.vol_title));
        LinearLayout v = Ui.group(root);
        int[] vn = {R.string.vol_android, R.string.vol_ios, R.string.vol_pixel, R.string.vol_hyper, R.string.vol_honor, R.string.vol_oneui, R.string.vol_island};
        int[] vs = {R.string.vol_android_sub, R.string.vol_ios_sub, R.string.vol_pixel_sub, R.string.vol_hyper_sub, R.string.vol_honor_sub, R.string.vol_oneui_sub, R.string.vol_island_sub};
        for (int i = 0; i < vols.length; i++) {
            final int k = i;
            vols[i] = Ui.choice(v, getString(vn[i]), getString(vs[i]), () -> { Vol.set(this, Vol.STYLE, k); refresh(); tryVol(); });
        }
        volOpts = Ui.group(root);
        volChips(R.string.vol_side, Vol.SIDE, 0, R.string.vol_right, R.string.vol_left);
        volChips(R.string.vol_size, Vol.SIZE, 1, R.string.vol_small, R.string.vol_medium, R.string.vol_large);
        volChips(R.string.vol_color, Vol.COLOR, 0, R.string.vol_color_theme, R.string.vol_color_white, R.string.vol_color_bright);
        Ui.toggle(volOpts, R.drawable.ic_m_volume, getString(R.string.vol_pct), null, Vol.get(this, Vol.PCT, 1) == 1,
                on -> { Vol.set(this, Vol.PCT, on ? 1 : 0); tryVol(); });
        Ui.note(root, getString(R.string.vol_note));

        Ui.section(root, getString(R.string.rc_title));
        LinearLayout rg = Ui.group(root);
        int[][] rs = {{R.string.rc_android, R.string.rc_android_sub}, {R.string.rc_stack, R.string.rc_stack_sub},
                {R.string.rc_big, R.string.rc_big_sub}, {R.string.rc_grid, R.string.rc_grid_sub}};
        for (int i : new int[] {1, 2, 3, 0}) recents[i] = Ui.choice(rg, getString(rs[i][0]), getString(rs[i][1]), () -> {
            try { Settings.Global.putInt(getContentResolver(), "cusrom_recents", i); }
            catch (RuntimeException e) { Log.w("CusRomRecents", "tetapan", e); }
            refresh();
        });
        TextView rn = Ui.note(root, getString(R.string.rc_note));
        new Thread(() -> {
            // launcher ROM ini mungkin belum ada gaya kita (binaan tanpa recents_styles)
            boolean ada = false;
            try {
                String l = getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME), 0).activityInfo.packageName;
                createPackageContext(l, CONTEXT_INCLUDE_CODE | CONTEXT_IGNORE_SECURITY).getClassLoader()
                        .loadClass("my.cusrom.recents.launcher.CusRomLauncherRecent");
                ada = true;
            } catch (Throwable e) { Log.i("CusRomRecents", "tiada dalam launcher: " + e); }
            if (!ada) runOnUiThread(() -> { rg.setAlpha(0.5f); rn.setText(R.string.needs_newer_build); });
        }).start();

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

    private void volChips(int title, String key, int def, int... names) {
        String[] n = new String[names.length];
        for (int i = 0; i < n.length; i++) n[i] = getString(names[i]);
        Ui.chips(volOpts, getString(title), n, Math.max(0, Math.min(n.length - 1, Vol.get(this, key, def))), i -> { Vol.set(this, key, i); tryVol(); });
    }

    /** Tunjuk panel sebaik sahaja pilihan berubah (selepas pemerhati tetapan berjalan). */
    private void tryVol() { getWindow().getDecorView().postDelayed(Vol::preview, 250); }

    private void setCc(boolean on) {
        Cc.setEnabled(this, on);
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
        int vol = Vol.get(this, Vol.STYLE, 0);
        for (int i = 0; i < vols.length; i++) vols[i].mark(vol == i);
        volOpts.setAlpha(vol == 0 ? 0.5f : 1f);
        int rc = Settings.Global.getInt(getContentResolver(), "cusrom_recents", 1);
        for (int i = 0; i < 4; i++) recents[i].mark(rc == i);
        for (int i = 0; i < 3; i++) { looks[i].mark(Gaya.get(this) == i); looks[i].view.setAlpha(cc ? 1f : 0.5f); }
    }
}
