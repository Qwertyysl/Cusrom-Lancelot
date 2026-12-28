package my.cusrom.assistant.cc;

import android.accessibilityservice.AccessibilityService;
import android.app.NotificationManager;
import android.app.UiModeManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.text.format.DateFormat;
import android.transition.ChangeBounds;
import android.transition.TransitionManager;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.pc.shell.NotifListener;

/**
 * Pusat Kawalan CusRom (gaya iOS): panel kawalan sendiri yang dibuka dengan leret dari kanan atas,
 * manakala panel Android di kiri tinggal pemberitahuan sahaja (Tetapan Pantas disembunyikan).
 *
 * Aliran: servis sistem CusRom (system_server) mengesan leretan, merampas sentuhan dan menulis
 * {@link #KEY_OPEN}; kelas ini (dalam servis aksesibiliti Assistant) membuka tetingkap. Togol yang
 * perlukan kebenaran sistem dihantar balik melalui {@link #KEY_REQ}. Pilihan "Android standard"
 * memulihkan panel asal sepenuhnya.
 */
public final class Cc {
    static final String TAG = "CusRomCC";
    /** Settings.Global: 1 = Pusat Kawalan CusRom (lalai), 0 = panel Android standard. */
    public static final String KEY_STYLE = "cusrom_cc";
    static final String KEY_READY = "cusrom_cc_ready", KEY_OPEN = "cusrom_cc_open",
            KEY_ACK = "cusrom_cc_ack", KEY_REQ = "cusrom_cc_req", KEY_STAT = "cusrom_cc_stat";
    /** Ditulis servis sistem: 1 = monitor gerak isyarat wujud (leretan boleh dirampas). */
    static final String KEY_CAPABLE = "cusrom_cc_capable", KEY_NC_READY = "cusrom_nc_ready";
    private static final String KEY_GAME = "cusrom_game_active", KEY_PC = "override_desktop_mode_features";
    /** Kunci susunan versi 2 (gaya C): susunan lama ditetapkan semula sekali. */
    static final String PREF_LAYOUT = "cc_layout4";   // 4: gaya iOS (susunan lama ditetapkan semula sekali)
    static final String[] PREF_LAYOUT_OLD = {"cc_layout2", "cc_layout3"};
    private static final int DRAG_DP = 440;
    static final String[] ALL = {"wifi", "air", "bt", "data", "conn", "media", "focus", "bright", "vol", "rot", "torch",
            "hot", "cast", "rec", "game", "dns", "saver", "dark", "camera", "shot", "lock", "timer", "calc", "settings",
            "batt", "ram"};
    /** StatusBarManager.DISABLE2_QUICK_SETTINGS (tersembunyi). */
    private static final int DISABLE2_QS = 1;

    /**
     * Warna panel, diambil dari palet Material You sistem setiap kali panel dibuka, jadi ia ikut warna
     * kertas dinding dan mod terang/gelap.
     */
    static int BG, SCRIM, OFF, ON, ON_FG, FG, DIM, ACCENT, ON_ACCENT, RIPPLE, SHEET, ON_SHEET;

    static void theme(Context c) {
        my.cusrom.assistant.ui.Ui.Pal p = my.cusrom.assistant.ui.Ui.pal(c);
        BG = p.bg;
        SCRIM = p.bg | 0xFF000000;   // legap penuh: tiada apa-apa kelihatan di belakang panel
        OFF = p.surfaceHi;
        ON = p.primary;
        ON_FG = p.onPrimary;
        FG = p.onSurface;
        DIM = p.onSurfaceVar;
        ACCENT = p.primary;
        ON_ACCENT = p.onPrimary;
        RIPPLE = (p.onSurface & 0x00FFFFFF) | 0x33000000;
        SHEET = p.surface;
        ON_SHEET = (p.onSurface & 0x00FFFFFF) | 0x1F000000;   // butang atas helaian: permukaan sama tona dalam mod gelap
    }

    private static Cc sInst;

    final AccessibilityService svc;
    final Context ctx;
    private final WindowManager wm;
    private final ContentResolver cr;
    final Handler h = new Handler(Looper.getMainLooper());
    private ContentObserver styleObs, openObs;
    private Object sbm;
    private boolean qsHidden, screenOff, active;
    private int orientation;
    private long lastBack;
    private final java.util.Map<String, Runnable> pending = new java.util.HashMap<>();

    // tetingkap
    private Root root;
    private LinearLayout content, editBar, header, info;
    private CcHead head;
    private boolean stHot;
    /** Gelangsar besar sedang dikembang: tindakan untuk mengecutkannya balik (Back / ketik luar). */
    private Runnable expanded;
    private ScrollView scroll;
    private CcGrid grid;
    private Pegas gerak;
    /** Gaya iOS: halaman kedua (pemain media besar), dengan penanda halaman di tepi. */
    private FrameLayout page2;
    private Tile.Player bigMedia;
    private LinearLayout marks;
    private boolean onPage2;
    private FrameLayout sheet;
    private TextView editHint;
    private boolean closing;
    private View scrim;
    private int uiMode;
    /** Jubin terakhir yang ditekan lama (sauh kad senarai). */
    View anchor;
    private CcList list;
    /** Status langsung dari servis sistem (hanya bila tidak berkunci); dikosongkan setiap kali panel ditutup. */
    private String stWifi, stBt, stOp, stNet;
    private int stWlevel = -1, stWmax = 4, stWfreq, stBtBat = -1;
    private int statTick;
    /** Belum ada jawapan status (contoh berkunci): jubin papar Hidup biasa, bukan "Tidak disambung". */
    private boolean stGot;

    private void onStatus(Intent i) {
        stGot = true;
        stWifi = i.getStringExtra("wifi");
        stWlevel = i.getIntExtra("wlevel", -1);
        stWmax = Math.max(1, i.getIntExtra("wmax", 4));
        stWfreq = i.getIntExtra("wfreq", 0);
        stBt = i.getStringExtra("bt");
        stBtBat = i.getIntExtra("btbat", -1);
        stOp = i.getStringExtra("op");
        stNet = i.getStringExtra("net");
        stHot = i.getBooleanExtra("hot", false);
        CcHead hd = head;
        if (hd != null) {
            String[] n = i.getStringArrayExtra("simName");
            hd.simName = n == null ? new String[0] : n;
            hd.simNet = i.getStringArrayExtra("simNet");
            hd.simLvl = i.getIntArrayExtra("simLvl");
            hd.simSvc = i.getBooleanArrayExtra("simSvc");
            hd.priv = i.getStringArrayExtra("priv");
        }
        refreshAll();
    }

    private void clearStatus() {
        stGot = false;
        stWifi = stBt = stOp = stNet = null;
        stWlevel = stBtBat = -1;
        stWfreq = 0;
        stHot = false;
        if (head != null) head.clear();
    }

    private String dnsRaw;
    private long dnsToday = -1;

    /** Permintaan DNS disekat hari ini (statistik servis sistem, tiada nama domain). */
    private long dnsBlockedToday() {
        String raw = Settings.Global.getString(cr, my.cusrom.assistant.dns.Dns.STATS);
        if (raw == null) return -1;
        if (raw.equals(dnsRaw)) return dnsToday;
        dnsRaw = raw;
        dnsToday = -1;
        try {
            java.util.Calendar k = java.util.Calendar.getInstance();
            String day = Integer.toString(k.get(java.util.Calendar.YEAR) * 10000
                    + (k.get(java.util.Calendar.MONTH) + 1) * 100 + k.get(java.util.Calendar.DAY_OF_MONTH));
            org.json.JSONObject d = new org.json.JSONObject(raw).optJSONObject("d");
            org.json.JSONArray v = d == null ? null : d.optJSONArray(day);
            dnsToday = v == null ? 0 : v.optLong(1);
        } catch (Exception e) { Log.w(TAG, "statistik DNS", e); }
        return dnsToday;
    }

    private void askStatus() {
        // minta servis simpan statistik DNS sekarang (biasanya setiap 10 minit)
        try { Settings.Global.putString(cr, "cusrom_dns_flush", Long.toString(SystemClock.uptimeMillis())); }
        catch (Exception ignored) { }
        try { Settings.Global.putString(cr, KEY_STAT, Long.toString(SystemClock.uptimeMillis())); }
        catch (Exception e) { Log.w(TAG, "status", e); }
    }

    private String wifiSub() {
        if (!stGot) return null;
        if (stWifi == null) return ctx.getString(R.string.cc_not_connected);
        StringBuilder b = new StringBuilder(stWifi);
        if (stWlevel >= 0) {
            float q = stWlevel / (float) stWmax;
            b.append(" · ").append(ctx.getString(q >= 0.75f ? R.string.cc_sig_excellent : q >= 0.5f ? R.string.cc_sig_good
                    : q >= 0.25f ? R.string.cc_sig_fair : R.string.cc_sig_weak));
        }
        if (stWfreq > 0) b.append(" · ").append(stWfreq > 5900 ? "6 GHz" : stWfreq > 4900 ? "5 GHz" : "2.4 GHz");
        return b.toString();
    }

