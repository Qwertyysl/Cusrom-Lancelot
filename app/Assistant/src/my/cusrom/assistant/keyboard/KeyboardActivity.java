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
        root = Ui.page(this, "Papan kekunci", "HeliBoard atau Gboard");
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

        Ui.section(root, "Papan kekunci lalai");
        LinearLayout g = Ui.group(root);
        if (heli) {
            Ui.Row r = Ui.choice(g, "HeliBoard", "Ringan, tanpa iklan & tanpa internet · taip luncur", () -> pick(Keyboards.HELI));
            r.mark(cur.equals(Keyboards.HELI));
        }
        if (gb) {
            Ui.Row r = Ui.choice(g, "Gboard", "Papan kekunci Google · cadangan pintar & suara", () -> pick(Keyboards.GBOARD));
            r.mark(cur.equals(Keyboards.GBOARD));
        }
        if (!gb) {
            Ui.nav(g, R.drawable.ic_m_keyboard, "Pasang Gboard", "Dari Play Store, kemudian jadikan lalai di sini",
                    () -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Keyboards.GBOARD))));
        }

        Ui.section(root, "Tetapan");
        LinearLayout s = Ui.group(root);
        if (heli) {
            Ui.nav(s, R.drawable.ic_m_keyboard, "Tetapan HeliBoard", "Tema, susun atur, kamus, taip luncur",
                    () -> open(getPackageManager().getLaunchIntentForPackage(Keyboards.HELI)));
        }
        Ui.nav(s, R.drawable.ic_m_keyboard, "Semua papan kekunci", "Urus papan kekunci yang dihidupkan",
                () -> open(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));

        Ui.note(root, "HeliBoard ialah papan kekunci lalai CusRom: versi ringan yang sumber terbuka, tiada "
                + "iklan dan tidak menghantar data ke mana-mana. Untuk Bahasa Melayu, buka Tetapan HeliBoard › "
                + "Bahasa & susun atur.\n\nGboard tidak boleh dimasukkan dalam ROM (app milik Google), jadi "
                + "pasang dari Play Store. Gboard Go (versi lite) hanya tersedia untuk peranti Android Go.");
    }

    private void pick(String pkg) {
        if (!Keyboards.makeDefault(this, pkg)) Toast.makeText(this, "Papan kekunci tiada", Toast.LENGTH_SHORT).show();
        onResume();
    }

    private void open(Intent i) {
        if (i == null) return;
        try { startActivity(i); } catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }
}
