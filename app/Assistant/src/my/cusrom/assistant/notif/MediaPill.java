package my.cusrom.assistant.notif;

import android.accessibilityservice.AccessibilityService;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.PixelFormat;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.SystemHelperService;
import my.cusrom.assistant.pc.shell.NotifListener;
import my.cusrom.assistant.ui.Ui;

/**
 * Pil media di bar status (gaya A): bila app lain sedang memainkan media di latar, pil kecil muncul
 * di kiri atas selepas jam (seni album bulat berputar + palang bunyi). Tekan: tetingkap kecil di atas
 * (seni album, tajuk, artis, app, bar kedudukan, sebelum/main/seterusnya). Tekan di luar: tutup.
 * Dijeda: palang berhenti, pil kekal 10 s kemudian hilang. Sumber: sesi media aktif (pendengar
 * pemberitahuan CusRom perlu akses, sama seperti pemain media Pusat Kawalan).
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
    private boolean cardOpen, barsVisible = true, dragging;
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

    private MediaPill(AccessibilityService s) {
        svc = s;
        wm = s.getSystemService(WindowManager.class);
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
        if (p != null) p.h.post(p::render);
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

    private String gate(MediaController c) {
        if (!svc.getSystemService(PowerManager.class).isInteractive()) return "skrin mati";
        if (svc.getSystemService(KeyguardManager.class).isKeyguardLocked()) return "skrin kunci";
        try { if (my.cusrom.assistant.cc.Cc.isOpen()) return "Pusat Kawalan dibuka"; } catch (Throwable ignored) { }
        if (c.getPackageName().equals(topPkg())) {
            // gerak isyarat ke skrin utama tidak selalu hantar acara tetingkap: semak semula sendiri
            h.removeCallbacks(recheck);
            h.postDelayed(recheck, 1500);
            return "app media di depan";
        }
        if (svc.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                && !cardOpen) return "landskap";
        return "";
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
        int want = M_NONE;
        if (c != null) {
            String g = gate(c);
            if (!g.equals(lastGate)) { Log.i(TAG, g.isEmpty() ? "dipapar: " + c.getPackageName() : "tidak dipapar: " + g); lastGate = g; }
            want = g.isEmpty() ? (cardOpen ? M_CARD : M_PILL) : M_NONE;
        }
        if (want == M_NONE) cardOpen = false;
        cur = c;
        apply(want, c);
    }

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

    /**
     * Kedudukan x pil: selepas jam bar status (jam di kiri, lalai Lineage). Lebar jam dianggar
     * daripada teks masa semasa dengan saiz fon jam SystemUI. Jam di tengah/kanan: rapat ke kiri.
     */
    private int pillX() {
        int start = sysuiDimen("status_bar_padding_start", dp(8));
        int clockPos;
        try { clockPos = Settings.System.getInt(svc.getContentResolver(), "status_bar_clock", 2); }
        catch (Exception e) { clockPos = 2; }
        if (clockPos != 2) return start;
        TextPaint tp = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        tp.setTextSize(sysuiDimen("status_bar_clock_size", (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 14, svc.getResources().getDisplayMetrics())));
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        String t = DateFormat.getTimeFormat(svc).format(new java.util.Date());
        if (!DateFormat.is24HourFormat(svc)) t = t.replaceAll("(?i)\\s?[ap]\\.?m\\.?", "");   // jam status bar tanpa AM/PM
        return start + (int) Math.ceil(tp.measureText(t)) + dp(6);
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
        win.setOnApplyWindowInsetsListener((v, in) -> {
            boolean vis = in.isVisible(WindowInsets.Type.statusBars());
            if (vis != barsVisible) {
                barsVisible = vis;
                Log.i(TAG, vis ? "bar status kelihatan" : "bar status tersorok");
                if (mode == M_PILL) v.setVisibility(vis ? View.VISIBLE : View.INVISIBLE);
            }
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
            lp.x = pillX();
            lp.y = Math.max(0, (statusBarH() - dp(22)) / 2);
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

    private void apply(int want, MediaController c) {
        if (want == M_NONE) { if (win != null) removeWindow(); return; }
        String k = key(c) + (want == M_CARD ? "|c" : "|p");
        if (want == mode && k.equals(shownKey)) {
            onTickText();
            if (mode == M_PILL) {
                int x = pillX();   // jam bertukar lebar (9:59 -> 10:00): pil ikut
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
        View v = want == M_CARD ? buildCard(c, p) : buildPill(c, p);
        win.addView(v);
        if (want == M_PILL) win.setVisibility(barsVisible ? View.VISIBLE : View.INVISIBLE);
        else win.setVisibility(View.VISIBLE);
        mode = want;
        shownKey = k;
        if (want == M_CARD && from != M_CARD) {
            // pil mengembang menjadi tetingkap (gaya pulau)
            v.setPivotX(dp(40));
            v.setPivotY(0);
            v.setScaleX(0.25f);
            v.setScaleY(0.12f);
            v.setAlpha(0f);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420)
                    .setInterpolator(new OvershootInterpolator(0.8f)).start();
            h.postDelayed(cardTimeout, CARD_MS);
        } else if (want == M_PILL && from == M_NONE) {
            v.setPivotX(0);
            v.setScaleX(0.4f);
            v.setScaleY(0.4f);
            v.setAlpha(0f);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420).setInterpolator(EASE).start();
        } else if (want == M_PILL && from == M_CARD) {
            v.setPivotX(0);
            v.setScaleX(1.6f);
            v.setScaleY(1.6f);
            v.setAlpha(0f);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300).setInterpolator(EASE).start();
        }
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

    /** Pil gaya A: seni album bulat berputar + 4 palang bunyi. */
    private View buildPill(MediaController c, Ui.Pal p) {
        boolean play = playing(c);
        LinearLayout pill = new LinearLayout(svc);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(3), 0, dp(9), 0);
        pill.setBackground(round(p.primary, dp(11)));
        pill.setLayoutParams(new FrameLayout.LayoutParams(-2, dp(22)));
        View a = artView(c, p, 16, true);
        pill.addView(a);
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
        bars.setPadding(dp(5), 0, 0, 0);
        for (int i = 0; i < 4; i++) {
            View w = new View(svc);
            w.setBackground(round(p.onPrimary, dp(1.5f)));
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(dp(3), dp(11));
            if (i > 0) wl.leftMargin = dp(2);
            bars.addView(w, wl);
            w.setScaleY(0.27f);
            if (!play) continue;   // dijeda: palang rata
            ObjectAnimator an = ObjectAnimator.ofFloat(w, View.SCALE_Y, 0.27f, 1f);
            an.setDuration(450);
            an.setRepeatCount(ValueAnimator.INFINITE);
            an.setRepeatMode(ValueAnimator.REVERSE);
            an.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
            an.setStartDelay(new int[]{0, 300, 150, 450}[i]);
            an.start();
            loops.add(an);
        }
        pill.addView(bars, new LinearLayout.LayoutParams(-2, dp(12)));
        pill.setContentDescription(svc.getString(R.string.media_pill_desc, appLabel(c)));
        pill.setOnClickListener(v -> { cardOpen = true; render(); });
        return pill;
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
