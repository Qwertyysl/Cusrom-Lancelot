package my.cusrom.assistant.pc.shell;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

/**
 * Pendengar pemberitahuan untuk pil notifikasi CusRom (dan maklumat panggilan pendail).
 * Nama komponen dikekalkan: akses pendengar sedia ada diberi kepada komponen ini.
 */
public class NotifListener extends NotificationListenerService {
    private static final String TAG = "CusRomPill";
    private static NotifListener sInst;

    @Override
    public void onListenerConnected() {
        sInst = this;
        my.cusrom.assistant.notif.HeadsUpGate.sync(this);
    }

    @Override
    public void onListenerDisconnected() {
        if (sInst == this) sInst = null;
        my.cusrom.assistant.notif.HeadsUpGate.sync(this);   // tanpa pendengar: heads-up sistem kembali
        my.cusrom.assistant.notif.Pill.dropAll();
    }

    @Override
    public void onDestroy() {
        if (sInst == this) sInst = null;
        my.cusrom.assistant.notif.HeadsUpGate.sync(this);
        my.cusrom.assistant.notif.Pill.dropAll();
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn, RankingMap map) {
        if (!my.cusrom.assistant.notif.HeadsUpGate.pillOwns(this)) return;
        Ranking pr = new Ranking();
        my.cusrom.assistant.notif.Pill.posted(sbn, map != null && map.getRanking(sbn.getKey(), pr) ? pr : null);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap map) {
        my.cusrom.assistant.notif.Pill.removed(sbn.getKey());
    }

    public static boolean connected() { return sInst != null; }

    public static void dismiss(StatusBarNotification n) {
        NotifListener l = sInst;
        if (l != null) try { l.cancelNotification(n.getKey()); } catch (Exception ignored) { }
    }

    static boolean granted(Context c) {
        return c.getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(c, NotifListener.class));
    }

    /** Minta servis CusRom (system_server) memberi akses pendengar kepada komponen ini. */
    public static void ensureAccess(Context c) {
        if (granted(c)) return;
        try {
            android.provider.Settings.Global.putString(c.getContentResolver(), "cusrom_nls_grant",
                    "1:" + System.currentTimeMillis());
        } catch (Exception e) {
            Log.w(TAG, "akses pemberitahuan", e);
        }
    }
}
