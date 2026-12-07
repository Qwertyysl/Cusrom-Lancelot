package my.cusrom.assistant.keyboard;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.Toast;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** Assistant › Papan kekunci: HeliBoard (lalai CusRom) atau Gboard. */
public class KeyboardActivity extends Activity {
    private LinearLayout root;
    private int fixed;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = Ui.page(this, getString(R.string.keyboard_title), getString(R.string.keyboard_sum));
        fixed = root.getChildCount();
    }

    @Override
    protected void onResume() {
        super.onResume();
        while (root.getChildCount() > fixed) root.removeViewAt(fixed);
        build();
    }

    private void build() {
        String cur = Keyboards.current(this);
        boolean heli = Keyboards.find(this, Keyboards.HELI) != null;
        boolean gb = Keyboards.find(this, Keyboards.GBOARD) != null;

        Ui.section(root, getString(R.string.kb_sec_default));
        LinearLayout g = Ui.group(root);
        if (heli) {
            Ui.Row r = Ui.choice(g, "HeliBoard", getString(R.string.kb_heli_sub), () -> pick(Keyboards.HELI));
            r.mark(cur.equals(Keyboards.HELI));
        }
        if (gb) {
            Ui.Row r = Ui.choice(g, "Gboard", getString(R.string.kb_gboard_sub), () -> pick(Keyboards.GBOARD));
            r.mark(cur.equals(Keyboards.GBOARD));
        }
        if (!gb) {
            Ui.nav(g, R.drawable.ic_m_keyboard, getString(R.string.kb_install_gboard), getString(R.string.kb_install_gboard_sub),
                    () -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Keyboards.GBOARD))));
        }

        Ui.section(root, getString(R.string.section_settings));
        LinearLayout s = Ui.group(root);
        if (heli) {
            Ui.nav(s, R.drawable.ic_m_keyboard, getString(R.string.kb_heli_settings), getString(R.string.kb_heli_settings_sub),
                    () -> open(getPackageManager().getLaunchIntentForPackage(Keyboards.HELI)));
        }
        Ui.nav(s, R.drawable.ic_m_keyboard, getString(R.string.kb_all), getString(R.string.kb_all_sub),
                () -> open(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));

        Ui.note(root, getString(R.string.kb_note));
    }

    private void pick(String pkg) {
        if (!Keyboards.makeDefault(this, pkg)) Toast.makeText(this, R.string.kb_missing, Toast.LENGTH_SHORT).show();
        onResume();
    }

    private void open(Intent i) {
        if (i == null) return;
        try { startActivity(i); } catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }
}
