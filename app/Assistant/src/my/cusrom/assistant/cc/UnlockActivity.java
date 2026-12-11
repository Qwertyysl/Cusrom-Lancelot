package my.cusrom.assistant.cc;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * Pusat Kawalan di skrin kunci: tindakan yang perlu buka kunci (buka app/tetapan, senarai Wi-Fi,
 * suis sensitif) melalui aktiviti lutsinar ini. Ia meminta sistem memaparkan pengesahan
 * (PIN/corak/cap jari/wajah); hanya selepas berjaya, intent sasaran (jika ada) dibuka.
 * Tidak dieksport: hanya Assistant sendiri boleh memulakannya.
 */
public final class UnlockActivity extends Activity {
    static final String EXTRA_TARGET = "target";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km == null || !km.isKeyguardLocked()) { go(); return; }
        km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override public void onDismissSucceeded() { go(); }
            @Override public void onDismissCancelled() { finish(); }
            @Override public void onDismissError() { finish(); }
        });
    }

    private void go() {
        Intent t = getIntent().getParcelableExtra(EXTRA_TARGET, Intent.class);
        if (t != null) {
            try {
                startActivity(t.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                Log.w(Cc.TAG, "selepas buka kunci: " + e);
            }
        }
        finish();
    }
}
