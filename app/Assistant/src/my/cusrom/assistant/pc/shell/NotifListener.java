package my.cusrom.assistant.pc.shell;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Pendengar pemberitahuan untuk pusat pemberitahuan & toast Mod PC. Tidak menyimpan apa-apa. */
public class NotifListener extends NotificationListenerService {
    private static NotifListener sInst;

    @Override
    public void onListenerConnected() {
        sInst = this;
        Shell s = Shell.get();
        if (s != null) s.onNotifs();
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
        Shell s = Shell.get();
        if (s == null) return;
        if (!s.active()) {
            // bukan Mod PC: notifikasi pil CusRom (jika gaya itu dipilih)
            if (my.cusrom.assistant.notif.HeadsUpGate.pillOwns(this)) {
                Ranking pr = new Ranking();
                my.cusrom.assistant.notif.Pill.posted(sbn, map != null && map.getRanking(sbn.getKey(), pr) ? pr : null);
            }
            s.onNotifs();
            return;
        }
        s.onNotifs();
        if (!shown(sbn) && !Toasts.urgent(sbn)) return;
        Ranking r = new Ranking();
        if (map != null && map.getRanking(sbn.getKey(), r)) s.onPosted(sbn, r);
        else s.onPosted(sbn, null);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap map) {
        my.cusrom.assistant.notif.Pill.removed(sbn.getKey());
        Shell s = Shell.get();
        if (s != null) { s.onNotifs(); s.onRemoved(sbn); }
    }

    public static boolean connected() { return sInst != null; }

    /** Pemberitahuan yang dipaparkan: boleh dikosongkan, bukan ringkasan kumpulan. */
    static boolean shown(StatusBarNotification n) {
        Notification x = n.getNotification();
        return n.isClearable() && (x.flags & Notification.FLAG_GROUP_SUMMARY) == 0
                && (x.flags & Notification.FLAG_FOREGROUND_SERVICE) == 0;
    }

    /** Untuk pusat pemberitahuan: semua kecuali ringkasan kumpulan; berterusan dahulu, kemudian terbaru. */
    static List<StatusBarNotification> list() {
        NotifListener l = sInst;
        List<StatusBarNotification> out = new ArrayList<>();
        if (l == null) return out;
        try {
            StatusBarNotification[] a = l.getActiveNotifications();
            if (a != null) for (StatusBarNotification n : a)
                if ((n.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) == 0) out.add(n);
        } catch (Exception e) {
            Log.w(Shell.TAG, "notifs", e);
        }
        Collections.sort(out, (x, y) -> x.isClearable() != y.isClearable() ? (x.isClearable() ? 1 : -1)
                : Long.compare(y.getPostTime(), x.getPostTime()));
        return out;
    }

    /** Lencana loceng: hanya yang boleh dikosongkan. */
    static int count() {
        int n = 0;
        for (StatusBarNotification x : list()) if (shown(x)) n++;
        return n;
    }

    public static void dismiss(StatusBarNotification n) {
        NotifListener l = sInst;
        if (l != null) try { l.cancelNotification(n.getKey()); } catch (Exception ignored) { }
    }

    static void clearAll() {
        NotifListener l = sInst;
        if (l == null) return;
        for (StatusBarNotification n : list()) if (n.isClearable()) try { l.cancelNotification(n.getKey()); } catch (Exception ignored) { }
    }

    static boolean granted(Context c) {
        return c.getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(c, NotifListener.class));
    }

    /**
     * Minta servis CusRom (system_server) memberi akses pendengar kepada komponen ini
     * (MANAGE_NOTIFICATION_LISTENERS bukan untuk app sistem). Jika servis tiada, Assistant › Mod PC
     * dan pusat pemberitahuan menunjukkan butang ke tetapan akses pemberitahuan.
     */
    public static void ensureAccess(Context c) {
        if (granted(c)) return;
        try {
            android.provider.Settings.Global.putString(c.getContentResolver(), "cusrom_nls_grant",
                    "1:" + System.currentTimeMillis());
        } catch (Exception e) {
            Log.w(Shell.TAG, "akses pemberitahuan", e);
        }
    }
}
