package my.cusrom.assistant.notif;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.Toast;
import my.cusrom.assistant.R;
import my.cusrom.assistant.cc.Cc;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.pc.shell.NotifListener;
import my.cusrom.assistant.ui.Ui;

/**
 * UI/UX: gaya notifikasi timbul (pil CusRom atau heads-up Android) dan Pusat Kawalan (CusRom gaya
 * iOS: kawalan di kanan, pemberitahuan di kiri; atau panel Android standard). Bertukar serta-merta.
 */
public class NotifStyleActivity extends Activity {
    private Ui.Row pill, android, ccCusrom, ccAndroid, ncCusrom, ncAndroid, lsCusrom, lsAndroid;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.uiux_title), getString(R.string.uiux_page_sub));

        Ui.section(root, getString(R.string.cc_style));
        LinearLayout c = Ui.group(root);
        ccCusrom = Ui.choice(c, getString(R.string.cc_style_cusrom), getString(R.string.cc_style_cusrom_sub), () -> setCc(true));
        ccAndroid = Ui.choice(c, getString(R.string.cc_style_android), getString(R.string.cc_style_android_sub), () -> setCc(false));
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

        Ui.section(root, getString(R.string.nc_style));
        LinearLayout n = Ui.group(root);
        ncCusrom = Ui.choice(n, getString(R.string.nc_style_cusrom), getString(R.string.nc_style_cusrom_sub), () -> setNc(true));
        ncAndroid = Ui.choice(n, getString(R.string.nc_style_android), getString(R.string.nc_style_android_sub), () -> setNc(false));

        Ui.section(root, getString(R.string.ls_title));
        LinearLayout l = Ui.group(root);
        lsCusrom = Ui.choice(l, getString(R.string.ls_cusrom), getString(R.string.ls_cusrom_sub), () -> setLs(true));
        lsAndroid = Ui.choice(l, getString(R.string.ls_android), getString(R.string.ls_android_sub), () -> setLs(false));

        Ui.section(root, getString(R.string.pill_title));
        LinearLayout g = Ui.group(root);
        pill = Ui.choice(g, getString(R.string.pill_style_cusrom), getString(R.string.pill_style_cusrom_sub), () -> set("cusrom"));
        android = Ui.choice(g, getString(R.string.pill_style_android), getString(R.string.pill_style_android_sub), () -> set("android"));
        Ui.note(root, getString(R.string.pill_note));
        refresh();
    }

    private void setCc(boolean on) {
        Cc.setEnabled(this, on);
        refresh();
    }

    private void setLs(boolean on) {
        my.cusrom.assistant.lockscreen.Ls.setEnabled(this, on);
        refresh();
    }

    private void setNc(boolean on) {
        Cc.setNcEnabled(this, on);
        refresh();
    }

    private void set(String v) {
        Features.prefs(this).edit().putString(HeadsUpGate.KEY_STYLE, v).apply();
        if ("cusrom".equals(v)) NotifListener.ensureAccess(this);
        else Pill.dropAll();
        HeadsUpGate.sync(this);
        refresh();
    }

    private void refresh() {
        boolean p = HeadsUpGate.pillStyle(this);
        pill.mark(p);
        android.mark(!p);
        boolean cc = Cc.enabled(this);
        ccCusrom.mark(cc);
        ccAndroid.mark(!cc);
        boolean nc = Cc.ncEnabled(this);
        ncCusrom.mark(nc);
        ncAndroid.mark(!nc);
        boolean ls = my.cusrom.assistant.lockscreen.Ls.enabled(this);
        lsCusrom.mark(ls);
        lsAndroid.mark(!ls);
    }
}
