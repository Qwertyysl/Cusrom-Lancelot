package my.cusrom.assistant.notif;

import android.accessibilityservice.AccessibilityService;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import my.cusrom.assistant.R;
import my.cusrom.assistant.pc.shell.NotifListener;
import my.cusrom.assistant.pc.shell.NotifPanel;
import my.cusrom.assistant.ui.Ui;

/**
 * Notifikasi pil CusRom (ganti heads-up sistem). Aliran: ikon app muncul di tengah atas, pil
 * memanjang (ikon ke kiri), teks bergerak 5 s, kemudian pil mengecut, ikon kembali ke tengah & hilang.
 * Beberapa app: ikon bertindan di kiri, dipapar satu demi satu. Tekan pil = kad penuh + tindakan.
 * Panggilan masuk / penggera (fullScreenIntent): kad terus, kekal sehingga dibuang (SystemUI tidak
 * melancarkannya bila heads-up mati & peranti tidak terkunci).
 */
public final class Pill {
    private static final String TAG = HeadsUpGate.TAG;
    private static final long SHOW_MS = 5000, CARD_MS = 10_000;
    private static final int ST_GONE = 0, ST_ICON = 1, ST_OPEN = 2, ST_CARD = 3, ST_CLOSING = 4;
    private static Pill sInst;

    private final AccessibilityService svc;
    private final WindowManager wm;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** Giliran: satu entri setiap app (notifikasi baharu app sama menggantikan). */
    private final List<StatusBarNotification> queue = new ArrayList<>();
    private final Set<String> alerted = new HashSet<>(), userClosed = new HashSet<>();
    private int state = ST_GONE;
    private FrameLayout win;
    private LinearLayout pill, icons;
    private TextView who, msg;
    private View card;
    private ValueAnimator anim;
    private WindowManager.LayoutParams lp;
    private int bg, fg, fgDim, accent, onAccent;
    private final Runnable next = this::advance, cardTimeout = this::closeCard;
    /** Kad dibuka dari pulau: tutup kad = tamat (tiada pil seterusnya). */
    private boolean islandCard;
    /** Kad dalam tetingkap penuh skrin (ketik di luar = tutup); kedudukan atas kad; animasi tutup berjalan. */
    private boolean cardFull, cardClosing;
    private int cardTop;
    /** Kad aktiviti berterusan (pemasa, muat turun): teks, kronometer & kemajuan dikemas kini langsung. */
    private TextView cardTitle, cardBody, liveTime, livePct;
    private android.widget.ProgressBar liveBar;
    private Timing liveTiming;
    private final Runnable liveTick = this::onLiveTick;
    /** Intaian pulau tamat: notifikasi tidak dipapar sebagai pil selepas itu. */
    private final Runnable peekEnd = () -> { if (state == ST_GONE) queue.clear(); };
    static final long PEEK_MS = 2600;

    private Pill(AccessibilityService s) {
        svc = s;
        wm = s.getSystemService(WindowManager.class);
    }

    public static void attach(AccessibilityService s) { sInst = new Pill(s); }

    public static void detach() {
        Pill p = sInst;
        sInst = null;
        if (p != null) p.h.post(p::removeWindow);
    }

    public static void dropAll() {
        Pill p = sInst;
        if (p != null) p.h.post(() -> { p.queue.clear(); p.removeWindow(); });
    }

    public static void posted(StatusBarNotification n, NotificationListenerService.Ranking r) {
        Pill p = sInst;
        if (p != null) p.h.post(() -> p.onPosted(n, r));
    }

    /** Tekan pulau semasa intaian notifikasi: kad penuh notifikasi terkini. */
    public static void islandCardNow() {
        Pill p = sInst;
        if (p != null) p.h.post(() -> {
            if (p.queue.isEmpty() || p.state != ST_GONE) return;
            p.h.removeCallbacks(p.peekEnd);
            p.queue.add(0, p.queue.remove(p.queue.size() - 1));   // terkini dahulu
            p.islandCard = true;
            p.start(true);
        });
    }

    /** Kad untuk satu notifikasi berterusan (pemasa, muat turun) yang ditekan dalam pulau. */
    public static void notifCard(StatusBarNotification n) {
        Pill p = sInst;
        if (p != null && n != null) p.h.post(() -> {
            if (p.state != ST_GONE) return;
            p.h.removeCallbacks(p.peekEnd);
            p.queue.clear();
            p.queue.add(n);
            p.islandCard = true;
            p.start(true);
        });
    }

