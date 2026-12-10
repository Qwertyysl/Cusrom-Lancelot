package my.cusrom.assistant.notif;

import android.accessibilityservice.AccessibilityService;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.format.DateUtils;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.SystemHelperService;
import my.cusrom.assistant.pc.shell.NotifListener;
import my.cusrom.assistant.ui.Ui;

/**
 * Bar status CusRom.
 * Pulau media: notch dipanjangkan ke kiri dan kanan bila app lain memainkan media di latar; seni album
 * berputar di kiri notch, palang bunyi di kanan. Tekan: tetingkap kecil kawalan.
 * Lencana kiraan: ikon pemberitahuan kekal ikon sistem; nombor kecil diletak di bucu kanan atas ikon
 * pertama (paling kiri) (kedudukan dibaca dari pokok kebolehcapaian SystemUI), tidak boleh ditekan.
 * Disorok: skrin mati/kunci, Pusat Kawalan atau panel pemberitahuan sistem dibuka, bar status tersorok;
 * pulau juga disorok dalam landskap. Sumber: sesi media aktif + pendengar pemberitahuan CusRom.
 */
public final class MediaPill {
    static final String TAG = "CusRomMediaPill";
    private static final int M_NONE = 0, M_PILL = 1, M_CARD = 2;
    private static final long GRACE_MS = 10_000, CARD_MS = 8_000;
    private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private static MediaPill sInst;

