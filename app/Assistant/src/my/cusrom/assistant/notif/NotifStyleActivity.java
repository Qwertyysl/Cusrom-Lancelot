package my.cusrom.assistant.notif;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.pc.shell.NotifListener;
import my.cusrom.assistant.ui.Ui;

/** Gaya notifikasi timbul: pil CusRom (lalai) atau heads-up Android. Bertukar serta-merta. */
public class NotifStyleActivity extends Activity {
    private Ui.Row pill, android;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.pill_title), getString(R.string.pill_page_sub));
        Ui.section(root, getString(R.string.pill_style));
        LinearLayout g = Ui.group(root);
        pill = Ui.choice(g, getString(R.string.pill_style_cusrom), getString(R.string.pill_style_cusrom_sub), () -> set("cusrom"));
        android = Ui.choice(g, getString(R.string.pill_style_android), getString(R.string.pill_style_android_sub), () -> set("android"));
        Ui.note(root, getString(R.string.pill_note));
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
    }
}