    public static void removed(String key) {
        Pill p = sInst;
        if (p != null) p.h.post(() -> p.onRemoved(key));
    }

    // ---------------------------------------------------------------- penapis (ikut syarat heads-up)

    private static boolean urgent(StatusBarNotification n) { return n.getNotification().fullScreenIntent != null; }

    /** Mesej perbualan: kategori mesej, MessagingStyle, atau perbualan (shortcut) menurut ranking. */
    static boolean isMessage(StatusBarNotification n, NotificationListenerService.Ranking r) {
        Notification x = n.getNotification();
        if (Notification.CATEGORY_MESSAGE.equals(x.category)) return true;
        String t = x.extras == null ? null : x.extras.getString(Notification.EXTRA_TEMPLATE);
        if (t != null && t.contains("MessagingStyle")) return true;
        return r != null && r.isConversation();
    }

    private boolean wanted(StatusBarNotification n, NotificationListenerService.Ranking r) {
        return wanted(n, r, false);
    }

    /** transferred: alert dipindah dari summary kumpulan (summary sudah memutuskan untuk berbunyi). */
    private boolean wanted(StatusBarNotification n, NotificationListenerService.Ranking r, boolean transferred) {
        Notification x = n.getNotification();
        if (n.getPackageName().equals(svc.getPackageName())) return false;
        if ((x.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        if (!svc.getSystemService(PowerManager.class).isInteractive()) return false;
        // skrin kunci: tiada kandungan di atas keyguard (SystemUI sendiri mengendalikan FSI di sana)
        if (svc.getSystemService(KeyguardManager.class).isKeyguardLocked()) return false;
        boolean u = urgent(n);
        if (r == null && !u) return false;
        if (r != null) {
            if (!r.matchesInterruptionFilter() || r.isSuspended()) return false;
            // Jangan Ganggu / Game Space menyekat "peek": hormati (D: tutup melalui DND Game Space)
            if (!u && (r.getSuppressedVisualEffects() & NotificationManager.Policy.SUPPRESSED_EFFECT_PEEK) != 0) return false;
            // Heads-up Android hanya untuk kepentingan HIGH. Mesej chat (Telegram, WhatsApp dll.) sering
            // dalam saluran DEFAULT (cth. "Other3" Telegram bila pop-up app dimatikan): ia berbunyi dan
            // muncul di bar status tetapi tidak pernah naik. Pulau menunjukkannya sebentar seperti iOS.
            if (!u && r.getImportance() < NotificationManager.IMPORTANCE_HIGH
                    && !(r.getImportance() >= NotificationManager.IMPORTANCE_DEFAULT && isMessage(n, r))) return false;
        }
        // panggilan pendail yang dipapar oleh CallUi (InCallService): tiada kad segera berganda.
        // Panggilan app lain (WhatsApp, Telegram: urus sendiri) kekal di sini.
        if (u && CallUi.handles(n)) return false;
        if (u) return !userClosed.contains(n.getKey());
        if ((x.flags & Notification.FLAG_ONGOING_EVENT) != 0) return false;
        if (!transferred && (x.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0 && !alerted.add(n.getKey())) return false;
        if (alerted.size() > 300) alerted.clear();
        return NotifPanel.title(n).length() > 0 || NotifPanel.body(n).length() > 0;
    }

    private void onPosted(StatusBarNotification n, NotificationListenerService.Ranking r) {
        HeadsUpGate.sync(svc);   // pulih sendiri jika nilai global berubah di luar kita
        CallUi.notif(n, r);      // DND, foto & intent skrin panggilan pendail
        // kad pulau sedang dibuka untuk notifikasi ini (selalunya berterusan, jadi bukan "wanted"):
        // kemas kini kandungannya secara langsung
        if (islandCard && state == ST_CARD && !queue.isEmpty() && queue.get(0).getKey().equals(n.getKey())) {
            queue.set(0, n);
            bindLive(n);
            return;
        }
        // Summary kumpulan yang berbunyi (WhatsApp, Telegram): seperti SystemUI, alert dipindah ke
        // mesej anak terkini. Anak itu sendiri dikemas kini dengan "alert sekali" atau GROUP_ALERT_SUMMARY,
        // jadi tanpa ini mesej kedua dan seterusnya dalam chat yang sama tidak pernah naik.
        boolean transferred = false;
        Notification sx = n.getNotification();
        if ((sx.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            boolean once = (sx.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0;
            if (once && alerted.contains(n.getKey())) return;
            // GROUP_ALERT_CHILDREN: anak berbunyi sendiri, summary senyap
            if (sx.getGroupAlertBehavior() == Notification.GROUP_ALERT_CHILDREN) return;
            if (once) alerted.add(n.getKey());
            StatusBarNotification child = latestChild(n);
            // hanya bila anak baru sahaja dikemas kini (mesej baharu), bukan summary disegarkan
            // selepas chat dibaca
            if (child == null || child.getPostTime() < n.getPostTime() - 3000) {
                // summary tiba dahulu (chat baharu): seperti SystemUI, alert menunggu anak yang
                // tiba sejurus selepas ini
                pendGroup = groupId(n);
                pendAt = SystemClock.uptimeMillis();
                return;
            }
            r = rankingOf(child.getKey());
            n = child;
            transferred = true;
        } else if (pendGroup != null && pendGroup.equals(groupId(n))
                && SystemClock.uptimeMillis() - pendAt < PEND_MS
                && Math.abs(System.currentTimeMillis() - n.getNotification().when) < 10_000) {   // mesej baharu, bukan anak lama dihantar semula
            pendGroup = null;
            transferred = true;   // anak mewarisi alert summary
            Log.i(TAG, "pil: alert summary dipindah ke mesej baharu " + n.getPackageName());
        }
        // kemas kini entri sedia ada (cth. panggilan bertukar keadaan) walaupun tidak "wanted" lagi
        int at = indexOfPkg(n.getPackageName());
        if (!wanted(n, r, transferred)) {
            if (Notification.CATEGORY_MESSAGE.equals(n.getNotification().category))   // diagnosis mesej tidak naik
                Log.i(TAG, "pil ditolak: " + n.getPackageName() + " imp=" + (r == null ? "-" : r.getImportance())
                        + " flags=0x" + Integer.toHexString(n.getNotification().flags)
                        + " sup=" + (r == null ? "-" : r.getSuppressedVisualEffects()) + (transferred ? " (summary)" : ""));
            if (at >= 0 && queue.get(at).getKey().equals(n.getKey()) && urgent(queue.get(at))
                    && (!urgent(n) || CallUi.handles(n))) onRemoved(n.getKey());
            return;
        }
        if (at >= 0 && state == ST_CARD && at == 0 && urgent(n) && queue.get(0).getKey().equals(n.getKey())) {
            queue.set(0, n);   // panggilan sama dikemas kini (cth. masa berdering): kad kekal
            return;
        }
        if (at >= 0) queue.set(at, n);
        else if (urgent(n)) queue.add(0, n);   // panggilan didahulukan
        else queue.add(n);
        Log.i(TAG, "pil: " + n.getPackageName() + (urgent(n) ? " (segera)" : "") + ", giliran " + queue.size());
        if (state == ST_GONE && !urgent(n) && HeadsUpGate.islandStyle(svc) && MediaPill.islandReady()) {
            islandPeek();
            return;
        }
        if (state == ST_GONE) { start(false); return; }
        if (urgent(n) && queue.get(0) == n) { showCard(true); return; }
        if (state == ST_OPEN && (at == 0)) bindCurrent(true);   // app semasa menghantar lagi: segar & lanjut masa
        else refreshIcons();
    }

    /** Anak terkini (bukan summary) dalam kumpulan yang sama dengan summary ini. */
    /** Summary kumpulan yang alertnya menunggu anak (pkg|user|groupKey) dan masa ia tiba. */
    private String pendGroup;
    private long pendAt;
    private static final long PEND_MS = 1500;

    private static String groupId(StatusBarNotification n) {
        return n.getPackageName() + "|" + n.getUserId() + "|" + n.getGroupKey();
    }

    private static StatusBarNotification latestChild(StatusBarNotification summary) {
        StatusBarNotification[] all = my.cusrom.assistant.pc.shell.NotifListener.active();
        if (all == null) return null;
        StatusBarNotification best = null;
        for (StatusBarNotification c : all) {
            if (!c.getPackageName().equals(summary.getPackageName()) || c.getUserId() != summary.getUserId()) continue;
            if ((c.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
            if (!summary.getGroupKey().equals(c.getGroupKey())) continue;
            if (best == null || c.getPostTime() > best.getPostTime()) best = c;
        }
        return best;
    }

    private static NotificationListenerService.Ranking rankingOf(String key) {
        NotificationListenerService.RankingMap m = my.cusrom.assistant.pc.shell.NotifListener.ranking();
        NotificationListenerService.Ranking r = new NotificationListenerService.Ranking();
        return m != null && m.getRanking(key, r) ? r : null;
    }

    /** Gaya pulau: ikon app bertindan + kiraan di pulau notch selama ~2.5 s (tiada pil). */
    private void islandPeek() {
        List<String> pkgs = new ArrayList<>();
        for (int i = queue.size() - 1; i >= 0 && pkgs.size() < 3; i--) pkgs.add(queue.get(i).getPackageName());
        MediaPill.peek(pkgs, PEEK_MS);
        h.removeCallbacks(peekEnd);
        h.postDelayed(peekEnd, PEEK_MS + 100);
    }

    private int indexOfPkg(String pkg) {
        for (int i = 0; i < queue.size(); i++) if (queue.get(i).getPackageName().equals(pkg)) return i;
        return -1;
    }

    private void onRemoved(String key) {
        userClosed.remove(key);
        alerted.remove(key);
        for (int i = 0; i < queue.size(); i++) {
            if (!queue.get(i).getKey().equals(key)) continue;
            if (i == 0 && state == ST_CARD && !cardClosing) { closeCard(); return; }   // closeCard membuang entri ini
            queue.remove(i);
            if (i == 0) {
                if (state == ST_OPEN) { h.removeCallbacks(next); showNextOrClose(); }
            } else refreshIcons();
            return;
        }
    }

    // ---------------------------------------------------------------- tetingkap & animasi

    private int dp(float v) { return Ui.dp(svc, v); }

    private void loadColors() {
        Ui.Pal p = Ui.pal(svc);   // dimuat setiap paparan: ikut tema terang/gelap semasa
        bg = p.primaryC;
        fg = p.onPrimaryC;
        fgDim = Ui.alpha(p.onPrimaryC, 0.75f);
        accent = p.primary;
        onAccent = p.onPrimary;
    }

    private int maxW() {
        return Math.min(svc.getResources().getDisplayMetrics().widthPixels - dp(24), dp(340));
    }

    private int statusBarH() {
        int id = svc.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? svc.getResources().getDimensionPixelSize(id) : dp(24);
    }

    private GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(r);
        return g;
    }

    private void start(boolean cardOnly) {
        if (queue.isEmpty()) return;
        loadColors();
        win = new FrameLayout(svc) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                int a = e.getActionMasked();
                if (state == ST_CARD && cardFull && !cardClosing) {
                    View cv = card;
                    boolean out = a == MotionEvent.ACTION_OUTSIDE || (a == MotionEvent.ACTION_DOWN && cv != null
                            && (e.getX() < cv.getLeft() || e.getX() > cv.getRight()
                            || e.getY() < cv.getTop() || e.getY() > cv.getBottom()));
                    if (out) { closeCard(); return true; }
                }
                if (a == MotionEvent.ACTION_OUTSIDE) return true;
                if (state == ST_CARD && a == MotionEvent.ACTION_DOWN) {
                    h.removeCallbacks(cardTimeout);
                    h.postDelayed(cardTimeout, CARD_MS);
                }
                return super.dispatchTouchEvent(e);
            }
        };
        pill = new LinearLayout(svc);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(4), dp(4), dp(4), dp(4));
        pill.setBackground(round(bg, dp(22)));
        pill.setElevation(dp(6));
        icons = new LinearLayout(svc);
        icons.setGravity(Gravity.CENTER_VERTICAL);
        pill.addView(icons, new LinearLayout.LayoutParams(-2, dp(36)));
        LinearLayout txt = new LinearLayout(svc);
        txt.setGravity(Gravity.CENTER_VERTICAL);
        txt.setAlpha(0f);
        txt.setPadding(dp(10), 0, dp(12), 0);
        who = Ui.text(svc, "", 13, fg, true);
        who.setSingleLine(true);
        who.setMaxWidth(dp(120));
        who.setEllipsize(TextUtils.TruncateAt.END);
        txt.addView(who);
        msg = Ui.text(svc, "", 13, fgDim, false);
        msg.setSingleLine(true);
        msg.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        msg.setMarqueeRepeatLimit(-1);
        msg.setHorizontalFadingEdgeEnabled(true);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, -2, 1);
        mp.leftMargin = dp(8);
        txt.addView(msg, mp);
        pill.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));
        pill.setOnClickListener(v -> { if (state == ST_OPEN) showCard(false); });
        win.addView(pill, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER_HORIZONTAL | Gravity.TOP));