    private final AccessibilityService svc;
    private final WindowManager wm;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Map<MediaController, MediaController.Callback> cbs = new HashMap<>();
    private final List<ValueAnimator> loops = new ArrayList<>();
    private MediaSessionManager msm;
    private final MediaSessionManager.OnActiveSessionsChangedListener sessions = l -> { track(l); render(); };
    private FrameLayout win;
    private WindowManager.LayoutParams lp;
    private int mode = M_NONE;
    private boolean cardOpen, notesValid, barsVisible = true, dragging;
    private boolean notesDirty = true;
    private List<StatusBarNotification> notes = new ArrayList<>();
    private FrameLayout badge;
    private WindowManager.LayoutParams badgeLp;
    private String badgeKey = "", lastBadge = "";
    private static final String SYSUI = "com.android.systemui:id/";
    private final Runnable renderR = this::render;
    private String lastGate = "", shownKey = "";
    private long pausedAt;
    private MediaController cur;
    private ImageView art, playBtn;
    private TextView tPos, tDur;
    private SeekBar bar;
    private final android.content.BroadcastReceiver clock = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, android.content.Intent i) { render(); }
    };
    private boolean clockOn;
    private final Runnable tick = this::onTick, cardTimeout = () -> { cardOpen = false; render(); },
            graceEnd = this::render, recheck = this::render, listen = this::listen;

    private final SpeedChip speed;

    private MediaPill(AccessibilityService s) {
        svc = s;
        wm = s.getSystemService(WindowManager.class);
        speed = new SpeedChip(s, h);
    }

    public static void attach(AccessibilityService s) {
        detach();
        MediaPill p = new MediaPill(s);
        sInst = p;
        p.h.post(p.listen);
    }

    public static void detach() {
        MediaPill p = sInst;
        sInst = null;
        if (p != null) p.h.post(p::stop);
    }

    /** App di depan, skrin, Pusat Kawalan berubah: terbitkan semula paparan. */
    public static void refresh() {
        MediaPill p = sInst;
        if (p == null) return;
        p.h.removeCallbacks(p.renderR);   // acara tetingkap datang bertubi: satu render
        p.h.postDelayed(p.renderR, 60);
    }

    /** Pemberitahuan berubah (dari pendengar): senarai ditapis semula, dikumpul 250 ms. */
    public static void notifsChanged() {
        MediaPill p = sInst;
        if (p == null) return;
        p.notesDirty = true;
        p.h.removeCallbacks(p.renderR);
        p.h.postDelayed(p.renderR, 250);
    }

    // ---------------------------------------------------------------- sesi media

    /** Daftar pendengar sesi; akses pendengar pemberitahuan mungkin belum diberi: cuba lagi. */
    private void listen() {
        if (sInst != this || msm != null) return;
        if (!clockOn) {
            android.content.IntentFilter f = new android.content.IntentFilter(android.content.Intent.ACTION_TIME_TICK);
            f.addAction(android.content.Intent.ACTION_TIME_CHANGED);
            f.addAction(android.content.Intent.ACTION_CONFIGURATION_CHANGED);
            svc.registerReceiver(clock, f);
            clockOn = true;
        }
        NotifListener.ensureAccess(svc);
        try {
            MediaSessionManager m = svc.getSystemService(MediaSessionManager.class);
            ComponentName cn = new ComponentName(svc, NotifListener.class);
            m.addOnActiveSessionsChangedListener(sessions, cn, h);
            msm = m;
            track(m.getActiveSessions(cn));
            render();
            Log.i(TAG, "mendengar sesi media");
        } catch (SecurityException e) {
            h.postDelayed(listen, 30_000);   // akses belum diberi oleh servis sistem
        } catch (Throwable t) {
            Log.w(TAG, "sesi media", t);
        }
    }

    private void track(List<MediaController> l) {
        for (Map.Entry<MediaController, MediaController.Callback> e : cbs.entrySet()) {
            try { e.getKey().unregisterCallback(e.getValue()); } catch (Exception ignored) { }
        }
        cbs.clear();
        if (l == null) return;
        for (MediaController c : l) {
            MediaController.Callback cb = new MediaController.Callback() {
                @Override public void onPlaybackStateChanged(PlaybackState s) { render(); }
                @Override public void onMetadataChanged(MediaMetadata m) { render(); }
                @Override public void onSessionDestroyed() { render(); }
            };
            try { c.registerCallback(cb, h); cbs.put(c, cb); } catch (Exception ignored) { }
        }
    }

    private void stop() {
        h.removeCallbacksAndMessages(null);
        if (clockOn) { try { svc.unregisterReceiver(clock); } catch (Exception ignored) { } clockOn = false; }
        try { if (msm != null) msm.removeOnActiveSessionsChangedListener(sessions); } catch (Exception ignored) { }
        msm = null;
        track(null);
        removeWindow();
        removeBadge();
        speed.stop();
    }

    private static boolean playing(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        if (s == null) return false;
        int st = s.getState();
        return st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING;
    }

    /** Sesi yang dimainkan, atau sesi yang sama baru dijeda (dalam tempoh 10 s). */
    private MediaController pick() {
        MediaController keep = null;
        for (MediaController c : cbs.keySet()) {
            if (c.getMetadata() == null) continue;
            if (playing(c)) return c;
            if (cur != null && c.getSessionToken().equals(cur.getSessionToken())) keep = c;
        }
        return keep;
    }

    // ---------------------------------------------------------------- keputusan

    /** Syarat umum pulau dan lencana; "" = boleh dipapar (landskap disemak berasingan). */
    private String gate() {
        if (!svc.getSystemService(PowerManager.class).isInteractive()) return "skrin mati";
        if (svc.getSystemService(KeyguardManager.class).isKeyguardLocked()) return "skrin kunci";
        try { if (my.cusrom.assistant.cc.Cc.isOpen()) return "Pusat Kawalan dibuka"; } catch (Throwable ignored) { }
        String sh = shade();
        if (sh != null) return "panel sistem dibuka (" + sh + ")";
        return "";
    }

    /** App media itu sendiri di depan: bahagian media tidak dipapar (semak semula sendiri). */
    private boolean mediaInFront(MediaController c) {
        if (!c.getPackageName().equals(topPkg())) return false;
        // gerak isyarat ke skrin utama tidak selalu hantar acara tetingkap
        h.removeCallbacks(recheck);
        h.postDelayed(recheck, 3000);
        return true;
    }

    /**
     * Panel pemberitahuan/Tetapan Pantas sistem terbuka: tetingkap sistem hampir sepenuh skrin.
     * Senarai gagal/kosong = dianggap tertutup (kapsul tidak hilang kerana ralat).
     */
    private String shade() {
        try {
            List<AccessibilityWindowInfo> ws = svc.getWindows();
            android.util.DisplayMetrics dm = svc.getResources().getDisplayMetrics();
            Rect b = new Rect();
            for (AccessibilityWindowInfo w : ws) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                w.getBoundsInScreen(b);
                if (b.height() > dm.heightPixels / 2 && b.width() > dm.widthPixels / 2) {
                    CharSequence t = w.getTitle();
                    return t == null ? "tanpa nama" : t.toString();
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /**
     * Pemberitahuan yang SystemUI akan tunjuk sebagai ikon bar status: tanpa ringkasan kumpulan
     * (jika ada anak), media, ambient, disekat DND, dan senyap jika sistem menyorok ikon senyap.
     * Terbaru dahulu.
     */
    private List<StatusBarNotification> notifs() {
        List<StatusBarNotification> out = new ArrayList<>();
        StatusBarNotification[] a = NotifListener.active();
        if (a == null) return out;
        NotificationListenerService.RankingMap rm = NotifListener.ranking();
        boolean hideSilent = true;
        try { hideSilent = svc.getSystemService(NotificationManager.class).shouldHideSilentStatusBarIcons(); }
        catch (Exception ignored) { }
        HashSet<String> parents = new HashSet<>();
        for (StatusBarNotification n : a) {
            if ((n.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) == 0 && n.isGroup()) parents.add(n.getGroupKey());
        }
        NotificationListenerService.Ranking r = new NotificationListenerService.Ranking();
        for (StatusBarNotification n : a) {
            Notification no = n.getNotification();
            if ((no.flags & Notification.FLAG_GROUP_SUMMARY) != 0 && parents.contains(n.getGroupKey())) continue;
            if (no.extras != null && no.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) continue;
            // rakaman/servis CusRom sendiri: cip merah sistem sudah menunjukkannya
            if (n.getPackageName().equals(svc.getPackageName()) && (no.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) continue;
            if (rm != null && rm.getRanking(n.getKey(), r)) {
                if (r.isAmbient()) continue;
                if ((r.getSuppressedVisualEffects() & NotificationManager.Policy.SUPPRESSED_EFFECT_STATUS_BAR) != 0) continue;
                if (hideSilent && r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) continue;
            }
            out.add(n);
        }
        out.sort((x, y) -> Long.compare(y.getPostTime(), x.getPostTime()));
        return out;
    }

    /** Nilai sisipan terakhir tetingkap kapsul (diagnosis sahaja). */
    private boolean insetsVis = true;
    private String lastState = "";

    /**
     * Bar status SystemUI benar-benar dipapar (bukan app skrin penuh): tetingkap sistem selebar skrin
     * di bahagian atas setinggi bar status. Senarai tiada/gagal = dianggap kelihatan.
     */
    private boolean statusBarShown() {
        try {
            List<AccessibilityWindowInfo> ws = svc.getWindows();
            if (ws == null || ws.isEmpty()) return true;
            int sb = statusBarH();
            int w = svc.getResources().getDisplayMetrics().widthPixels;
            Rect b = new Rect();
            for (AccessibilityWindowInfo x : ws) {
                if (x.getType() != AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                x.getBoundsInScreen(b);
                if (b.top <= 0 && b.height() >= sb / 2 && b.height() <= sb * 2 && b.width() > w / 2) return true;
            }
            return false;
        } catch (Throwable t) { return true; }
    }

    /** Pakej aktiviti teratas (REAL_GET_TASKS); jika gagal, acara tetingkap terakhir. */
    private String topPkg() {
        try {
            List<android.app.ActivityManager.RunningTaskInfo> t =
                    svc.getSystemService(android.app.ActivityManager.class).getRunningTasks(1);
            if (!t.isEmpty() && t.get(0).topActivity != null) return t.get(0).topActivity.getPackageName();
        } catch (Throwable e) { Log.w(TAG, "tugas teratas", e); }
        SystemHelperService hs = SystemHelperService.get();
        return hs == null ? "" : hs.foreground();
    }

    private void render() {
        if (sInst != this) return;
        MediaController c = pick();
        boolean play = c != null && playing(c);
        if (c != null && !play) {
            if (pausedAt == 0) pausedAt = SystemClock.uptimeMillis();
            long left = pausedAt + GRACE_MS - SystemClock.uptimeMillis();
            if (left <= 0 && !cardOpen) c = null;
            else { h.removeCallbacks(graceEnd); h.postDelayed(graceEnd, Math.max(50, left + 20)); }
        } else pausedAt = 0;
        String g = gate();
        boolean land = svc.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        String gm = !g.isEmpty() ? g : land && !cardOpen ? "landskap" : "";
        boolean mediaOn = gm.isEmpty() && c != null && !mediaInFront(c);
        if (!g.isEmpty()) { notes = new ArrayList<>(); notesValid = false; }
        else if (notesDirty || !notesValid) { notes = notifs(); notesDirty = false; notesValid = true; }
        int want = !mediaOn ? M_NONE : cardOpen ? M_CARD : M_PILL;
        String why = (!gm.isEmpty() ? gm : want == M_NONE ? (c != null ? "app media di depan" : "tiada media")
                : "dipapar: media=" + c.getPackageName()) + " pemberitahuan=" + notes.size();
        boolean bv = g.isEmpty() ? statusBarShown() : barsVisible;
        if (!why.equals(lastGate) || bv != barsVisible) {
            Log.i(TAG, why + " | bar=" + (bv ? "kelihatan" : "tersorok") + " sisipan=" + (insetsVis ? "kelihatan" : "tersorok"));
            lastGate = why;
        }
        barsVisible = bv;
        if (want != M_CARD) cardOpen = false;
        cur = c;
        apply(want, c, mediaOn);
        applyBarsVis();
        updateBadge(g.isEmpty() && bv && want != M_CARD ? notes.size() : 0, true);
        speed.update(g.isEmpty() && bv && SpeedChip.enabled(svc));
        h.removeCallbacks(stateLog);
        if (win != null && want != M_NONE) h.postDelayed(stateLog, 700);   // selepas animasi masuk
    }

    /** Diagnosis: saiz & keterlihatan sebenar kapsul (log hanya bila berubah). */
    private final Runnable stateLog = () -> {
        if (win == null || win.getChildCount() == 0) return;
        View v0 = win.getChildAt(0);
        String st = "pulau: " + v0.getWidth() + "x" + v0.getHeight() + " x=" + lp.x + " "
                + (v0.getVisibility() == View.VISIBLE ? "kelihatan" : "tersorok") + " alpha=" + v0.getAlpha();
        if (!st.equals(lastState)) { Log.i(TAG, st); lastState = st; }
    };

    // ---------------------------------------------------------------- tetingkap

    private int dp(float v) { return Ui.dp(svc, v); }

    private int statusBarH() {
        int id = svc.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? svc.getResources().getDimensionPixelSize(id) : dp(24);
    }

    private int sysuiDimen(String name, int def) {
        try {
            Context s = svc.createPackageContext("com.android.systemui", 0);
            int id = s.getResources().getIdentifier(name, "dimen", "com.android.systemui");
            if (id != 0) return s.getResources().getDimensionPixelSize(id);
        } catch (Exception ignored) { }
        return def;
    }

    /** Lebar sisi pulau di kiri dan kanan notch (seni album / palang bunyi). */
    private int wing() { return dp(28); }

    /** Notch sebenar (cutout atas); tiada notch: ruang 24 dp di tengah atas supaya pulau tetap seimbang. */
    private Rect notch() {
        int cx = svc.getResources().getDisplayMetrics().widthPixels / 2;
        try {
            android.view.WindowMetrics m = wm.getCurrentWindowMetrics();
            android.view.DisplayCutout dc = m.getWindowInsets().getDisplayCutout();
            if (dc != null) {
                Rect r = dc.getBoundingRectTop();
                if (r != null && !r.isEmpty()) return new Rect(r);
            }
            cx = m.getBounds().width() / 2;
        } catch (Throwable ignored) { }
        return new Rect(cx - dp(12), 0, cx + dp(12), dp(20));
    }

    /** Kedudukan x pulau: sisi kiri bermula satu sayap sebelum notch. */
    private int capsuleX() { return notch().left - wing(); }

    private static GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(r);
        return g;
    }

    private boolean ensureWindow() {
        if (win != null) return true;
        win = new FrameLayout(svc) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    if (mode == M_CARD) { cardOpen = false; render(); }
                    return true;
                }
                if (mode == M_CARD && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    h.removeCallbacks(cardTimeout);
                    h.postDelayed(cardTimeout, CARD_MS);
                }
                return super.dispatchTouchEvent(e);
            }
        };
        win.setClipChildren(false);
        // app skrin penuh (bar status tersorok): pil tidak dipapar di atas kandungan
        // Sisipan tetingkap ini sendiri hanya pencetus: tindanan di atas StatusBar boleh tidak menerima
        // sumber statusBars, jadi keputusan dibuat dalam render() dari senarai tetingkap (statusBarShown).
        win.setOnApplyWindowInsetsListener((v, in) -> {
            insetsVis = in.isVisible(WindowInsets.Type.statusBars());
            refresh();
            return in;
        });
        lp = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("CusRomMediaPill");
        place(M_PILL);
        try { wm.addView(win, lp); } catch (Exception e) { Log.w(TAG, "tetingkap", e); win = null; return false; }
        return true;
    }

    private void place(int m) {
        if (m == M_CARD) {
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.x = 0;
            lp.y = dp(8);
        } else {
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = capsuleX();
            lp.y = 0;
        }
    }

    /**
     * Bar status tersorok (app skrin penuh): kapsul tidak dipapar. Akar tetingkap kekal VISIBLE supaya
     * sisipan terus diterima; anak disorok dan tetingkap tidak menerima sentuhan.
     */
    private void applyBarsVis() {
        if (win == null || lp == null) return;
        boolean show = mode != M_PILL || barsVisible;
        if (win.getChildCount() > 0) win.getChildAt(0).setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        int fl = show ? lp.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                : lp.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (fl != lp.flags) {
            lp.flags = fl;
            try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
        }
    }

    private void removeWindow() {
        stopLoops();
        h.removeCallbacks(tick);
        h.removeCallbacks(cardTimeout);
        if (win != null) try { wm.removeViewImmediate(win); } catch (Exception ignored) { }
        win = null;
        mode = M_NONE;
        shownKey = "";
        art = playBtn = null;
        bar = null;
        tPos = tDur = null;
    }

    private void stopLoops() {
        for (ValueAnimator a : loops) a.cancel();
        loops.clear();
    }

    private static String key(MediaController c) {
        MediaMetadata m = c.getMetadata();
        CharSequence t = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_TITLE);
        return c.getPackageName() + "|" + t + "|" + playing(c);
    }

    private String keyFor(int want, MediaController c, boolean mediaOn) {
        StringBuilder k = new StringBuilder().append(want).append('|');
        if (c != null && (mediaOn || want == M_CARD)) k.append(key(c));
        return k.toString();
    }

    private void apply(int want, MediaController c, boolean mediaOn) {
        if (want == M_NONE) { if (win != null) removeWindow(); return; }
        String k = keyFor(want, c, mediaOn);
        if (want == mode && k.equals(shownKey)) {
            onTickText();
            if (mode == M_PILL) {
                int x = capsuleX();   // putaran/paparan berubah: kapsul ikut notch
                if (x != lp.x) { lp.x = x; try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { } }
            }
            return;
        }
        int from = mode;
        if (!ensureWindow()) return;
        Ui.Pal p = Ui.pal(svc);
        stopLoops();
        h.removeCallbacks(cardTimeout);
        win.removeAllViews();
        art = playBtn = null;
        bar = null;
        tPos = tDur = null;
        place(want);
        try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
        View v = want == M_CARD ? buildCard(c, p) : buildIsland(c, p);
        win.addView(v);
        mode = want;
        applyBarsVis();
        shownKey = k;
        boolean big = want == M_CARD;
        if (big && from != want) {
            // pulau mengembang menjadi tetingkap dari notch (tengah atas)
            v.setPivotX(v.getLayoutParams().width > 0 ? v.getLayoutParams().width * 0.5f : dp(190));
            v.setPivotY(0);
            v.setScaleX(0.25f);
            v.setScaleY(0.12f);
            v.setAlpha(0f);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420)
                    .setInterpolator(new OvershootInterpolator(0.8f)).start();
        } else if (want == M_PILL && from == M_NONE) {
            // pulau keluar dari notch: melebar dari tengah
            v.setPivotX(v.getLayoutParams().width / 2f);
            v.setPivotY(0);
            v.setScaleX(0.45f);
            v.setAlpha(0f);
            v.animate().scaleX(1f).alpha(1f).setDuration(420).setInterpolator(EASE).start();
        } else if (want == M_PILL && from == M_CARD) {
            v.setPivotX(v.getLayoutParams().width / 2f);
            v.setPivotY(0);
            v.setScaleX(1.6f);
            v.setScaleY(1.6f);
            v.setAlpha(0f);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300).setInterpolator(EASE).start();
        }
        if (big) h.postDelayed(cardTimeout, CARD_MS);
        h.removeCallbacks(tick);
        if (want == M_CARD) h.post(tick);
    }

    // ---------------------------------------------------------------- binaan

    private Bitmap artOf(MediaController c) {
        MediaMetadata m = c.getMetadata();
        if (m == null) return null;
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        return b != null ? b : m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
    }

    private View artView(MediaController c, Ui.Pal p, int size, boolean circle) {
        ImageView iv = new ImageView(svc);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap b = artOf(c);
        if (b != null) iv.setImageBitmap(b);
        else {
            Drawable d = appIcon(c);
            if (d != null) iv.setImageDrawable(d);
            else {
                iv.setImageResource(R.drawable.ic_m_music);
                iv.setImageTintList(ColorStateList.valueOf(p.onPrimary));
                iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            }
        }
        iv.setBackground(round(Ui.alpha(p.onPrimary, 0.15f), dp(size / 2f)));
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) {
                if (circle) o.setOval(0, 0, view.getWidth(), view.getHeight());
                else o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(14));
            }
        });
        iv.setClipToOutline(true);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return iv;
    }

    private Drawable appIcon(MediaController c) {
        try { return svc.getPackageManager().getApplicationIcon(c.getPackageName()); } catch (Exception e) { return null; }
    }

    private CharSequence appLabel(MediaController c) {
        try {
            android.content.pm.PackageManager pm = svc.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(c.getPackageName(), 0));
        } catch (Exception e) { return c.getPackageName(); }
    }

    /**
     * Pulau hitam yang menutup notch: [seni album] notch [palang bunyi]. Tinggi = notch + 2 dp supaya
     * lengkung notch tidak terkeluar di bawah; bucu bawah bulat penuh.
     */
    private View buildIsland(MediaController c, Ui.Pal p) {
        Rect n = notch();
        int wg = wing(), hgt = Math.max(n.bottom, dp(20)) + dp(2);
        FrameLayout isl = new FrameLayout(svc);
        GradientDrawable bgd = new GradientDrawable();
        bgd.setColor(0xFF000000);
        float r = hgt / 2f;
        bgd.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
        isl.setBackground(bgd);
        isl.setLayoutParams(new FrameLayout.LayoutParams(n.width() + wg * 2, hgt));
        boolean play = playing(c);
        int box = hgt - dp(2);   // kawasan kandungan di atas lengkung bawah

        View a = artView(c, p, 15, true);
        FrameLayout.LayoutParams al = new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.START | Gravity.TOP);
        al.leftMargin = dp(8);
        al.topMargin = (box - dp(15)) / 2;
        isl.addView(a, al);
        if (play) {
            ObjectAnimator spin = ObjectAnimator.ofFloat(a, View.ROTATION, 0f, 360f);
            spin.setDuration(6000);
            spin.setRepeatCount(ValueAnimator.INFINITE);
            spin.setInterpolator(new LinearInterpolator());
            spin.start();
            loops.add(spin);
        }

        LinearLayout bars = new LinearLayout(svc);
        bars.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 4; i++) {
            View w = new View(svc);
            w.setBackground(round(0xFFFFFFFF, dp(1.5f)));
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(dp(2.5f), dp(11));
            if (i > 0) wl.leftMargin = dp(1.5f);
            bars.addView(w, wl);
            w.setScaleY(0.25f);
            if (!play) continue;   // dijeda: palang rata
            ObjectAnimator an = ObjectAnimator.ofFloat(w, View.SCALE_Y, 0.25f, 1f);
            an.setDuration(new int[]{450, 380, 520, 420}[i]);
            an.setRepeatCount(ValueAnimator.INFINITE);
            an.setRepeatMode(ValueAnimator.REVERSE);
            an.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
            an.setStartDelay(new int[]{0, 300, 150, 450}[i]);
            an.start();
            loops.add(an);
        }
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, dp(11), Gravity.END | Gravity.TOP);
        bl.rightMargin = dp(8);
        bl.topMargin = (box - dp(11)) / 2;
        isl.addView(bars, bl);

        isl.setContentDescription(svc.getString(R.string.media_pill_desc, appLabel(c)));
        isl.setOnClickListener(v -> { cardOpen = true; render(); });
        return isl;
    }

    // ---------------------------------------------------------------- lencana kiraan

    private int badgeCount;
    private final Runnable badgeRecheck = () -> updateBadge(badgeCount, false);

    /** Sumber kedudukan terakhir (diagnosis): "id", "pokok" atau "tiada (n calon)". */
    private String iconSrc = "";
    private int badgeTry;

    /**
     * Ikon pemberitahuan pertama (paling kiri) dalam bar status SystemUI, koordinat skrin.
     * Cuba id bekas ikon (LineageOS: notificationIcons) dahulu; jika tiada, jelajah pokok tetingkap bar
     * status: nod daun bukan teks, sebesar ikon, di kanan jam dan di kiri notch. null = tidak dijumpai.
     */
    private Rect firstNotifIcon() {
        int cand = 0;
        try {
            List<AccessibilityWindowInfo> ws = svc.getWindows();
            if (ws == null) { iconSrc = "tiada tetingkap"; return null; }
            int sb = statusBarH(), sw = svc.getResources().getDisplayMetrics().widthPixels;
            Rect b = new Rect();
            for (AccessibilityWindowInfo w : ws) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                w.getBoundsInScreen(b);
                if (b.top > 0 || b.height() > sb * 2 || b.width() < sw / 2) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                Rect best = null;
                for (AccessibilityNodeInfo box : root.findAccessibilityNodeInfosByViewId(SYSUI + "notificationIcons")) {
                    if (!box.isVisibleToUser()) continue;
                    for (int i = 0; i < box.getChildCount(); i++) {
                        Rect r = iconRect(box.getChild(i), sb);
                        if (r != null) { cand++; if (best == null || r.left < best.left) best = r; }
                    }
                }
                if (best != null) { iconSrc = "id"; return best; }
                int minX = 0;
                for (AccessibilityNodeInfo ck : root.findAccessibilityNodeInfosByViewId(SYSUI + "clock")) {
                    if (!ck.isVisibleToUser()) continue;
                    Rect r = new Rect();
                    ck.getBoundsInScreen(r);
                    if (r.right < sw / 2) minX = Math.max(minX, r.right);
                }
                int maxX = notch().left;
                List<AccessibilityNodeInfo> q = new ArrayList<>();
                q.add(root);
                for (int n = 0; n < q.size() && n < 300; n++) {
                    AccessibilityNodeInfo x = q.get(n);
                    int cc = x.getChildCount();
                    for (int i = 0; i < cc; i++) { AccessibilityNodeInfo ch = x.getChild(i); if (ch != null) q.add(ch); }
                    if (cc > 0 || (x.getText() != null && x.getText().length() > 0)) continue;
                    Rect r = iconRect(x, sb);
                    if (r == null || r.left < minX || r.right > maxX) continue;
                    cand++;
                    if (best == null || r.left < best.left) best = r;
                }
                if (best != null) { iconSrc = "pokok"; return best; }
            }
        } catch (Throwable t) {
            Log.w(TAG, "ikon pemberitahuan", t);
        }
        iconSrc = "tiada (" + cand + " calon)";
        return null;
    }

    /** Sempadan nod jika ia berupa ikon bar status yang kelihatan (segi empat kecil dalam jalur bar). */
    private Rect iconRect(AccessibilityNodeInfo n, int sb) {
        if (n == null || !n.isVisibleToUser()) return null;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        if (r.isEmpty() || r.bottom > sb || r.height() > sb || r.width() > sb) return null;
        return r;
    }

    /**
     * Nombor kecil di bucu kanan atas ikon pemberitahuan pertama; 0 = buang. Paparan sahaja.
     * fresh: dipanggil dari render (bukan semakan ulang); semakan ulang bertangguh 1.5 s, 4 s, 8 s
     * kerana ikon disorok semasa notifikasi timbul (heads-up) atau jam/ikon sedang bergerak.
     */
    private void updateBadge(int count, boolean fresh) {
        badgeCount = count;
        h.removeCallbacks(badgeRecheck);
        if (fresh) badgeTry = 0;
        Rect ic = count > 0 ? firstNotifIcon() : null;
        String st = count == 0 ? "tiada" : ic == null ? "ikon sistem tidak dijumpai: " + iconSrc : "sumber=" + iconSrc;
        if (!st.equals(lastBadge)) { Log.i(TAG, "lencana: " + st); lastBadge = st; }
        if (count > 0 && badgeTry < 3) h.postDelayed(badgeRecheck, new int[]{1500, 4000, 8000}[badgeTry++]);
        if (ic == null) { removeBadge(); return; }
        String txt = count > 9 ? "9+" : String.valueOf(count);
        Ui.Pal p = Ui.pal(svc);
        int size = dp(13);
        if (badge == null) {
            badge = new FrameLayout(svc);
            badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            badgeLp = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
            badgeLp.setFitInsetsTypes(0);
            badgeLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            badgeLp.gravity = Gravity.TOP | Gravity.START;
            badgeLp.setTitle("CusRomNotifBadge");
            badgeKey = "";
        }
        int w = txt.length() > 1 ? dp(17) : size;
        int x = ic.right - w / 2 - dp(1), y = Math.max(0, ic.top - dp(5));
        String k = txt + "|" + x + "|" + y + "|" + p.primary;
        if (k.equals(badgeKey)) return;
        boolean first = badge.getChildCount() == 0;
        badge.removeAllViews();
        TextView t = Ui.text(svc, txt, 8.5f, p.onPrimary, true);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setFontFeatureSettings("tnum");
        t.setBackground(round(p.primary, size / 2f));
        badge.addView(t, new FrameLayout.LayoutParams(w, size));
        badgeLp.x = x;
        badgeLp.y = y;
        try {
            if (badge.getParent() == null) wm.addView(badge, badgeLp);
            else wm.updateViewLayout(badge, badgeLp);
        } catch (Exception e) { Log.w(TAG, "lencana", e); badge = null; return; }
        if (first) {
            t.setScaleX(0f);
            t.setScaleY(0f);
            t.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(new OvershootInterpolator(2f)).start();
        }
        Log.i(TAG, "lencana: " + txt + " di (" + x + "," + y + ") ikon=" + ic.toShortString());
        badgeKey = k;
    }

    private void removeBadge() {
        if (badge != null && badge.getParent() != null) try { wm.removeViewImmediate(badge); } catch (Exception ignored) { }
        badge = null;
        badgeKey = "";
    }

    /** Tetingkap kecil: seni album, tajuk, artis, app, bar kedudukan, kawalan. */
    private View buildCard(MediaController c, Ui.Pal p) {
        int fg = p.onSurface, dim = p.onSurfaceVar;
        LinearLayout box = new LinearLayout(svc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(16), dp(16), dp(10));
        box.setBackground(round(p.surfaceHi, dp(30)));
        box.setElevation(dp(10));
        int w = Math.min(svc.getResources().getDisplayMetrics().widthPixels - dp(20), dp(380));
        box.setLayoutParams(new FrameLayout.LayoutParams(w, -2));

        LinearLayout head = new LinearLayout(svc);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View a = artView(c, p, 56, false);
        head.addView(a);
        LinearLayout tt = new LinearLayout(svc);
        tt.setOrientation(LinearLayout.VERTICAL);
        tt.setPadding(dp(12), 0, dp(8), 0);
        MediaMetadata md = c.getMetadata();
        CharSequence title = md == null ? null : md.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        if (title == null && md != null) title = md.getText(MediaMetadata.METADATA_KEY_TITLE);
        CharSequence artist = md == null ? null : md.getText(MediaMetadata.METADATA_KEY_ARTIST);
        if (artist == null && md != null) artist = md.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        TextView t1 = Ui.text(svc, title == null ? "" : title.toString(), 16, fg, true);
        t1.setSingleLine(true);
        t1.setEllipsize(TextUtils.TruncateAt.END);
        tt.addView(t1);
        TextView t2 = Ui.text(svc, artist == null ? "" : artist.toString(), 13, dim, false);
        t2.setSingleLine(true);
        t2.setEllipsize(TextUtils.TruncateAt.END);
        tt.addView(t2);
        head.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout app = new LinearLayout(svc);
        app.setGravity(Gravity.CENTER_VERTICAL);
        Drawable ai = appIcon(c);
        if (ai != null) {
            ImageView aiv = new ImageView(svc);
            aiv.setImageDrawable(ai);
            app.addView(aiv, new LinearLayout.LayoutParams(dp(16), dp(16)));
        }
        TextView an = Ui.text(svc, appLabel(c).toString(), 11, dim, false);
        an.setPadding(dp(4), 0, 0, 0);
        an.setMaxWidth(dp(80));
        an.setSingleLine(true);
        an.setEllipsize(TextUtils.TruncateAt.END);
        app.addView(an);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, -2);
        al.gravity = Gravity.TOP;
        head.addView(app, al);
        // tekan maklumat lagu: buka app media
        head.setOnClickListener(v -> {
            PendingIntent pi = c.getSessionActivity();
            if (pi != null) my.cusrom.assistant.pc.shell.NotifPanel.send(svc, pi);
            cardOpen = false;
            render();
        });
        box.addView(head);

        LinearLayout seek = new LinearLayout(svc);
        seek.setGravity(Gravity.CENTER_VERTICAL);
        seek.setPadding(0, dp(10), 0, 0);
        tPos = Ui.text(svc, "", 11, dim, false);
        tPos.setFontFeatureSettings("tnum");
        tDur = Ui.text(svc, "", 11, dim, false);
        tDur.setFontFeatureSettings("tnum");
        bar = new SeekBar(svc);
        bar.setMax(1000);
        bar.setPadding(dp(10), 0, dp(10), 0);
        bar.setProgressTintList(ColorStateList.valueOf(p.primary));
        bar.setThumbTintList(ColorStateList.valueOf(p.primary));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.alpha(fg, 0.25f)));
        PlaybackState ps = c.getPlaybackState();
        bar.setEnabled(ps != null && (ps.getActions() & PlaybackState.ACTION_SEEK_TO) != 0);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (user && tPos != null) tPos.setText(fmt(duration(c) * v / 1000));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                long d = duration(c);
                if (d > 0) try { c.getTransportControls().seekTo(d * s.getProgress() / 1000); } catch (Exception ignored) { }
            }
        });
        seek.addView(tPos);
        seek.addView(bar, new LinearLayout.LayoutParams(0, dp(28), 1));
        seek.addView(tDur);
        box.addView(seek);
        if (duration(c) <= 0) seek.setVisibility(View.GONE);

        LinearLayout ctl = new LinearLayout(svc);
        ctl.setGravity(Gravity.CENTER);
        ctl.addView(ctlBtn(R.drawable.ic_m_prev, R.string.cc_prev, fg, 0, -1, () -> c.getTransportControls().skipToPrevious()));
        playBtn = (ImageView) ctlBtn(playing(c) ? R.drawable.ic_m_pause : R.drawable.ic_m_play, R.string.cc_play,
                p.onPrimary, p.primary, 0, () -> {
                    if (playing(c)) c.getTransportControls().pause();
                    else c.getTransportControls().play();
                });
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(54), dp(54));
        pl.leftMargin = pl.rightMargin = dp(20);
        playBtn.setLayoutParams(pl);
        ctl.addView(playBtn);
        ctl.addView(ctlBtn(R.drawable.ic_m_next, R.string.cc_next, fg, 0, 1, () -> c.getTransportControls().skipToNext()));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.topMargin = dp(4);
        box.addView(ctl, cl);
        onTickText();
        return box;
    }

    private View ctlBtn(int icon, int desc, int tint, int bgColor, int nudge, Runnable r) {
        ImageView b = new ImageView(svc);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(tint));
        b.setScaleType(ImageView.ScaleType.CENTER);
        if (bgColor != 0) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(bgColor);
            b.setBackground(g);
        }
        b.setContentDescription(svc.getString(desc));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        b.setOnClickListener(v -> {
            if (nudge != 0) ObjectAnimator.ofFloat(v, View.TRANSLATION_X, 0, dp(6) * nudge, 0).setDuration(300).start();
            else v.animate().rotationBy(0).scaleX(0.82f).scaleY(0.82f).setDuration(90)
                    .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(300)
                            .setInterpolator(new OvershootInterpolator(3f)).start()).start();
            try { r.run(); } catch (Exception e) { Log.w(TAG, "kawalan", e); }
        });
        return b;
    }

    private static long duration(MediaController c) {
        MediaMetadata m = c.getMetadata();
        return m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION);
    }

    private static long position(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        if (s == null) return 0;
        long pos = s.getPosition();
        if (s.getState() == PlaybackState.STATE_PLAYING && s.getLastPositionUpdateTime() > 0)
            pos += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
        return Math.max(0, pos);
    }

    private void onTick() {
        onTickText();
        if (mode == M_CARD) h.postDelayed(tick, 1000);
    }

    private void onTickText() {
        MediaController c = cur;
        if (c == null || bar == null || dragging) return;
        long d = duration(c);
        if (d <= 0) return;
        long pos = Math.min(position(c), d);
        bar.setProgress((int) (pos * 1000 / d));
        tPos.setText(fmt(pos));
        tDur.setText(fmt(d));
    }

    private static String fmt(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }
}
