package my.cusrom.assistant.lock;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.util.Set;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.ui.AppPicker;
import my.cusrom.assistant.ui.Ui;

/** Settings › Keselamatan › Kunci app */
public class AppLockActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.applock_title), getString(R.string.applock_sub));
        boolean secure = getSystemService(KeyguardManager.class).isDeviceSecure();
        if (!secure) {
            Ui.Pal p = Ui.pal(this);
            LinearLayout h = Ui.hero(root, Ui.TONE_TERTIARY);
            h.addView(Ui.text(this, getString(R.string.applock_set_lock), 18, p.onTertiaryC, true));
            h.addView(Ui.text(this, getString(R.string.applock_set_lock_sub), 14, p.onTertiaryC, false));
        }
        Ui.section(root, getString(R.string.applock_sec_locked));
        AppPicker.build(root, pkg -> Features.set(this, "locked").contains(pkg), (pkg, on) -> {
            Set<String> s = Features.set(this, "locked");
            if (on) s.add(pkg); else s.remove(pkg);
            Features.putSet(this, "locked", s);
            Features.sync(this);
        });
        Ui.note(root, getString(R.string.applock_note));
    }
}
