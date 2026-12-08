package my.cusrom.assistant.pc.shell;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import my.cusrom.assistant.R;

/** Pusat pemberitahuan (sentuh jam / loceng): senarai, Kosongkan semua, tarikh. */
public final class NotifPanel {
    private NotifPanel() { }

    static View build(Shell s, int screenH) {
        Context c = s.svc;
        LinearLayout p = Look.col(c);
        int pad = Look.dp(c, 12);
        p.setPadding(pad, pad, pad, Look.dp(c, 10));
        LinearLayout hd = Look.row(c);
        hd.addView(Look.text(c, c.getString(R.string.pcs_notifs), 14, Look.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        List<StatusBarNotification> list = NotifListener.list();
        boolean anyClear = false;
        for (StatusBarNotification n : list) anyClear |= n.isClearable();
        if (anyClear) {
            TextView clr = Look.text(c, c.getString(R.string.pcs_clear_all), 12, Look.ACCENT, true);
            clr.setPadding(Look.dp(c, 8), Look.dp(c, 6), Look.dp(c, 4), Look.dp(c, 6));
            clr.setBackground(Look.press(c, 0, 8));
            clr.setOnClickListener(v -> { NotifListener.clearAll(); s.onNotifs(); });
            hd.addView(clr);
        }
        p.addView(hd);

        LinearLayout items = Look.col(c);
        if (!NotifListener.granted(c)) {
            TextView t = Look.text(c, c.getString(R.string.pcs_need_access), 12, Look.TEXT2, false);
            t.setSingleLine(false);
            t.setPadding(Look.dp(c, 4), Look.dp(c, 12), Look.dp(c, 4), Look.dp(c, 8));
            items.addView(t);
            TextView b = Look.text(c, c.getString(R.string.pcs_grant), 13, Look.ON_ACCENT, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(Look.press(c, Look.ACCENT, 99));
            b.setOnClickListener(v -> s.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
            items.addView(b, new LinearLayout.LayoutParams(-1, Look.dp(c, 38)));
        } else if (list.isEmpty()) {
            TextView t = Look.text(c, c.getString(R.string.pcs_no_notifs), 12, Look.TEXT3, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Look.dp(c, 22), 0, Look.dp(c, 22));
            items.addView(t, new LinearLayout.LayoutParams(-1, -2));
        } else {
            for (StatusBarNotification n : list) items.addView(card(s, n, true, null));
        }
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(items);
        int maxH = Math.max(Look.dp(c, 160), Math.min(screenH - s.barH - Look.dp(c, 140), Look.dp(c, 460)));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = Look.dp(c, 8);
        p.addView(sv, sl);
        sv.post(() -> {
            if (sv.getHeight() > maxH) { sl.height = maxH; sv.setLayoutParams(sl); }
        });

        View div = new View(c);
        div.setBackgroundColor(Look.BORDER);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, Math.max(1, Look.dp(c, 1)));
        dl.topMargin = Look.dp(c, 8);
        p.addView(div, dl);
        TextView date = Look.text(c, DateUtils.formatDateTime(c, System.currentTimeMillis(),
                DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_SHOW_DATE), 13, Look.TEXT, true);
        date.setPadding(Look.dp(c, 4), Look.dp(c, 8), 0, 0);
        date.setBackground(Look.press(c, 0, 6));
        date.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR);
            s.startActivity(i);
        });
        p.addView(date);
        return p;
    }

    public static Drawable appIcon(Context c, String pkg) {
        try { return c.getPackageManager().getApplicationIcon(pkg); }
        catch (PackageManager.NameNotFoundException e) { return null; }
    }

    static String appName(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (PackageManager.NameNotFoundException e) { return pkg; }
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

    static void open(Shell s, StatusBarNotification n) {
        Notification x = n.getNotification();
        s.closeFly();
        send(s.svc, x.contentIntent != null ? x.contentIntent : x.fullScreenIntent);
        if ((n.getNotification().flags & Notification.FLAG_AUTO_CANCEL) != 0) NotifListener.dismiss(n);
    }

    /** Kad pemberitahuan (juga dipakai toast; onClose != null = X hanya menutup toast). */
    static View card(Shell s, StatusBarNotification n, boolean inList, Runnable onClose) {
        Context c = s.svc;
        LinearLayout r = Look.row(c);
        r.setGravity(Gravity.TOP);
        r.setPadding(Look.dp(c, 9), Look.dp(c, 9), Look.dp(c, 6), Look.dp(c, 9));
        r.setBackground(Look.press(c, inList ? Look.CARD : 0, 10));
        ImageView ic = new ImageView(c);
        Drawable d = appIcon(c, n.getPackageName());
        if (d != null) ic.setImageDrawable(d);
        r.addView(ic, new LinearLayout.LayoutParams(Look.dp(c, 22), Look.dp(c, 22)));
        LinearLayout tx = Look.col(c);
        tx.setPadding(Look.dp(c, 9), 0, Look.dp(c, 4), 0);
        CharSequence t = title(n);
        String head = appName(c, n.getPackageName()) + (t.length() > 0 ? " · " + t : "");
        tx.addView(Look.text(c, head, 12, Look.TEXT, true));
        CharSequence b = body(n);
        if (b.length() > 0) {
            TextView bt = Look.text(c, b, 12, Look.TEXT2, false);
            bt.setSingleLine(false);
            bt.setMaxLines(inList ? 3 : 2);
            bt.setPadding(0, Look.dp(c, 3), 0, 0);
            tx.addView(bt);
        }
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout side = Look.col(c);
        side.setGravity(Gravity.END);
        side.addView(Look.text(c, DateUtils.getRelativeTimeSpanString(n.getPostTime(), System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE), 10, Look.TEXT3, false));
        ImageView x = Look.icon(c, R.drawable.ic_m_close, Look.TEXT3, 14);
        x.setPadding(Look.dp(c, 4), Look.dp(c, 4), Look.dp(c, 4), Look.dp(c, 4));
        x.setContentDescription(c.getString(R.string.pcs_dismiss));
        x.setBackground(Look.press(c, 0, 99));
        x.setOnClickListener(v -> {
            if (onClose != null) { onClose.run(); return; }
            NotifListener.dismiss(n);
            s.onNotifs();
        });
        // berterusan (muzik, muat turun, panggilan): tiada X dalam senarai
        if (onClose == null && !n.isClearable()) x.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(Look.dp(c, 24), Look.dp(c, 24));
        xl.topMargin = Look.dp(c, 4);
        side.addView(x, xl);
        r.addView(side);
        r.setOnClickListener(v -> open(s, n));
        if (inList) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = Look.dp(c, 6);
            r.setLayoutParams(lp);
        }
        return r;
    }
}