        lp = new WindowManager.LayoutParams(maxW(), -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = islandCard ? dp(8) : statusBarH() + dp(6) + CallUi.occupied();   // di bawah pil/tetingkap panggilan
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("CusRomPill");
        try { wm.addView(win, lp); } catch (Exception e) { Log.w(TAG, "tetingkap pil", e); win = null; return; }
        state = ST_ICON;
        refreshIcons();
        if (cardOnly || urgent(queue.get(0))) { showCard(urgent(queue.get(0))); return; }
        // 1. ikon muncul di tengah
        pill.setScaleX(0f);
        pill.setScaleY(0f);
        pill.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(new OvershootInterpolator(1.6f))
                .withEndAction(this::expand).start();
    }

    /** 2. pil memanjang (ikon ke kiri), teks muncul & bergerak. */
    private void expand() {
        if (win == null || state != ST_ICON) return;
        state = ST_OPEN;
        setTouchable(true);
        animateWidth(pill.getLayoutParams().width, maxW(), 450, new OvershootInterpolator(0.8f), null);
        bindCurrent(false);
    }

    private void bindCurrent(boolean fade) {
        if (win == null) return;
        if (queue.isEmpty()) { close(); return; }
        StatusBarNotification n = queue.get(0);
        View txt = pill.getChildAt(1);
        Runnable set = () -> {
            CharSequence t = NotifPanel.title(n), b = NotifPanel.body(n);
            who.setText(t.length() > 0 ? t : appLabel(n.getPackageName()));
            msg.setText(b.length() > 0 ? b : "");
            msg.setSelected(true);   // marquee bergerak tanpa fokus
            refreshIcons();
            txt.animate().alpha(1f).setStartDelay(fade ? 0 : 250).setDuration(200).start();
        };
        if (fade) txt.animate().alpha(0f).setStartDelay(0).setDuration(150).withEndAction(set).start();
        else set.run();
        h.removeCallbacks(next);
        h.postDelayed(next, SHOW_MS);
    }

