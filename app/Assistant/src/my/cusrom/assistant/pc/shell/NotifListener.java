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
        my.cusrom.assistant.cc.Cc.notifState();
        my.cusrom.assistant.notif.MediaPill.notifsChanged();
    }

    @Override
    public void onListenerDisconnected() {
        if (sInst == this) sInst = null;
        my.cusrom.assistant.notif.HeadsUpGate.sync(this);   // tanpa pendengar: heads-up sistem kembali
        my.cusrom.assistant.notif.Pill.dropAll();
        my.cusrom.assistant.cc.Cc.notifState();
        my.cusrom.assistant.notif.MediaPill.notifsChanged();   // tanpa pendengar: kiraan hilang, ikon sistem kembali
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
        my.cusrom.assistant.notif.MediaPill.notifsChanged();   // kiraan kapsul bar status
        if (!my.cusrom.assistant.notif.HeadsUpGate.pillOwns(this)) {
            // diagnosis: mesej tidak naik kerana pil/pulau tidak memegang heads-up (gaya, pembantu sistem)
            if (android.app.Notification.CATEGORY_MESSAGE.equals(sbn.getNotification().category))
                android.util.Log.i("CusRomPill", "pil tidak aktif: " + sbn.getPackageName()
                        + " gaya=" + my.cusrom.assistant.notif.HeadsUpGate.pillStyle(this)
                        + " pembantu=" + (my.cusrom.assistant.helper.SystemHelperService.get() != null));
            return;
        }
        Ranking pr = new Ranking();
        my.cusrom.assistant.notif.Pill.posted(sbn, map != null && map.getRanking(sbn.getKey(), pr) ? pr : null);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap map) {
        my.cusrom.assistant.notif.MediaPill.notifsChanged();
        my.cusrom.assistant.notif.Pill.removed(sbn.getKey());
    }

    @Override
    public void onNotificationRankingUpdate(RankingMap map) {
        my.cusrom.assistant.notif.MediaPill.notifsChanged();   // senyap/DND berubah
    }

    @Override
    public void onSilentStatusBarIconsVisibilityChanged(boolean hide) {
        my.cusrom.assistant.notif.MediaPill.notifsChanged();
    }

    public static boolean connected() { return sInst != null; }

    /** Kedudukan semasa (keterlihatan skrin kunci, kepentingan), null jika pendengar tiada. */
    public static RankingMap ranking() {
        NotifListener l = sInst;
        if (l == null) return null;
        try { return l.getCurrentRanking(); } catch (Exception e) { return null; }
    }

    /** Pemberitahuan aktif (Pusat Pemberitahuan), null jika pendengar tiada. */
    public static StatusBarNotification[] active() {
        NotifListener l = sInst;
        if (l == null) return null;
        try { return l.getActiveNotifications(); } catch (Exception e) { return null; }
    }

    /** Kosongkan semua yang boleh dikosongkan (sama seperti "Kosongkan semua" sistem). */
    public static void clearAll() {
        NotifListener l = sInst;
        if (l != null) try { l.cancelAllNotifications(); } catch (Exception ignored) { }
    }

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
