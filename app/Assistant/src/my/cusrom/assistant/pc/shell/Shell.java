package my.cusrom.assistant.pc.shell;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.LauncherApps;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;
import my.cusrom.assistant.R;
import my.cusrom.assistant.charge.ChargeGuard;
import my.cusrom.assistant.helper.Features;

/**
 * Desktop CusRom gaya Windows (Mod PC): bar tugas sendiri di atas bar tugas Trebuchet, dulang sistem,
 * menu Mula, tetapan pantas, pusat pemberitahuan & toast. Tetingkap TYPE_ACCESSIBILITY_OVERLAY milik
 * SystemHelperService.
 *
 * Bar status atas dikosongkan & leret ke bawah dimatikan dengan StatusBarManager.disable() dari proses
 * ini: rekod itu terikat pada binder proses kita, jadi jika Assistant mati sistem memulihkannya sendiri
 * (telefon tidak tersangkut tanpa panel). Heads-up dimatikan melalui tetapan (bukan
 * DISABLE_NOTIFICATION_ALERTS, yang turut membisukan bunyi pemberitahuan).
 *
 * Digantung (bar status kembali biasa) bila: skrin mati/terkunci, game di depan. Disorok sementara
 * bila papan kekunci terbuka atau app skrin penuh menyorok bar sistem.
 */
public final class Shell implements Bar.Host {
    static final String TAG = "CusRomShell";
    public static final String KEY = "pc_shell", KEY_LEFT = "pc_shell_left";
    private static final String HU_PREV = "pc_hu_prev";
    static final int NONE = 0, START = 1, QUICK = 2, NOTIF = 3;

