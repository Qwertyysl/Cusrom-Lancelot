package my.cusrom.assistant.pc.shell;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.service.notification.StatusBarNotification;

/** Pembantu teks & tindakan pemberitahuan (pil notifikasi & panggilan). */
public final class NotifPanel {
    private NotifPanel() { }

    public static Drawable appIcon(Context c, String pkg) {
        try { return c.getPackageManager().getApplicationIcon(pkg); }
        catch (PackageManager.NameNotFoundException e) { return null; }
    }

    public static CharSequence title(StatusBarNotification n) {
        CharSequence t = n.getNotification().extras.getCharSequence(Notification.EXTRA_TITLE);
        return t == null ? "" : t;
    }

    public static CharSequence body(StatusBarNotification n) {
        CharSequence b = n.getNotification().extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (b == null) b = n.getNotification().extras.getCharSequence(Notification.EXTRA_TEXT);
        return b == null ? "" : b;
    }

    /** Hantar PendingIntent dengan kebenaran mula activity dari latar (app sistem). */
    public static void send(Context c, PendingIntent pi) {
        if (pi == null) return;
        try {
            android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
            o.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            pi.send(c, 0, null, null, null, null, o.toBundle());
        } catch (Exception ignored) { }
    }
}
