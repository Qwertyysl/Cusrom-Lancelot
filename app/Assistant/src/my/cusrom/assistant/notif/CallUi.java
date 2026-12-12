package my.cusrom.assistant.notif;

import android.accessibilityservice.AccessibilityService;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.telecom.Call;
import android.telecom.TelecomManager;
import android.telecom.VideoProfile;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.SystemHelperService;
import my.cusrom.assistant.ui.Ui;

/**
 * Paparan panggilan CusRom (heads-up sistem dimatikan, jadi SystemUI tidak memapar apa-apa bila
 * peranti tidak terkunci). Berdering: tetingkap di atas (Tolak/Jawab). Dijawab: berubah menjadi
 * pil (ikon telefon hijau, pemasa, gelombang suara). Tekan pil: kad kawalan (Senyap, Pembesar suara,
 * Kekunci, Tamat; anak panah atas mengecilkan semula). Tamat: pil merah "Tamat · m:ss" seketika.
 * Keadaan sentiasa diterbitkan semula daripada senarai panggilan Telecom (bukan kitar hayat tetingkap).
 * Ikut Jangan Ganggu: kedudukan pemberitahuan panggilan pendail (ranking) menentukan sama ada dipapar.
 */
public final class CallUi {
    static final String TAG = "CusRomCall";
    private static final int M_NONE = 0, M_RING = 1, M_PILL = 2, M_CARD = 3, M_ENDED = 4, M_ISLAND = 5;
    private static final long ENDED_MS = 1800, CARD_MS = 10_000;
    private static final int GREEN = 0xFF1E7D32, RED = 0xFFB3261E, RED_DARK = 0xFF8C1D18;
    private static CallUi sInst;

    // maklumat daripada pemberitahuan panggilan pendail (tiba melalui pendengar pemberitahuan)
    private static Boolean dndAllowed;
    private static PendingIntent openIntent;
    private static Icon notifPhoto;
    private static String dialerKey;

    private final AccessibilityService svc;
    private final WindowManager wm;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Map<Call, Drawable> photos = new HashMap<>();
    private final java.util.Set<Call> uriTried = new java.util.HashSet<>();
    private final List<ValueAnimator> loops = new ArrayList<>();
    private FrameLayout win;
    private WindowManager.LayoutParams lp;
    private int mode = M_NONE;
    private Call shown;
    private boolean cardOpen, keypad, hadCalls;
    private String digits = "", endedText = "", lastGate = "";
    private long endedUntil;
    private TextView timerView, subView;
    private View muteTile, spkTile, keyTile;
    private FrameLayout avatarView;
    private int avatarSize;
    private boolean avatarPhoto;
    private int bg, fg, fgDim, accent = GREEN, onAccent = 0xFFFFFFFF;
    private final Runnable tick = this::onTick, cardTimeout = this::collapseCard;

    private CallUi(AccessibilityService s) {
        svc = s;
        wm = s.getSystemService(WindowManager.class);
    }

    public static void attach(AccessibilityService s) { sInst = new CallUi(s); refresh(); }

    public static void detach() {
        CallUi u = sInst;
        sInst = null;
        if (u != null) u.h.post(u::removeWindow);
    }

    /** Senarai panggilan / audio / skrin / app di depan berubah: terbitkan semula paparan. */
    public static void refresh() {
        CallUi u = sInst;
        if (u != null) u.h.post(u::render);
    }

    /** Panggilan berjalan yang dipapar dalam pulau (MediaPill), atau null. */
    static Call islandCall() {
        CallUi u = sInst;
        return u != null && u.mode == M_ISLAND ? u.shown : null;
    }

    /** Teks status panggilan pulau (masa, ditahan, mendail). */
    static String islandStatus() {
        CallUi u = sInst;
        Call c = islandCall();
        return c == null ? "" : u.status(c);
    }

    /** Tekan pulau panggilan: kad kawalan yang sama seperti pil lama. */
    static void openCard() {
        CallUi u = sInst;
        if (u != null) u.h.post(() -> { u.cardOpen = true; u.render(); });
    }

    /** Pil panggilan dipapar dalam pulau (gaya pulau, jenis panggilan hidup, pulau boleh dipapar). */
    private boolean islandWanted() {
        return HeadsUpGate.islandStyle(svc) && HeadsUpGate.islandType(svc, "call") && MediaPill.islandReady();
    }

