package my.cusrom.assistant.notif;

import android.accessibilityservice.AccessibilityService;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.List;
import java.util.Locale;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.ui.Ui;

/**
 * Cip kelajuan rangkaian di atas ikon rangkaian yang membawa internet (Wi-Fi, atau isyarat SIM data).
 * Kelajuan dikira seperti NetworkTraffic LineageOS: hanya antara muka rangkaian aktif (+ v4- clat),
 * sekali sesaat, disorok di bawah 8 KB/s. Kedudukan ikon dibaca dari pokok kebolehcapaian SystemUI.
 * Teks kelajuan LineageOS dimatikan hanya selepas cip pertama kali menjumpai ikonnya, dan dipulihkan
 * bila pilihan ini dimatikan.
 */
final class SpeedChip {
    static final String KEY = "sb_speed_chip";
    private static final String KEY_APPLIED = "sb_speed_applied", KEY_SAVED = "sb_speed_saved";
    private static final String LINEAGE_MODE = "network_traffic_mode";
    private static final String SYSUI = "com.android.systemui:id/";
    private static final long SHOW_BPS = 8 * 1024;
    private static final int DOWN = 0xFF2E7D4F, UP = 0xFF2F6FB0;

    private final AccessibilityService svc;
    private final WindowManager wm;
    private final Handler h;
    private final Runnable tick = this::tick;
    private boolean running;
    private FrameLayout win;
    private WindowManager.LayoutParams lp;
    private TextView chip;
    private Rect anchor;
    private String netKey = "", lastState = "", lastText = "";
    private long lastRx = -1, lastTx = -1, lastAt;
    private int ticks, quiet;
    /** Rangkaian lalai semasa, dihantar oleh sistem apabila berubah (dahulu ditanya tiga kali sesaat). */
    private NetworkCapabilities caps;
    private LinkProperties link;
    private boolean listening;
    private final ConnectivityManager.NetworkCallback net = new ConnectivityManager.NetworkCallback() {
        private Network kini;
        @Override public void onAvailable(Network n) { if (!n.equals(kini)) { kini = n; caps = null; link = null; } }
        @Override public void onLost(Network n) { if (n.equals(kini)) { kini = null; caps = null; link = null; } }
        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) { if (n.equals(kini)) caps = c; }
        @Override public void onLinkPropertiesChanged(Network n, LinkProperties l) { if (n.equals(kini)) link = l; }
    };

    SpeedChip(AccessibilityService s, Handler h) {
        svc = s;
        wm = s.getSystemService(WindowManager.class);
        this.h = h;
    }

    static boolean enabled(Context c) { return Features.on(c, KEY, true); }

    // ---------------------------------------------------------------- tetapan LineageOS

    private static String lineageGet(ContentResolver cr, String name) {
        Bundle b = cr.call(Uri.parse("content://lineagesettings"), "GET_secure", name, null);
        return b == null ? null : b.getString("value");
    }

    private static void lineagePut(ContentResolver cr, String name, String v) {
        Bundle a = new Bundle();
        a.putString("value", v);
        cr.call(Uri.parse("content://lineagesettings"), "PUT_secure", name, a);
    }

    /**
     * Selaraskan teks kelajuan LineageOS dengan pilihan ini. Hidup: dimatikan sekali sahaja (nilai asal
     * disimpan) dan hanya bila anchored. Mati: nilai asal dipulihkan.
     */
    static void syncTraffic(Context c, boolean anchored) {
        SharedPreferences p = Features.prefs(c);
        boolean applied = p.getBoolean(KEY_APPLIED, false);
        ContentResolver cr = c.getContentResolver();
        try {
            if (!enabled(c) && applied) {
                String saved = p.getString(KEY_SAVED, null);
                if (saved != null) lineagePut(cr, LINEAGE_MODE, saved);
                p.edit().putBoolean(KEY_APPLIED, false).remove(KEY_SAVED).apply();
                Log.i(MediaPill.TAG, "laju: teks kelajuan LineageOS dipulihkan (" + saved + ")");
            } else if (enabled(c) && !applied && anchored) {
                String prev = lineageGet(cr, LINEAGE_MODE);
                lineagePut(cr, LINEAGE_MODE, "0");
                p.edit().putBoolean(KEY_APPLIED, true).putString(KEY_SAVED, prev == null ? "0" : prev).apply();
                Log.i(MediaPill.TAG, "laju: teks kelajuan LineageOS dimatikan (asal " + prev + ")");
            }
        } catch (Exception e) {
            Log.w(MediaPill.TAG, "laju: tetapan LineageOS", e);   // cuba lagi pada panggilan seterusnya
        }
    }

    // ---------------------------------------------------------------- kitaran

    /** Dipanggil setiap render: allowed = pilihan hidup, bar status kelihatan, tiada panel terbuka. */
    void update(boolean allowed) {
        if (!allowed) { stop(); return; }
        ticks = 0;   // cari semula ikon pada detik berikut
        if (!listening) {
            // kekal didaftar selagi servis hidup: panel dibuka dan ditutup berkali-kali
            svc.getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(net, h);
            listening = true;
        }
        if (!running) {
            running = true;
            lastRx = lastTx = -1;
            h.post(tick);
        }
    }

    void stop() {
        running = false;
        h.removeCallbacks(tick);
        removeWindow();
        lastRx = lastTx = -1;
        quiet = 0;
    }

    /** Servis ditutup. */
    void close() {
        stop();
        if (listening) svc.getSystemService(ConnectivityManager.class).unregisterNetworkCallback(net);
        listening = false;
    }

    private void tick() {
        if (!running) return;
        if (!svc.getSystemService(PowerManager.class).isInteractive()) { stop(); return; }
        h.postDelayed(tick, 1000);
        String iface = link == null ? null : link.getInterfaceName();
        if (iface == null || caps == null) { show(null, 0, 0); netKey = ""; return; }
        String type = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "wifi"
                : caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "mobile" : "lain";
        String key = type + "|" + iface;
        if (!key.equals(netKey)) { netKey = key; lastRx = lastTx = -1; ticks = 0; }

        long rx = bytes(iface, true), tx = bytes(iface, false), now = SystemClock.elapsedRealtime();
        long rxBps = 0, txBps = 0;
        if (lastRx >= 0 && rx >= lastRx && tx >= lastTx && now > lastAt) {
            rxBps = (rx - lastRx) * 1000 / (now - lastAt);
            txBps = (tx - lastTx) * 1000 / (now - lastAt);
        }
        lastRx = rx;
        lastTx = tx;
        lastAt = now;

        // pokok kebolehcapaian dibaca pada thread UI SystemUI: hanya apabila cip dipapar atau akan dipapar
        if (chip == null && Math.max(rxBps, txBps) < SHOW_BPS) ticks = 0;
        else if (ticks++ % 5 == 0) {
            anchor = findIcon(type);
            if (anchor != null) syncTraffic(svc, true);
        }
        show(anchor, rxBps, txBps);
    }

    private static long bytes(String iface, boolean rx) {
        long a = rx ? TrafficStats.getRxBytes(iface) : TrafficStats.getTxBytes(iface);
        long b = rx ? TrafficStats.getRxBytes("v4-" + iface) : TrafficStats.getTxBytes("v4-" + iface);
        return Math.max(0, a) + Math.max(0, b);
    }

    // ---------------------------------------------------------------- ikon sauh

    private int dp(float v) { return Ui.dp(svc, v); }

    private int statusBarH() {
        int id = svc.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? svc.getResources().getDimensionPixelSize(id) : dp(24);
    }

    /**
     * Ikon rangkaian sebenar dalam bar status. Wi-Fi: wifi_signal. Data: kumpulan mobile_combo yang
     * memaparkan jenis rangkaian (4G/5G; SystemUI hanya tunjuk untuk SIM data), ikon mobile_signal
     * di dalamnya; jika tiada label jenis, mobile_signal pertama.
     */
    private Rect findIcon(String type) {
        String st;
        Rect out = null;
        try {
            AccessibilityNodeInfo root = statusBarRoot();
            if (root == null) st = "bar status tidak dijumpai";
            else if (type.equals("lain")) {
                out = visible(root, "wifi_signal");
                if (out == null) out = visible(root, "mobile_signal");
                st = out == null ? "rangkaian lain, tiada ikon" : "rangkaian lain";
            } else if (type.equals("wifi")) {
                out = visible(root, "wifi_signal");
                st = out == null ? "wifi_signal tidak dijumpai" : "wifi_signal";
            } else {
                List<AccessibilityNodeInfo> combos = root.findAccessibilityNodeInfosByViewId(SYSUI + "mobile_combo");
                int sims = 0;
                for (AccessibilityNodeInfo cb : combos) {
                    if (!cb.isVisibleToUser()) continue;
                    sims++;
                    if (out == null && visible(cb, "mobile_type") != null) out = visible(cb, "mobile_signal");
                }
                if (out != null) st = "mobile_signal SIM data (" + sims + " SIM)";
                else {
                    out = visible(root, "mobile_signal");
                    st = out == null ? "mobile_signal tidak dijumpai (" + sims + " SIM)"
                            : "mobile_signal pertama (" + sims + " SIM, tiada label jenis)";
                }
            }
        } catch (Throwable t) {
            st = "ralat " + t.getClass().getSimpleName();
        }
        if (!st.equals(lastState)) { Log.i(MediaPill.TAG, "laju: sauh " + st); lastState = st; }
        return out;
    }

    private AccessibilityNodeInfo statusBarRoot() {
        List<AccessibilityWindowInfo> ws = svc.getWindows();
        if (ws == null) return null;
        int sb = statusBarH(), sw = svc.getResources().getDisplayMetrics().widthPixels;
        Rect b = new Rect();
        for (AccessibilityWindowInfo w : ws) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_SYSTEM) continue;
            w.getBoundsInScreen(b);
            if (b.top > 0 || b.height() > sb * 2 || b.width() < sw / 2) continue;
            AccessibilityNodeInfo r = w.getRoot();
            if (r != null) return r;
        }
        return null;
    }

    private Rect visible(AccessibilityNodeInfo in, String id) {
        int sb = statusBarH();
        for (AccessibilityNodeInfo x : in.findAccessibilityNodeInfosByViewId(SYSUI + id)) {
            if (!x.isVisibleToUser()) continue;
            Rect r = new Rect();
            x.getBoundsInScreen(r);
            if (!r.isEmpty() && r.bottom <= sb) return r;
        }
        return null;
    }

    // ---------------------------------------------------------------- paparan

    static String fmt(long bps) {
        if (bps >= 1024 * 1024) {
            float m = bps / (1024f * 1024f);
            return m >= 10 ? String.format(Locale.ROOT, "%dM", (int) m) : String.format(Locale.ROOT, "%.1fM", m);
        }
        return (bps / 1024) + "K";
    }

    /** Teks dikemas kini setiap saat tanpa ubah susun atur tetingkap; tetingkap hanya bergerak bila ikon bergerak. */
    private void show(Rect a, long rx, long tx) {
        long top = Math.max(rx, tx);
        quiet = top >= SHOW_BPS ? 0 : quiet + 1;
        if (a == null || quiet >= 3 || (chip == null && top < SHOW_BPS)) { removeWindow(); return; }
        boolean down = rx >= tx;
        String txt = (down ? "↓" : "↑") + fmt(top);
        int winW = dp(44), x = a.centerX() - winW / 2, y = Math.max(0, a.top - dp(5));
        if (win == null) {
            win = new FrameLayout(svc);
            win.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            chip = new TextView(svc);
            chip.setTextSize(7.5f);
            chip.setTextColor(0xFFFFFFFF);
            chip.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 700, false));
            chip.setIncludeFontPadding(false);
            chip.setFontFeatureSettings("tnum");
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(3), 0, dp(3), 0);
            chip.setSingleLine(true);
            win.addView(chip, new FrameLayout.LayoutParams(-2, dp(11), Gravity.CENTER_HORIZONTAL | Gravity.TOP));
            lp = new WindowManager.LayoutParams(winW, dp(11), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
            lp.setFitInsetsTypes(0);
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.setTitle("CusRomSpeedChip");
            lp.x = x;
            lp.y = y;
            try { wm.addView(win, lp); } catch (Exception e) { Log.w(MediaPill.TAG, "laju: tetingkap", e); win = null; chip = null; return; }
            Log.i(MediaPill.TAG, "laju: cip dipapar di (" + x + "," + y + ") ikon=" + a.toShortString());
        } else if (lp.x != x || lp.y != y) {
            lp.x = x;
            lp.y = y;
            try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
        }
        if (!txt.equals(lastText)) {
            chip.setText(txt);
            GradientDrawable g = new GradientDrawable();
            g.setColor(down ? DOWN : UP);
            g.setCornerRadius(dp(5.5f));
            chip.setBackground(g);
            lastText = txt;
        }
    }

    private void removeWindow() {
        if (win != null && win.getParent() != null) try { wm.removeViewImmediate(win); } catch (Exception ignored) { }
        win = null;
        chip = null;
        lastText = "";
    }
}
