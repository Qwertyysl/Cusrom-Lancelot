package my.cusrom.assistant.call;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.lang.reflect.Method;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/**
 * Rakaman panggilan (Dialer Lineage). Malaysia dibenarkan oleh overlay statik
 * my.cusrom.overlay.dialer.rec; skrin ini hanya memilih sumber audio:
 *  - Talian (VOICE_CALL, lalai Dialer) — kedua-dua pihak jika HAL MediaTek menyokongnya
 *  - Mikrofon (MIC) — hidupkan overlay my.cusrom.overlay.dialer.mic; pihak sana jelas hanya
 *    dengan pembesar suara. Dialer baca nilai setiap kali rakaman bermula -> tiada restart.
 */
public class CallRecordActivity extends Activity {
    static final String TAG = "CusRomCallRec";
    static final String MIC_OVERLAY = "my.cusrom.overlay.dialer.mic";
    private Ui.Row lineRow, micRow;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.callrec_title), getString(R.string.callrec_sub));
        if (!getSharedPreferences("callrec", MODE_PRIVATE).getBoolean("ack", false)) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.callrec_warn_title)
                    .setMessage(R.string.callrec_warn)
                    .setCancelable(false)
                    .setPositiveButton(R.string.callrec_warn_ok, (d, w) ->
                            getSharedPreferences("callrec", MODE_PRIVATE).edit().putBoolean("ack", true).apply())
                    .setNegativeButton(android.R.string.cancel, (d, w) -> finish())
                    .show();
        }
        Ui.section(root, getString(R.string.callrec_source));
        LinearLayout g = Ui.group(root);
        lineRow = Ui.choice(g, getString(R.string.callrec_line), getString(R.string.callrec_line_sub), () -> pick(false));
        micRow = Ui.choice(g, getString(R.string.callrec_mic), getString(R.string.callrec_mic_sub), () -> pick(true));
        LinearLayout g2 = Ui.group(root);
        Ui.nav(g2, R.drawable.ic_m_phone, getString(R.string.callrec_dialer), getString(R.string.callrec_dialer_sub), () -> {
            try {
                startActivity(new Intent("android.telecom.action.SHOW_CALL_SETTINGS"));
            } catch (Exception e) {
                Toast.makeText(this, R.string.callrec_dialer_missing, Toast.LENGTH_SHORT).show();
            }
        });
        Ui.note(root, getString(R.string.callrec_note));
        mark();
    }

    private void pick(boolean mic) {
        if (!setMic(this, mic)) Toast.makeText(this, R.string.callrec_failed, Toast.LENGTH_LONG).show();
        mark();
    }

    private void mark() {
        boolean mic = micOn(this);
        lineRow.mark(!mic);
        micRow.mark(mic);
    }

    /** OverlayManager (@SystemApi, CHANGE_OVERLAY_PACKAGES) melalui reflection. */
    static boolean setMic(Context c, boolean on) {
        try {
            Object om = c.getSystemService("overlay");
            Method m = om.getClass().getMethod("setEnabled", String.class, boolean.class, UserHandle.class);
            m.invoke(om, MIC_OVERLAY, on, Process.myUserHandle());
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "overlay", t);
            return false;
        }
    }

    static boolean micOn(Context c) {
        try {
            Object om = c.getSystemService("overlay");
            Object info = om.getClass().getMethod("getOverlayInfo", String.class, UserHandle.class)
                    .invoke(om, MIC_OVERLAY, Process.myUserHandle());
            return info != null && (Boolean) info.getClass().getMethod("isEnabled").invoke(info);
        } catch (Throwable t) {
            return false;
        }
    }
}