    /** Ruang menegak yang diduduki (pil pemberitahuan diletak di bawahnya). */
    static int occupied() {
        CallUi u = sInst;
        if (u == null || u.win == null || u.win.getHeight() <= 0) return 0;
        if (u.mode == M_CARD) {   // tetingkap kad penuh skrin: ruang = bahagian bawah kad sahaja
            View c = u.win.getChildCount() > 0 ? u.win.getChildAt(0) : null;
            return c == null ? 0 : Math.max(0, c.getBottom() - u.statusBarH() - u.dp(6)) + u.dp(8);
        }
        return u.win.getHeight() + u.dp(8);
    }

    /** Pemberitahuan panggilan pendail yang sudah dikendalikan di sini (Pill tidak memaparnya). */
    static boolean handles(StatusBarNotification n) {
        CallUi u = sInst;
        return u != null && CallService.get() != null && !CallService.calls().isEmpty()
                && n.getPackageName().equals(u.dialer());
    }

    /** Dipanggil oleh Pill untuk setiap pemberitahuan (benang utama). */
    static void notif(StatusBarNotification n, NotificationListenerService.Ranking r) {
        CallUi u = sInst;
        Notification x = n.getNotification();
        if (u == null || !Notification.CATEGORY_CALL.equals(x.category) || !n.getPackageName().equals(u.dialer())) return;
        dialerKey = n.getKey();
        openIntent = x.fullScreenIntent != null ? x.fullScreenIntent : x.contentIntent;
        Boolean allow = r == null ? null : (r.matchesInterruptionFilter() && !r.isSuspended());
        if (allow != null && !allow.equals(dndAllowed)) Log.i(TAG, "Jangan Ganggu: panggilan " + (allow ? "dibenarkan" : "disekat"));
        dndAllowed = allow;
        Icon ic = null;
        try {
            Person p = x.extras.getParcelable(Notification.EXTRA_CALL_PERSON, Person.class);
            if (p != null) ic = p.getIcon();
        } catch (Exception ignored) { }
        if (ic == null) ic = x.getLargeIcon();
        if (ic != null) notifPhoto = ic;
        u.render();
    }

    static String stateName(int s) {
        switch (s) {
            case Call.STATE_RINGING: return "berdering";
            case Call.STATE_SIMULATED_RINGING: return "berdering (tapisan)";
            case Call.STATE_DIALING: return "mendail";
            case Call.STATE_CONNECTING: return "menyambung";
            case Call.STATE_ACTIVE: return "aktif";
            case Call.STATE_HOLDING: return "ditahan";
            case Call.STATE_DISCONNECTING: return "memutus";
            case Call.STATE_DISCONNECTED: return "terputus";
            default: return "keadaan " + s;
        }
    }

    // ---------------------------------------------------------------- keputusan

    private String dialer() {
        try {
            String d = svc.getSystemService(TelecomManager.class).getDefaultDialerPackage();
            return d == null ? "" : d;
        } catch (Exception e) { return ""; }
    }

    private static boolean ringing(Call c) {
        int s = c.getDetails().getState();
        return s == Call.STATE_RINGING || s == Call.STATE_SIMULATED_RINGING;
    }

    private static boolean live(Call c) {
        int s = c.getDetails().getState();
        return s == Call.STATE_ACTIVE || s == Call.STATE_HOLDING || s == Call.STATE_DIALING
                || s == Call.STATE_CONNECTING || s == Call.STATE_PULLING_CALL;
    }

    /** Sebab tidak dipapar, atau "" jika boleh dipapar. */
    private String gate(boolean ring) {
        if (!HeadsUpGate.pillOwns(svc)) return "gaya bukan pil / Mod PC / pendengar tiada";
        if (!svc.getSystemService(PowerManager.class).isInteractive()) return "skrin mati";
        if (svc.getSystemService(KeyguardManager.class).isKeyguardLocked()) return "skrin kunci (UI pendail)";
        SystemHelperService hs = SystemHelperService.get();
        // berdering: sorok hanya bila skrin panggilan pendail sendiri di depan (app pendail biasa
        // tidak memaparkan panggilan masuk). Selepas itu: sorok bila mana-mana skrin pendail di depan.
        if (hs != null && hs.foreground().equals(dialer())
                && (!ring || hs.foregroundClass().toLowerCase(Locale.ROOT).contains("incall")))
            return "skrin pendail di depan";
        boolean allow = dndAllowed != null ? dndAllowed
                : svc.getSystemService(NotificationManager.class).getCurrentInterruptionFilter() <= NotificationManager.INTERRUPTION_FILTER_ALL;
        if (!allow) return "Jangan Ganggu";
        return "";
    }

