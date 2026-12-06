package my.cusrom.battery.pocket;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.Switch;
import my.cusrom.battery.helper.Features;
import my.cusrom.battery.ui.Ui;

/** Settings › Paparan › Mod poket */
public class PocketActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Mod poket");
        Switch s = new Switch(this);
        s.setText("Halang sentuhan dalam poket");
        s.setTextSize(18);
        s.setChecked(Features.on(this, "pocket", false));
        s.setOnCheckedChangeListener((v, on) -> Features.put(this, "pocket", on));
        root.addView(s);
        Ui.note(root, "Jika skrin hidup sendiri ketika phone dalam poket/beg (contoh penggera atau "
                + "notifikasi) dan sensor jarak tertutup, skrin hitam menghalang sentuhan tak sengaja "
                + "sehingga phone dikeluarkan. Tidak aktif semasa panggilan.\n\n"
                + "Perlindungan asas \"jangan bangun dalam poket\" LineageOS kekal aktif.");
    }

    @Override public boolean onNavigateUp() { finish(); return true; }
}
