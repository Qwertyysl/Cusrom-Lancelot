package my.cusrom.assistant.pc.shell;

import android.app.Notification;
import android.content.Context;
import android.graphics.PixelFormat;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Toast pemberitahuan bawah kanan (gaya Windows): 5 s, butang tindakan, sentuh = buka. */
final class Toasts {
    private static final long SHOW_MS = 5500;
    private final Shell s;
    private final WindowManager wm;
    private View cur;
    private String curKey;
    private final java.util.Set<String> alerted = new java.util.HashSet<>();
    private final Runnable hide = this::dismiss;

    Toasts(Shell s) {
        this.s = s;
        wm = s.svc.getSystemService(WindowManager.class);
    }

    /** Panggilan masuk / penggera: ada fullScreenIntent atau kategori panggilan/penggera. */
    static boolean urgent(StatusBarNotification n) {
        Notification x = n.getNotification();
        return x.fullScreenIntent != null
                || Notification.CATEGORY_CALL.equals(x.category) && (x.flags & Notification.FLAG_ONGOING_EVENT) != 0
                        && x.actions != null && x.actions.length >= 2
                || Notification.CATEGORY_ALARM.equals(x.category);
    }

    /** Pemberitahuan dibuang: tutup toast melekatnya. */
    void removed(String key) {
        if (key.equals(curKey)) dismiss();
    }

    void show(StatusBarNotification n, NotificationListenerService.Ranking r) {
        boolean urgent = urgent(n);
        if (!urgent && r != null && (!r.matchesInterruptionFilter()
                || r.getImportance() < android.app.NotificationManager.IMPORTANCE_DEFAULT
                || r.isSuspended())) return;
        if (n.getPackageName().equals(s.svc.getPackageName())) return;
        Notification x = n.getNotification();
        // kemas kini pemberitahuan "beri amaran sekali" (muat turun, muzik) tidak ditoast semula
        if (!urgent && (x.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0 && !alerted.add(n.getKey())) return;
        if (urgent && n.getKey().equals(curKey)) return;   // kemas kini panggilan yang sama
        if (alerted.size() > 200) alerted.clear();
        if (NotifPanel.title(n).length() == 0 && NotifPanel.body(n).length() == 0) return;
        dismiss();
        Context c = s.svc;
        LinearLayout box = Look.col(c);
        box.setPadding(Look.dp(c, 4), Look.dp(c, 4), Look.dp(c, 4), Look.dp(c, 8));
        box.setBackground(Look.round(c, Look.FLY, 12, Look.BORDER));
        box.addView(NotifPanel.card(s, n, false, this::dismiss));
        LinearLayout acts = Look.row(c);
        acts.setPadding(Look.dp(c, 6), 0, Look.dp(c, 6), 0);
        int shown = 0;
        if (x.actions != null) for (Notification.Action a : x.actions) {
            if (shown == (urgent ? 3 : 2)) break;
            if (a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) continue; // tiada balas sebaris (v1)
            if (a.actionIntent == null || a.title == null) continue;
            TextView b = Look.text(c, a.title, 12, Look.TEXT, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(Look.press(c, Look.TILE, 8));
            b.setOnClickListener(v -> {
                NotifPanel.send(c, a.actionIntent);   // cth. Jawab: buka skrin panggilan
                dismiss();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Look.dp(c, 32), 1);
            lp.leftMargin = lp.rightMargin = Look.dp(c, 3);
            acts.addView(b, lp);
            shown++;
        }
        if (shown > 0) box.addView(acts);
        box.setElevation(Look.dp(c, 10));
        int w = Math.min(c.getResources().getDisplayMetrics().widthPixels - Look.dp(c, 16), Look.dp(c, 340));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(w, -2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.x = Look.dp(c, 8);
        lp.y = s.barH + Look.dp(c, 8);
        lp.setFitInsetsTypes(0);
        lp.windowAnimations = android.R.style.Animation_Toast;
        lp.setTitle("CusRomToast");
        try { wm.addView(box, lp); } catch (Exception e) { return; }
        if (urgent) {
            box.setBackground(Look.round(c, Look.FLY, 12, Look.ACCENT));
            // sentuh kad = buka skrin penuh (skrin panggilan / penggera)
            box.getChildAt(0).setOnClickListener(v -> { NotifPanel.send(c, x.fullScreenIntent != null ? x.fullScreenIntent : x.contentIntent); dismiss(); });
        }
        cur = box;
        curKey = n.getKey();
        if (!urgent) s.h.postDelayed(hide, SHOW_MS);   // panggilan/penggera kekal sehingga dibuang
    }

    void dismiss() {
        s.h.removeCallbacks(hide);
        if (cur != null) {
            try { wm.removeViewImmediate(cur); } catch (Exception ignored) { }
            cur = null;
            curKey = null;
        }
    }
}