    private void render() {
        if (sInst != this) return;
        List<Call> calls = CallService.calls();
        Call ring = null, act = null;
        for (Call c : calls) {
            if (ringing(c)) { if (ring == null) ring = c; }
            else if (live(c) && (act == null || c.getDetails().getState() == Call.STATE_ACTIVE)) act = c;
        }
        if (!calls.isEmpty()) hadCalls = true;
        else if (hadCalls) {
            hadCalls = false;
            dndAllowed = null;
            openIntent = null;
            notifPhoto = null;
            dialerKey = null;
            photos.clear();
            uriTried.clear();
            keypad = false;
            digits = "";
        }
        // panggilan yang dipapar sebagai pil baru tamat: pil merah seketika (hanya jika pernah bersambung)
        if (ring == null && act == null && shown != null && (mode == M_PILL || mode == M_CARD || mode == M_ISLAND)) {
            long ct = shown.getDetails().getConnectTimeMillis();
            if (ct > 0) {
                endedText = svc.getString(R.string.call_ended_fmt, fmt((System.currentTimeMillis() - ct) / 1000));
                endedUntil = System.currentTimeMillis() + ENDED_MS;
                h.postDelayed(this::render, ENDED_MS + 50);
            }
        }
        int want;
        Call target;
        if (ring != null) { want = M_RING; target = ring; cardOpen = false; }
        else if (act != null) { want = cardOpen ? M_CARD : M_PILL; target = act; }
        else if (endedUntil > System.currentTimeMillis()) { want = M_ENDED; target = shown; }
        else { want = M_NONE; target = null; }
        if (want != M_NONE) {
            String g = gate(want == M_RING);
            if (!g.equals(lastGate)) { Log.i(TAG, g.isEmpty() ? "dipapar" : "tidak dipapar: " + g); lastGate = g; }
            if (!g.isEmpty()) want = M_NONE;
        }
        if (want == M_PILL && islandWanted()) want = M_ISLAND;
        apply(want, target);
    }

    // ---------------------------------------------------------------- tetingkap

    private int dp(float v) { return Ui.dp(svc, v); }

    private int cardW() { return Math.min(svc.getResources().getDisplayMetrics().widthPixels - dp(16), dp(380)); }

