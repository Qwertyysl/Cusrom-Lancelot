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

    /**
     * Panggilan masuk / penggera berbunyi: ada fullScreenIntent. Hanya ini yang SystemUI tidak
     * lancarkan bila heads-up dimatikan & peranti tidak terkunci (NO_FSI_NO_HUN_OR_KEYGUARD).
     */
    static boolean urgent(StatusBarNotification n) {
        return n.getNotification().fullScreenIntent != null;
    }

    /** Toast melekat yang pengguna tutup / sentuh: jangan papar semula untuk kemas kini kunci sama. */
    private final java.util.Set<String> userClosed = new java.util.HashSet<>();
    private boolean curUrgent;

    /** Pemberitahuan dibuang: tutup toast melekatnya. */
    void removed(String key) {
        userClosed.remove(key);
        alerted.remove(key);
        if (key.equals(curKey)) dismiss();
    }

    private void userClose() {
        if (curUrgent && curKey != null) userClosed.add(curKey);
        dismiss();
    }

    void show(StatusBarNotification n, NotificationListenerService.Ranking r) {
        boolean urgent = urgent(n);
        if (urgent && userClosed.contains(n.getKey())) return;
        // Jangan Ganggu: SystemUI juga menyekat FSI yang tidak lepas penapis
        if (r != null && (!r.matchesInterruptionFilter() || r.isSuspended())) return;
        if (!urgent && r != null && r.getImportance() < android.app.NotificationManager.IMPORTANCE_DEFAULT) return;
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
        box.addView(NotifPanel.card(s, n, false, this::userClose));
        LinearLayout acts = Look.row(c);
        acts.setPadding(Look.dp(c, 6), 0, Look.dp(c, 6), 0);
        int max = urgent ? 3 : 2, shown = 0;
        // CallStyle: Jawab/Tolak tiada dalam actions (dijana SystemUI semasa lukis), ambil dari extras
        android.os.Bundle ex = x.extras;
        if (ex != null) {
            android.app.PendingIntent dec = ex.getParcelable("android.declineIntent", android.app.PendingIntent.class);
            if (dec == null) dec = ex.getParcelable("android.hangUpIntent", android.app.PendingIntent.class);
            android.app.PendingIntent ans = ex.getParcelable("android.answerIntent", android.app.PendingIntent.class);
            if (dec != null) { button(c, acts, c.getString(my.cusrom.assistant.R.string.pcs_decline), dec, 0xFFE5484D); shown++; }
            if (ans != null) { button(c, acts, c.getString(my.cusrom.assistant.R.string.pcs_answer), ans, 0xFF2EA043); shown++; }
        }
        if (x.actions != null) for (Notification.Action a : x.actions) {
            if (shown >= max) break;
            if (a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) continue; // tiada balas sebaris (v1)
            if (a.actionIntent == null || a.title == null) continue;
            button(c, acts, a.title, a.actionIntent, 0);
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
            box.getChildAt(0).setOnClickListener(v -> { NotifPanel.send(c, x.fullScreenIntent); userClose(); });
        }
        cur = box;
        curKey = n.getKey();
        curUrgent = urgent;
        if (!urgent) s.h.postDelayed(hide, SHOW_MS);   // panggilan/penggera kekal sehingga dibuang
    }

    private void button(Context c, LinearLayout acts, CharSequence title, android.app.PendingIntent pi, int bg) {
        TextView b = Look.text(c, title, 12, bg != 0 ? 0xFFFFFFFF : Look.TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Look.press(c, bg != 0 ? bg : Look.TILE, 8));
        b.setOnClickListener(v -> {
            NotifPanel.send(c, pi);   // cth. Jawab: buka skrin panggilan
            userClose();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Look.dp(c, 32), 1);
        lp.leftMargin = lp.rightMargin = Look.dp(c, 3);
        acts.addView(b, lp);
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