    private final BroadcastReceiver lister = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if ("status".equals(i.getStringExtra("kind"))) {
                if (root != null) try { onStatus(i); } catch (Throwable t) { Log.w(TAG, "status", t); }
                return;
            }
            CcList l = list;
            if (l != null && l.kind.equals(i.getStringExtra("kind"))) {
                try { l.onList(i); } catch (Throwable t) { Log.w(TAG, "senarai", t); }
            }
        }
    };
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (root == null) return;
            refreshAll();
            if (++statTick % 30 == 0) askStatus();   // servis ikut perubahan selama 60 s selepas setiap minta
            h.postDelayed(this, 1000);
        }
    };
    private final BroadcastReceiver closer = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { hide(); }
    };

    private Cc(AccessibilityService s) {
        svc = s;
        ctx = s;
        wm = s.getSystemService(WindowManager.class);
        cr = s.getContentResolver();
    }

    /** Pendengar pemberitahuan bersambung/terputus: kemas kini kesediaan Pusat Pemberitahuan. */
    public static void notifState() {
        Cc c = sInst;
        if (c != null) c.h.post(c::apply);
    }

    // ------------------------------------------------------------------ kitaran hayat
    public static void attach(AccessibilityService s) {
        detach();
        Cc c = new Cc(s);
        sInst = c;
        c.start();
    }

    /** Panel sedang dibuka (pil media bar status disorok). */
    public static boolean isOpen() {
        Cc c = sInst;
        return c != null && c.root != null && c.root.isAttachedToWindow() && !c.closing;
    }

    public static void detach() {
        Cc c = sInst;
        sInst = null;
        if (c != null) c.stop();
    }

    /** Skrin mati: panel ditutup (tiada togol hidup di atas skrin kunci). */
    public static void closeAll() {
        Cc c = sInst;
        if (c != null) { c.hideNow(); }
    }

    /** Skrin hidup/mati: panel ditutup bila mati; Tetapan Pantas sistem kembali di skrin kunci. */
    public static void screen(boolean on) {
        Cc c = sInst;
        if (c == null) return;
        if (!on) { c.hideNow(); }
        c.screenOff = !on;
        c.apply();
    }

    public static void unlocked() {
        Cc c = sInst;
        if (c == null) return;
        c.screenOff = false;
        c.apply();
    }

    /** Jalankan tindakan jubin; ralat dilog, tidak menjatuhkan servis (pil, kunci app, Game Space). */
    void safe(Runnable r) {
        try { r.run(); } catch (Throwable t) { Log.w(TAG, "tindakan", t); }
    }

    public static boolean enabled(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), KEY_STYLE, 1) == 1;
    }

    /** Ditulis dari halaman UI/UX; servis (pemegang token StatusBarManager) yang melaksanakannya. */
    public static void setEnabled(Context c, boolean on) {
        Settings.Global.putInt(c.getContentResolver(), KEY_STYLE, on ? 1 : 0);
        if (on) NotifListener.ensureAccess(c);
        Features.sync(c);   // servis pembantu (hos panel) perlu hidup
    }

    /** Buka panel terus dalam mod suai (dari halaman UI/UX). Pulang false jika servis tiada. */
    public static boolean openEditor() {
        Cc c = sInst;
        if (c == null || !enabled(c.ctx)) return false;
        c.h.post(() -> {
            if (c.root != null) c.enterEdit(); else c.show(true, c::enterEdit);
        });
        return true;
    }

    public static void resetLayout(Context c) {
        android.content.SharedPreferences.Editor e = Features.prefs(c).edit().remove(Gaya.pref(Gaya.get(c)));
        for (String k : PREF_LAYOUT_OLD) e.remove(k);
        e.apply();
    }

    /** Baki tema kaca dan kertas dinding 3D daripada ROM lama (dibuang 28 Dis 2026). */
    private static void dropOld(Context c) {
        try {
            for (String n : new String[] {"dinding3d", "dinding3d.baru", "subjek.webp"}) {
                java.io.File f = new java.io.File(c.getFilesDir(), n);
                java.io.File[] in = f.listFiles();
                if (in != null) for (java.io.File k : in) k.delete();
                f.delete();
            }
            for (String k : new String[] {"cusrom_glass", "cusrom_lock"})
                if (Settings.Global.getString(c.getContentResolver(), k) != null) Settings.Global.putString(c.getContentResolver(), k, null);
        } catch (Throwable t) {
            Log.w(TAG, "bersih", t);
        }
    }

    private void start() {
        new Thread(() -> dropOld(ctx), "cusrom-bersih").start();
        styleObs = new ContentObserver(h) {
            @Override public void onChange(boolean self) { apply(); }
        };
        openObs = new ContentObserver(h) {
            @Override public void onChange(boolean self) { onOpenRequest(); }
        };
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_STYLE), false, styleObs);
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_CAPABLE), false, styleObs);
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_READY), false, styleObs);
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_PC), false, styleObs);
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_GAME), false, styleObs);
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_OPEN), false, openObs);
        // Pusat Pemberitahuan gaya iOS dibuang: leret kiri sentiasa membuka laci Android.
        try { Settings.Global.putInt(cr, KEY_NC_READY, 0); } catch (Exception ignored) { }
        apply();
    }

    private void stop() {
        try { cr.unregisterContentObserver(styleObs); } catch (Exception ignored) { }
        try { cr.unregisterContentObserver(openObs); } catch (Exception ignored) { }
        try { Settings.Global.putInt(cr, KEY_READY, 0); } catch (Exception ignored) { }
        setQsHidden(false);
        hideNow();
    }

    /**
     * Panel aktif hanya bila ia benar-benar boleh dibuka: gaya CusRom, skrin tidak dikunci, bukan
     * dalam game / Mod PC, dan servis sistem boleh merampas leretan.
     */
    private void apply() {
        boolean style = enabled(ctx);
        boolean locked = screenOff;
        try {
            android.app.KeyguardManager km = ctx.getSystemService(android.app.KeyguardManager.class);
            locked |= km != null && km.isKeyguardLocked();
        } catch (Throwable ignored) { }
        boolean game = Settings.Secure.getInt(cr, KEY_GAME, 0) == 1;
        boolean pc = Settings.Global.getInt(cr, KEY_PC, 0) == 1;
        boolean capable = Settings.Global.getInt(cr, KEY_CAPABLE, 0) == 1;
        // Skrin kunci dibenarkan (seperti iOS); tindakan sensitif meminta buka kunci (secureLocked()).
        boolean base = !screenOff && !game && !pc && capable;
        boolean now = style && base;
        // Tetapan Pantas Android kekal tersorok juga di skrin kunci dan dalam game: dulu ia dipulihkan
        // di situ, jadi sejurus selepas buka kunci (sebelum apply() berjalan) leretan membuka panel
        // stock. Dipulihkan hanya bila panel CusRom tidak boleh digunakan langsung: gaya dimatikan,
        // servis sistem tidak dapat merampas leretan, Mod PC (dulang desktop), atau tetingkap gagal.
        setQsHidden(style && capable && !pc && !winFailed);
        try {
            if (Settings.Global.getInt(cr, KEY_READY, -1) != (now ? 1 : 0)) Settings.Global.putInt(cr, KEY_READY, now ? 1 : 0);
        } catch (Exception e) { Log.w(TAG, "ready", e); }
        if (!style || pc || game) hideNow();
        if (now != active || !style) {
            Log.i(TAG, now ? "Pusat Kawalan CusRom aktif"
                    : "panel Android (gaya=" + style + " kunci=" + locked + " game=" + game + " pc=" + pc + " monitor=" + capable + ")");
        }
        if (now && !active) NotifListener.ensureAccess(ctx);
        active = now;
    }

    /**
     * Sorok Tetapan Pantas dalam panel Android (kiri = pemberitahuan sahaja). Token disable terikat
     * pada objek StatusBarManager ini; proses mati = SystemUI pulih sendiri.
     */
    /** Tetingkap panel gagal dipasang: Tetapan Pantas Android dipulihkan sehingga servis dimulakan semula. */
    private boolean winFailed;

    private void setQsHidden(boolean hide) {
        if (hide == qsHidden) return;
        try {
            if (sbm == null) sbm = ctx.getSystemService("statusbar");
            sbm.getClass().getMethod("disable2", int.class).invoke(sbm, hide ? DISABLE2_QS : 0);
            qsHidden = hide;
            Log.i(TAG, "Tetapan Pantas sistem " + (hide ? "disembunyikan" : "dipulihkan"));
        } catch (Throwable t) {
            Log.w(TAG, "disable2", t);
        }
    }

    private void onOpenRequest() {
        String n = Settings.Global.getString(cr, KEY_OPEN);
        if (n == null) return;
        try { Settings.Global.putString(cr, KEY_ACK, n); } catch (Exception e) { Log.w(TAG, "ack", e); }
        if (!enabled(ctx)) return;
        show();
    }

    // ------------------------------------------------------------------ tetingkap
    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    private int dp(float v) { return dp(ctx, v); }

    int statusBarH() {
        int id = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? ctx.getResources().getDimensionPixelSize(id) : dp(24);
    }

    /**
     * Akar tetingkap: Back menutup; leret ke atas (di mana-mana, kecuali gelangsar menegak) menarik
     * panel ke atas ikut jari dan menutup; leret ke bawah dari kiri atas membuka pemberitahuan;
     * putar skrin menutup; tukar tema membina semula panel.
     */
    private final class Root extends FrameLayout {
        private static final int NONE = 0, DRAG = 1, NOTIF = 2, PULL = 3, PAGE = 4;
        private float dx0, dy0, grab;
        private int mode;
        private boolean topLeft;
        private android.view.VelocityTracker vt;
        private final int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();

        Root(Context c) { super(c); }

        @Override public boolean dispatchKeyEvent(KeyEvent e) {
            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if (e.getAction() == KeyEvent.ACTION_UP) back();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }

        private void track(MotionEvent e) {
            if (vt == null) vt = android.view.VelocityTracker.obtain();
            vt.addMovement(e);
        }

        private boolean free() { return !panelEditing() && sheet.getVisibility() != VISIBLE && !closing; }

        /** Kenal pasti gerak isyarat dari gerakan semasa; pulang true bila panel mengambil alih. */
        private boolean decide(MotionEvent e) {
            float dy = e.getY() - dy0, dx = Math.abs(e.getX() - dx0);
            if (topLeft && dy > dp(32) && dy > dx) {
                mode = NOTIF;
                openNotifications();
                return true;
            }
            // tarik ke bawah lagi: panel meregang seperti getah dan melantun balik (gaya iOS)
            if (free() && !topLeft && expanded == null && !onPage2 && dy > slop && dy > dx && !scroll.canScrollVertically(-1)) {
                mode = PULL;
                return true;
            }
            if (free() && onPage2 && Math.abs(dy) > slop && Math.abs(dy) > dx) {
                if (dy > 0) { mode = PAGE; return true; }
            } else if (free() && dy < -slop && -dy > dx && !scroll.canScrollVertically(1) && page2 != null
                    && marks.getVisibility() == VISIBLE && dy0 < getHeight() * 0.8f) {
                mode = PAGE;
                return true;
            }
            if (free() && dy < -slop && -dy > dx && !scroll.canScrollVertically(1)) {
                mode = DRAG;
                grab = e.getY() - (gerak.goal() - 1f) * dp(DRAG_DP);
                return true;
            }
            return false;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            track(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dx0 = e.getX();
                    dy0 = e.getY();
                    mode = NONE;
                    topLeft = e.getY() < statusBarH() + dp(10) && e.getX() < getWidth() / 2f;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    return mode == NONE && decide(e);
                default:
                    return false;
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            track(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dx0 = e.getX();
                    dy0 = e.getY();
                    mode = NONE;
                    topLeft = e.getY() < statusBarH() + dp(10) && e.getX() < getWidth() / 2f;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (mode == NONE) decide(e);
                    if (mode == DRAG) follow(Math.min(0f, e.getY() - grab));
                    if (mode == PULL) pull(Math.max(0f, e.getY() - dy0));
                    if (mode == PAGE) pageAt(e.getY() - dy0);
                    return true;
                case MotionEvent.ACTION_UP: {
                    if (mode == DRAG) {
                        vt.computeCurrentVelocity(1000);
                        float v = vt.getYVelocity();
                        gerak.fling(v / dp(DRAG_DP) * 0.6f);
                        if (gerak.goal() < 0.62f || v < -dp(900)) hide();
                        else gerak.to(1f);
                    } else if (mode == PULL) {
                        gerak.to(1f);
                    } else if (mode == PAGE) {
                        vt.computeCurrentVelocity(1000);
                        float v = vt.getYVelocity(), m = e.getY() - dy0;
                        page(onPage2 ? !(m > dp(80) || v > dp(700)) : m < -dp(80) || v < -dp(700), true);
                    } else if (mode == NONE && Math.abs(e.getY() - dy0) < slop && Math.abs(e.getX() - dx0) < slop) {
                        back();
                    }
                    release();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    if (mode == DRAG || mode == PULL) gerak.to(1f);
                    if (mode == PAGE) page(onPage2, true);
                    release();
                    return true;
                default:
                    return true;
            }
        }

        private void release() {
            mode = NONE;
            if (vt != null) { vt.recycle(); vt = null; }
        }

        @Override protected void onConfigurationChanged(Configuration c) {
            super.onConfigurationChanged(c);
            if (c.orientation != orientation) { hideNow(); return; }
            // tema bertukar (contohnya jubin mod gelap): bina semula dengan palet baharu
            int m = c.uiMode & Configuration.UI_MODE_NIGHT_MASK;
            if (m != uiMode) {
                boolean editing = panelEditing();
                hideNow();
                h.post(() -> {
                    show(false, editing ? Cc.this::enterEdit : null);
                });
            }
        }
    }

    /** Panel ikut jari semasa leret ke atas; setiap jubin mengekorinya dengan springnya sendiri. */
    private void follow(float ty) { if (gerak != null) gerak.to(Math.max(0f, 1f + ty / dp(DRAG_DP))); }

    /** Regangan getah: makin jauh ditarik makin perlahan. */
    private void pull(float d) {
        float f = 1f - 1f / (1f + d / dp(300));
        if (gerak != null) gerak.to(1f + f * (Gaya.cur == Gaya.KAPSUL ? 0.17f : 0.3f));
    }

    /** Jubin ditekan. */
    void tapped(Tile t, float force) { if (gerak != null && !panelEditing()) gerak.tap(t, force); }

    // ------------------------------------------------------------------ halaman kedua (gaya iOS)
    private void buildPage2(int maxW, int top, int bottom, int screenH) {
        bigMedia = new Tile.Player(this, 4, 2, media());
        page2 = new FrameLayout(ctx);
        page2.setClickable(true);
        int free = screenH - top - bottom;
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, Math.min(dp(430), free), Gravity.CENTER);
        p.leftMargin = p.rightMargin = dp(24);
        page2.addView(bigMedia, p);
        page2.setPadding(0, top, 0, bottom);
        page2.setVisibility(View.GONE);
        page2.setOnClickListener(v -> back());
        root.addView(page2, new FrameLayout.LayoutParams(maxW, -1, Gravity.CENTER_HORIZONTAL));
        marks = new LinearLayout(ctx);
        marks.setOrientation(LinearLayout.VERTICAL);
        for (int r : new int[]{R.drawable.ic_m_sun, R.drawable.ic_m_music}) {
            ImageView v = Tile.icon(ctx, r, FG, dp(13));
            ((LinearLayout.LayoutParams) v.getLayoutParams()).bottomMargin = dp(8);
            marks.addView(v);
        }
        marks.setVisibility(View.GONE);
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.END);
        mp.rightMargin = dp(5);
        root.addView(marks, mp);
    }

    private void refreshPage2() {
        if (page2 == null) return;
        Tile.Snap n = null;
        try { n = bigMedia.m.snap(); } catch (Throwable ignored) { }
        boolean has = n != null && !panelEditing();
        marks.setVisibility(has ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 2; i++) marks.getChildAt(i).setAlpha((i == 1) == onPage2 ? 1f : 0.35f);
        if (onPage2) { if (has) bigMedia.refresh(); else page(false, true); }
    }

    /** Halaman mengikut jari: dy negatif = ke atas. */
    private void pageAt(float dy) {
        if (page2 == null) return;
        if (page2.getVisibility() != View.VISIBLE) { page2.setVisibility(View.VISIBLE); bigMedia.refresh(); }
        page2.animate().cancel();
        scroll.animate().cancel();
        float h = Math.max(1, root.getHeight()), x = Math.max(0f, Math.min(1f, (onPage2 ? 1f : 0f) - dy / (h * 0.62f)));
        placePage(x, h);
    }

    private void placePage(float x, float h) {
        scroll.setTranslationY(-x * h * 0.9f);
        scroll.setScaleX(1f - 0.12f * x);
        scroll.setScaleY(1f - 0.12f * x);
        scroll.setAlpha(1f - Math.min(1f, x * 1.1f));
        page2.setTranslationY((1f - x) * h * 0.9f);
        page2.setScaleX(0.88f + 0.12f * x);
        page2.setScaleY(0.88f + 0.12f * x);
        page2.setAlpha(Math.min(1f, x * 1.1f));
    }

    private void page(boolean second, boolean animate) {
        if (page2 == null || root == null) return;
        onPage2 = second;
        float h = Math.max(1, root.getHeight());
        if (!animate) {
            page2.animate().cancel();
            scroll.animate().cancel();
            placePage(second ? 1f : 0f, h);
            page2.setVisibility(second ? View.VISIBLE : View.GONE);
        } else {
            final View p = page2;
            if (second) p.setVisibility(View.VISIBLE);
            android.view.animation.Interpolator it = new android.view.animation.OvershootInterpolator(0.8f);
            scroll.animate().translationY(second ? -h * 0.9f : 0f).scaleX(second ? 0.88f : 1f).scaleY(second ? 0.88f : 1f)
                    .alpha(second ? 0f : 1f).setDuration(480).setInterpolator(it).start();
            p.animate().translationY(second ? 0f : h * 0.9f).scaleX(second ? 1f : 0.88f).scaleY(second ? 1f : 0.88f)
                    .alpha(second ? 1f : 0f).setDuration(480).setInterpolator(it)
                    .withEndAction(() -> { if (!onPage2) p.setVisibility(View.GONE); }).start();
            Log.i(TAG, "halaman " + (second ? 2 : 1));
        }
        refreshPage2();
    }

    /** Leret dari kiri atas semasa panel terbuka: tutup terus, buka laci pemberitahuan Android. */
    private void openNotifications() {
        hideNow();
        h.postDelayed(() -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), 60);
        Log.i(TAG, "leret kiri: pemberitahuan");
    }

    private static final android.view.animation.Interpolator CURTAIN =
            new android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static final android.view.animation.Interpolator LIFT =
            new android.view.animation.PathInterpolator(0.4f, 0f, 1f, 1f);

    private void back() {
        long now = SystemClock.uptimeMillis();
        if (now - lastBack < 250) return;   // kekunci Back dan panggilan balik ramalan: sekali sahaja
        lastBack = now;
        if (onPage2 && expanded == null) { page(false, true); return; }
        if (expanded != null) { expanded.run(); return; }
        if (sheet != null && sheet.getVisibility() == View.VISIBLE) { closeSheetAnimated(); return; }
        if (panelEditing()) { exitEdit(); return; }
        hide();
    }

    void show() { show(true, null); }

    /**
     * Buka panel. Latar legap (tiada kabur), panel turun dari atas seperti tirai sementara lapisan
     * belakang pudar masuk.
     */
    void show(boolean animate, Runnable then) {
        if (root != null) return;
        closing = false;
        theme(ctx);
        Gaya.load(ctx, my.cusrom.assistant.ui.Ui.isDark(ctx));
        root = new Root(ctx);
        Configuration conf = ctx.getResources().getConfiguration();
        orientation = conf.orientation;
        uiMode = conf.uiMode & Configuration.UI_MODE_NIGHT_MASK;

        scrim = new View(ctx);
        scrim.setBackgroundColor(SCRIM);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        int screenH = wm.getCurrentWindowMetrics().getBounds().height();
        scroll = new ScrollView(ctx);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        int top = statusBarH() + dp(orientation == Configuration.ORIENTATION_LANDSCAPE ? 2 : 4);
        int bottom = navBarH() + dp(orientation == Configuration.ORIENTATION_LANDSCAPE ? 8 : 16);
        content.setPadding(dp(14), top, dp(14), bottom);
        content.setClickable(true);
        content.setOnClickListener(v -> { if (!panelEditing()) hide(); });
        boolean land = orientation == Configuration.ORIENTATION_LANDSCAPE;
        int maxW = Math.min(ctx.getResources().getDisplayMetrics().widthPixels, dp(land ? 820 : 460));
        scroll.addView(content, new FrameLayout.LayoutParams(maxW, -2, Gravity.CENTER_HORIZONTAL));
        root.addView(scroll, new FrameLayout.LayoutParams(maxW, -1, Gravity.CENTER_HORIZONTAL));

        // kepala: satu baris (butang, status, tetapan, kuasa); hanya rupa Pixel dengan jam besar ada baris status sendiri
        head = new CcHead(this, land);
        header = new LinearLayout(ctx);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(10), 0, dp(10), 0);
        int bar = dp(land ? 48 : Gaya.cur == Gaya.PIXEL ? 66 : 44);
        content.addView(header, new LinearLayout.LayoutParams(-1, bar));
        info = new LinearLayout(ctx);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        info.setPadding(dp(10), 0, dp(10), 0);
        boolean baris = !land && Gaya.cur == Gaya.PIXEL;
        if (baris) {
            info.addView(head.status, new LinearLayout.LayoutParams(-1, dp(32)));
            content.addView(info, new LinearLayout.LayoutParams(-1, -2));
        }
        int headH = bar + (baris ? dp(32) : 0);

        grid = new CcGrid(ctx);
        grid.split = land;
        {
            // kepala (dan baris status) sebaris dengan tepi jubin, potret dan landskap
            final LinearLayout hd = header, inf = info;
            grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (grid == null) return;
                int in = grid.inset();
                if (hd.getPaddingLeft() != in) hd.post(() -> {
                    hd.setPadding(in, 0, in, 0);
                    inf.setPadding(in, 0, in, 0);
                });
            });
        }
        grid.availH = screenH - top - bottom - headH - dp(6);
        grid.setListener(new CcGrid.Listener() {
            @Override public void onSelect(Tile t) { select(t); }
            @Override public void onRemove(Tile t) { removeTile(t); }
            @Override public void onResize(Tile t, int w, int hh) { resize(t, w, hh); }
            @Override public void onMove(Tile t, int to) { reorder(t, to); }
            @Override public void onDrop(Tile t) { select(t); save(); Log.i(TAG, "pindah " + t.id); }
        });
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2);
        gl.topMargin = dp(6);
        content.addView(grid, gl);
        grid.setTiles(load());
        gerak = new Pegas(scrim);
        gerak.items(grid.tiles, header, info);
        onPage2 = false;
        page2 = null;
        if (Gaya.cur == Gaya.IOS) buildPage2(maxW, top, bottom, screenH);

        editBar = buildEditBar();
        editBar.setVisibility(View.GONE);
        content.addView(editBar);

        sheet = new FrameLayout(ctx);
        sheet.setVisibility(View.GONE);
        root.addView(sheet, new FrameLayout.LayoutParams(-1, -1));

        buildHeader();

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("CusRomControlCentre");
        // kotak kata laluan Wi-Fi dalam popup: papan kekunci tidak mengubah susun atur panel
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        if (animate) {
            // kedudukan mula ditetapkan sebelum tetingkap dilukis: tiada kelipan bingkai pertama
            gerak.snap(0f);
            if (marks != null) { marks.setAlpha(0f); marks.animate().alpha(1f).setStartDelay(260).setDuration(240).start(); }
        } else {
            gerak.snap(1f);
        }
        try {
            wm.addView(root, lp);
        } catch (Exception e) {
            // tetingkap gagal: pulihkan panel Android supaya pengguna tidak kehilangan Tetapan Pantas
            Log.w(TAG, "tetingkap", e);
            root = null;
            grid = null;
            winFailed = true;
            setQsHidden(false);
            try { Settings.Global.putInt(cr, KEY_READY, 0); } catch (Exception ignored) { }
            return;
        }
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
            ctx.registerReceiver(closer, f, Context.RECEIVER_EXPORTED);
            // jawapan senarai hanya diterima dari pemegang kebenaran sistem (servis CusRom)
            ctx.registerReceiver(lister, new IntentFilter(CcList.ACTION), android.Manifest.permission.WRITE_SECURE_SETTINGS,
                    null, Context.RECEIVER_EXPORTED);
        } catch (Exception e) { Log.w(TAG, "penerima", e); }
        try {
            android.window.OnBackInvokedDispatcher d = root.findOnBackInvokedDispatcher();
            if (d != null) d.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        } catch (Throwable t) { Log.w(TAG, "back", t); }
        if (animate) {
            root.post(() -> { if (gerak != null) gerak.to(1f); });
        }
        statTick = 0;
        askStatus();
        refreshAll();
        h.postDelayed(ticker, 1000);
        my.cusrom.assistant.notif.MediaPill.refresh();
        Log.i(TAG, "dibuka");
        if (then != null) then.run();
    }

    int navBarH() {
        int id = ctx.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        return id > 0 ? ctx.getResources().getDimensionPixelSize(id) : 0;
    }

    void hide() {
        if (root == null || closing) return;
        closing = true;
        if (panelEditing()) save();
        if (onPage2) page2.animate().translationY(-page2.getHeight()).alpha(0f).setDuration(240).setInterpolator(LIFT).start();
        if (expanded != null || sheet.getVisibility() == View.VISIBLE) sheet.animate().alpha(0f).setDuration(200).start();
        if (marks != null) marks.animate().alpha(0f).setStartDelay(0).setDuration(120).start();
        gerak.close(this::hideNow);
    }

    void hideNow() {
        h.removeCallbacks(ticker);
        if (head != null) head.stop();
        clearStatus();
        if (root == null) return;
        if (panelEditing()) save();
        try { ctx.unregisterReceiver(closer); } catch (Exception ignored) { }
        try { ctx.unregisterReceiver(lister); } catch (Exception ignored) { }
        if (list != null) list.stop();
        list = null;
        gerak.stop();
        gerak = null;
        page2 = null;
        bigMedia = null;
        marks = null;
        onPage2 = false;
        try { wm.removeViewImmediate(root); } catch (Exception ignored) { }
        root = null;
        grid = null;
        scrim = null;
        head = null;
        expanded = null;
        chosen = null;
        closing = false;
        my.cusrom.assistant.notif.MediaPill.refresh();
    }

    boolean panelEditing() { return grid != null && grid.editing(); }

    void refreshSoon() {
        h.postDelayed(this::refreshAll, 350);
        h.postDelayed(this::refreshAll, 1200);
    }

    private void refreshAll() {
        if (grid == null) return;
        if (head != null && !panelEditing()) head.update();
        for (Tile t : grid.tiles) {
            try { t.refresh(); } catch (Throwable e) { Log.w(TAG, "segar " + t.id, e); }
        }
        refreshPage2();
    }

    // ------------------------------------------------------------------ kepala & bar suai
    private void buildHeader() {
        header.removeAllViews();
        if (panelEditing()) {
            header.addView(pillBtn(ctx.getString(R.string.cc_reset), false, () -> {
                resetLayout(ctx);
                grid.setTiles(load());
                select(null);
            }));
            TextView t = Tile.text(ctx, ctx.getString(R.string.cc_edit), 16, FG, true);
            t.setGravity(Gravity.CENTER);
            header.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            header.addView(pillBtn(ctx.getString(R.string.cc_done), true, this::exitEdit));
            if (info != null) info.setVisibility(View.GONE);
            return;
        }
        if (info != null) info.setVisibility(View.VISIBLE);
        if (Gaya.cur == Gaya.PIXEL && orientation != Configuration.ORIENTATION_LANDSCAPE) {
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            android.widget.TextClock clock = new android.widget.TextClock(ctx), date = new android.widget.TextClock(ctx);
            clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 34);
            clock.setTextColor(FG);
            clock.setIncludeFontPadding(false);
            clock.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 350, false));
            String f = android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM");
            date.setFormat12Hour(f);
            date.setFormat24Hour(f);
            date.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13);
            date.setTextColor(DIM);
            col.addView(clock);
            col.addView(date);
            header.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
            View ed = roundBtn(R.drawable.ic_m_edit, R.string.cc_edit, this::enterEdit);
            ((LinearLayout.LayoutParams) ed.getLayoutParams()).setMarginEnd(dp(8));
            header.addView(ed);
            header.addView(settingsBtn());
            header.addView(powerBtn());
            return;
        }
        header.addView(roundBtn(R.drawable.ic_m_add, R.string.cc_edit, this::enterEdit));
        if (orientation == Configuration.ORIENTATION_LANDSCAPE && head != null) {
            // landskap: pil privasi dan baris status di antara + dan kuasa
            detach(head.pill);
            detach(head.status);
            LinearLayout mid = new LinearLayout(ctx);
            mid.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, dp(26));
            pl.leftMargin = dp(8);
            mid.addView(head.pill, pl);
            mid.addView(head.status, new LinearLayout.LayoutParams(0, dp(36), 1));
            header.addView(mid, new LinearLayout.LayoutParams(0, -1, 1));
        } else if (head != null) {
            detach(head.status);
            header.addView(head.status, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            header.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1));
        }
        header.addView(settingsBtn());
        header.addView(powerBtn());
    }

    private View settingsBtn() {
        View b = roundBtn(R.drawable.ic_m_settings, R.string.cc_settings, () -> launch(new Intent(android.provider.Settings.ACTION_SETTINGS)));
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) b.getLayoutParams();
        lp.setMarginStart(dp(4));
        lp.setMarginEnd(dp(8));
        return b;
    }

    private View powerBtn() {
        return roundBtn(R.drawable.ic_m_power, R.string.cc_power, () -> {
            hideNow();
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG);
        });
    }

    private static void detach(View v) {
        if (v.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) v.getParent()).removeView(v);
    }

    /** Toast di baris status (gaya iOS), contoh "Autoputar: Mati". */
    void toast(String label, boolean on) {
        if (head == null || panelEditing()) return;
        head.toast(ctx.getString(R.string.cc_toast_fmt, label, ctx.getString(on ? R.string.state_on : R.string.state_off)));
    }

    private View roundBtn(int icon, int desc, Runnable r) {
        FrameLayout b = new FrameLayout(ctx);
        ImageView iv = Tile.icon(ctx, icon, FG, dp(20));
        b.addView(iv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(OFF);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(RIPPLE), g, null));
        b.setClickable(true);
        b.setContentDescription(ctx.getString(desc));
        b.setOnClickListener(v -> r.run());
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        return b;
    }

    private TextView pillBtn(String label, boolean primary, Runnable r) {
        TextView t = Tile.text(ctx, label, 14, primary ? ON_ACCENT : FG, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), 0, dp(16), 0);
        GradientDrawable g = new GradientDrawable();
        g.setColor(primary ? ACCENT : OFF);
        g.setCornerRadius(dp(20));
        t.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(RIPPLE), g, null));
        t.setClickable(true);
        t.setOnClickListener(v -> r.run());
        t.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(40)));
        return t;
    }

    private LinearLayout buildEditBar() {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        bar.setPadding(p, p, p, p);
        GradientDrawable g = new GradientDrawable();
        g.setColor(SHEET);
        g.setCornerRadius(dp(24));
        bar.setBackground(g);
        bar.setClickable(true);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
        bl.topMargin = dp(16);
        bl.leftMargin = bl.rightMargin = dp(10);
        bar.setLayoutParams(bl);

        editHint = Tile.text(ctx, ctx.getString(R.string.cc_edit_hint), 13, DIM, false);
        editHint.setSingleLine(false);
        editHint.setMaxLines(3);
        bar.addView(editHint);
        LinearLayout looks = new LinearLayout(ctx);
        int[] names = {R.string.cc_look_ios, R.string.cc_look_pixel, R.string.cc_look_pill};
        for (int i = 0; i < names.length; i++) {
            final int k = i;
            TextView t = pillBtn(ctx.getString(names[i]), i == Gaya.cur, () -> switchLook(k));
            if (i != Gaya.cur) {
                GradientDrawable lg = new GradientDrawable();
                lg.setColor(ON_SHEET);
                lg.setCornerRadius(dp(20));
                t.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(RIPPLE), lg, null));
            }
            LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(0, dp(40), 1);
            if (i > 0) q.setMarginStart(dp(8));
            looks.addView(t, q);
        }
        LinearLayout.LayoutParams lk = new LinearLayout.LayoutParams(-1, -2);
        lk.topMargin = dp(10);
        bar.addView(looks, lk);


        TextView add = pillBtn(ctx.getString(R.string.cc_add), false, this::openSheet);
        add.setCompoundDrawablesRelativeWithIntrinsicBounds(tinted(R.drawable.ic_m_add), null, null, null);
        add.setCompoundDrawablePadding(dp(8));
        GradientDrawable ag = new GradientDrawable();
        ag.setColor(ON_SHEET);
        ag.setCornerRadius(dp(20));
        add.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(RIPPLE), ag, null));
        LinearLayout.LayoutParams ad = new LinearLayout.LayoutParams(-1, dp(46));
        ad.topMargin = dp(10);
        bar.addView(add, ad);
        return bar;
    }

    private android.graphics.drawable.Drawable tinted(int res) {
        android.graphics.drawable.Drawable d = ctx.getDrawable(res).mutate();
        d.setTint(FG);
        d.setBounds(0, 0, dp(20), dp(20));
        return d;
    }

    // ------------------------------------------------------------------ mod suai
    void enterEdit() {
        if (grid == null || grid.editing()) return;
        if (needUnlock(null)) return;
        page(false, false);
        gerak.park(true);
        grid.setEdit(true);
        editBar.setVisibility(View.VISIBLE);
        buildHeader();
        select(null);
        Log.i(TAG, "mod suai");
    }

    private void exitEdit() {
        if (grid == null) return;
        save();
        grid.setEdit(false);
        for (Tile t : grid.tiles) t.animate().cancel();
        gerak.park(false);
        gerak.items(grid.tiles, header, info);
        gerak.snap(1f);
        editBar.setVisibility(View.GONE);
        closeSheet();
        buildHeader();
        refreshAll();
    }

    /** Tukar gaya tanpa meninggalkan mod suai; susunan gaya semasa disimpan dahulu. */
    private void switchLook(int look) {
        if (look == Gaya.cur || root == null) return;
        hideNow();
        Gaya.set(ctx, look);
        show(false, this::enterEdit);
        Log.i(TAG, "gaya " + look);
    }

    private void select(Tile t) {
        if (grid == null) return;
        grid.selected = t;
        grid.invalidate();
        editHint.setText(t == null ? ctx.getString(R.string.cc_edit_hint)
                : ctx.getString(R.string.cc_selected, t.label(), t.w, t.h));
    }

    private void animateLayout() {
        ChangeBounds cb = new ChangeBounds();
        cb.setDuration(160);
        TransitionManager.beginDelayedTransition(grid, cb);
    }

    private void resize(Tile t, int w, int hh) {
        if (!t.fits(w, hh)) return;
        animateLayout();
        t.setSize(w, hh);
        grid.requestLayout();
        select(t);
        save();
    }

    private void removeTile(Tile t) {
        animateLayout();
        grid.remove(t);
        select(null);
        save();
        Log.i(TAG, "buang " + t.id);
    }

    /** Seret dalam mod suai: pindah jubin ke kedudukan baharu dalam urutan (jubin seretan tidak dianimasi). */
    private void reorder(Tile t, int to) {
        List<Tile> list = grid.tiles;
        int from = list.indexOf(t);
        if (from < 0 || to < 0 || to >= list.size() || to == from) return;
        ChangeBounds cb = new ChangeBounds();
        cb.setDuration(160);
        cb.excludeTarget(t, true);
        TransitionManager.beginDelayedTransition(grid, cb);
        list.remove(from);
        list.add(to, t);
        grid.requestLayout();
        grid.invalidate();
    }

    private static final String MORPH = "morph";

    /**
     * Kad tekan lama mengembang keluar dari jubin itu (pangsi = tengah jubin), dengan sedikit
     * lantunan; tutup = mengecut balik ke jubin.
     */
    void morphIn(View card, View from) {
        card.setTag(MORPH);
        card.setAlpha(0f);
        card.setScaleX(0.3f);
        card.setScaleY(0.3f);
        card.post(() -> {
            float[] a = seat(card, from);
            card.setPivotX(0);
            card.setPivotY(0);
            card.setTranslationX(a[0]);
            card.setTranslationY(a[1]);
            card.setScaleX(a[2]);
            card.setScaleY(a[3]);
            card.animate().alpha(1f).setDuration(120).start();
            float over = Gaya.cur == Gaya.KAPSUL ? 1.5f : Gaya.cur == Gaya.IOS ? 1.0f : 0.6f;
            for (android.animation.ObjectAnimator o : new android.animation.ObjectAnimator[]{
                    android.animation.ObjectAnimator.ofFloat(card, "translationX", a[0], 0f),
                    android.animation.ObjectAnimator.ofFloat(card, "translationY", a[1], 0f),
                    android.animation.ObjectAnimator.ofFloat(card, "scaleX", a[2], 1f),
                    android.animation.ObjectAnimator.ofFloat(card, "scaleY", a[3], 1f)}) {
                o.setDuration(440);
                o.setInterpolator(new android.view.animation.OvershootInterpolator(over));
                o.start();
            }
            if (gerak != null) gerak.burst(from, 1);
        });
    }

    /** Kedudukan dan skala kad supaya ia menutupi jubin tepat: {x, y, skala x, skala y}. */
    private float[] seat(View card, View from) {
        float w = Math.max(1, card.getWidth()), hh = Math.max(1, card.getHeight());
        if (from == null || !from.isAttachedToWindow()) return new float[]{w * 0.35f, hh * 0.35f, 0.3f, 0.3f};
        int[] a = new int[2], c = new int[2];
        from.getLocationInWindow(a);
        ((View) card.getParent()).getLocationInWindow(c);
        return new float[]{a[0] - c[0] - card.getLeft(), a[1] - c[1] - card.getTop(), from.getWidth() / w, from.getHeight() / hh};
    }

    /** Tutup kad tekan lama dengan mengecut balik ke jubin; tiada kad = tutup terus. */
    void closeSheetAnimated() {
        if (sheet == null || sheet.getVisibility() != View.VISIBLE) { closeSheet(); return; }
        View card = null;
        for (int i = 0; i < sheet.getChildCount(); i++) if (MORPH.equals(sheet.getChildAt(i).getTag())) card = sheet.getChildAt(i);
        if (card == null) { closeSheet(); return; }
        if (list != null) list.stop();
        list = null;
        sheet.setClickable(false);
        card.animate().cancel();
        float[] q = seat(card, anchor);
        card.setPivotX(0);
        card.setPivotY(0);
        if (gerak != null) gerak.burst(anchor, -1);
        card.animate().translationX(q[0]).translationY(q[1]).scaleX(q[2]).scaleY(q[3]).alpha(0f).setDuration(230).setInterpolator(CURTAIN)
                .withEndAction(this::closeSheet).start();
    }

    void closeSheet() {
        if (list != null) list.stop();
        list = null;
        if (sheet != null) {
            sheet.setVisibility(View.GONE);
            sheet.removeAllViews();
            sheet.setClickable(true);
        }
    }

    boolean listIs(CcList l) { return l != null && list == l && root != null; }

    int rootWidth() { return root != null && root.getWidth() > 0 ? root.getWidth() : ctx.getResources().getDisplayMetrics().widthPixels; }

    int rootHeight() { return root != null && root.getHeight() > 0 ? root.getHeight() : ctx.getResources().getDisplayMetrics().heightPixels; }

    /**
     * Tekan lama lampu suluh: pancaran yang mengembang ke atas mengikut kecerahan. Panel kekal
     * terbuka; ketik di luar kad untuk tutup kad sahaja.
     */
    private void showTorch() {
        if (sheet == null || panelEditing()) return;
        final my.cusrom.assistant.torch.Torch t = my.cusrom.assistant.torch.Torch.get(ctx);
        if (!t.available() && !Log.isLoggable("CusRomSusun", Log.DEBUG)) return;   // DEBUG: ujian emulator tanpa lampu suluh
        list = null;
        sheet.removeAllViews();
        sheet.setBackgroundColor((BG & 0x00FFFFFF) | 0x99000000);
        sheet.setClickable(true);
        sheet.setOnClickListener(v -> closeSheetAnimated());

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setClickable(true);
        card.setPadding(dp(24), dp(22), dp(24), dp(26));
        card.setClipChildren(false);   // gelangsar membesar sedikit bila ditekan atau ditarik melepasi hujung
        card.setClipToPadding(false);
        GradientDrawable g = new GradientDrawable();
        g.setColor(SHEET);
        g.setCornerRadius(dp(32));
        card.setBackground(g);
        card.setElevation(dp(12));

        card.addView(Tile.text(ctx, ctx.getString(R.string.cc_t_torch), 17, FG, true));
        final TextView st = Tile.text(ctx, "", 13, DIM, false);
        card.addView(st);
        final int max = Math.max(1, t.max());
        final Runnable label = () -> st.setText(!t.isOn() ? ctx.getString(R.string.state_off)
                : t.adjustable() ? Math.round(t.level() * 100f / max) + "%" : ctx.getString(R.string.state_on));
        label.run();

        final my.cusrom.assistant.torch.Pancar sl = new my.cusrom.assistant.torch.Pancar(ctx, OFF, FG);
        sl.setContentDescription(ctx.getString(R.string.cc_t_torch));
        sl.tahap(max);
        sl.nilai(!t.isOn() ? 0f : t.adjustable() ? t.level() / (float) max : 1f, false);
        final Runnable ubah = () -> {
            sl.nilai(!t.isOn() ? 0f : t.adjustable() ? t.level() / (float) max : 1f, true);
            label.run();
            refreshSoon();
        };
        sl.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { if (t.available()) t.addListener(ubah); }
            @Override public void onViewDetachedFromWindow(View v) { t.removeListener(ubah); }
        });
        sl.dengar(new my.cusrom.assistant.torch.Pancar.Dengar() {
            @Override public void nilai(float v, boolean tamat) {
                safe(() -> {
                    int n = Math.round(v * max);
                    if (n <= 0) { if (t.isOn()) t.set(false, t.level()); }
                    else if (!t.isOn() || n != t.level()) t.set(true, n);
                    label.run();
                    refreshSoon();
                });
            }
            @Override public void ketik() { safe(t::toggle); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(230), dp(330));
        sp.topMargin = dp(14);
        card.addView(sl, sp);
        // landskap: gelangsar dipendekkan supaya seluruh kad muat antara bar sistem
        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int most = rootHeight() - 2 * Math.max(statusBarH(), navBarH()) - dp(16);
        sp.height = Math.max(dp(120), Math.min(sp.height, sp.height - card.getMeasuredHeight() + most));

        sheet.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        sheet.setVisibility(View.VISIBLE);
        morphIn(card, anchor);
        if (Log.isLoggable("CusRomSusun", Log.DEBUG)) card.postDelayed(() -> {   // ujian: tengah x; atas kad, atas/bawah gelangsar, bawah kad
            int[] a = new int[2], b = new int[2];
            card.getLocationOnScreen(a);
            sl.getLocationOnScreen(b);
            Log.d("CusRomSusun", "suluh " + (b[0] + sl.getWidth() / 2) + " " + a[1] + " " + b[1] + " " + (b[1] + sl.getHeight()) + " " + (a[1] + card.getHeight()));
        }, 900);
        Log.i(TAG, "lampu suluh: gelangsar");
    }

    /** Jubin yang memaparkan toast "Nama: Hidup/Mati" bila ditekan (suis sahaja, bukan pintasan). */
    static boolean toasts(String id) {
        switch (id) {
            case "wifi": case "air": case "bt": case "data": case "rot": case "focus": case "torch":
            case "hot": case "dns": case "saver": case "dark": case "game":
                return true;
            default:
                return false;
        }
    }

    /**
     * Tekan lama gelangsar kecerahan / volum (gaya iOS): gelangsar membesar dari jubinnya ke tengah
     * skrin, jubin lain mengecil dan hilang, dan butang tambahan muncul (kecerahan: Mod gelap,
     * Cahaya malam, Malap ekstra; volum: Dering, Getar, Senyap). Landskap: butang di sebelah kanan.
     * Ketik di luar atau Back = mengecut balik ke jubin.
     */
    void expandSlider(Tile.Slider t) {
        if (sheet == null || root == null || panelEditing() || expanded != null) return;
        if (list != null) list.stop();
        list = null;
        int[] at = new int[2];
        t.getLocationInWindow(at);
        final float tx = at[0], ty = at[1], tw = Math.max(1, t.getWidth()), th = Math.max(1, t.getHeight());
        boolean land = orientation == Configuration.ORIENTATION_LANDSCAPE;
        int rw = rootWidth(), rh = rootHeight();
        int w = dp(land ? 104 : 120);
        int hgt = land ? Math.min(dp(300), rh - dp(110)) : Math.min(dp(360), (int) (rh * 0.46f));
        int sx = land ? rw / 2 - w - dp(36) : (rw - w) / 2;
        int sy = land ? (rh - hgt) / 2 : (int) (rh * 0.17f);

        sheet.removeAllViews();
        sheet.setBackgroundColor(0);
        sheet.setClickable(true);
        final CcSlider big = new CcSlider(ctx);
        big.spin = "bright".equals(t.id);
        big.setContentDescription(t.label());
        float v0;
        try { v0 = t.level.get(); } catch (Throwable e) { v0 = 0; }
        big.setValue(v0);
        big.setIcon(ctx.getDrawable(t.level.icon(v0)).mutate());
        big.setListener((v, done) -> {
            safe(() -> t.level.set(v, done));
            big.setIcon(ctx.getDrawable(t.level.icon(v)).mutate());
        });
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(w, hgt, Gravity.TOP | Gravity.START);
        bl.leftMargin = sx;
        bl.topMargin = sy;
        sheet.addView(big, bl);

        LinearLayout opts = new LinearLayout(ctx);
        opts.setOrientation(land ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        opts.setGravity(Gravity.CENTER);
        List<Runnable> paint = new ArrayList<>();
        if ("bright".equals(t.id)) {
            final Tile.Spec dk = dark();
            addOpt(opts, paint, R.drawable.ic_m_contrast, R.string.cc_t_dark, dk::on, () -> safe(dk::click), land);
            if (sysBool("config_nightDisplayAvailable")) {
                addOpt(opts, paint, R.drawable.ic_m_moon, R.string.cc_night,
                        () -> Settings.Secure.getInt(cr, "night_display_activated", 0) == 1,
                        () -> secureFlip("night_display_activated"), land);
            }
            if (sysBool("config_reduceBrightColorsAvailable")) {
                addOpt(opts, paint, R.drawable.ic_m_dim, R.string.cc_dim,
                        () -> Settings.Secure.getInt(cr, "reduce_bright_colors_activated", 0) == 1,
                        () -> secureFlip("reduce_bright_colors_activated"), land);
            }
        } else {
            final AudioManager am = ctx.getSystemService(AudioManager.class);
            int[][] modes = {{AudioManager.RINGER_MODE_NORMAL, R.drawable.ic_m_bell, R.string.cc_ring},
                    {AudioManager.RINGER_MODE_VIBRATE, R.drawable.ic_m_vibrate, R.string.cc_vibrate},
                    {AudioManager.RINGER_MODE_SILENT, R.drawable.ic_m_bell_off, R.string.cc_silent}};
            for (int[] m : modes) {
                addOpt(opts, paint, m[1], m[2], () -> am.getRingerMode() == m[0], () -> {
                    try { am.setRingerMode(m[0]); }
                    catch (SecurityException e) {
                        Log.w(TAG, "mod dering " + m[0] + ": " + e.getMessage());
                        Toast.makeText(ctx, R.string.cc_failed, Toast.LENGTH_SHORT).show();
                    }
                }, land);
            }
        }
        FrameLayout.LayoutParams ol;
        if (land) {
            ol = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            ol.leftMargin = rw / 2 + dp(36);
            ol.topMargin = sy;
            ol.height = hgt;
        } else {
            ol = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.START);
            ol.topMargin = sy + hgt + dp(44);
        }
        sheet.addView(opts, ol);
        sheet.setVisibility(View.VISIBLE);

        // mula di atas jubin, membesar ke kedudukan akhir; panel di belakang mengecil dan hilang
        // pangsi kekal di tengah supaya gelangsar membesar sekata bila ditekan kemudian
        final float mx = tx + tw / 2 - sx - w / 2f, my = ty + th / 2 - sy - hgt / 2f;
        big.setTranslationX(mx);
        big.setTranslationY(my);
        big.setScaleX(tw / w);
        big.setScaleY(th / hgt);
        gerak.hide(t, true);
        big.animate().translationX(0).translationY(0).scaleX(1f).scaleY(1f).setDuration(420)
                .setInterpolator(new android.view.animation.OvershootInterpolator(0.9f)).start();
        content.animate().cancel();
        content.animate().scaleX(0.92f).scaleY(0.92f).alpha(0f).setDuration(240).setInterpolator(CURTAIN).start();
        opts.setAlpha(0f);
        opts.setTranslationY(dp(18));
        opts.animate().alpha(1f).translationY(0).setStartDelay(140).setDuration(260).setInterpolator(CURTAIN).start();

        final View optsF = opts;
        expanded = () -> {
            if (expanded == null) return;
            expanded = null;
            sheet.setClickable(false);
            optsF.animate().cancel();
            optsF.animate().alpha(0f).setDuration(140).start();
            content.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300).setInterpolator(CURTAIN).start();
            big.animate().translationX(mx).translationY(my).scaleX(tw / w).scaleY(th / hgt)
                    .setDuration(300).setInterpolator(CURTAIN).withEndAction(() -> {
                        if (gerak != null) gerak.hide(t, false);
                        t.refresh();
                        closeSheet();
                    }).start();
        };
        sheet.setOnClickListener(v -> { if (expanded != null) expanded.run(); });
        Log.i(TAG, "gelangsar dikembang: " + t.id + " butang=" + opts.getChildCount()
                + ("bright".equals(t.id) ? " cahaya_malam=" + sysBool("config_nightDisplayAvailable")
                + " malap_ekstra=" + sysBool("config_reduceBrightColorsAvailable") : ""));
    }

    private boolean sysBool(String name) {
        try {
            int id = android.content.res.Resources.getSystem().getIdentifier(name, "bool", "android");
            return id != 0 && android.content.res.Resources.getSystem().getBoolean(id);
        } catch (Throwable e) { return false; }
    }

    private void secureFlip(String key) {
        try {
            int on = Settings.Secure.getInt(cr, key, 0) == 1 ? 0 : 1;
            Settings.Secure.putInt(cr, key, on);
            Log.i(TAG, key + "=" + on);
        } catch (Exception e) { Log.w(TAG, key, e); }
    }

    /** Butang bulat + label + keadaan di bawah gelangsar besar. */
    private void addOpt(LinearLayout box, List<Runnable> paint, int icon, int label,
                        java.util.function.BooleanSupplier on, Runnable act, boolean land) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout circ = new FrameLayout(ctx);
        ImageView iv = Tile.icon(ctx, icon, FG, dp(24));
        circ.addView(iv, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        circ.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(RIPPLE), g, null));
        col.addView(circ, new LinearLayout.LayoutParams(dp(56), dp(56)));
        TextView tl = Tile.text(ctx, ctx.getString(label), 12, FG, true);
        tl.setGravity(Gravity.CENTER);
        tl.setMaxLines(2);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-2, -2);
        ll.topMargin = dp(6);
        col.addView(tl, ll);
        TextView st = Tile.text(ctx, "", 11, DIM, false);
        st.setGravity(Gravity.CENTER);
        col.addView(st);
        Runnable p = () -> {
            boolean o;
            try { o = on.getAsBoolean(); } catch (Throwable e) { o = false; }
            g.setColor(o ? ON : OFF);
            iv.setColorFilter(o ? ON_FG : FG);
            st.setText(o ? R.string.state_on : R.string.state_off);
        };
        p.run();
        paint.add(p);
        circ.setClickable(true);
        circ.setOnClickListener(v -> {
            safe(act);
            for (Runnable r : paint) r.run();
            h.postDelayed(() -> { for (Runnable r : paint) r.run(); }, 400);
        });
        col.setContentDescription(ctx.getString(label));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(dp(88), -2);
        if (land) cl.bottomMargin = dp(10);
        box.addView(col, cl);
    }

    /** Kad senarai Wi-Fi / Bluetooth (tekan lama). */
    private void showList(String kind) {
        if (sheet == null || panelEditing()) return;
        if (needUnlock(null)) return;
        if (list != null) list.stop();
        list = null;
        Log.i(TAG, "kad dibuka: " + kind);
        list = new CcList(this, sheet, kind, anchor);
    }

    private void openSheet() {
        list = null;
        sheet.removeAllViews();
        sheet.setBackgroundColor((BG & 0x00FFFFFF) | 0x99000000);
        sheet.setClickable(true);
        sheet.setOnClickListener(v -> closeSheet());
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClickable(true);
        int p = dp(20);
        box.setPadding(p, p, p, p + dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(SHEET);
        float rr = dp(28);
        g.setCornerRadii(new float[]{rr, rr, rr, rr, 0, 0, 0, 0});
        box.setBackground(g);
        TextView title = Tile.text(ctx, ctx.getString(R.string.cc_add), 17, FG, true);
        box.addView(title);
        Set<String> used = new HashSet<>();
        for (Tile t : grid.tiles) used.add(t.id);
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        int n = 0;
        for (String id : ALL) {
            if (used.contains(id)) continue;
            Tile probe = create(id, 1, 1);
            if (probe == null) continue;
            n++;
            LinearLayout row = new LinearLayout(ctx);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), 0, dp(14), 0);
            GradientDrawable rb = new GradientDrawable();
            rb.setColor(ON_SHEET);
            rb.setCornerRadius(dp(16));
            row.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(RIPPLE), rb, null));
            row.addView(Tile.icon(ctx, iconOf(id), FG, dp(22)));
            TextView tl = Tile.text(ctx, probe.label(), 15, FG, false);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1);
            tlp.leftMargin = dp(14);
            row.addView(tl, tlp);
            row.addView(Tile.icon(ctx, R.drawable.ic_m_add, ACCENT, dp(22)));
            row.setClickable(true);
            row.setOnClickListener(v -> {
                Tile t = create(id, defW(id), defH(id));
                if (t == null) return;
                animateLayout();
                grid.add(t);
                closeSheet();
                select(t);
                save();
                Log.i(TAG, "tambah " + id);
            });
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, dp(54));
            rl.topMargin = dp(8);
            list.addView(row, rl);
        }
        if (n == 0) {
            TextView none = Tile.text(ctx, ctx.getString(R.string.cc_add_none), 14, DIM, false);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
            nl.topMargin = dp(12);
            list.addView(none, nl);
        }
        ScrollView sv = new ScrollView(ctx);
        sv.addView(list);
        LinearLayout.LayoutParams svl = new LinearLayout.LayoutParams(-1, -2);
        svl.topMargin = dp(4);
        box.addView(sv, svl);
        int maxW = Math.min(ctx.getResources().getDisplayMetrics().widthPixels, dp(460));
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(maxW, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sheet.addView(box, bp);
        box.post(() -> {
            int max = (int) (root.getHeight() * 0.7f);
            if (box.getHeight() > max) {
                ViewGroupHelper.setHeight(box, max);
            }
        });
        sheet.setVisibility(View.VISIBLE);
        box.setTranslationY(dp(300));
        box.animate().translationY(0).setDuration(220).setInterpolator(new DecelerateInterpolator(2f)).start();
    }

    /** Pembantu kecil untuk had tinggi helaian. */
    private static final class ViewGroupHelper {
        static void setHeight(View v, int hgt) {
            android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
            lp.height = hgt;
            v.setLayoutParams(lp);
        }
    }

    // ------------------------------------------------------------------ susunan
    private List<Tile> load() {
        android.content.SharedPreferences sp = Features.prefs(ctx);
        for (String k : PREF_LAYOUT_OLD) if (sp.contains(k)) sp.edit().remove(k).apply();   // gaya lama: mula semula sekali
        String s = sp.getString(Gaya.pref(Gaya.cur), Gaya.layout());
        List<Tile> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String part : s.split(",")) {
            String[] p = part.split(":");
            if (p.length != 3 || seen.contains(p[0])) continue;
            try {
                int w = Math.max(1, Math.min(CcGrid.COLS, Integer.parseInt(p[1])));
                int hh = Math.max(1, Math.min(CcGrid.MAX_H, Integer.parseInt(p[2])));
                Tile t = create(p[0], w, hh);
                if (t == null) continue;
                if (!t.fits(w, hh)) t.setSize(defW(p[0]), defH(p[0]));
                out.add(t);
                seen.add(p[0]);
            } catch (Exception e) { Log.w(TAG, "susunan " + part, e); }
        }
        if (out.isEmpty() && !Gaya.layout().equals(s)) {
            Features.prefs(ctx).edit().remove(Gaya.pref(Gaya.cur)).apply();
            return load();
        }
        return out;
    }

    private void save() {
        if (grid == null) return;
        StringBuilder b = new StringBuilder();
        for (Tile t : grid.tiles) {
            if (b.length() > 0) b.append(',');
            b.append(t.id).append(':').append(t.w).append(':').append(t.h);
        }
        Features.prefs(ctx).edit().putString(Gaya.pref(Gaya.cur), b.toString()).apply();
    }

    private static int defW(String id) {
        switch (id) {
            case "media": return 4;
            case "conn": case "focus": case "bt": case "torch": case "dns": case "calc": case "game": case "batt": case "ram": return 2;
            default: return 1;
        }
    }

    private static int defH(String id) {
        switch (id) {
            case "conn": case "media": case "bright": case "vol": return 2;
            default: return 1;
        }
    }

    private static int iconOf(String id) {
        switch (id) {
            case "conn": case "wifi": return R.drawable.ic_m_wifi;
            case "air": return R.drawable.ic_m_airplane;
            case "bt": return R.drawable.ic_m_bluetooth;
            case "data": return R.drawable.ic_m_cell;
            case "media": return R.drawable.ic_m_music;
            case "focus": return R.drawable.ic_m_dnd;
            case "bright": return R.drawable.ic_m_sun;
            case "vol": return R.drawable.ic_m_volume;
            case "rot": return R.drawable.ic_m_rotate;
            case "torch": return R.drawable.ic_m_flashlight;
            case "hot": return R.drawable.ic_m_hotspot;
            case "cast": return R.drawable.ic_m_cast;
            case "rec": return R.drawable.ic_m_record;
            case "game": return R.drawable.ic_m_game;
            case "dns": return R.drawable.ic_m_shield;
            case "saver": return R.drawable.ic_m_saver;
            case "dark": return R.drawable.ic_m_contrast;
            case "camera": return R.drawable.ic_m_camera;
            case "shot": return R.drawable.ic_m_screenshot;
            case "lock": return R.drawable.ic_m_lock;
            case "timer": return R.drawable.ic_m_timer;
            case "calc": return R.drawable.ic_m_calc;
            case "batt": return R.drawable.ic_m_battery;
            case "ram": return R.drawable.ic_m_memory;
            default: return R.drawable.ic_m_settings;
        }
    }

    // ------------------------------------------------------------------ tindakan
    /** Minta servis sistem CusRom buat togol yang perlukan kebenaran sistem. */
    void req(String act, boolean on) {
        try {
            Settings.Global.putString(cr, KEY_REQ, act + ":" + (on ? 1 : 0) + ":" + SystemClock.uptimeMillis());
            Log.i(TAG, "minta " + act + "=" + on);
        } catch (Exception e) {
            Log.w(TAG, "minta " + act, e);
        }
    }

    void reqRaw(String act, String val) {
        try {
            Settings.Global.putString(cr, KEY_REQ, act + ":" + val);
        } catch (Exception e) {
            Log.w(TAG, "minta " + act, e);
        }
    }

    /** Togol melalui sistem; jika keadaan tidak berubah dalam 3 s, buka halaman Tetapan berkaitan. */
    /** Permintaan suis yang belum disahkan: act -> {mahu (0/1), tamat (uptime ms)}. */
    private final java.util.Map<String, long[]> wanted = new java.util.HashMap<>();

    /**
     * Ketik suis: hantar permintaan, tunjuk "sedang hidupkan/matikan" sehingga keadaan sebenar
     * bertukar. Tetapan TIDAK dibuka sendiri; jika gagal, mesej ringkas sahaja.
     */
    private void reqChecked(String act, Tile.Spec s, String settingsAction) {
        boolean cur;
        try { cur = s.on(); } catch (Throwable t) { cur = false; }
        final boolean want = !cur;
        req(act, want);
        long limit = "bt".equals(act) || "air".equals(act) ? 12000 : 7000;
        wanted.put(act, new long[]{want ? 1 : 0, SystemClock.uptimeMillis() + limit});
        Runnable old = pending.remove(act);
        if (old != null) h.removeCallbacks(old);   // ketik berganda: semak keadaan terakhir sahaja
        Runnable check = new Runnable() {
            @Override public void run() {
                pending.remove(act);
                boolean now;
                try { now = s.on(); } catch (Throwable t) { now = !want; }
                int b = 0;
                try { b = s.busy(); } catch (Throwable ignored) { }
                if (now != want && b != 0 && wanted.containsKey(act)) {
                    // sistem masih dalam peralihan (cth. Bluetooth MENGHIDUPKAN): tunggu lagi
                    wanted.get(act)[1] = SystemClock.uptimeMillis() + 6000;
                    pending.put(act, this);
                    h.postDelayed(this, 6000);
                    return;
                }
                wanted.remove(act);
                if (now != want) {
                    Log.w(TAG, act + " tidak bertukar (mahu=" + want + ")");
                    if (root != null) Toast.makeText(ctx, R.string.cc_failed, Toast.LENGTH_SHORT).show();
                }
                refreshAll();
            }
        };
        pending.put(act, check);
        h.postDelayed(check, limit);
        refreshAll();
    }

    /** 1 = sedang hidupkan, -1 = sedang matikan, 0 = tiada (dari permintaan yang belum sah). */
    int pendingBusy(String act, boolean on) {
        long[] w = wanted.get(act);
        if (w == null) return 0;
        boolean want = w[0] == 1;
        if (on == want || SystemClock.uptimeMillis() > w[1]) return 0;
        return want ? 1 : -1;
    }

    /**
     * Skrin kunci sedang dipaparkan. Sama dengan semakan servis sistem (ControlCentre.locked), yang
     * juga menolak suis rangkaian semasa berkunci, jadi panel meminta buka kunci dahulu.
     */
    boolean secureLocked() {
        try {
            android.app.KeyguardManager km = ctx.getSystemService(android.app.KeyguardManager.class);
            return km != null && km.isKeyguardLocked();
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * Minta buka kunci (pengesahan sistem), kemudian buka {@code then} jika ada. Pulang true jika
     * skrin berkunci dan permintaan dihantar: pemanggil tidak meneruskan tindakan.
     */
    boolean needUnlock(Intent then) {
        if (!secureLocked()) return false;
        hideNow();
        Intent u = new Intent(ctx, UnlockActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (then != null) u.putExtra(UnlockActivity.EXTRA_TARGET, then);
        try { ctx.startActivity(u); } catch (Exception e) { Log.w(TAG, "buka kunci", e); }
        return true;
    }

    /** Suis yang tidak boleh diubah tanpa buka kunci (Wi-Fi, Bluetooth, pesawat, data, hotspot, DNS, rakam skrin, Game Space). */
    private Tile.Spec lockSafe(Tile.Spec s) {
        return new Tile.Spec() {
            @Override public boolean on() { return s.on(); }
            @Override public void click() { if (!needUnlock(null)) s.click(); }
            @Override public void longClick() { if (!needUnlock(null)) s.longClick(); }
            // berkunci: nama rangkaian/peranti (mungkin dari cache buka kunci terakhir) tidak dipapar
            @Override public String sub(boolean on) { return secureLocked() ? null : s.sub(on); }
            @Override public int busy() { return s.busy(); }
            @Override public int dots() { return s.dots(); }
            @Override public int dotsOn() { return s.dotsOn(); }
            @Override public boolean usable() { return s.usable(); }
        };
    }

    void launch(Intent i) {
        if (needUnlock(i)) return;
        hideNow();
        for (Intent x = i; x != null; x = fallback(x)) {
            try {
                ctx.startActivity(x.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (Exception e) {
                Log.w(TAG, "lancar " + x + ": " + e);
            }
        }
        android.widget.Toast.makeText(ctx, R.string.cc_failed, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** Intent ganti bila tiada app yang menerima (ROM tanpa skrin tertentu). */
    private Intent fallback(Intent i) {
        String a = i.getAction() == null ? "" : i.getAction();
        switch (a) {
            case AlarmClock.ACTION_SHOW_TIMERS: return new Intent(AlarmClock.ACTION_SHOW_ALARMS);
            case AlarmClock.ACTION_SHOW_ALARMS: return pkgLaunch("deskclock", "clock");
            case "android.settings.ZEN_MODE_SETTINGS": return new Intent(Settings.ACTION_SOUND_SETTINGS);
            case Settings.ACTION_DATA_ROAMING_SETTINGS: return new Intent(Settings.ACTION_WIRELESS_SETTINGS);
            case TETHER: case Settings.ACTION_CAST_SETTINGS: return new Intent(Settings.ACTION_WIRELESS_SETTINGS);
            case Settings.ACTION_WIRELESS_SETTINGS:
            case Settings.ACTION_SOUND_SETTINGS:
            case Settings.ACTION_DISPLAY_SETTINGS:
            case Settings.ACTION_BATTERY_SAVER_SETTINGS:
            case Settings.ACTION_AIRPLANE_MODE_SETTINGS:
                return new Intent(Settings.ACTION_SETTINGS);
            case MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA: return pkgLaunch("camera");
            case Intent.ACTION_MAIN:
                if (i.getSelector() != null) return pkgLaunch("calculator", "calc");
                return null;
            default: return null;
        }
    }

    /** Pelancar app pertama yang nama pakejnya mengandungi salah satu kata kunci. */
    private Intent pkgLaunch(String... keys) {
        android.content.pm.PackageManager pm = ctx.getPackageManager();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (String k : keys) {
            for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(q, 0)) {
                String p = r.activityInfo.packageName;
                if (p.toLowerCase(Locale.ROOT).contains(k)) {
                    Intent l = pm.getLaunchIntentForPackage(p);
                    if (l != null) return l;
                }
            }
        }
        return null;
    }

    private void global(int action, long delay) {
        hideNow();
        h.postDelayed(() -> svc.performGlobalAction(action), delay);
    }

    private Tile create(String id, int w, int hh) {
        switch (id) {
            case "conn": return connTile(w, hh);
            case "wifi": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_wifi, R.string.cc_t_wifi, lockSafe(wifi()));
            case "air": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_airplane, R.string.cc_t_air, lockSafe(airplane()));
            case "bt": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_bluetooth, R.string.cc_t_bt, lockSafe(bluetooth()));
            case "data": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_cell, R.string.cc_t_data, lockSafe(mobileData()));
            case "media": return new Tile.Player(this, w, hh, media());
            case "bright": return new Tile.Slider(this, id, w, hh, R.string.cc_t_bright, brightness());
            case "vol": return new Tile.Slider(this, id, w, hh, R.string.cc_t_vol, volume());
            case "focus": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_dnd, R.string.cc_t_focus, focus());
            case "rot": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_rotate, R.string.cc_t_rot, rotation());
            case "torch": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_flashlight, R.string.cc_t_torch, torch());
            case "hot": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_hotspot, R.string.cc_t_hot, lockSafe(hotspot()));
            case "cast": return action(id, w, hh, R.drawable.ic_m_cast, R.string.cc_t_cast,
                    () -> launch(new Intent(Settings.ACTION_CAST_SETTINGS)));
            case "rec": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_record, R.string.cc_t_rec, lockSafe(record()));
            case "game": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_game, R.string.game_space, lockSafe(game()));
            case "dns": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_shield, R.string.cc_t_dns, lockSafe(dns()));
            case "saver": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_saver, R.string.cc_t_saver, saver());
            case "dark": return new Tile.Toggle(this, id, w, hh, R.drawable.ic_m_contrast, R.string.cc_t_dark, dark());
            case "camera": return action(id, w, hh, R.drawable.ic_m_camera, R.string.cc_t_camera,
                    // skrin kunci: kamera selamat (tanpa akses galeri) terus, tanpa buka kunci
                    () -> {
                        if (secureLocked()) {
                            hideNow();
                            try {
                                ctx.startActivity(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                                return;
                            } catch (Exception e) { Log.w(TAG, "kamera selamat", e); }
                        }
                        launch(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA));
                    });
            case "shot": return action(id, w, hh, R.drawable.ic_m_screenshot, R.string.cc_t_shot,
                    () -> global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT, 450));
            case "lock": return action(id, w, hh, R.drawable.ic_m_lock, R.string.cc_t_lock,
                    () -> global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN, 200));
            case "timer": return action(id, w, hh, R.drawable.ic_m_timer, R.string.cc_t_timer,
                    () -> launch(new Intent(AlarmClock.ACTION_SHOW_TIMERS)));
            case "calc": return action(id, w, hh, R.drawable.ic_m_calc, R.string.cc_t_calc,
                    () -> launch(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)));
            case "settings": return action(id, w, hh, R.drawable.ic_m_settings, R.string.cc_t_settings,
                    () -> launch(new Intent(Settings.ACTION_SETTINGS)));
            case "batt": return new Meter(this, id, w, hh, () -> launch(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY)));
            case "ram": return new Meter(this, id, w, hh,
                    () -> launch(new Intent(ctx, my.cusrom.assistant.opt.OptimizeActivity.class)));
            default: return null;
        }
    }

    private Tile action(String id, int w, int hh, int icon, int label, Runnable r) {
        return new Tile.Toggle(this, id, w, hh, icon, label, new Tile.Spec() {
            @Override public boolean on() { return false; }
            @Override public void click() { r.run(); }
            @Override public String sub(boolean on) { return ""; }
        });
    }

    private Tile connTile(int w, int hh) {
        return new Tile.Group(this, w, hh,
                new int[]{R.drawable.ic_m_airplane, R.drawable.ic_m_cell, R.drawable.ic_m_wifi, R.drawable.ic_m_bluetooth},
                new int[]{R.string.cc_t_air, R.string.cc_t_data, R.string.cc_t_wifi, R.string.cc_t_bt},
                new Tile.Spec[]{lockSafe(airplane()), lockSafe(mobileData()), lockSafe(wifi()), lockSafe(bluetooth())});
    }

    private Tile.Spec airplane() {
        return new Tile.Spec() {
            @Override public boolean on() { return Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1; }
            @Override public void click() { reqChecked("air", this, Settings.ACTION_AIRPLANE_MODE_SETTINGS); }
            @Override public int busy() { return pendingBusy("air", on()); }
            @Override public void longClick() { launch(new Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)); }
        };
    }

    /** Ada sekurang-kurangnya satu slot SIM yang sedia (tanpa kebenaran telefon). */
    private boolean simReady() {
        try {
            TelephonyManager tm = ctx.getSystemService(TelephonyManager.class);
            int n = Math.max(1, tm.getActiveModemCount());
            for (int i = 0; i < n; i++) if (tm.getSimState(i) == TelephonyManager.SIM_STATE_READY) return true;
            return false;
        } catch (Throwable t) { return true; }
    }

    private Tile.Spec mobileData() {
        return new Tile.Spec() {
            @Override public boolean on() {
                try { return ctx.getSystemService(TelephonyManager.class).isDataEnabled(); }
                catch (Throwable t) { return Settings.Global.getInt(cr, "mobile_data", 1) == 1; }
            }
            @Override public void click() { reqChecked("data", this, Settings.ACTION_DATA_ROAMING_SETTINGS); }
            @Override public int busy() { return pendingBusy("data", on()); }
            @Override public void longClick() { launch(new Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)); }
            // seperti jubin data sistem: tiada SIM sedia atau mod pesawat = tidak tersedia
            @Override public boolean usable() {
                return Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 0 && simReady();
            }
            @Override public String sub(boolean on) {
                if (Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1) return ctx.getString(R.string.cc_airplane_on);
                if (!simReady()) return ctx.getString(R.string.cc_no_sim);
                if (stOp == null) return null;
                if (!on) return stOp + " · " + ctx.getString(R.string.state_off);
                return stNet == null || stNet.isEmpty() ? stOp : stOp + " · " + stNet;
            }
        };
    }

    private static final String TETHER = "android.settings.TETHER_SETTINGS";

    /** Hotspot Wi-Fi: keadaan dari servis sistem (status), suis melalui servis (TetheringManager). */
    private Tile.Spec hotspot() {
        return new Tile.Spec() {
            @Override public boolean on() { return stHot; }
            @Override public void click() {
                if (!stGot) { launch(new Intent(TETHER)); return; }   // keadaan belum diketahui (contoh berkunci)
                reqChecked("hot", this, TETHER);
            }
            @Override public int busy() { return pendingBusy("hot", on()); }
            @Override public void longClick() { launch(new Intent(TETHER)); }
            @Override public String sub(boolean on) { return ctx.getString(on ? R.string.state_on : R.string.state_off); }
        };
    }

    private Tile.Spec wifi() {
        return new Tile.Spec() {
            @Override public boolean on() { return ctx.getSystemService(WifiManager.class).isWifiEnabled(); }
            @Override public void click() { reqChecked("wifi", this, Settings.ACTION_WIFI_SETTINGS); }
            @Override public int busy() {
                int st = ctx.getSystemService(WifiManager.class).getWifiState();
                if (st == WifiManager.WIFI_STATE_ENABLING) return 1;
                if (st == WifiManager.WIFI_STATE_DISABLING) return -1;
                return pendingBusy("wifi", on());
            }
            @Override public void longClick() { showList("wifi"); }
            @Override public String sub(boolean on) { return on ? wifiSub() : null; }
        };
    }

    private Tile.Spec bluetooth() {
        return new Tile.Spec() {
            @Override public boolean on() {
                BluetoothManager bm = ctx.getSystemService(BluetoothManager.class);
                BluetoothAdapter a = bm == null ? null : bm.getAdapter();
                return a != null && a.isEnabled();
            }
            @Override public void click() { reqChecked("bt", this, Settings.ACTION_BLUETOOTH_SETTINGS); }
            @Override public int busy() {
                BluetoothManager bm = ctx.getSystemService(BluetoothManager.class);
                BluetoothAdapter a = bm == null ? null : bm.getAdapter();
                int st = a == null ? BluetoothAdapter.STATE_OFF : a.getState();
                if (st == BluetoothAdapter.STATE_TURNING_ON) return 1;
                if (st == BluetoothAdapter.STATE_TURNING_OFF) return -1;
                return pendingBusy("bt", on());
            }
            @Override public void longClick() { showList("bt"); }
            @Override public String sub(boolean on) {
                if (!on || !stGot) return null;
                if (stBt == null) return ctx.getString(R.string.cc_not_connected);
                return stBtBat >= 0 ? stBt + " · " + stBtBat + "%" : stBt;
            }
        };
    }

    private Tile.Spec focus() {
        return new Tile.Spec() {
            NotificationManager nm() { return ctx.getSystemService(NotificationManager.class); }
            @Override public boolean on() {
                return nm().getCurrentInterruptionFilter() > NotificationManager.INTERRUPTION_FILTER_ALL;
            }
            @Override public void click() {
                NotificationManager nm = nm();
                if (!nm.isNotificationPolicyAccessGranted()) {
                    NotifListener.ensureAccess(ctx);
                    Log.w(TAG, "tiada akses Jangan Ganggu, buka tetapan");
                    launch(new Intent("android.settings.ZEN_MODE_SETTINGS"));
                    return;
                }
                nm.setInterruptionFilter(on() ? NotificationManager.INTERRUPTION_FILTER_ALL
                        : NotificationManager.INTERRUPTION_FILTER_PRIORITY);
            }
            @Override public void longClick() { launch(new Intent("android.settings.ZEN_MODE_SETTINGS")); }
            @Override public String sub(boolean on) {
                return ctx.getString(on ? R.string.cc_dnd_on : R.string.state_off);
            }
        };
    }

    private Tile.Spec rotation() {
        return new Tile.Spec() {
            @Override public boolean on() { return Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1; }
            @Override public void click() {
                try { Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, on() ? 0 : 1); }
                catch (Exception e) { Log.w(TAG, "autoputar", e); launch(new Intent(Settings.ACTION_DISPLAY_SETTINGS)); }
            }
            @Override public void longClick() { launch(new Intent(Settings.ACTION_DISPLAY_SETTINGS)); }
        };
    }

    private Tile.Spec torch() {
        return new Tile.Spec() {
            my.cusrom.assistant.torch.Torch t() { return my.cusrom.assistant.torch.Torch.get(ctx); }
            int[] steps() {
                int max = t().max();
                return new int[]{Math.max(1, Math.round(max / 3f)), Math.max(1, Math.round(max * 2 / 3f)), max};
            }
            int index() {
                int lvl = t().level(), best = 0;
                int[] s = steps();
                for (int i = 0; i < 3; i++) if (Math.abs(s[i] - lvl) < Math.abs(s[best] - lvl)) best = i;
                return best;
            }
            @Override public boolean on() { return t().isOn(); }
            @Override public void click() {
                my.cusrom.assistant.torch.Torch t = t();
                if (!t.available()) return;
                if (!t.adjustable()) { t.toggle(); return; }
                int[] s = steps();
                if (!t.isOn()) t.set(true, s[0]);
                else if (index() >= 2) t.set(false, t.level());
                else t.set(true, s[index() + 1]);
            }
            @Override public void longClick() {
                showTorch();
            }
            @Override public int dots() { return t().adjustable() ? 3 : 0; }
            @Override public int dotsOn() { return index() + 1; }
            @Override public String sub(boolean on) {
                return on && t().adjustable() ? ctx.getString(R.string.cc_level, index() + 1) : null;
            }
        };
    }

    private Tile.Spec record() {
        return new Tile.Spec() {
            @Override public boolean on() { return my.cusrom.assistant.game.ScreenRecorder.isRunning(); }
            @Override public void click() {
                if (on()) my.cusrom.assistant.game.ScreenRecorder.stopNow(ctx);
                else launch(new Intent(ctx, my.cusrom.assistant.game.RecordActivity.class));
            }
        };
    }

    private Tile.Spec game() {
        return new Tile.Spec() {
            @Override public boolean on() { return Features.on(ctx, "game_enabled", true); }
            @Override public void click() {
                Features.put(ctx, "game_enabled", !on());
                Features.sync(ctx);
            }
            @Override public void longClick() {
                launch(new Intent(ctx, my.cusrom.assistant.game.GameSpaceActivity.class));
            }
        };
    }

    private Tile.Spec dns() {
        return new Tile.Spec() {
            @Override public boolean on() { return "hostname".equals(my.cusrom.assistant.dns.Dns.mode(ctx)); }
            @Override public void click() {
                if (on()) my.cusrom.assistant.dns.Dns.setMode(ctx, "opportunistic");
                else my.cusrom.assistant.dns.Dns.setHost(ctx, my.cusrom.assistant.dns.Dns.last(ctx));
            }
            @Override public void longClick() { showList("dns"); }
            @Override public String sub(boolean on) {
                String l = my.cusrom.assistant.dns.Dns.label(ctx);
                long n = on ? dnsBlockedToday() : -1;
                return n > 0 ? ctx.getString(R.string.cc_dns_blocked, l, java.text.NumberFormat.getIntegerInstance().format(n)) : l;
            }
        };
    }

    private Tile.Spec saver() {
        return new Tile.Spec() {
            @Override public boolean on() { return ctx.getSystemService(PowerManager.class).isPowerSaveMode(); }
            @Override public void click() { reqChecked("saver", this, Settings.ACTION_BATTERY_SAVER_SETTINGS); }
            @Override public int busy() { return pendingBusy("saver", on()); }
            @Override public void longClick() { launch(new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)); }
        };
    }

    private Tile.Spec dark() {
        return new Tile.Spec() {
            @Override public boolean on() {
                UiModeManager um = ctx.getSystemService(UiModeManager.class);
                int m = um.getNightMode();
                if (m == UiModeManager.MODE_NIGHT_YES) return true;
                if (m == UiModeManager.MODE_NIGHT_NO) return false;
                return (ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                        == Configuration.UI_MODE_NIGHT_YES;
            }
            @Override public void click() { reqChecked("dark", this, Settings.ACTION_DISPLAY_SETTINGS); }
            @Override public int busy() { return pendingBusy("dark", on()); }
            @Override public void longClick() { launch(new Intent(Settings.ACTION_DISPLAY_SETTINGS)); }
        };
    }

    private Tile.Level brightness() {
        return new Tile.Level() {
            @Override public float get() {
                int v = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128);
                return (float) Math.pow(Math.max(0, v - 1) / 254f, 1 / 2.2);
            }
            @Override public void set(float f, boolean done) {
                try {
                    if (Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                            != Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) {
                        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    }
                    int v = 1 + Math.round((float) Math.pow(f, 2.2) * 254);
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, v);
                } catch (Exception e) { Log.w(TAG, "kecerahan", e); }
            }
            @Override public int icon(float v) { return R.drawable.ic_m_sun; }
        };
    }

    private Tile.Level volume() {
        return new Tile.Level() {
            AudioManager am() { return ctx.getSystemService(AudioManager.class); }
            @Override public float get() {
                AudioManager am = am();
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                return max <= 0 ? 0 : am.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) max;
            }
            @Override public void set(float f, boolean done) {
                try {
                    AudioManager am = am();
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(f * max), 0);
                } catch (Exception e) { Log.w(TAG, "kelantangan", e); }
            }
            @Override public int icon(float v) { return v <= 0.001f ? R.drawable.ic_m_volume_off : R.drawable.ic_m_volume; }
        };
    }

    /** Lagu terakhir dimainkan (dalam memori proses), untuk disambung bila tiada sesi aktif. */
    private static Tile.Snap lastMedia;
    private static String lastKey;
    /** Pemain yang dipilih dengan leretan; dilupakan bila panel ditutup. */
    private android.media.session.MediaSession.Token chosen;

    private Tile.Media media() {
        return new Tile.Media() {
            List<MediaController> all() {
                List<MediaController> out = new ArrayList<>();
                try {
                    for (MediaController c : ctx.getSystemService(MediaSessionManager.class)
                            .getActiveSessions(new ComponentName(ctx, NotifListener.class))) if (c.getMetadata() != null) out.add(c);
                } catch (Throwable ignored) { }
                return out;
            }
            @Override public int count() { return all().size(); }
            @Override public void select(int dir) {
                List<MediaController> l = all();
                MediaController now = mc();
                if (l.size() < 2 || now == null) return;
                int at = 0;
                for (int i = 0; i < l.size(); i++) if (l.get(i).getSessionToken().equals(now.getSessionToken())) at = i;
                chosen = l.get((at + dir + l.size()) % l.size()).getSessionToken();
            }
            MediaController mc() {
                try {
                    MediaSessionManager m = ctx.getSystemService(MediaSessionManager.class);
                    List<MediaController> l = m.getActiveSessions(new ComponentName(ctx, NotifListener.class));
                    if (chosen != null) for (MediaController c : l) if (chosen.equals(c.getSessionToken()) && c.getMetadata() != null) return c;
                    MediaController pick = null;
                    for (MediaController c : l) {
                        PlaybackState s = c.getPlaybackState();
                        if (s != null && s.getState() == PlaybackState.STATE_PLAYING) return c;
                        if (pick == null && c.getMetadata() != null) pick = c;
                    }
                    return pick;
                } catch (Throwable t) {
                    return null;
                }
            }
            @Override public Tile.Snap snap() {
                MediaController c = mc();
                MediaMetadata md = c == null ? null : c.getMetadata();
                if (md == null) {
                    Tile.Snap l = lastMedia;
                    if (l == null) return null;
                    l.live = false;
                    l.playing = false;
                    return l;
                }
                Tile.Snap n = new Tile.Snap();
                n.live = true;
                CharSequence t = md.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                n.title = t != null ? t : md.getText(MediaMetadata.METADATA_KEY_TITLE);
                if (n.title == null) n.title = "";
                CharSequence ar = md.getText(MediaMetadata.METADATA_KEY_ARTIST);
                n.artist = ar != null ? ar : md.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
                if (n.artist == null) n.artist = "";
                n.dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
                String pkg = c.getPackageName();
                n.pkg = pkg;
                String key = pkg + "|" + n.title + "|" + n.artist;
                Tile.Snap old = lastMedia;
                if (old != null && old.art != null && key.equals(lastKey)) {
                    n.art = old.art;
                    n.app = old.app;
                    n.appIcon = old.appIcon;
                } else {
                    Bitmap b = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                    if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                    n.art = b;
                    try {
                        android.content.pm.PackageManager pm = ctx.getPackageManager();
                        android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                        n.app = pm.getApplicationLabel(ai);
                        n.appIcon = pm.getApplicationIcon(ai);
                    } catch (Exception e) { n.app = pkg; }
                }
                PlaybackState st = c.getPlaybackState();
                if (st != null) {
                    n.playing = st.getState() == PlaybackState.STATE_PLAYING;
                    long pos = st.getPosition();
                    if (n.playing && st.getLastPositionUpdateTime() > 0) {
                        pos += (long) ((android.os.SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime())
                                * st.getPlaybackSpeed());
                    }
                    n.pos = Math.max(0, pos);
                    n.canSeek = (st.getActions() & PlaybackState.ACTION_SEEK_TO) != 0;
                }
                lastMedia = n;
                lastKey = key;
                return n;
            }
            @Override public void prev() { MediaController c = mc(); if (c != null) c.getTransportControls().skipToPrevious(); }
            @Override public void next() { MediaController c = mc(); if (c != null) c.getTransportControls().skipToNext(); }
            @Override public void seek(long ms) { MediaController c = mc(); if (c != null) c.getTransportControls().seekTo(ms); }
            @Override public void toggle() {
                MediaController c = mc();
                if (c == null) {
                    // tiada sesi: hantar butang main, sistem menyambung pemain media terakhir
                    android.media.AudioManager am = ctx.getSystemService(android.media.AudioManager.class);
                    long now = android.os.SystemClock.uptimeMillis();
                    am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN,
                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY, 0));
                    am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP,
                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY, 0));
                    Log.i(TAG, "media: sambung pemain terakhir");
                    return;
                }
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) c.getTransportControls().pause();
                else c.getTransportControls().play();
            }
            @Override public void open() {
                if (needUnlock(null)) return;
                MediaController c = mc();
                if (c == null || c.getSessionActivity() == null) {
                    Tile.Snap l = lastMedia;
                    String pkg = c != null ? c.getPackageName() : l != null ? l.pkg : null;
                    Intent li = pkg == null ? null : ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                    if (li != null) launch(li);
                    return;
                }
                hideNow();
                try {
                    android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
                    o.setPendingIntentBackgroundActivityStartMode(
                            android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                    c.getSessionActivity().send(ctx, 0, null, null, null, null, o.toBundle());
                } catch (Exception e) { Log.w(TAG, "buka media", e); }
            }
        };
    }
}