    /** Masa entri semasa tamat: tunjuk app seterusnya atau tutup. */
    private void advance() {
        if (state != ST_OPEN || queue.isEmpty()) return;
        queue.remove(0);
        showNextOrClose();
    }

    private void showNextOrClose() {
        if (queue.isEmpty()) { close(); return; }
        if (urgent(queue.get(0))) { showCard(true); return; }
        bindCurrent(true);
    }

    /** 4-5. teks hilang, pil mengecut, ikon kembali ke tengah lalu hilang. */
    private void close() {
        if (win == null) { state = ST_GONE; return; }
        state = ST_CLOSING;
        setTouchable(false);
        h.removeCallbacks(next);
        msg.setSelected(false);
        pill.getChildAt(1).animate().alpha(0f).setStartDelay(0).setDuration(150).start();
        animateWidth(pill.getLayoutParams().width, dp(44), 380, new DecelerateInterpolator(), () ->
                pill.animate().scaleX(0f).scaleY(0f).setDuration(250).withEndAction(() -> {
                    removeWindow();
                    if (!queue.isEmpty()) start(false);   // notifikasi tiba semasa menutup
                }).start());
    }

    private void animateWidth(int from, int to, long ms, android.animation.TimeInterpolator in, Runnable end) {
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofInt(from, to);
        anim.setDuration(ms);
        anim.setInterpolator(in);
        anim.addUpdateListener(a -> {
            if (pill == null) return;
            pill.getLayoutParams().width = (int) a.getAnimatedValue();
            pill.requestLayout();
        });
        if (end != null) anim.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) { if (!cancelled) end.run(); }
        });
        anim.start();
    }

    private void setTouchable(boolean on) {
        if (win == null) return;
        if (on) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
    }

    /** Ikon bertindan di kiri: semasa penuh, yang lain (maks 2) separuh pudar di belakang. */
    private void refreshIcons() {
        if (icons == null) return;
        icons.removeAllViews();
        int n = Math.min(3, queue.size());
        for (int i = 0; i < n; i++) {
            StatusBarNotification s = queue.get(i);
            ImageView v = new ImageView(svc);
            Drawable d = NotifPanel.appIcon(svc, s.getPackageName());
            if (d != null) v.setImageDrawable(d);
            v.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline o) { o.setOval(0, 0, view.getWidth(), view.getHeight()); }
            });
            v.setClipToOutline(true);
            int size = i == 0 ? dp(36) : dp(26);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(size, size);
            if (i > 0) { p.leftMargin = -dp(8); v.setAlpha(0.6f); v.setTranslationZ(-i); }
            icons.addView(v, p);
        }
        // ikon tambahan hanya bila pil terbuka (fasa ikon di tengah = satu ikon)
        for (int i = 1; i < icons.getChildCount(); i++) icons.getChildAt(i).setVisibility(state == ST_ICON ? View.GONE : View.VISIBLE);
    }

    private CharSequence appLabel(String pkg) {
        try { return svc.getPackageManager().getApplicationInfo(pkg, 0).loadLabel(svc.getPackageManager()); }
        catch (Exception e) { return pkg; }
    }

    // ---------------------------------------------------------------- kad penuh

    private void showCard(boolean urgentCard) {
        if (win == null || queue.isEmpty()) return;
        StatusBarNotification n = queue.get(0);
        Notification x = n.getNotification();
        boolean u = urgent(n);
        h.removeCallbacks(next);
        h.removeCallbacks(cardTimeout);
        if (anim != null) anim.cancel();
        if (card != null) { card.animate().cancel(); win.removeView(card); card = null; }
        cardClosing = false;
        state = ST_CARD;
        Context c = svc;
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));
        box.setBackground(round(bg, dp(28)));
        box.setElevation(dp(8));
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView ic = new ImageView(c);
        Drawable d = NotifPanel.appIcon(c, n.getPackageName());
        if (d != null) ic.setImageDrawable(d);
        head.addView(ic, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout tt = new LinearLayout(c);
        tt.setOrientation(LinearLayout.VERTICAL);
        tt.setPadding(dp(12), 0, dp(8), 0);
        TextView t1 = Ui.text(c, NotifPanel.title(n).toString(), 15, fg, true);
        t1.setSingleLine(true);
        t1.setEllipsize(TextUtils.TruncateAt.END);
        tt.addView(t1);
        tt.addView(Ui.text(c, appLabel(n.getPackageName()).toString(), 12, fgDim, false));
        head.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView cl = Ui.icon(c, R.drawable.ic_m_close, fg, 20);
        FrameLayout cb = new FrameLayout(c);
        cb.addView(cl, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        cb.setBackground(round(Ui.alpha(fg, 0.10f), dp(22)));
        cb.setContentDescription(c.getString(R.string.pill_close));
        cb.setOnClickListener(v -> { if (u) userClosed.add(n.getKey()); closeCard(); });
        head.addView(cb, new LinearLayout.LayoutParams(dp(44), dp(44)));
        box.addView(head);
        cardTitle = t1;
        TextView b = Ui.text(c, NotifPanel.body(n).toString(), 14, fg, false);
        b.setMaxLines(5);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setPadding(0, dp(10), 0, 0);
        box.addView(b);
        cardBody = b;
        // pemasa / kemajuan (aktiviti berterusan dari pulau)
        liveTime = Ui.text(c, "", 28, fg, true);
        liveTime.setPadding(0, dp(6), 0, 0);
        box.addView(liveTime);
        LinearLayout pr = new LinearLayout(c);
        pr.setGravity(Gravity.CENTER_VERTICAL);
        pr.setPadding(0, dp(10), 0, 0);
        liveBar = new android.widget.ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        liveBar.setProgressTintList(android.content.res.ColorStateList.valueOf(fg));
        liveBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.alpha(fg, 0.25f)));
        liveBar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(fg));
        pr.addView(liveBar, new LinearLayout.LayoutParams(0, dp(6), 1));
        livePct = Ui.text(c, "", 13, fgDim, true);
        livePct.setPadding(dp(10), 0, 0, 0);
        pr.addView(livePct);
        box.addView(pr);
        bindLive(n);
        // sentuh kad = buka (skrin panggilan untuk yang segera)
        box.setOnClickListener(v -> {
            NotifPanel.send(c, u ? x.fullScreenIntent : (x.contentIntent != null ? x.contentIntent : x.fullScreenIntent));
            if (!u && (x.flags & Notification.FLAG_AUTO_CANCEL) != 0) NotifListener.dismiss(n);
            if (u) userClosed.add(n.getKey());
            closeCard();
        });
        LinearLayout acts = new LinearLayout(c);
        acts.setPadding(0, dp(12), 0, 0);
        int shown = 0;
        android.os.Bundle ex = x.extras;
        if (u && ex != null) {
            // CallStyle: Jawab/Tolak dalam extras (bukan actions)
            PendingIntent dec = ex.getParcelable("android.declineIntent", PendingIntent.class);
            if (dec == null) dec = ex.getParcelable("android.hangUpIntent", PendingIntent.class);
            PendingIntent ans = ex.getParcelable("android.answerIntent", PendingIntent.class);
            if (dec != null) { button(acts, c.getString(R.string.pcs_decline), dec, 0xFFB3261E, 0xFFFFFFFF, n, true); shown++; }
            if (ans != null) { button(acts, c.getString(R.string.pcs_answer), ans, 0xFF1E7D32, 0xFFFFFFFF, n, true); shown++; }
        }
        if (x.actions != null) for (Notification.Action a : x.actions) {
            if (shown >= 3) break;
            if (a.actionIntent == null || a.title == null) continue;
            boolean input = a.getRemoteInputs() != null && a.getRemoteInputs().length > 0;
            // tindakan perlukan teks (Balas): buka app, jangan hantar tanpa input
            PendingIntent pi = input ? x.contentIntent : a.actionIntent;
            if (pi == null) continue;
            button(acts, a.title, pi, shown == 0 ? accent : Ui.alpha(fg, 0.12f), shown == 0 ? onAccent : fg, n, input);
            shown++;
        }
        if (!u && shown < 3 && n.isClearable()) {
            button(acts, c.getString(R.string.pill_dismiss), null, Ui.alpha(fg, 0.12f), fg, n, false);
        }
        if (acts.getChildCount() > 0) box.addView(acts);

        // pil disembunyi; kad menggantikannya dengan animasi skala
        pill.setVisibility(View.GONE);
        int w = Math.min(svc.getResources().getDisplayMetrics().widthPixels - dp(16), dp(380));
        // bukan panggilan: tetingkap penuh skrin lutsinar supaya ketikan di luar kad sampai ke sini dan menutupnya
        boolean full = !u;
        if (full && !cardFull) {
            cardTop = lp.y;
            lp.y = 0;
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
        } else if (!full) {
            if (cardFull) { lp.y = cardTop; lp.height = WindowManager.LayoutParams.WRAP_CONTENT; }
            lp.width = w;
        }
        cardFull = full;
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(full ? w : -1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        if (full) bl.topMargin = cardTop;
        win.addView(box, bl);
        card = box;
        setTouchable(true);
        // mengembang dari pulau / pil (tengah atas)
        box.setPivotX(w / 2f);
        box.setPivotY(0);
        box.setScaleX(islandCard ? 0.25f : 0.6f);
        box.setScaleY(islandCard ? 0.12f : 0.6f);
        box.setAlpha(0f);
        box.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(islandCard ? 380 : 280)
                .setInterpolator(new OvershootInterpolator(islandCard ? 0.8f : 1f)).start();
        if (!u) h.postDelayed(cardTimeout, CARD_MS);   // panggilan kekal sehingga dibuang
    }

    /** Isi / kemas kini bahagian langsung kad dari notifikasi terkini. */
    private void bindLive(StatusBarNotification n) {
        if (cardBody == null) return;
        Notification x = n.getNotification();
        android.os.Bundle ex = x.extras;
        cardTitle.setText(NotifPanel.title(n));
        CharSequence body = NotifPanel.body(n);
        cardBody.setText(body);
        cardBody.setVisibility(body.length() > 0 ? View.VISIBLE : View.GONE);
        // kronometer, MetricStyle (pemasa/jam randik Clock) atau tempoh teks (Perakam)
        liveTiming = Timing.of(n.getPackageName(), x);
        h.removeCallbacks(liveTick);
        if (liveTiming != null) {
            liveTime.setVisibility(View.VISIBLE);
            onLiveTick();
        } else liveTime.setVisibility(View.GONE);
        int max = ex == null ? 0 : ex.getInt(Notification.EXTRA_PROGRESS_MAX);
        boolean ind = ex != null && ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
        View row = (View) liveBar.getParent();
        if (max > 0 || ind) {
            row.setVisibility(View.VISIBLE);
            liveBar.setIndeterminate(ind);
            if (!ind) {
                int pv = ex.getInt(Notification.EXTRA_PROGRESS);
                liveBar.setMax(max);
                liveBar.setProgress(pv);
                livePct.setText((int) (pv * 100L / max) + "%");
            } else livePct.setText("");
        } else row.setVisibility(View.GONE);
    }

    private void onLiveTick() {
        if (state != ST_CARD || liveTime == null || liveTime.getVisibility() != View.VISIBLE) return;
        Timing t = liveTiming;
        if (t == null) return;
        liveTime.setText(t.format());
        if (t.running()) h.postDelayed(liveTick, t.nextTickIn());   // dijeda / teks: dikemas kini oleh onPosted
    }

    private void button(LinearLayout acts, CharSequence title, PendingIntent pi, int bgc, int fgc,
                        StatusBarNotification n, boolean openOnly) {
        TextView b = Ui.text(svc, title.toString(), 14, fgc, true);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setBackground(round(bgc, dp(22)));
        b.setOnClickListener(v -> {
            if (pi == null) NotifListener.dismiss(n);   // Ketepikan
            else NotifPanel.send(svc, pi);
            if (urgent(n)) userClosed.add(n.getKey());
            closeCard();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1);
        if (acts.getChildCount() > 0) p.leftMargin = dp(8);
        acts.addView(b, p);
    }

    /** Tutup kad: entri ini selesai; teruskan giliran dalam bentuk pil atau tutup. */
    private void closeCard() {
        if (state != ST_CARD || win == null || cardClosing) return;
        h.removeCallbacks(cardTimeout);
        h.removeCallbacks(liveTick);
        if (!queue.isEmpty()) queue.remove(0);
        View c = card;
        if (c == null || c.getWidth() == 0) { finishCloseCard(); return; }
        // kad mengecut kembali ke pulau / pil; sentuhan dilepaskan serta-merta ke app di bawah
        cardClosing = true;
        setTouchable(false);
        c.setPivotX(c.getWidth() / 2f);
        c.setPivotY(0);
        c.animate().cancel();
        c.animate().scaleX(islandCard ? 0.25f : 0.6f).scaleY(islandCard ? 0.12f : 0.6f).alpha(0f)
                .setDuration(islandCard ? 300 : 240)
                .setInterpolator(new android.view.animation.PathInterpolator(0.3f, 0f, 0.8f, 0.15f))
                .withEndAction(() -> { cardClosing = false; finishCloseCard(); }).start();
    }

    private void finishCloseCard() {
        if (state != ST_CARD || win == null) return;
        if (islandCard) { queue.clear(); removeWindow(); return; }
        View c = card;
        card = null;
        if (c != null) win.removeView(c);
        lp.width = maxW();
        if (cardFull) { lp.height = WindowManager.LayoutParams.WRAP_CONTENT; lp.y = cardTop; cardFull = false; }
        lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
        pill.setVisibility(View.VISIBLE);
        pill.setScaleX(1f);
        pill.setScaleY(1f);
        state = ST_OPEN;
        pill.getLayoutParams().width = maxW();
        pill.requestLayout();
        if (queue.isEmpty()) close();
        else showNextOrClose();
    }

    private void removeWindow() {
        h.removeCallbacks(liveTick);
        cardTitle = cardBody = liveTime = livePct = null;
        liveBar = null;
        h.removeCallbacks(next);
        h.removeCallbacks(cardTimeout);
        if (anim != null) anim.cancel();
        if (card != null) card.animate().cancel();
        cardFull = cardClosing = false;
        if (win != null) try { wm.removeViewImmediate(win); } catch (Exception ignored) { }
        win = null;
        pill = null;
        icons = null;
        card = null;
        state = ST_GONE;
        islandCard = false;
    }
}
