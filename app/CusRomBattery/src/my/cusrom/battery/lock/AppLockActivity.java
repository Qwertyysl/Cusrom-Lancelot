package my.cusrom.battery.lock;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.util.Set;
import my.cusrom.battery.helper.Features;
import my.cusrom.battery.ui.AppPicker;
import my.cusrom.battery.ui.Ui;

/** Settings › Keselamatan › Kunci app */
public class AppLockActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Kunci app");
        boolean secure = getSystemService(KeyguardManager.class).isDeviceSecure();
        Ui.note(root, (secure ? "" : "⚠ Tetapkan kunci skrin (PIN/corak) dahulu — kunci app guna pengesahan yang sama.\n\n")
                + "App yang ditanda memerlukan cap jari atau PIN setiap kali dibuka. Ia kekal terbuka "
                + "sehingga skrin dimatikan.\n\nUntuk sembunyikan app daripada laci app: tekan lama skrin "
                + "utama › Tetapan Home › App tersembunyi.");
        Ui.header(root, "App dikunci");
        AppPicker.build(root, pkg -> Features.set(this, "locked").contains(pkg), (pkg, on) -> {
            Set<String> s = Features.set(this, "locked");
            if (on) s.add(pkg); else s.remove(pkg);
            Features.putSet(this, "locked", s);
        });
    }

    @Override public boolean onNavigateUp() { finish(); return true; }
}
