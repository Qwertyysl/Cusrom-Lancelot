package my.cusrom.assistant.lock;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.util.Set;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.ui.AppPicker;
import my.cusrom.assistant.ui.Ui;

/** Settings › Keselamatan › Kunci app */
public class AppLockActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Kunci app", "Cap jari atau PIN setiap kali dibuka");
        boolean secure = getSystemService(KeyguardManager.class).isDeviceSecure();
        if (!secure) {
            Ui.Pal p = Ui.pal(this);
            LinearLayout h = Ui.hero(root, Ui.TONE_TERTIARY);
            h.addView(Ui.text(this, "Tetapkan kunci skrin dahulu", 18, p.onTertiaryC, true));
            h.addView(Ui.text(this, "Kunci app guna PIN/corak/cap jari yang sama dengan skrin kunci.", 14, p.onTertiaryC, false));
        }
        Ui.section(root, "App dikunci");
        AppPicker.build(root, pkg -> Features.set(this, "locked").contains(pkg), (pkg, on) -> {
            Set<String> s = Features.set(this, "locked");
            if (on) s.add(pkg); else s.remove(pkg);
            Features.putSet(this, "locked", s);
            Features.sync(this);
        });
        Ui.note(root, "App kekal terbuka sehingga skrin dimatikan. Sembunyikan app dari laci: tekan lama "
                + "skrin utama › Tetapan Home › App tersembunyi.");
    }
}
