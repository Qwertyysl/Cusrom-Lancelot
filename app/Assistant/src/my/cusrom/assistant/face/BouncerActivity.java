package my.cusrom.assistant.face;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * Trampolin telus: dipaparkan atas skrin kunci, minta sistem buka pad PIN (bouncer) kemudian tamat.
 * requestDismissKeyguard hanya diterima bila aktiviti kelihatan atas skrin kunci (showWhenLocked).
 * Trust sudah ditarik sebelum ini, jadi sistem tunjuk PIN — bukan terus buka.
 */
public class BouncerActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setShowWhenLocked(true);
        // Tamat melalui panggilan balik (berjaya/batal/ralat). Jangan tamat pada onPause: pad PIN
        // boleh menjeda aktiviti & membatalkan permintaan. Had 15 s sebagai jaring keselamatan.
        h.postDelayed(this::finish, 15000);
    }

    @Override
    protected void onResume() {
        super.onResume();
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km == null || !km.isKeyguardLocked()) { finish(); return; }
        km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override public void onDismissError() { finish(); }
            @Override public void onDismissSucceeded() { finish(); }
            @Override public void onDismissCancelled() { finish(); }
        });
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
