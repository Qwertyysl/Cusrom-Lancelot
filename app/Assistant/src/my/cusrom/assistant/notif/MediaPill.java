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
import android.view.ViewGroup;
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
    /** Kad senarai semua aktiviti (tekan lama pulau); berkongsi tetingkap M_CARD dengan kad media. */
    private boolean listOpen;
    /** Arah leretan terakhir (-1 kiri, 1 kanan) untuk animasi masuk kandungan pulau; 0 = tiada. */
    private int swipeDir;
    private int lastMore;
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
    private final Runnable tick = this::onTick, cardTimeout = this::collapseCard,
            graceEnd = this::render, recheck = this::render, listen = this::listen;

    private final SpeedChip speed;

    // ---------------------------------------------------------------- Live Activity Island
    private static final int T_NOTIF = 0, T_CALL = 1, T_CHRONO = 2, T_MEDIA = 3, T_DL = 4, T_CHG = 5, T_LIVE = 6;
    private static final int ORANGE = 0xFFFFB870, GREEN = 0xFF9DD49A, PURPLE = 0xFFD0BCFF, CALL_GREEN = 0xFF1E7D32,
            REC_RED = 0xFFE53935, REC_TEXT = 0xFFFF8A80;
    private static final long CHARGE_MS = 3000;
    /** Pulau boleh dipapar sekarang (potret, bar status kelihatan, tiada panel/kunci). */
    private static volatile boolean sIslandOk;

    /** Satu aktiviti pulau. Keutamaan lebih tinggi = pulau utama; kedua = gelembung. */
    private static final class Act {
        final int type, pri;
        final String id;
        final StatusBarNotification sbn;
        Act(int type, int pri, String id, StatusBarNotification sbn) { this.type = type; this.pri = pri; this.id = id; this.sbn = sbn; }
    }

    private List<Act> acts = new ArrayList<>();
    private List<String> peekPkgs = new ArrayList<>();
    private long peekUntil, chargeUntil;
    /** Aktiviti yang pengguna leret ke pulau utama (null = ikut keutamaan). */
    private String swapId;
    private String lastMainId = "", lastBubId = "";
    /** Masa (uptime) setiap aktiviti mula kelihatan: penentu susunan bila keutamaan sama. */
    private final HashMap<String, Long> firstSeen = new HashMap<>();
    private int curWingL;
    private String builtWing = "";
    /** Teks/cincin hidup dalam pulau (masa panggilan, pemasa, peratus muat turun). */
    private final List<Runnable> live = new ArrayList<>();
    private final Runnable islandTick = this::onIslandTick, peekR = this::render;
    private final android.content.BroadcastReceiver power = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, android.content.Intent i) {
            chargeUntil = SystemClock.uptimeMillis() + CHARGE_MS;
            render();
            h.postDelayed(peekR, CHARGE_MS + 30);
        }
    };
    private boolean powerOn;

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

    /** Pulau sedia memaparkan aktiviti (CallUi dan Pill semak sebelum menyerahkan paparan). */
    public static boolean islandReady() { return sInst != null && sIslandOk; }

    /** Intaian notifikasi: ikon app (terkini dahulu, maks 3) + kiraan, selama ms. */
    public static void peek(List<String> pkgs, long ms) {
        MediaPill p = sInst;
        if (p == null) return;
        List<String> copy = new ArrayList<>(pkgs);
        p.h.post(() -> {
            p.peekPkgs = copy;
            p.peekUntil = SystemClock.uptimeMillis() + ms;
            p.notesDirty = true;
            p.render();
            p.h.removeCallbacks(p.peekR);
            p.h.postDelayed(p.peekR, ms + 30);
        });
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
        if (!powerOn) {
            svc.registerReceiver(power, new android.content.IntentFilter(android.content.Intent.ACTION_POWER_CONNECTED));
            powerOn = true;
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
        if (powerOn) { try { svc.unregisterReceiver(power); } catch (Exception ignored) { } powerOn = false; }
        sIslandOk = false;
        try { if (msm != null) msm.removeOnActiveSessionsChangedListener(sessions); } catch (Exception ignored) { }
        msm = null;
        track(null);
        removeWindow();
        setNotifIconsHidden(false);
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
        boolean bv = g.isEmpty() ? statusBarShown() : barsVisible;
        boolean ok = g.isEmpty() && !land && bv;
        if (ok != sIslandOk) {
            sIslandOk = ok;
            CallUi.refresh();   // panggilan bertukar antara pulau dan pil sendiri
        }
        boolean mediaOn = gm.isEmpty() && c != null && !mediaInFront(c);
        if (!g.isEmpty()) { notes = new ArrayList<>(); notesValid = false; }
        else if (notesDirty || !notesValid) { notes = notifs(); notesDirty = false; notesValid = true; }
        cur = c;
        acts = gm.isEmpty() ? collect(mediaOn) : new ArrayList<>();
        boolean mediaCard = cardOpen && mediaOn;
        boolean listCard = listOpen && !acts.isEmpty();
        if (listCard) cardOpen = false;
        int want = mediaCard || listCard ? M_CARD : acts.isEmpty() ? M_NONE : M_PILL;
        String why = (!gm.isEmpty() ? gm : want == M_NONE ? (c != null ? "app media di depan" : "tiada aktiviti")
                : "dipapar: " + actsLog()) + " pemberitahuan=" + notes.size();
        if (!why.equals(lastGate) || bv != barsVisible) {
            Log.i(TAG, why + " | bar=" + (bv ? "kelihatan" : "tersorok") + " sisipan=" + (insetsVis ? "kelihatan" : "tersorok"));
            lastGate = why;
        }
        barsVisible = bv;
        if (want != M_CARD) { cardOpen = false; listOpen = false; }
        apply(want, c, mediaOn);
        applyBarsVis();
        updateBadge(g.isEmpty() && bv && want != M_CARD ? notes.size() : 0, true);
        speed.update(g.isEmpty() && bv && SpeedChip.enabled(svc));
        h.removeCallbacks(stateLog);
        if (win != null && want != M_NONE) h.postDelayed(stateLog, 700);   // selepas animasi masuk
    }

    private String actsLog() {
        StringBuilder b = new StringBuilder();
        for (Act a : acts) b.append(b.length() > 0 ? "," : "").append(a.id);
        return b.toString();
    }

    /**
     * Aktiviti pulau mengikut keutamaan. Gaya pil lama / Android: media sahaja (seperti dahulu).
     * Notifikasi berterusan dibaca dari pendengar: kronometer (pemasa, jam randik, rakam skrin)
     * dan bar kemajuan tentu (muat turun). App itu sendiri di depan: aktivitinya tidak dipapar.
     */
    private List<Act> collect(boolean mediaOn) {
        List<Act> a = new ArrayList<>();
        if (mediaOn) a.add(new Act(T_MEDIA, 50, "media", null));
        if (HeadsUpGate.islandStyle(svc)) {
            long now = SystemClock.uptimeMillis();
            if (peekUntil > now && !peekPkgs.isEmpty()) a.add(new Act(T_NOTIF, 1000, "notif", null));
            if (CallUi.islandCall() != null) a.add(new Act(T_CALL, 100, "call", null));
            if (chargeUntil > now && HeadsUpGate.islandType(svc, "charge")) a.add(new Act(T_CHG, 30, "charge", null));
            boolean tm = HeadsUpGate.islandType(svc, "timer"), dl = HeadsUpGate.islandType(svc, "download"),
                    ap = HeadsUpGate.islandType(svc, "apps");
            StatusBarNotification[] all = (tm || dl || ap) ? NotifListener.active() : null;
            if (all != null) {
                String top = null, me = svc.getPackageName();
                int nC = 0, nD = 0, nL = 0;
                for (StatusBarNotification n : all) {
                    Notification x = n.getNotification();
                    android.os.Bundle e = x.extras;
                    if (e == null || (x.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE)) == 0) continue;
                    if (e.containsKey(Notification.EXTRA_MEDIA_SESSION) || Notification.CATEGORY_CALL.equals(x.category)) continue;
                    Timing tg = tm && nC < 3 ? Timing.of(n.getPackageName(), x) : null;
                    boolean ch = tg != null;
                    boolean pr = dl && nD < 3 && e.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0;
                    boolean lv = ap && nL < 3 && !n.getPackageName().equals(me) && liveUpdate(x);
                    if (!ch && !pr && !lv) continue;
                    if (top == null) top = topPkg();   // dibaca hanya bila ada calon
                    if (n.getPackageName().equals(top)) continue;
                    // app sendiri dilangkau, kecuali rakam skrin CusRom (jubin CC / Game Space): cip
                    // merah sistem disembunyikan (hide_screenrecord_chip), jadi pulau yang menunjukkannya
                    if (ch && (!n.getPackageName().equals(me) || ownRec(n))) {
                        // rakaman (skrin/suara) di atas pemasa: ia merakam sekarang
                        int pri = isRec(n) ? 80 : tg.down ? 70 : 60;
                        a.add(new Act(T_CHRONO, pri, "chrono:" + n.getKey(), n));
                        nC++;
                    } else if (pr && !e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE) && !lv) {
                        a.add(new Act(T_DL, 40, "dl:" + n.getKey(), n));
                        nD++;
                    } else if (lv) {
                        // aktiviti berterusan app lain (Live Updates, navigasi, penghantaran, senaman...)
                        a.add(new Act(T_LIVE, 45, "live:" + n.getKey(), n));
                        nL++;
                    }
                }
            }
        }
        // Keutamaan sama (contoh rakam skrin + rakam suara): susunan tetap ikut masa mula kelihatan,
        // yang terbaharu dahulu. Susunan pendengar berubah setiap kali notifikasi dikemas kini
        // (kronometer), yang dahulu membuat utama/gelembung bertukar-tukar setiap saat.
        long t0 = SystemClock.uptimeMillis();
        HashMap<String, Long> keep = new HashMap<>();
        for (Act x : a) {
            Long t = firstSeen.get(x.id);
            keep.put(x.id, t != null ? t : t0);
        }
        firstSeen.clear();
        firstSeen.putAll(keep);
        a.sort((x, y) -> {
            if (x.pri != y.pri) return Integer.compare(y.pri, x.pri);
            int c = Long.compare(keep.get(y.id), keep.get(x.id));
            return c != 0 ? c : x.id.compareTo(y.id);
        });
        // aktiviti penting baharu (panggilan, rakaman, kiraan detik) mengatasi pilihan leretan
        if (swapId != null) {
            HashSet<String> old = new HashSet<>();
            for (Act x : acts) old.add(x.id);
            for (Act x : a) if (x.pri >= 70 && !old.contains(x.id)) { swapId = null; break; }
        }
        // leretan pengguna: aktiviti pilihan jadi utama, yang lain ikut giliran bulatan selepasnya
        // (intaian notifikasi kekal di hadapan sehingga ia tamat)
        if (swapId != null) {
            int at = -1;
            for (int i = 0; i < a.size(); i++) if (a.get(i).id.equals(swapId)) at = i;
            if (at < 0) swapId = null;
            else if (at > 0 && a.get(0).type != T_NOTIF) {
                List<Act> r = new ArrayList<>(a.subList(at, a.size()));
                r.addAll(a.subList(0, at));
                a = r;
            }
        }
        return a;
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
    private int capsuleX() { return notch().left - (curWingL > 0 ? curWingL : wing()); }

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
                    if (mode == M_CARD) collapseCard();
                    return true;
                }
                if (collapsing) return true;
                if (mode == M_CARD && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    // tetingkap kad memenuhi skrin (lutsinar): ketik di luar kad = tutup kad.
                    // ACTION_OUTSIDE sahaja tidak boleh diharap (tidak dihantar untuk semua tetingkap).
                    View cv = getChildCount() > 0 ? getChildAt(0) : null;
                    if (cv != null && (e.getX() < cv.getLeft() || e.getX() > cv.getRight()
                            || e.getY() < cv.getTop() || e.getY() > cv.getBottom())) {
                        collapseCard();
                        return true;
                    }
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
            // penuh skrin supaya ketikan di luar kad sampai ke tetingkap ini (kad diletak di dalamnya)
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
        } else {
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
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

    /** Kad sedang mengecut kembali ke pulau (sentuhan diabaikan sehingga selesai). */
    private boolean collapsing;

    /** Tutup kad dengan animasi: kad mengecut ke notch, kemudian pulau dibina semula. */
    private void collapseCard() {
        h.removeCallbacks(cardTimeout);
        if (collapsing) return;
        View v = win != null && mode == M_CARD && win.getChildCount() > 0 ? win.getChildAt(0) : null;
        if (v == null || v.getWidth() == 0) { cardOpen = false; listOpen = false; render(); return; }
        collapsing = true;
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;   // ketikan seterusnya terus ke app di bawah
        try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
        v.setPivotX(v.getWidth() / 2f);
        v.setPivotY(0);
        v.animate().cancel();
        v.animate().scaleX(0.25f).scaleY(0.12f).alpha(0f).setDuration(280)
                .setInterpolator(new PathInterpolator(0.3f, 0f, 0.8f, 0.15f))
                .withEndAction(() -> {
                    collapsing = false;
                    cardOpen = false;
                    listOpen = false;
                    render();
                }).start();
    }

    /** Animasi keluar: pulau/kad mengecut kembali ke notch, kemudian tetingkap dibuang. */
    private boolean exiting;

    private void exitWindow() {
        View v = win != null && win.getChildCount() > 0 ? win.getChildAt(0) : null;
        if (v == null || v.getVisibility() != View.VISIBLE || v.getWidth() == 0) {
            removeWindow();
            h.removeCallbacks(revealIcons);
            h.post(revealIcons);
            return;
        }
        exiting = true;
        stopLoops();
        h.removeCallbacks(islandTick);
        h.removeCallbacks(tick);
        h.removeCallbacks(cardTimeout);
        live.clear();
        boolean card = mode == M_CARD;
        v.setPivotX(card ? v.getWidth() / 2f : islandPivot(v));
        v.setPivotY(0);
        v.animate().cancel();
        v.animate().scaleX(card ? 0.25f : 0.35f).scaleY(card ? 0.12f : 0.7f).alpha(0f)
                .setDuration(card ? 300 : 340).setInterpolator(new PathInterpolator(0.3f, 0f, 0.8f, 0.15f))
                .withEndAction(() -> {
                    if (!exiting) return;
                    removeWindow();
                    h.removeCallbacks(revealIcons);
                    h.post(revealIcons);
                }).start();
    }

    /** Ikon pemberitahuan sistem disorok semasa intaian pulau (StatusBarManager.DISABLE_NOTIFICATION_ICONS). */
    private static final int DISABLE_NOTIFICATION_ICONS = 0x00020000;
    private boolean iconsHidden;
    private Object sbmIcons;
    private final Runnable revealIcons = () -> {
        setNotifIconsHidden(false);
        updateBadge(this.badgeCount, true);   // ikon kembali: lencana dipasang semula pada ikon pertama
    };

    private void setNotifIconsHidden(boolean hide) {
        if (hide == iconsHidden) return;
        try {
            // konteks sendiri = StatusBarManager (token) sendiri: tidak mengganggu Mod PC / CC
            if (sbmIcons == null) sbmIcons = svc.createAttributionContext("cusrom_island").getSystemService("statusbar");
            sbmIcons.getClass().getMethod("disable", int.class).invoke(sbmIcons, hide ? DISABLE_NOTIFICATION_ICONS : 0);
            iconsHidden = hide;
            Log.i(TAG, "ikon pemberitahuan bar status " + (hide ? "disorok (intaian)" : "dipapar"));
        } catch (Throwable t) {
            Log.w(TAG, "sorok ikon", t);
        }
    }

    private void removeWindow() {
        exiting = false;
        collapsing = false;
        if (win != null && win.getChildCount() > 0) win.getChildAt(0).animate().cancel();
        stopLoops();
        h.removeCallbacks(tick);
        h.removeCallbacks(cardTimeout);
        h.removeCallbacks(islandTick);
        live.clear();
        lastMainId = lastBubId = "";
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
        if (want == M_PILL) k.append("|n").append(acts.size());
        if (want == M_CARD && listOpen) {
            k.append("|senarai");
            for (Act a : acts) k.append('|').append(a.id);
        }
        if (want == M_PILL) for (int i = 0; i < Math.min(2, acts.size()); i++) {
            Act a = acts.get(i);
            k.append('|').append(a.id).append(':').append(wingKey(a));
            if (a.type == T_NOTIF) k.append(peekPkgs).append(peekCount());
        }
        return k.toString();
    }

    private void apply(int want, MediaController c, boolean mediaOn) {
        boolean peekNow = false;
        if (want == M_PILL) for (Act a : acts) if (a.type == T_NOTIF) peekNow = true;
        if (peekNow) {
            // ikon pemberitahuan bar status muncul hanya selepas pulau selesai beranimasi keluar
            h.removeCallbacks(revealIcons);
            setNotifIconsHidden(true);
        }
        if (want == M_NONE) {
            if (win != null && !exiting) exitWindow();
            else if (win == null && iconsHidden) { h.removeCallbacks(revealIcons); h.post(revealIcons); }
            return;
        }
        if (exiting) removeWindow();   // aktiviti baharu semasa animasi keluar: bina semula dari notch
        if (!peekNow && iconsHidden) { h.removeCallbacks(revealIcons); h.postDelayed(revealIcons, 420); }
        String k = keyFor(want, c, mediaOn);
        if (want == mode && k.equals(shownKey)) {
            onTickText();
            for (Runnable r : live) r.run();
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
        if (win.getChildCount() > 0) win.getChildAt(0).animate().cancel();
        collapsing = false;
        win.removeAllViews();
        art = playBtn = null;
        bar = null;
        tPos = tDur = null;
        place(want);
        try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
        live.clear();
        h.removeCallbacks(islandTick);
        View v = want == M_CARD ? (listOpen ? buildList(p) : buildCard(c, p)) : buildIsland(p);
        place(want);   // sayap kiri pulau baharu menentukan kedudukan x
        try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
        if (want == M_CARD) {
            // kad di tengah atas tetingkap penuh skrin (dahulu: tetingkap sendiri 8 dp dari atas)
            ViewGroup.LayoutParams vl = v.getLayoutParams();
            FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(vl != null ? vl.width : -2,
                    vl != null ? vl.height : -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            fl.topMargin = dp(8);
            v.setLayoutParams(fl);
        }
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
            v.setPivotX(islandPivot(v));
            v.setPivotY(0);
            v.setScaleX(0.45f);
            v.setAlpha(0f);
            v.animate().scaleX(1f).alpha(1f).setDuration(420).setInterpolator(EASE).start();
        } else if (want == M_PILL && from == M_PILL && !acts.isEmpty() && !acts.get(0).id.equals(lastMainId)) {
            // aktiviti utama bertukar (notifikasi masuk, leretan): pulau "bernafas" dari tengah
            View main = ((IslandRoot) v).main;
            main.setPivotX(main.getLayoutParams().width / 2f);
            main.setPivotY(0);
            main.setScaleX(0.82f);
            main.animate().scaleX(1f).setDuration(380).setInterpolator(new OvershootInterpolator(1.2f)).start();
            if (swipeDir != 0 && main instanceof ViewGroup) {
                // leretan: kandungan masuk dari arah leretan
                ViewGroup mg = (ViewGroup) main;
                for (int i = 0; i < mg.getChildCount(); i++) {
                    View ch = mg.getChildAt(i);
                    ch.setTranslationX(-swipeDir * dp(14));
                    ch.setAlpha(0f);
                    ch.animate().translationX(0).alpha(1f).setDuration(300).setInterpolator(EASE).start();
                }
            }
        } else if (want == M_PILL && from == M_CARD) {
            v.setPivotX(islandPivot(v));
            v.setPivotY(0);
            v.setScaleX(1.6f);
            v.setScaleY(1.6f);
            v.setAlpha(0f);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300).setInterpolator(EASE).start();
        }
        if (big) h.postDelayed(cardTimeout, CARD_MS);
        h.removeCallbacks(tick);
        if (want == M_CARD && !listOpen) h.post(tick);
        swipeDir = 0;
        lastMainId = want == M_PILL && !acts.isEmpty() ? acts.get(0).id : "";
        lastBubId = want == M_PILL && acts.size() > 1 ? acts.get(1).id : "";
        if (!live.isEmpty()) h.postDelayed(islandTick, 1000);
    }

    /** Pangsi tengah pulau utama (akar WRAP_CONTENT tidak mempunyai lebar tetap). */
    private float islandPivot(View v) {
        if (v instanceof IslandRoot && ((IslandRoot) v).main != null) return ((IslandRoot) v).main.getLayoutParams().width / 2f;
        return v.getLayoutParams() != null && v.getLayoutParams().width > 0 ? v.getLayoutParams().width / 2f : 0;
    }

    private void onIslandTick() {
        boolean list = mode == M_CARD && listOpen;
        if (mode != M_PILL && !list || live.isEmpty()) return;
        if (!list && !acts.isEmpty() && !wingKey(acts.get(0)).equals(builtWing)) { render(); return; }   // lebar sayap berubah
        for (Runnable r : live) r.run();
        h.postDelayed(islandTick, 1000);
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

    /** Akar pulau: [pulau utama] [jambatan] [gelembung]. */
    /**
     * Akar pulau. Jambatan cecair antara pulau utama dan gelembung dilukis di sini (di belakang
     * kedua-duanya) dari kedudukan sebenar mereka, supaya tiada bar/garisan tertinggal di celah.
     */
    private static final class IslandRoot extends LinearLayout {
        View main, bub;
        /** 1 = jambatan penuh (baru keluar), 0 = sudah putus. */
        float goo;
        int hgt;
        private final android.graphics.Paint gp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        IslandRoot(Context c) { super(c); gp.setColor(0xFF000000); setWillNotDraw(false); }

        @Override
        protected void dispatchDraw(android.graphics.Canvas cv) {
            if (main != null && bub != null && goo > 0.01f && hgt > 0) {
                // tepi kanan pulau (ikut skala dari tengah) hingga tepi kiri gelembung (pangsi kiri)
                float mx = main.getX() + main.getPivotX() + (main.getWidth() - main.getPivotX()) * main.getScaleX();
                float bx = bub.getX() + bub.getPivotX() * (1f - bub.getScaleX());
                float x0 = mx - 2f, x1 = bx + 2f;
                if (x1 > x0) {
                    // sentuhan pada kedua-dua sisi (bahagian lurus = separuh atas) menipis ke leher
                    float c = hgt * 0.5f * Math.min(1f, goo * 1.4f);
                    float cb = c * Math.min(1f, bub.getScaleY());
                    // leher menipis lalu putus (goo < 0.45): baki menarik balik ke atas, tiada garisan
                    float k = Math.max(0f, (goo - 0.45f) / 0.55f);
                    float neck = Math.min(c, cb) * 0.8f * (float) Math.pow(k, 1.5);
                    float ctrl = 2f * neck - (c + cb) / 2f - (k > 0 ? 0f : hgt * 0.6f * (1f - goo / 0.45f));
                    path.reset();
                    path.moveTo(x0, 0);
                    path.lineTo(x1, 0);
                    path.lineTo(x1, cb);
                    path.quadTo((x0 + x1) / 2f, ctrl, x0, c);
                    path.close();
                    cv.drawPath(path, gp);
                }
            }
            super.dispatchDraw(cv);
        }
    }

    /** Lingkaran kemajuan kecil (muat turun) dalam sayap kanan. */
    private static final class Ring extends View {
        private final android.graphics.Paint bgP = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
                fgP = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private float frac;
        Ring(Context c, int color, float stroke) {
            super(c);
            bgP.setStyle(android.graphics.Paint.Style.STROKE);
            bgP.setStrokeWidth(stroke);
            bgP.setColor(0x55FFFFFF);
            fgP.setStyle(android.graphics.Paint.Style.STROKE);
            fgP.setStrokeWidth(stroke);
            fgP.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            fgP.setColor(color);
        }
        void set(float f) {
            f = Math.max(0f, Math.min(1f, f));
            if (Math.abs(f - frac) > 0.001f) { frac = f; invalidate(); }
        }
        @Override protected void onDraw(android.graphics.Canvas cv) {
            float s = fgP.getStrokeWidth() / 2f;
            r.set(s, s, getWidth() - s, getHeight() - s);
            cv.drawOval(r, bgP);
            cv.drawArc(r, -90, 360 * frac, false, fgP);
        }
    }

    /** Kiraan notifikasi app yang mengintai (dari senarai ikon bar status). */
    private int peekCount() {
        int n = 0;
        for (StatusBarNotification s : notes) if (peekPkgs.contains(s.getPackageName())) n++;
        return Math.max(n, peekPkgs.size());
    }

    /** Masa panggilan sahaja; status perkataan (mendail, ditahan) terlalu lebar untuk sayap. */
    private static String callTime() {
        String s = CallUi.islandStatus();
        return s != null && s.matches("\\d+:\\d{2}(:\\d{2})?") ? s : "";
    }

    /** Teks sayap kanan sekarang (null = bukan teks). */
    private String rightText(Act a) {
        switch (a.type) {
            case T_CALL: return callTime();
            case T_CHRONO: return chronoText(a.sbn);
            case T_CHG: return chargeLevel() + "%";
            case T_LIVE: return shortText(fresh(a.sbn));
            case T_NOTIF: { int c = peekCount(); return c > 99 ? "99+" : String.valueOf(c); }
            default: return null;
        }
    }

    /** Bentuk teks (digit jadi 0) supaya lebar sayap hanya berubah bila format berubah. */
    private String wingKey(Act a) {
        String t = rightText(a);
        String sh = t == null ? "" : t.replaceAll("[0-9]", "0");
        return a.type == T_NOTIF ? sh + "/" + peekPkgs.size() : sh;
    }

    private String chronoText(StatusBarNotification n) {
        if (n == null) return "";
        Timing t = Timing.of(n.getPackageName(), n.getNotification());
        return t == null ? "" : t.format();
    }

    /** Bendera sistem Android 16+ (Notification.FLAG_PROMOTED_ONGOING): app diberi Live Update. */
    private static final int FLAG_PROMOTED_ONGOING = 0x00040000;
    private static final String EXTRA_REQ_PROMOTED = "android.requestPromotedOngoing",
            EXTRA_SHORT_CRITICAL = "android.shortCriticalText",
            TPL_PROGRESS = "android.app.Notification$ProgressStyle";

    /**
     * Notifikasi berterusan yang patut jadi aktiviti pulau walaupun app itu tidak dikenali:
     * standard Live Updates Android (dipromosi, diminta, ProgressStyle) atau kategori yang memang
     * menggambarkan sesuatu sedang berlaku (navigasi, kemajuan, senaman, jam randik, kongsi lokasi,
     * pengangkutan bukan media). Pemberitahuan servis biasa ("berjalan di latar") tidak termasuk.
     */
    private static boolean liveUpdate(Notification x) {
        android.os.Bundle e = x.extras;
        if (e == null) return false;
        if ((x.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;   // ringkasan + anak = pendua
        if ((x.flags & FLAG_PROMOTED_ONGOING) != 0 || e.getBoolean(EXTRA_REQ_PROMOTED)) return true;
        if (TPL_PROGRESS.equals(e.getString(Notification.EXTRA_TEMPLATE))) return true;
        String c = x.category;
        if (c == null) return false;
        switch (c) {
            case Notification.CATEGORY_PROGRESS:
                // kemajuan tentu biasa (muat turun/muat naik) ikut suis "Muat turun", bukan "App lain"
                return e.getInt(Notification.EXTRA_PROGRESS_MAX, 0) <= 0
                        || e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
            case Notification.CATEGORY_NAVIGATION:
            case Notification.CATEGORY_WORKOUT:
            case Notification.CATEGORY_STOPWATCH:
            case Notification.CATEGORY_LOCATION_SHARING:
                return true;
            default:
                return false;
        }
    }

    /** Teks ringkas yang app minta untuk cip (Live Updates), dipendekkan untuk sayap pulau. */
    private static String shortText(StatusBarNotification n) {
        android.os.Bundle e = n == null ? null : n.getNotification().extras;
        CharSequence t = e == null ? null : e.getCharSequence(EXTRA_SHORT_CRITICAL);
        if (t == null) return null;
        String s = t.toString().trim();
        if (s.isEmpty()) return null;
        return s.length() > 7 ? s.substring(0, 6) + "…" : s;
    }

    /** Warna app untuk ikon pulau: warna notifikasi jika cukup terang di atas hitam, jika tidak putih. */
    private static int liveTint(StatusBarNotification n) {
        int c = n == null ? 0 : n.getNotification().color;
        if (c == 0 || android.graphics.Color.alpha(c) < 0x80) return 0xFFFFFFFF;
        return android.graphics.Color.luminance(c) < 0.18f ? 0xFFFFFFFF : (c | 0xFF000000);
    }

    /** Notifikasi rakam skrin CusRom sendiri (ScreenRecorder). */
    private static boolean ownRec(StatusBarNotification n) {
        return n != null && "my.cusrom.assistant".equals(n.getPackageName())
                && my.cusrom.assistant.game.ScreenRecorder.CH.equals(n.getNotification().getChannelId());
    }

    /** Rakaman berjalan: Perakam LineageOS, atau rakam skrin SystemUI (kronometer dari SystemUI). */
    private static boolean isRec(StatusBarNotification n) {
        if (n == null) return false;
        if (Timing.recorder(n.getPackageName())) return true;
        if (ownRec(n)) return true;
        Notification x = n.getNotification();
        return "com.android.systemui".equals(n.getPackageName()) && x.extras != null
                && x.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER);
    }

    private int chargeLevel() {
        android.content.Intent b = svc.registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return 0;
        return b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 0) * 100
                / Math.max(1, b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100));
    }

    private float dlFrac(StatusBarNotification n) {
        android.os.Bundle e = n == null ? null : n.getNotification().extras;
        if (e == null) return 0f;
        int max = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        return max <= 0 ? 0f : e.getInt(Notification.EXTRA_PROGRESS, 0) / (float) max;
    }

    /** Notifikasi terkini (pendengar) untuk kunci yang sama: kemajuan/masa dikemas kini tanpa bina semula. */
    private StatusBarNotification fresh(StatusBarNotification n) {
        StatusBarNotification[] all = NotifListener.active();
        if (all != null) for (StatusBarNotification x : all) if (x.getKey().equals(n.getKey())) return x;
        return n;
    }

    /** Ikon bulat 15 dp: latar warna, glif putih (panggilan) atau glif berwarna tanpa latar. */
    private View glyph(int res, android.graphics.drawable.Icon icon, int tint, int bg, int size) {
        FrameLayout f = new FrameLayout(svc);
        if (bg != 0) {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(bg);
            f.setBackground(d);
        }
        ImageView iv = new ImageView(svc);
        Drawable dr = null;
        if (icon != null) try { dr = icon.loadDrawable(svc); } catch (Exception ignored) { }
        if (dr != null) iv.setImageDrawable(dr);
        else iv.setImageResource(res);
        iv.setImageTintList(ColorStateList.valueOf(tint));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int in = bg != 0 ? Math.round(size * 0.62f) : size;
        f.addView(iv, new FrameLayout.LayoutParams(dp(in), dp(in), Gravity.CENTER));
        f.setLayoutParams(new FrameLayout.LayoutParams(dp(size), dp(size)));
        return f;
    }

    /** Kandungan kiri pulau (atau isi gelembung). */
    private View leftView(Act a, Ui.Pal p, boolean inBubble) { return leftView(a, p, inBubble, 15); }

    private View leftView(Act a, Ui.Pal p, boolean inBubble, int size) {
        switch (a.type) {
            case T_MEDIA: {
                View v = artView(cur, p, size, true);
                if (cur != null && playing(cur)) {
                    ObjectAnimator spin = ObjectAnimator.ofFloat(v, View.ROTATION, 0f, 360f);
                    spin.setDuration(6000);
                    spin.setRepeatCount(ValueAnimator.INFINITE);
                    spin.setInterpolator(new LinearInterpolator());
                    spin.start();
                    loops.add(spin);
                }
                return v;
            }
            case T_CALL: return glyph(R.drawable.ic_m_call, null, 0xFFFFFFFF, CALL_GREEN, size);
            case T_CHRONO: return isRec(a.sbn)
                    ? glyph(R.drawable.ic_m_timer, a.sbn.getNotification().getSmallIcon(), 0xFFFFFFFF, REC_RED, size)
                    : glyph(R.drawable.ic_m_timer, a.sbn.getNotification().getSmallIcon(), ORANGE, 0, size);
            case T_DL: return glyph(R.drawable.ic_m_download, a.sbn.getNotification().getSmallIcon(), PURPLE, 0, size);
            case T_CHG: return glyph(R.drawable.ic_m_bolt, null, GREEN, 0, size);
            case T_LIVE: return glyph(R.drawable.ic_m_bell, a.sbn.getNotification().getSmallIcon(), liveTint(a.sbn), 0, size);
            default: {   // T_NOTIF: ikon app bertindan, terkini di hadapan
                int k = inBubble ? 1 : Math.min(3, peekPkgs.size());
                FrameLayout st = new FrameLayout(svc);
                for (int i = k - 1; i >= 0; i--) {
                    ImageView iv = new ImageView(svc);
                    Drawable d = my.cusrom.assistant.pc.shell.NotifPanel.appIcon(svc, peekPkgs.get(i));
                    if (d != null) iv.setImageDrawable(d);
                    else iv.setImageResource(R.drawable.ic_m_bell);
                    iv.setOutlineProvider(new ViewOutlineProvider() {
                        @Override public void getOutline(View view, Outline o) { o.setOval(0, 0, view.getWidth(), view.getHeight()); }
                    });
                    iv.setClipToOutline(true);
                    FrameLayout ring = new FrameLayout(svc);   // gelang hitam memisahkan ikon bertindan
                    GradientDrawable bk = new GradientDrawable();
                    bk.setShape(GradientDrawable.OVAL);
                    bk.setColor(0xFF000000);
                    ring.setBackground(bk);
                    ring.setPadding(dp(1.5f), dp(1.5f), dp(1.5f), dp(1.5f));
                    ring.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                    FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(dp(size + 3), dp(size + 3));
                    rl.leftMargin = dp(9) * i;
                    st.addView(ring, rl);
                }
                st.setLayoutParams(new FrameLayout.LayoutParams(dp(size + 3) + dp(9) * (k - 1), dp(size + 3)));
                return st;
            }
        }
    }

    /** Kandungan kanan pulau; teks hidup didaftar dalam senarai live. */
    private View rightView(Act a) {
        if (a.type == T_MEDIA) {
            boolean play = cur != null && playing(cur);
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
            bars.setLayoutParams(new FrameLayout.LayoutParams(-2, dp(11)));
            return bars;
        }
        if (a.type == T_LIVE && rightText(a) == null) {
            StatusBarNotification[] ref = {a.sbn};
            android.os.Bundle e = a.sbn.getNotification().extras;
            if (e != null && e.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 && !e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) {
                Ring r = new Ring(svc, liveTint(a.sbn), dp(2));
                r.set(dlFrac(a.sbn));
                live.add(() -> { ref[0] = fresh(ref[0]); r.set(dlFrac(ref[0])); });
                r.setLayoutParams(new FrameLayout.LayoutParams(dp(12), dp(12)));
                return r;
            }
            // tiada teks/kemajuan: titik kecil warna app berdenyut (sedang berlaku)
            View dot = new View(svc);
            dot.setBackground(round(liveTint(a.sbn), dp(3)));
            ObjectAnimator pu = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.3f);
            pu.setDuration(900);
            pu.setRepeatCount(ValueAnimator.INFINITE);
            pu.setRepeatMode(ValueAnimator.REVERSE);
            pu.start();
            loops.add(pu);
            dot.setLayoutParams(new FrameLayout.LayoutParams(dp(6), dp(6)));
            return dot;
        }
        if (a.type == T_DL) {
            Ring r = new Ring(svc, PURPLE, dp(2));
            StatusBarNotification[] ref = {a.sbn};
            r.set(dlFrac(a.sbn));
            live.add(() -> { ref[0] = fresh(ref[0]); r.set(dlFrac(ref[0])); });
            r.setLayoutParams(new FrameLayout.LayoutParams(dp(12), dp(12)));
            return r;
        }
        int col = a.type == T_CALL ? GREEN : a.type == T_CHRONO ? (isRec(a.sbn) ? REC_TEXT : ORANGE)
                : a.type == T_CHG ? GREEN : a.type == T_LIVE ? liveTint(a.sbn) : 0xFFFFFFFF;
        TextView t = Ui.text(svc, rightText(a), 11, col, true);
        t.setFontFeatureSettings("tnum");
        t.setSingleLine(true);
        t.setIncludeFontPadding(false);
        if (a.type == T_CALL || a.type == T_CHRONO || a.type == T_LIVE) {
            StatusBarNotification[] ref = {a.sbn};
            live.add(() -> {
                if (ref[0] != null) ref[0] = fresh(ref[0]);
                String v = a.type == T_CALL ? callTime() : a.type == T_LIVE ? shortText(ref[0]) : chronoText(ref[0]);
                if (v != null) t.setText(v);
            });
        }
        t.setLayoutParams(new FrameLayout.LayoutParams(-2, -2));
        return t;
    }

    /** Lebar sayap kanan: cukup untuk teks, 28 dp hingga 46 dp (tidak menutup ikon bar status). */
    private int wingR(Act a) {
        String t = rightText(a);
        if (t == null || a.type == T_NOTIF && t.length() <= 1) return wing();
        TextPaint tp = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        tp.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11, svc.getResources().getDisplayMetrics()));
        tp.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        tp.setFontFeatureSettings("tnum");
        int w = (int) Math.ceil(tp.measureText(t.replaceAll("[0-9]", "0"))) + dp(14);
        return Math.max(wing(), Math.min(dp(46), w));
    }

    private int wingL(Act a) {
        if (a.type != T_NOTIF) return wing();
        return Math.min(dp(46), wing() + dp(9) * (Math.min(3, peekPkgs.size()) - 1));
    }

    private static GradientDrawable capsuleBg(int hgt) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0xFF000000);
        float r = hgt / 2f;
        d.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
        return d;
    }

    /**
     * Pulau hitam yang menutup notch: [kiri] notch [kanan], tinggi notch + 2 dp, bucu bawah bulat.
     * Aktiviti kedua: gelembung bulat di kanan, keluar dengan jambatan cecair yang meregang lalu putus.
     * Leret mendatar = tukar utama/gelembung; tekan = kembangkan; tekan lama = buka app.
     */
    private View buildIsland(Ui.Pal p) {
        Rect n = notch();
        Act main = acts.get(0), bub = acts.size() > 1 ? acts.get(1) : null;
        int wl = wingL(main), wr = wingR(main), hgt = Math.max(n.bottom, dp(20)) + dp(2);
        curWingL = wl;
        builtWing = wingKey(main);
        int box = hgt - dp(2);   // kawasan kandungan di atas lengkung bawah

        IslandRoot root = new IslandRoot(svc);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.TOP);
        root.setClipChildren(false);

        FrameLayout isl = new FrameLayout(svc);
        isl.setBackground(capsuleBg(hgt));
        int iw = n.width() + wl + wr;
        View l = leftView(main, p, false);
        FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(l.getLayoutParams().width, l.getLayoutParams().height, Gravity.START | Gravity.TOP);
        ll.leftMargin = dp(8);
        ll.topMargin = (box - ll.height) / 2;
        isl.addView(l, ll);
        View r = rightView(main);
        r.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        ViewGroup.LayoutParams ro = r.getLayoutParams();
        FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(ro != null ? ro.width : -2, ro != null ? ro.height : -2, Gravity.END | Gravity.TOP);
        rl.rightMargin = dp(8);
        rl.topMargin = Math.max(0, (box - (r.getLayoutParams().height > 0 ? r.getLayoutParams().height : r.getMeasuredHeight())) / 2);
        isl.addView(r, rl);
        root.addView(isl, new LinearLayout.LayoutParams(iw, hgt));
        root.main = isl;

        int bw = 0, gap = dp(6);
        if (bub != null) {
            FrameLayout b = new FrameLayout(svc);
            b.setBackground(capsuleBg(hgt));
            View bl = leftView(bub, p, true);
            FrameLayout.LayoutParams bll = new FrameLayout.LayoutParams(bl.getLayoutParams().width, bl.getLayoutParams().height, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
            bll.topMargin = (box - bll.height) / 2;
            b.addView(bl, bll);
            bw = hgt;
            int more = acts.size() - 2;
            if (more > 0) {
                // lencana +N: aktiviti lain yang tersembunyi; diletak dalam sempadan tetingkap (y = 0)
                FrameLayout wrap = new FrameLayout(svc);
                wrap.setClipChildren(false);
                wrap.addView(b, new FrameLayout.LayoutParams(bw, hgt));
                TextView bd = Ui.text(svc, "+" + more, 8.5f, p.onPrimary, true);
                bd.setGravity(Gravity.CENTER);
                bd.setIncludeFontPadding(false);
                bd.setFontFeatureSettings("tnum");
                bd.setPadding(dp(3), 0, dp(3), 0);
                bd.setMinWidth(dp(15));
                GradientDrawable bg = round(p.primary, dp(6.5f));
                bg.setStroke(dp(1), 0xFF000000);
                bd.setBackground(bg);
                bd.setContentDescription(svc.getResources().getQuantityString(R.plurals.island_more, more, more));
                wrap.addView(bd, new FrameLayout.LayoutParams(-2, dp(13), Gravity.TOP | Gravity.END));
                if (more != lastMore) {
                    bd.setScaleX(0f);
                    bd.setScaleY(0f);
                    bd.animate().scaleX(1f).scaleY(1f).setStartDelay(200).setDuration(320)
                            .setInterpolator(new OvershootInterpolator(2f)).start();
                }
                LinearLayout.LayoutParams wl2 = new LinearLayout.LayoutParams(bw + dp(8), hgt);
                wl2.leftMargin = gap;
                root.addView(wrap, wl2);
                root.bub = wrap;
            } else {
                LinearLayout.LayoutParams bl2 = new LinearLayout.LayoutParams(bw, hgt);
                bl2.leftMargin = gap;
                root.addView(b, bl2);
                root.bub = b;
            }
            root.hgt = hgt;
            lastMore = Math.max(0, more);
            if (!bub.id.equals(lastBubId)) {
                // titisan keluar dari sisi pulau: jambatan cecair meregang, menipis lalu putus
                View g = root.bub;
                g.setPivotX(0);
                g.setPivotY(0);
                g.setTranslationX(-(gap + bw * 0.75f));
                g.setScaleX(0.5f);
                g.setScaleY(0.5f);
                g.animate().translationX(0).scaleX(1f).scaleY(1f).setDuration(560)
                        .setInterpolator(new OvershootInterpolator(0.9f))
                        .setUpdateListener(a -> root.invalidate()).start();
                root.goo = 1f;
                android.animation.ValueAnimator ga = android.animation.ValueAnimator.ofFloat(1f, 0f);
                ga.setStartDelay(140);
                ga.setDuration(520);
                ga.setInterpolator(EASE);
                ga.addUpdateListener(a -> { root.goo = (float) a.getAnimatedValue(); root.invalidate(); });
                ga.start();
            }
        }

        if (bub == null) lastMore = 0;
        final int mainW = iw;
        final Act bubF = bub;
        float[] down = new float[2];
        boolean[] longDone = {false};
        Runnable longPress = () -> {
            longDone[0] = true;
            root.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            // tekan lama: kad senarai semua aktiviti; buka app dari baris dalam kad
            listOpen = true;
            cardOpen = false;
            Log.i(TAG, "pulau: senarai " + acts.size() + " aktiviti");
            render();
        };
        root.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getX();
                    down[1] = e.getY();
                    longDone[0] = false;
                    h.postDelayed(longPress, 500);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(e.getX() - down[0]) > dp(10) || Math.abs(e.getY() - down[1]) > dp(10)) h.removeCallbacks(longPress);
                    return true;
                case MotionEvent.ACTION_UP:
                    h.removeCallbacks(longPress);
                    if (longDone[0]) return true;
                    float dx = e.getX() - down[0];
                    if (bubF != null && Math.abs(dx) > dp(20) && acts.size() > 1) {
                        // leret kiri: aktiviti seterusnya jadi utama; leret kanan: yang sebelumnya
                        Act to = dx < 0 ? acts.get(1) : acts.get(acts.size() - 1);
                        swapId = to.id;
                        swipeDir = dx < 0 ? -1 : 1;
                        Log.i(TAG, "pulau: leret " + (dx < 0 ? "kiri" : "kanan") + ", utama = " + to.id);
                        render();
                    } else if (Math.abs(dx) <= dp(10)) {
                        v.playSoundEffect(android.view.SoundEffectConstants.CLICK);
                        tapAct(down[0] > mainW && bubF != null ? bubF : main);
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    h.removeCallbacks(longPress);
                    return true;
                default:
                    return true;
            }
        });
        root.setContentDescription(main.type == T_MEDIA && cur != null
                ? svc.getString(R.string.media_pill_desc, appLabel(cur)) : svc.getString(R.string.pill_style_island));
        root.setLayoutParams(new FrameLayout.LayoutParams(-2, -2));
        return root;
    }

    /** Tekan aktiviti: kad yang sesuai (media, panggilan, notifikasi) atau halaman pengecasan. */
    private void tapAct(Act a) {
        switch (a.type) {
            case T_MEDIA: cardOpen = true; render(); break;
            case T_CALL: CallUi.openCard(); break;
            case T_CHRONO: case T_DL: case T_LIVE: Pill.notifCard(fresh(a.sbn)); break;
            case T_NOTIF:
                peekUntil = 0;
                h.removeCallbacks(peekR);
                Pill.islandCardNow();
                render();
                break;
            case T_CHG:
                try {
                    svc.startActivity(new android.content.Intent(svc, my.cusrom.assistant.charge.ChargingActivity.class)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception e) { Log.w(TAG, "pengecasan", e); }
                break;
            default: break;
        }
    }

    /** Tekan lama: buka app aktiviti itu. */
    private void openApp(Act a) {
        PendingIntent pi = null;
        if (a.type == T_MEDIA && cur != null) pi = cur.getSessionActivity();
        else if (a.sbn != null) pi = fresh(a.sbn).getNotification().contentIntent;
        if (pi != null) my.cusrom.assistant.pc.shell.NotifPanel.send(svc, pi);
        else tapAct(a);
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

    /** Kad senarai (tekan lama pulau): semua aktiviti dengan butang pantas; tekan baris = buka app. */
    private View buildList(Ui.Pal p) {
        LinearLayout box = new LinearLayout(svc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(10), dp(14), dp(10));
        box.setBackground(round(p.surfaceHi, dp(30)));
        box.setElevation(dp(10));
        int w = Math.min(svc.getResources().getDisplayMetrics().widthPixels - dp(20), dp(380));
        box.setLayoutParams(new FrameLayout.LayoutParams(w, -2));
        for (Act a : acts) box.addView(listRow(a, p));
        return box;
    }

    private View listRow(Act a, Ui.Pal p) {
        LinearLayout row = new LinearLayout(svc);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(8), dp(4), dp(8));
        row.setMinimumHeight(dp(56));
        // ikon di atas cakera hitam seperti dalam pulau: warna jenis kekal jelas dalam tema cerah/gelap
        FrameLayout disc = new FrameLayout(svc);
        GradientDrawable dk = new GradientDrawable();
        dk.setShape(GradientDrawable.OVAL);
        dk.setColor(0xFF000000);
        disc.setBackground(dk);
        View ic = leftView(a, p, true, 20);
        disc.addView(ic, new FrameLayout.LayoutParams(ic.getLayoutParams().width, ic.getLayoutParams().height, Gravity.CENTER));
        row.addView(disc, new LinearLayout.LayoutParams(dp(34), dp(34)));

        LinearLayout tt = new LinearLayout(svc);
        tt.setOrientation(LinearLayout.VERTICAL);
        tt.setPadding(dp(12), 0, dp(8), 0);
        TextView t1 = Ui.text(svc, actTitle(a), 15, p.onSurface, true);
        t1.setSingleLine(true);
        t1.setEllipsize(TextUtils.TruncateAt.END);
        tt.addView(t1);
        TextView t2 = Ui.text(svc, actSub(a), 13, p.onSurfaceVar, false);
        t2.setSingleLine(true);
        t2.setEllipsize(TextUtils.TruncateAt.END);
        t2.setFontFeatureSettings("tnum");
        tt.addView(t2);
        if (a.type == T_CALL || a.type == T_CHRONO || a.type == T_DL || a.type == T_CHG || a.type == T_LIVE) {
            StatusBarNotification[] ref = {a.sbn};
            live.add(() -> {
                if (ref[0] != null) ref[0] = fresh(ref[0]);
                t2.setText(actSub(new Act(a.type, a.pri, a.id, ref[0])));
            });
        }
        row.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));

        int label = 0;
        Runnable act = null;
        if (a.type == T_MEDIA && cur != null) {
            MediaController c = cur;
            label = playing(c) ? R.string.island_pause : R.string.island_play;
            act = () -> { if (playing(c)) c.getTransportControls().pause(); else c.getTransportControls().play(); };
        } else if (a.type == T_CHRONO && ownRec(a.sbn)) {
            label = R.string.island_stop;
            act = () -> my.cusrom.assistant.game.ScreenRecorder.stopNow(svc);
        }
        if (act != null) {
            TextView b = Ui.text(svc, svc.getString(label), 13, p.onPrimary, true);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setMinWidth(dp(64));
            b.setBackground(round(p.primary, dp(16)));
            Runnable r = act;
            b.setOnClickListener(v -> {
                v.playSoundEffect(android.view.SoundEffectConstants.CLICK);
                h.removeCallbacks(cardTimeout);
                h.postDelayed(cardTimeout, CARD_MS);
                try { r.run(); } catch (Exception e) { Log.w(TAG, "senarai: tindakan", e); }
            });
            row.addView(b, new LinearLayout.LayoutParams(-2, dp(32)));
        }
        row.setOnClickListener(v -> {
            listOpen = false;
            render();
            openApp(a);
        });
        return row;
    }

    private String pkgLabel(String pkg) {
        try {
            android.content.pm.PackageManager pm = svc.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) { return pkg; }
    }

    private String actTitle(Act a) {
        switch (a.type) {
            case T_MEDIA: {
                MediaMetadata md = cur == null ? null : cur.getMetadata();
                CharSequence t = md == null ? null : md.getText(MediaMetadata.METADATA_KEY_TITLE);
                return t != null ? t.toString() : cur != null ? appLabel(cur).toString() : "";
            }
            case T_CALL: return svc.getString(R.string.island_row_call);
            case T_CHG: return svc.getString(R.string.island_charging);
            case T_NOTIF: return peekPkgs.isEmpty() ? "" : pkgLabel(peekPkgs.get(0));
            case T_CHRONO: if (ownRec(a.sbn)) return svc.getString(R.string.rec_ongoing);
                // fall through: app lain, nama app
            default: {
                if (a.sbn == null) return "";
                android.os.Bundle e = a.sbn.getNotification().extras;
                CharSequence t = e == null ? null : e.getCharSequence(Notification.EXTRA_TITLE);
                String app = pkgLabel(a.sbn.getPackageName());
                return (a.type == T_DL || a.type == T_LIVE) && t != null ? t.toString() : app;
            }
        }
    }

    private String actSub(Act a) {
        switch (a.type) {
            case T_MEDIA: return cur == null ? "" : appLabel(cur).toString();
            case T_CALL: { String s = CallUi.islandStatus(); return s == null ? "" : s; }
            case T_CHRONO: return chronoText(a.sbn);
            case T_DL: return Math.round(dlFrac(a.sbn) * 100) + "%";
            case T_LIVE: {
                if (a.sbn == null) return "";
                android.os.Bundle e = a.sbn.getNotification().extras;
                CharSequence t = e == null ? null : e.getCharSequence(Notification.EXTRA_TEXT);
                String st = shortText(a.sbn);
                if (t != null && t.length() > 0) return st != null ? st + " · " + t : t.toString();
                return st != null ? st : pkgLabel(a.sbn.getPackageName());
            }
            case T_CHG: return chargeLevel() + "%";
            case T_NOTIF: { int c = peekCount(); return svc.getResources().getQuantityString(R.plurals.island_notifs, c, c); }
            default: return "";
        }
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