    private static Shell sInst;
    private String lastErr = "";
    final AccessibilityService svc;
    private final WindowManager wm;
    final Handler h = new Handler(Looper.getMainLooper());
    private FrameLayout barWin;
    private WindowManager.LayoutParams barLp;
    Bar bar;
    private FrameLayout fly;
    private int open = NONE;
    private Toasts toasts;
    int barH;
    private boolean flagsOn, hiddenTransient, registered;
    private final Runnable appsJob = this::refreshApps;
    private final Runnable tickJob = new Runnable() {
        @Override public void run() {
            if (bar != null) bar.tick();
            h.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 50);
        }
    };

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (bar == null) return;
            String a = i.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(a)) {
                int lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0), sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int st = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
                bar.setBattery(sc > 0 ? lvl * 100 / sc : lvl, st == BatteryManager.BATTERY_STATUS_CHARGING
                        || st == BatteryManager.BATTERY_STATUS_FULL);
            } else if (Intent.ACTION_TIME_CHANGED.equals(a) || Intent.ACTION_TIMEZONE_CHANGED.equals(a)) {
                bar.tick();
            } else if (WifiManager.WIFI_STATE_CHANGED_ACTION.equals(a) || WifiManager.NETWORK_STATE_CHANGED_ACTION.equals(a)) {
                bar.setWifi(svc.getSystemService(WifiManager.class).isWifiEnabled());
            } else {
                syncVolume();
            }
        }
    };

    private final LauncherApps.Callback pkgCb = new LauncherApps.Callback() {
        @Override public void onPackageRemoved(String p, UserHandle u) { changed(); }
        @Override public void onPackageAdded(String p, UserHandle u) { changed(); }
        @Override public void onPackageChanged(String p, UserHandle u) { changed(); }
        @Override public void onPackagesAvailable(String[] p, UserHandle u, boolean r) { changed(); }
        @Override public void onPackagesUnavailable(String[] p, UserHandle u, boolean r) { changed(); }
        private void changed() { Apps.clearIcons(); scheduleApps(); }
    };

    public Shell(AccessibilityService s) {
        svc = s;
        wm = s.getSystemService(WindowManager.class);
        sInst = this;
        restoreHeadsUp(); // pulih jika proses terdahulu mati semasa Mod PC
        update();
    }

    public static Shell get() { return sInst; }

    /** Keadaan bar tugas: dilog bila berubah (adb logcat -s CusRomShell). */
    private String state = "off";
    private void setState(String v) {
        if (v.equals(state)) return;
        state = v;
        android.util.Log.i("CusRomShell", "bar tugas: " + v);
    }

    static SharedPreferences prefs(Context c) { return Features.prefs(c); }

    public static boolean enabled(Context c) { return prefs(c).getBoolean(KEY, false); }

    /** Tetapan berubah (dari Assistant › Mod PC): bina semula. */
    public static void refresh() {
        Shell s = sInst;
        if (s == null) return;
        s.h.post(() -> { s.hide(); s.update(); });
    }

    // ---------------------------------------------------------------- kitaran hayat

    public void onScreen(String action) {
        h.post(() -> {
            if (Intent.ACTION_SCREEN_OFF.equals(action)) closeFly();
            update();
        });
    }

    /** Tetingkap depan berubah (selepas Game Space dikemas kini). */
    public void onWindow() {
        h.post(this::update);
        // Bypass charging/Game Space melepaskan keadaan game selepas 1.5 s: semak semula
        h.removeCallbacks(lateUpdate);
        h.postDelayed(lateUpdate, 2000);
        scheduleApps();
    }

    private final Runnable lateUpdate = this::update;

    /** Pek ikon Mod PC ditukar (Assistant › Pek ikon). */
    public static void iconsChanged() {
        Apps.clearIcons();
        Shell s = sInst;
        if (s != null) s.h.post(() -> { s.refreshApps(); if (s.open == START) s.closeFly(); });
    }

    private void update() {
        boolean en = enabled(svc), on = svc.getSystemService(android.os.PowerManager.class).isInteractive(),
                lk = svc.getSystemService(KeyguardManager.class).isKeyguardLocked(), game = ChargeGuard.get(svc).inGame();
        boolean want = en && on && !lk && !game;
        if (want) show(); else hide();
        if (!want) setState(!en ? "off" : !on ? "screen off" : lk ? "locked" : "game");
        else if (barWin == null) setState("failed: " + lastErr);
        else if (!hiddenTransient) setState("shown");
    }

    public void stop() {
        h.removeCallbacks(lateUpdate);
        hide();
        if (sInst == this) sInst = null;
    }

    private void show() {
        if (barWin != null) return;
        Context c = svc;
        Look.load(c);
        // skrin sempit (< 600dp, cth telefon potret): susunan tengah tak muat bersama dulang -> kiri
        boolean left = prefs(c).getBoolean(KEY_LEFT, false)
                || c.getResources().getConfiguration().screenWidthDp < 600;
        boolean nav3 = Settings.Secure.getInt(c.getContentResolver(), "navigation_mode", 2) == 0;
        bar = new Bar(c, this, left, nav3);
        barWin = new FrameLayout(c) {
            private int lastW = getResources().getConfiguration().screenWidthDp;
            @Override protected void onConfigurationChanged(android.content.res.Configuration cfg) {
                super.onConfigurationChanged(cfg);
                if (cfg.screenWidthDp != lastW) {   // putaran / Mod Tablet: bina semula susunan
                    lastW = cfg.screenWidthDp;
                    h.post(() -> { hide(); update(); });
                }
            }
        };
        barWin.addView(bar, new FrameLayout.LayoutParams(-1, -1));
        barH = Look.dp(c, 48);
        barLp = new WindowManager.LayoutParams(-1, barH, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        barLp.gravity = Gravity.BOTTOM;
        barLp.setFitInsetsTypes(0);
        barLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        barLp.setTitle("CusRomTaskbar");
        barWin.setOnApplyWindowInsetsListener((v, ins) -> { onInsets(ins); return ins; });
        try {
            wm.addView(barWin, barLp);
        } catch (Exception e) {
            Log.e(TAG, "bar", e);
            lastErr = e.getClass().getSimpleName() + ": " + e.getMessage();
            barWin = null; bar = null;
            return;
        }
        if (!registered) {
            IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            f.addAction(Intent.ACTION_TIME_CHANGED);
            f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
            f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
            f.addAction("android.media.VOLUME_CHANGED_ACTION");
            f.addAction(AudioManager.RINGER_MODE_CHANGED_ACTION);
            Intent sticky = c.registerReceiver(rx, f, Context.RECEIVER_EXPORTED);
            c.getSystemService(LauncherApps.class).registerCallback(pkgCb, h);
            registered = true;
            if (sticky != null) rx.onReceive(c, sticky);
        }
        bar.setWifi(c.getSystemService(WifiManager.class).isWifiEnabled());
        syncVolume();
        h.post(tickJob);
        setSystemUi(true);
        NotifListener.ensureAccess(c);
        toasts = new Toasts(this);
        onNotifs();
        refreshApps();
    }

    private void hide() {
        closeFly();
        if (toasts != null) { toasts.dismiss(); toasts = null; }
        h.removeCallbacks(tickJob);
        h.removeCallbacks(appsJob);
        h.removeCallbacks(lateUpdate);
        if (registered) {
            try { svc.unregisterReceiver(rx); } catch (Exception ignored) { }
            try { svc.getSystemService(LauncherApps.class).unregisterCallback(pkgCb); } catch (Exception ignored) { }
            registered = false;
        }
        if (barWin != null) {
            try { wm.removeViewImmediate(barWin); } catch (Exception ignored) { }
            barWin = null; bar = null;
        }
        hiddenTransient = false;
        setSystemUi(false);
    }

    /** Tinggi bar = inset bar tugas Trebuchet (yang menolak app ke atas); sorok bila IME / skrin penuh. */
    private void onInsets(WindowInsets ins) {
        if (barWin == null) return;
        int nav = ins.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom;
        int want = nav >= Look.dp(svc, 40) ? nav : Look.dp(svc, 48);
        // Skrin penuh = bar status DAN bar navigasi tersorok. Bar tugas Trebuchet "transient" (tablet,
        // navigasi gerak isyarat) melaporkan bar navigasi tak kelihatan di laman utama — jika ikut itu
        // sahaja, bar CusRom tersorok selama-lamanya.
        boolean full = !ins.isVisible(WindowInsets.Type.statusBars()) && !ins.isVisible(WindowInsets.Type.navigationBars());
        boolean hideNow = ins.isVisible(WindowInsets.Type.ime()) || full;
        setState(hideNow ? (full ? "hidden: full screen" : "hidden: keyboard") : "shown");
        boolean changed = false;
        if (want != barH) { barH = want; barLp.height = want; changed = true; }
        if (hideNow != hiddenTransient) {
            hiddenTransient = hideNow;
            bar.setVisibility(hideNow ? View.INVISIBLE : View.VISIBLE);
            if (hideNow) {
                barLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                // papan kekunci untuk kotak cari menu Mula sendiri: jangan tutup menu
                if (!(open == START && ins.isVisible(WindowInsets.Type.ime()))) closeFly();
            } else {
                barLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            }
            changed = true;
        }
        if (changed) try { wm.updateViewLayout(barWin, barLp); } catch (Exception ignored) { }
    }

    // ---------------------------------------------------------------- bar status & heads-up

    private void setSystemUi(boolean on) {
        if (on == flagsOn) return;
        flagsOn = on;
        try {
            Object sbm = svc.getSystemService("statusbar");
            Class<?> k = Class.forName("android.app.StatusBarManager");
            int f1 = 0, f2 = 0;
            if (on) {
                for (String n : new String[]{"DISABLE_EXPAND", "DISABLE_NOTIFICATION_ICONS", "DISABLE_SYSTEM_INFO",
                        "DISABLE_CLOCK"}) f1 |= k.getField(n).getInt(null);
                for (String n : new String[]{"DISABLE2_QUICK_SETTINGS", "DISABLE2_SYSTEM_ICONS",
                        "DISABLE2_NOTIFICATION_SHADE"}) f2 |= k.getField(n).getInt(null);
            }
            k.getMethod("disable", int.class).invoke(sbm, f1);
            k.getMethod("disable2", int.class).invoke(sbm, f2);
        } catch (Throwable t) {
            Log.e(TAG, "statusbar", t);
        }
        syncHeadsUp();
    }

    /**
     * Heads-up dimatikan hanya bila shell aktif DAN pendengar pemberitahuan bersambung: toast kita
     * (termasuk panggilan masuk) bergantung padanya. Tanpa pendengar, heads-up SystemUI kekal.
     */
    void syncHeadsUp() {
        if (Looper.myLooper() != h.getLooper()) { h.post(this::syncHeadsUp); return; }
        ContentResolver cr = svc.getContentResolver();
        try {
            if (flagsOn && NotifListener.connected()) {
                if (!prefs(svc).contains(HU_PREV))
                    prefs(svc).edit().putInt(HU_PREV, Settings.Global.getInt(cr, "heads_up_notifications_enabled", 1)).commit();
                Settings.Global.putInt(cr, "heads_up_notifications_enabled", 0);
            } else {
                restoreHeadsUp();
            }
        } catch (Exception e) {
            Log.w(TAG, "heads-up", e);
        }
    }

    private void restoreHeadsUp() {
        SharedPreferences p = prefs(svc);
        if (!p.contains(HU_PREV)) return;
        try {
            Settings.Global.putInt(svc.getContentResolver(), "heads_up_notifications_enabled", p.getInt(HU_PREV, 1));
            p.edit().remove(HU_PREV).commit();
        } catch (Exception e) {
            Log.w(TAG, "heads-up restore", e);
        }
    }

    // ---------------------------------------------------------------- data

    void scheduleApps() {
        h.removeCallbacks(appsJob);
        h.postDelayed(appsJob, 250);
    }

    private void refreshApps() {
        if (bar == null) return;
        my.cusrom.assistant.helper.SystemHelperService s = my.cusrom.assistant.helper.SystemHelperService.get();
        bar.setApps(Apps.taskbar(svc, s == null ? "" : s.foreground()));
    }

    void syncVolume() {
        if (bar == null) return;
        AudioManager am = svc.getSystemService(AudioManager.class);
        bar.setMuted(am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0);
    }

    /** Pemberitahuan berubah (NotifListener). */
    void onNotifs() {
        h.post(() -> {
            if (bar != null) bar.setCount(NotifListener.count());
            if (open == NOTIF && fly != null) showFly(NOTIF, false);
        });
    }

    void onPosted(StatusBarNotification sbn, NotificationListenerService.Ranking r) {
        h.post(() -> {
            if (bar == null || toasts == null) return;
            // panggilan masuk / penggera (fullScreenIntent): heads-up dimatikan & peranti tidak
            // terkunci -> SystemUI tidak melancarkannya. Toast melekat dengan semua tindakan.
            if (Toasts.urgent(sbn)) { toasts.show(sbn, r); return; }
            if (hiddenTransient || open == NOTIF) return;
            toasts.show(sbn, r);
        });
    }

    void onRemoved(StatusBarNotification sbn) {
        h.post(() -> { if (toasts != null) toasts.removed(sbn.getKey()); });
    }

    // ---------------------------------------------------------------- panel terapung

    private void toggle(int which, boolean focus) {
        if (open == which) { closeFly(); return; }
        showFly(which, focus);
    }

    void closeFly() {
        if (fly != null) {
            try { wm.removeViewImmediate(fly); } catch (Exception ignored) { }
            fly = null;
        }
        open = NONE;
        if (bar != null) bar.highlight(NONE);
    }

    private void showFly(int which, boolean focus) {
        Context c = svc;
        boolean keep = fly != null && open == which;
        View panel;
        int w = c.getResources().getDisplayMetrics().widthPixels, hpx = c.getResources().getDisplayMetrics().heightPixels;
        int pw;
        if (which == START) { panel = StartMenu.build(this, focus && !keep); pw = Math.min(w - Look.dp(c, 16), Look.dp(c, 540)); }
        else if (which == QUICK) { panel = QuickPanel.build(this); pw = Math.min(w - Look.dp(c, 16), Look.dp(c, 340)); }
        else { panel = NotifPanel.build(this, hpx); pw = Math.min(w - Look.dp(c, 16), Look.dp(c, 340)); }
        panel.setBackground(Look.round(c, Look.FLY, 14, Look.BORDER));
        panel.setElevation(Look.dp(c, 12));
        panel.setClickable(true);
        int g;
        if (which == START) g = bar != null && bar.left ? Gravity.START : Gravity.CENTER_HORIZONTAL;
        else g = Gravity.END;
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(pw, -2, Gravity.BOTTOM | g);
        plp.bottomMargin = barH + Look.dp(c, 8);
        plp.leftMargin = plp.rightMargin = Look.dp(c, 8);
        if (keep) {
            fly.removeAllViews();
            fly.addView(panel, plp);
            return;
        }
        closeFly();
        FrameLayout root = new FrameLayout(c) {
            @Override public boolean dispatchKeyEvent(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.KEYCODE_BACK || e.getKeyCode() == KeyEvent.KEYCODE_ESCAPE) {
                    if (e.getAction() == KeyEvent.ACTION_UP) closeFly();
                    return true;
                }
                return super.dispatchKeyEvent(e);
            }
        };
        root.setBackgroundColor(0x2E000000);
        root.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) closeFly();
            return true;
        });
        root.addView(panel, plp);
        // menu Mula sentiasa boleh fokus (kotak cari menerima papan kekunci; Back menutup menu)
        int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (which != START) flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        lp.setFitInsetsTypes(WindowInsets.Type.ime());
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | (focus ? WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                        : WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("CusRomFlyout");
        try {
            wm.addView(root, lp);
        } catch (Exception e) {
            Log.e(TAG, "fly", e);
            return;
        }
        fly = root;
        open = which;
        if (bar != null) bar.highlight(which);
    }

    /** Panel tetapan pantas dibina semula (selepas jubin ditukar). */
    void onQuickRefresh() { if (open == QUICK && fly != null) showFly(QUICK, false); }

    // ---------------------------------------------------------------- Bar.Host

    @Override public void onStart(View a) { toggle(START, false); }
    @Override public void onSearch(View a) { toggle(START, true); }
    @Override public void onQuick(View a) { toggle(QUICK, false); }
    @Override public void onNotifs(View a) { toggle(NOTIF, false); }

    @Override public void onApp(Apps.Entry e) {
        closeFly();
        Apps.launch(svc, e);
        scheduleApps();
    }

    @Override public void onAppLong(Apps.Entry e) {
        boolean now = Apps.togglePin(svc, e);
        Toast.makeText(svc, now ? R.string.pcs_pinned : R.string.pcs_unpinned, Toast.LENGTH_SHORT).show();
        scheduleApps();
    }

    @Override public void onNav(int action) {
        closeFly();
        svc.performGlobalAction(action);
    }

    /** Lancar dari panel: tutup panel dahulu. */
    void startActivity(Intent i) {
        closeFly();
        try {
            svc.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Log.w(TAG, "start " + i, e);
        }
    }

    void global(int action, long delayMs) {
        closeFly();
        h.postDelayed(() -> svc.performGlobalAction(action), delayMs);
    }
}