    private int statusBarH() {
        int id = svc.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? svc.getResources().getDimensionPixelSize(id) : dp(24);
    }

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
                int a = e.getActionMasked();
                if (collapsing) return true;
                if (mode == M_CARD) {
                    // tetingkap kad memenuhi skrin (lutsinar): ketik di luar kad = kecilkan kembali
                    View cv = getChildCount() > 0 ? getChildAt(0) : null;
                    if (a == MotionEvent.ACTION_OUTSIDE || (a == MotionEvent.ACTION_DOWN && cv != null
                            && (e.getX() < cv.getLeft() || e.getX() > cv.getRight()
                            || e.getY() < cv.getTop() || e.getY() > cv.getBottom()))) {
                        collapseCard();
                        return true;
                    }
                }
                if (a == MotionEvent.ACTION_OUTSIDE) return true;
                if (mode == M_CARD && a == MotionEvent.ACTION_DOWN) {
                    h.removeCallbacks(cardTimeout);
                    h.postDelayed(cardTimeout, CARD_MS);
                }
                return super.dispatchTouchEvent(e);
            }
        };
        win.setClipChildren(false);
        lp = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = statusBarH() + dp(6);
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("CusRomCall");
        try { wm.addView(win, lp); } catch (Exception e) { Log.w(TAG, "tetingkap panggilan", e); win = null; return false; }
        return true;
    }

    /** Kad sedang mengecut (sentuhan dilepaskan ke app di bawah). */
    private boolean collapsing;

    /** Kecilkan kad panggilan dengan animasi: kad mengecut ke atas, kemudian pil / pulau dibina semula. */
    private void collapseCard() {
        h.removeCallbacks(cardTimeout);
        if (collapsing) return;
        View v = win != null && mode == M_CARD && win.getChildCount() > 0 ? win.getChildAt(0) : null;
        if (v == null || v.getWidth() == 0) { cardOpen = false; keypad = false; render(); return; }
        collapsing = true;
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
        v.setPivotX(v.getWidth() / 2f);
        v.setPivotY(0);
        v.animate().cancel();
        v.animate().scaleX(0.25f).scaleY(0.12f).alpha(0f).setDuration(280)
                .setInterpolator(new android.view.animation.PathInterpolator(0.3f, 0f, 0.8f, 0.15f))
                .withEndAction(() -> {
                    collapsing = false;
                    cardOpen = false;
                    keypad = false;
                    render();
                }).start();
    }

    /** Kad: tetingkap penuh skrin (ketikan di luar sampai ke sini). Lain-lain: sebesar kandungan. */
    private void place(int m) {
        lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (m == M_CARD) {
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.y = 0;
        } else {
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.y = statusBarH() + dp(6);
        }
        try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
    }

    private void removeWindow() {
        collapsing = false;
        if (win != null && win.getChildCount() > 0) win.getChildAt(0).animate().cancel();
        stopLoops();
        h.removeCallbacks(tick);
        h.removeCallbacks(cardTimeout);
        if (win != null) try { wm.removeViewImmediate(win); } catch (Exception ignored) { }
        win = null;
        boolean wasIsland = mode == M_ISLAND;
        mode = M_NONE;
        shown = null;
        if (wasIsland) MediaPill.refresh();
        timerView = subView = null;
        muteTile = spkTile = keyTile = null;
        avatarView = null;
    }

    private void stopLoops() {
        for (ValueAnimator a : loops) a.cancel();
        loops.clear();
    }

    private void apply(int want, Call target) {
        if (want == M_NONE) { if (win != null || mode == M_ISLAND) removeWindow(); return; }
        if (want == M_ISLAND) {
            // pil panggilan dalam pulau: tiada tetingkap sendiri, pulau membaca keadaan dari sini
            if (mode != M_ISLAND || target != shown) {
                if (win != null) removeWindow();
                if (target != null && dialerKey != null) Pill.removed(dialerKey);
                mode = M_ISLAND;
                shown = target;
                MediaPill.refresh();
            }
            return;
        }
        if (want == mode && target == shown) { update(); return; }
        int from = mode;
        if (from == M_ISLAND) MediaPill.refresh();   // pulau melepaskan panggilan (kad/berdering)
        if (!ensureWindow()) return;
        if (target != null && dialerKey != null) Pill.removed(dialerKey);   // kad segera Pill tidak diperlukan
        Ui.Pal p = Ui.pal(svc);   // ikut tema semasa
        bg = p.primaryC;
        fg = p.onPrimaryC;
        fgDim = Ui.alpha(p.onPrimaryC, 0.75f);
        accent = p.primary;
        onAccent = p.onPrimary;
        stopLoops();
        h.removeCallbacks(cardTimeout);
        if (win.getChildCount() > 0) win.getChildAt(0).animate().cancel();
        collapsing = false;
        win.removeAllViews();
        place(want);
        timerView = subView = null;
        muteTile = spkTile = keyTile = null;
        avatarView = null;
        View v;
        switch (want) {
            case M_RING: v = buildRing(target, p); break;
            case M_CARD: v = buildCard(target, p); h.postDelayed(cardTimeout, CARD_MS); break;
            default: v = buildPill(target, want == M_ENDED); break;
        }
        FrameLayout.LayoutParams vl = v.getLayoutParams() instanceof FrameLayout.LayoutParams
                ? (FrameLayout.LayoutParams) v.getLayoutParams() : new FrameLayout.LayoutParams(-2, -2);
        vl.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
        vl.topMargin = want == M_CARD ? statusBarH() + dp(6) : 0;
        win.setPadding(0, 0, 0, 0);
        win.addView(v, vl);
        mode = want;
        shown = target;
        // animasi peralihan (draf: jatuh dari atas; pil "morph" dari tetingkap)
        v.setPivotY(0);
        if (want == M_PILL && (from == M_RING || from == M_CARD)) {
            v.setPivotX(dp(95));
            v.setScaleX(1.25f);
            v.setScaleY(2.2f);
            v.setAlpha(0.4f);
            // ruang sementara supaya "morph" tidak terpotong oleh tetingkap sebesar pil
            win.setPadding(dp(24), 0, dp(24), dp(48));
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420).setInterpolator(new OvershootInterpolator(0.9f))
                    .withEndAction(() -> { if (win != null && mode == M_PILL) win.setPadding(0, 0, 0, 0); }).start();
        } else if (want == M_ENDED) {
            v.setScaleX(1f);
        } else {
            v.setTranslationY(-dp(40));
            v.setScaleX(0.9f);
            v.setScaleY(0.9f);
            v.setAlpha(0f);
            v.animate().translationY(0).scaleX(1f).scaleY(1f).alpha(1f).setDuration(380)
                    .setInterpolator(new OvershootInterpolator(1.1f)).start();
        }
        h.removeCallbacks(tick);
        if (want == M_PILL || want == M_CARD) h.post(tick);
        if (want == M_RING) Log.i(TAG, "tetingkap berdering");
        else if (want == M_ENDED) Log.i(TAG, "pil tamat " + endedText);
    }

    /** Kemas kini kandungan tanpa membina semula (pemasa, senyap, pembesar suara). */
    private void update() {
        onTickText();
        // foto pendail tiba selepas tetingkap dibina: tukar huruf awal kepada foto
        if (avatarView != null && !avatarPhoto && shown != null && photo(shown) != null)
            fillAvatar(avatarView, shown, Ui.pal(svc), avatarSize);
        if (muteTile != null) setTile(muteTile, CallService.muted);
        if (spkTile != null) setTile(spkTile, CallService.speaker);
        if (keyTile != null) setTile(keyTile, keypad);
    }

    private void onTick() {
        onTickText();
        if (mode == M_PILL || mode == M_CARD) h.postDelayed(tick, 1000);
    }

    private void onTickText() {
        if (timerView == null || shown == null) return;
        String t = status(shown);
        if (mode == M_CARD) {
            if (CallService.muted) t += " · " + svc.getString(R.string.call_muted);
            if (CallService.speaker) t += " · " + svc.getString(R.string.call_on_speaker);
            if (keypad && !digits.isEmpty()) t = digits;
        }
        timerView.setText(t);
    }

    private String status(Call c) {
        int s = c.getDetails().getState();
        if (s == Call.STATE_HOLDING) return svc.getString(R.string.call_on_hold);
        long ct = c.getDetails().getConnectTimeMillis();
        if (s != Call.STATE_ACTIVE || ct <= 0) return svc.getString(R.string.call_dialing);
        return fmt(Math.max(0, (System.currentTimeMillis() - ct) / 1000));
    }

    private static String fmt(long s) {
        long hh = s / 3600, m = (s / 60) % 60, r = s % 60;
        return hh > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", hh, m, r) : String.format(Locale.ROOT, "%d:%02d", m, r);
    }

    // ---------------------------------------------------------------- nama & foto

    private String number(Call c) {
        Call.Details d = c.getDetails();
        if (d.getHandlePresentation() != TelecomManager.PRESENTATION_ALLOWED) return "";
        Uri u = d.getHandle();
        return u == null || u.getSchemeSpecificPart() == null ? "" : u.getSchemeSpecificPart();
    }

    private String name(Call c) {
        Call.Details d = c.getDetails();
        String n = d.getContactDisplayName();
        if (TextUtils.isEmpty(n) && d.getCallerDisplayNamePresentation() == TelecomManager.PRESENTATION_ALLOWED) n = d.getCallerDisplayName();
        if (TextUtils.isEmpty(n)) n = number(c);
        if (TextUtils.isEmpty(n)) {
            n = svc.getString(d.getHandlePresentation() == TelecomManager.PRESENTATION_RESTRICTED
                    ? R.string.call_private : R.string.call_unknown);
        }
        return n;
    }

    /** Foto kenalan (G): URI kenalan Telecom, kemudian ikon pemberitahuan pendail. */
    private Drawable photo(Call c) {
        if (photos.containsKey(c)) return photos.get(c);
        Drawable d = null;
        Uri u = c.getDetails().getContactPhotoUri();
        if (u != null && uriTried.add(c)) {
            try (InputStream in = svc.getContentResolver().openInputStream(u)) {
                Bitmap b = in == null ? null : BitmapFactory.decodeStream(in);
                if (b != null) d = new BitmapDrawable(svc.getResources(), b);
            } catch (Exception e) { Log.w(TAG, "foto kenalan: " + e.getClass().getSimpleName()); }
        }
        if (d == null && notifPhoto != null) {
            try { d = notifPhoto.loadDrawable(svc); } catch (Exception ignored) { }
        }
        if (d != null) photos.put(c, d);   // tiada foto: cuba lagi bila pemberitahuan pendail tiba
        return d;
    }

    private View avatar(Call c, Ui.Pal p, int size) {
        FrameLayout f = new FrameLayout(svc);
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        avatarView = f;
        avatarSize = size;
        fillAvatar(f, c, p, size);
        return f;
    }

    private void fillAvatar(FrameLayout f, Call c, Ui.Pal p, int size) {
        f.removeAllViews();
        f.setBackground(null);
        Drawable d = photo(c);
        avatarPhoto = d != null;
        if (d != null) {
            ImageView iv = new ImageView(svc);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageDrawable(d);
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline o) { o.setOval(0, 0, view.getWidth(), view.getHeight()); }
            });
            iv.setClipToOutline(true);
            f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            String n = name(c);
            int cp = n.codePointAt(0);
            String init = Character.isLetter(cp) ? new String(Character.toChars(Character.toUpperCase(cp))) : "";
            f.setBackground(round(p.primary, dp(size / 2f)));
            if (init.isEmpty()) {
                ImageView iv = Ui.icon(svc, R.drawable.ic_m_person, p.onPrimary, size / 2);
                f.addView(iv, new FrameLayout.LayoutParams(dp(size / 2f), dp(size / 2f), Gravity.CENTER));
            } else {
                TextView t = Ui.text(svc, init, size * 0.4f, p.onPrimary, true);
                t.setGravity(Gravity.CENTER);
                f.addView(t, new FrameLayout.LayoutParams(-1, -1));
            }
        }
    }

    // ---------------------------------------------------------------- binaan

    private View circleBtn(int icon, int color, float rotate, String desc, View.OnClickListener l) {
        FrameLayout b = new FrameLayout(svc);
        b.setBackground(round(color, dp(24)));
        ImageView iv = Ui.icon(svc, icon, 0xFFFFFFFF, 22);
        iv.setRotation(rotate);
        b.addView(iv, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        b.setContentDescription(desc);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp2.leftMargin = dp(10);
        b.setLayoutParams(lp2);
        return b;
    }

    /** Tetingkap berdering: foto, nama, "Panggilan masuk · nombor", Tolak & Jawab. */
    private View buildRing(Call c, Ui.Pal p) {
        LinearLayout box = new LinearLayout(svc);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(16), dp(16), dp(16), dp(16));
        box.setBackground(round(bg, dp(28)));
        box.setElevation(dp(8));
        box.setMinimumWidth(cardW());
        box.setLayoutParams(new FrameLayout.LayoutParams(cardW(), -2));
        box.addView(avatar(c, p, 48));
        LinearLayout tt = new LinearLayout(svc);
        tt.setOrientation(LinearLayout.VERTICAL);
        tt.setPadding(dp(12), 0, dp(4), 0);
        String nm = name(c), num = number(c);
        TextView t1 = Ui.text(svc, nm, 16, fg, true);
        t1.setSingleLine(true);
        t1.setEllipsize(TextUtils.TruncateAt.END);
        tt.addView(t1);
        String sub = svc.getString(R.string.call_incoming) + (!num.isEmpty() && !num.equals(nm) ? " · " + num : "");
        TextView t2 = Ui.text(svc, sub, 13, fgDim, false);
        t2.setSingleLine(true);
        t2.setEllipsize(TextUtils.TruncateAt.END);
        tt.addView(t2);
        box.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(circleBtn(R.drawable.ic_m_call_off, RED, 0, svc.getString(R.string.pcs_decline), v -> {
            Log.i(TAG, "ditolak");
            c.reject(false, null);
        }));
        View ans = circleBtn(R.drawable.ic_m_call, GREEN, 0, svc.getString(R.string.pcs_answer), v -> {
            Log.i(TAG, "dijawab");
            c.answer(VideoProfile.STATE_AUDIO_ONLY);
        });
        box.addView(ans);
        // ikon jawab bergoyang
        View icon = ((FrameLayout) ans).getChildAt(0);
        ValueAnimator wig = ValueAnimator.ofFloat(0f, 1f);
        wig.setDuration(1200);
        wig.setRepeatCount(ValueAnimator.INFINITE);
        wig.setInterpolator(new LinearInterpolator());
        wig.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            float r = f < 0.1f ? -140 * f : f < 0.2f ? -14 + 280 * (f - 0.1f) : f < 0.3f ? 14 - 140 * (f - 0.2f) : 0;
            icon.setRotation(r);
        });
        wig.start();
        loops.add(wig);
        // sentuh tetingkap: buka skrin panggilan penuh pendail
        box.setOnClickListener(v -> {
            if (openIntent == null) return;
            my.cusrom.assistant.pc.shell.NotifPanel.send(svc, openIntent);
        });
        return box;
    }

    /** Pil: ikon telefon (hijau; merah bila tamat), pemasa, gelombang suara bergerak. */
    private View buildPill(Call c, boolean ended) {
        LinearLayout pill = new LinearLayout(svc);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(4), dp(4), dp(14), dp(4));
        pill.setBackground(round(ended ? RED_DARK : bg, dp(20)));
        pill.setElevation(dp(6));
        pill.setLayoutParams(new FrameLayout.LayoutParams(dp(190), dp(40)));
        FrameLayout ic = new FrameLayout(svc);
        ic.setBackground(round(ended ? RED : accent, dp(16)));
        ic.addView(Ui.icon(svc, R.drawable.ic_m_call, ended ? 0xFFFFFFFF : onAccent, 16), new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        pill.addView(ic, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView t = Ui.text(svc, ended ? endedText : (c != null ? status(c) : ""), 14, ended ? 0xFFFFFFFF : fg, true);
        t.setFontFeatureSettings("tnum");
        t.setSingleLine(true);
        t.setPadding(dp(8), 0, 0, 0);
        pill.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (!ended) {
            timerView = t;
            LinearLayout waves = new LinearLayout(svc);
            waves.setGravity(Gravity.CENTER_VERTICAL);
            for (int i = 0; i < 4; i++) {
                View w = new View(svc);
                w.setBackground(round(fg, dp(2)));
                LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(dp(3), dp(16));
                wl.leftMargin = dp(2);
                waves.addView(w, wl);
                ObjectAnimator a = ObjectAnimator.ofFloat(w, View.SCALE_Y, 5f / 16f, 1f);
                a.setDuration(450);
                a.setRepeatCount(ValueAnimator.INFINITE);
                a.setRepeatMode(ValueAnimator.REVERSE);
                a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
                a.setStartDelay(i * 150L);
                w.setScaleY(5f / 16f);
                a.start();
                loops.add(a);
            }
            pill.addView(waves, new LinearLayout.LayoutParams(-2, dp(18)));
            pill.setContentDescription(svc.getString(R.string.call_controls));
            pill.setOnClickListener(v -> { cardOpen = true; render(); });   // E: kawalan dalam kad
        }
        return pill;
    }

    /** Kad kawalan: foto, nama, pemasa, anak panah kecilkan, 4 jubin + papan kekunci DTMF. */
    private View buildCard(Call c, Ui.Pal p) {
        LinearLayout box = new LinearLayout(svc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(16), dp(16), dp(16));
        box.setBackground(round(bg, dp(28)));
        box.setElevation(dp(8));
        box.setLayoutParams(new FrameLayout.LayoutParams(cardW(), -2));
        LinearLayout head = new LinearLayout(svc);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(avatar(c, p, 44));
        LinearLayout tt = new LinearLayout(svc);
        tt.setOrientation(LinearLayout.VERTICAL);
        tt.setPadding(dp(12), 0, dp(8), 0);
        TextView t1 = Ui.text(svc, name(c), 16, fg, true);
        t1.setSingleLine(true);
        t1.setEllipsize(TextUtils.TruncateAt.END);
        tt.addView(t1);
        TextView t2 = Ui.text(svc, status(c), 13, fgDim, false);
        t2.setFontFeatureSettings("tnum");
        t2.setSingleLine(true);
        t2.setEllipsize(TextUtils.TruncateAt.START);
        tt.addView(t2);
        timerView = t2;
        head.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));
        FrameLayout up = new FrameLayout(svc);
        up.setBackground(round(Ui.alpha(fg, 0.14f), dp(22)));
        up.addView(Ui.icon(svc, R.drawable.ic_m_expand_less, fg, 18), new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        up.setContentDescription(svc.getString(R.string.call_shrink));
        up.setOnClickListener(v -> collapseCard());
        head.addView(up, new LinearLayout.LayoutParams(dp(44), dp(44)));
        box.addView(head);

        LinearLayout tiles = new LinearLayout(svc);
        tiles.setPadding(0, dp(14), 0, 0);
        muteTile = tile(tiles, R.drawable.ic_m_mic_off, R.string.call_mute, v -> CallService.toggleMute());
        spkTile = tile(tiles, R.drawable.ic_m_volume, R.string.call_speaker, v -> CallService.toggleSpeaker());
        keyTile = tile(tiles, R.drawable.ic_m_dialpad, R.string.call_keypad, v -> {
            keypad = !keypad;
            Call cur = shown;
            shown = null;   // bina semula kad dengan/tanpa papan kekunci
            mode = M_NONE;
            apply(M_CARD, cur);
        });
        View end = tile(tiles, R.drawable.ic_m_call_off, R.string.call_end, v -> {
            Log.i(TAG, "ditamatkan");
            c.disconnect();
        });
        end.setBackground(round(RED, dp(20)));
        ((ImageView) ((LinearLayout) end).getChildAt(0)).setImageTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        ((TextView) ((LinearLayout) end).getChildAt(1)).setTextColor(0xFFFFFFFF);
        box.addView(tiles);
        update();
        if (keypad) box.addView(dialpad(c));
        return box;
    }

    private View tile(LinearLayout row, int icon, int label, View.OnClickListener l) {
        LinearLayout t = new LinearLayout(svc);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(Ui.alpha(fg, 0.14f), dp(20)));
        ImageView iv = Ui.icon(svc, icon, fg, 20);
        t.addView(iv);
        TextView tx = Ui.text(svc, svc.getString(label), 12, fg, false);
        tx.setMaxLines(1);   // bukan setSingleLine: auto-saiz perlu lebar terhad
        tx.setEllipsize(TextUtils.TruncateAt.END);
        tx.setGravity(Gravity.CENTER);
        tx.setPadding(dp(4), dp(4), dp(4), 0);
        // muat & di tengah jubin (lalai LinearLayout menegak = lebar penuh, teks rapat kiri)
        tx.setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        t.addView(tx, new LinearLayout.LayoutParams(-1, -2));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(64), 1);
        if (row.getChildCount() > 0) p.leftMargin = dp(8);
        row.addView(t, p);
        return t;
    }

    /** Jubin aktif: latar terang, kandungan gelap (draf). */
    private void setTile(View t, boolean on) {
        LinearLayout l = (LinearLayout) t;
        int b = on ? fg : Ui.alpha(fg, 0.14f), c = on ? bg : fg;
        l.setBackground(round(b, dp(20)));
        ((ImageView) l.getChildAt(0)).setImageTintList(android.content.res.ColorStateList.valueOf(c));
        ((TextView) l.getChildAt(1)).setTextColor(c);
        l.setSelected(on);
    }

    private View dialpad(Call c) {
        GridLayout g = new GridLayout(svc);
        g.setColumnCount(3);
        g.setPadding(0, dp(10), 0, 0);
        String keys = "123456789*0#";
        for (int i = 0; i < keys.length(); i++) {
            char k = keys.charAt(i);
            TextView b = Ui.text(svc, String.valueOf(k), 20, fg, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(round(Ui.alpha(fg, 0.08f), dp(16)));
            b.setOnTouchListener((v, e) -> {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    c.playDtmfTone(k);
                    digits = (digits + k);
                    if (digits.length() > 24) digits = digits.substring(digits.length() - 24);
                    v.setPressed(true);
                    onTickText();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    c.stopDtmfTone();
                    v.setPressed(false);
                }
                return true;
            });
            GridLayout.LayoutParams p = new GridLayout.LayoutParams(GridLayout.spec(i / 3, 1f), GridLayout.spec(i % 3, 1f));
            p.width = 0;
            p.height = dp(48);
            p.setMargins(dp(4), dp(4), dp(4), dp(4));
            g.addView(b, p);
        }
        return g;
    }
}
