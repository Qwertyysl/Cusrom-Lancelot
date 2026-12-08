package my.cusrom.assistant.game;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;
import my.cusrom.assistant.R;

/**
 * Trampolin tanpa UI: minta token MediaProjection lalu serah kepada ScreenRecorder.
 * Servis sistem CusRom memberi app op PROJECT_MEDIA kepada Assistant, jadi SystemUI terus
 * meluluskan tanpa dialog. Jika pemberian itu gagal, dialog kebenaran biasa muncul.
 */
public final class RecordActivity extends Activity {
    private static final int REQ = 1;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) return;   // dicipta semula: permintaan asal masih berjalan
        try {
            startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), REQ);
        } catch (Exception e) {
            Log.w(ScreenRecorder.TAG, "minta tangkapan skrin", e);
            Toast.makeText(this, R.string.rec_failed, Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override protected void onActivityResult(int req, int code, Intent data) {
        if (req == REQ && code == RESULT_OK && data != null) {
            Log.i(ScreenRecorder.TAG, "token rakaman diterima");
            ScreenRecorder.start(this, code, data);
        } else {
            Log.i(ScreenRecorder.TAG, "rakaman dibatalkan (" + code + ")");
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
