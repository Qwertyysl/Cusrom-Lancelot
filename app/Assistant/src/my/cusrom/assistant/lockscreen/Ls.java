package my.cusrom.assistant.lockscreen;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.pc.shell.NotifListener;
import my.cusrom.assistant.ui.Ui;

/**
 * Skrin kunci CusRom (gaya iOS): jam besar ikut tema, pemberitahuan tersorok kandungannya,
 * lampu suluh & kamera, buka kunci dari pemegang bawah.
 *
 * Tetingkap TYPE_ACCESSIBILITY_OVERLAY (lapisan 31) di atas skrin kunci sistem (lapisan 17).
 * Skrin kunci sistem kekal di bawah dan menjadi sandaran: setiap ralat, aktiviti di atas
 * skrin kunci (panggilan, penggera, kamera), menu kuasa atau permintaan buka kunci membuang
 * tetingkap ini, jadi pengguna tidak pernah terkunci di luar. PIN / cap jari / wajah tetap
 * diurus sistem. Kegagalan berulang mematikan ciri ini sendiri.
 */
public final class Ls {
    static final String TAG = "CusRomLs";
    /** Settings.Global: 1 = skrin kunci CusRom (lalai), 0 = skrin kunci Android. */
    public static final String KEY = "cusrom_lockscreen";
    private static final String PREF_FAIL = "ls_fail", PREF_SIZE = "ls_clock_size",
            PREF_HIDDEN = "ls_notif_hidden", PREF_PRIV_SAVED = "ls_priv_saved";
    private static final String PRIV = "lock_screen_allow_private_notifications";
    private static final int MAX_FAIL = 3;
    private static final int RED = 0xFFE5484D;

    private static Ls sInst;

    private final AccessibilityService svc;
    private final Context ctx;
    private final WindowManager wm;
    private final KeyguardManager km;
    private final Handler h = new Handler(Looper.getMainLooper());
    private Root root;
    private boolean screenOn = true, occluded, unlocking, powerMenu;
    private Runnable afterUnlock;
    private long afterUnlockAt;
    private Bitmap wall;
    private boolean wallLoading;

    // pandangan
    private LinearLayout notifBox;
    private TextView chip, battery;
    private TextClock clock;
    private ImageView torchBtn, bgView;
    private int fg, dim, card, cardFg, accent;

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_CLOSE_SYSTEM_DIALOGS.equals(a)) {
                // menu kuasa (tekan lama butang kuasa) berada di bawah lapisan kita: beri laluan
                if ("globalactions".equals(i.getStringExtra("reason"))) {
                    powerMenu = true;
                    remove("menu kuasa");
                }
            } else if (Intent.ACTION_BATTERY_CHANGED.equals(a)) {
                paintBattery(i);
            } else if (Intent.ACTION_WALLPAPER_CHANGED.equals(a)) {
                wall = null;
                loadWall();
            }
        }
    };

    private Ls(AccessibilityService s) {
        svc = s;
        ctx = s;
        wm = s.getSystemService(WindowManager.class);
        km = s.getSystemService(KeyguardManager.class);
    }

    // ------------------------------------------------------------------ kitaran hayat (servis pembantu)

    public static void attach(AccessibilityService s) {
        detach();
        Ls l = new Ls(s);
        sInst = l;
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
            f.addAction(Intent.ACTION_WALLPAPER_CHANGED);
            s.registerReceiver(l.rx, f, Context.RECEIVER_EXPORTED);
        } catch (Exception e) { Log.w(TAG, "penerima", e); }
        syncPrivacy(s);
        l.loadWall();
        PowerManager pm = s.getSystemService(PowerManager.class);
        l.screenOn = pm == null || pm.isInteractive();
        l.h.post(l::maybeShow);
    }

    public static void detach() {
        Ls l = sInst;
        sInst = null;
        if (l == null) return;
        try { l.ctx.unregisterReceiver(l.rx); } catch (Exception ignored) { }
        l.remove("detach");
    }

    public static boolean enabled(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), KEY, 1) == 1;
    }

    /** Dari halaman tetapan. Mengaktifkan semula juga menetapkan semula kiraan kegagalan. */
    public static void setEnabled(Context c, boolean on) {
        Settings.Global.putInt(c.getContentResolver(), KEY, on ? 1 : 0);
        if (on) Features.prefs(c).edit().putInt(PREF_FAIL, 0).apply();
        syncPrivacy(c);
        Features.sync(c);
        if (on) NotifListener.ensureAccess(c);
        Ls l = sInst;
        if (l != null) l.h.post(on ? l::maybeShow : () -> l.remove("dimatikan"));
    }

    /**
     * Kandungan pemberitahuan di skrin kunci sistem (sandaran) juga disorok selagi ciri ini
     * hidup; nilai asal dipulihkan bila dimatikan.
     */
    private static void syncPrivacy(Context c) {
        try {
            ContentResolver cr = c.getContentResolver();
            SharedPreferences p = Features.prefs(c);
            if (enabled(c)) {
                if (!p.contains(PREF_PRIV_SAVED)) {
                    p.edit().putInt(PREF_PRIV_SAVED, Settings.Secure.getInt(cr, PRIV, 1)).apply();
                }
                Settings.Secure.putInt(cr, PRIV, 0);
            } else if (p.contains(PREF_PRIV_SAVED)) {
                Settings.Secure.putInt(cr, PRIV, p.getInt(PREF_PRIV_SAVED, 1));
                p.edit().remove(PREF_PRIV_SAVED).apply();
            }
        } catch (Exception e) { Log.w(TAG, "privasi pemberitahuan", e); }
    }

    public static void screen(boolean on) {
        Ls l = sInst;
        if (l == null) return;
        l.screenOn = on;
        if (!on) {
            l.remove("skrin mati");
            l.occluded = false;
            l.unlocking = false;
            l.powerMenu = false;
        } else {
            l.maybeShow();
        }
    }

    public static void userPresent() {
        Ls l = sInst;
        if (l == null) return;
        l.remove("dibuka");
        Features.prefs(l.ctx).edit().putInt(PREF_FAIL, 0).apply();
        l.unlocking = false;
        l.occluded = false;
        Runnable r = l.afterUnlock;
        l.afterUnlock = null;
        if (r != null && SystemClock.uptimeMillis() - l.afterUnlockAt < 60_000) {
            l.h.postDelayed(() -> { try { r.run(); } catch (Throwable t) { Log.w(TAG, "selepas buka", t); } }, 250);
        }
    }

    /**
     * Peristiwa tetingkap (servis pembantu, sebelum tapisan): aktiviti app di atas skrin kunci
     * (panggilan masuk, penggera, kamera selamat) menutup lapisan; kembali ke SystemUI = papar semula.
     */
    public static void window(String pkg, String cls) {
        Ls l = sInst;
        if (l == null || pkg == null) return;
        if (pkg.equals(l.ctx.getPackageName())) return;
        if ("com.android.systemui".equals(pkg)) {
            if (cls != null && cls.contains("GlobalActions")) { l.powerMenu = true; l.remove("menu kuasa"); return; }
            if (l.occluded) { l.occluded = false; l.h.postDelayed(l::maybeShow, 150); }
            return;
        }
        if (pkg.equals(l.home()) || (cls != null && cls.contains("InputMethod"))) return;
        if (l.root != null) {
            l.occluded = true;
            l.remove("aktiviti di atas skrin kunci: " + pkg);
        } else if (l.locked()) {
            l.occluded = true;
        }
    }

    public static void notifChanged() {
        Ls l = sInst;
        if (l != null) l.h.post(l::fill);
    }

    /** Sedang dipapar (Pusat Kawalan boleh dibuka di atasnya dengan jubin terhad). */
    public static boolean showing() {
        Ls l = sInst;
        return l != null && l.root != null;
    }

    /** Buka kunci (PIN / cap jari sistem), kemudian jalankan tindakan (pilihan). */
    public static void unlockThen(Runnable after) {
        Ls l = sInst;
        if (l != null) l.h.post(() -> l.unlock(after));
    }

    private String homePkg;

    /** Pelancar lalai (peristiwanya semasa terkunci bukan aktiviti di atas skrin kunci). */
    private String home() {
        if (homePkg == null) {
            try {
                android.content.pm.ResolveInfo r = ctx.getPackageManager().resolveActivity(
                        new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
                homePkg = r != null && r.activityInfo != null ? r.activityInfo.packageName : "";
            } catch (Exception e) { homePkg = ""; }
        }
        return homePkg;
    }

    // ------------------------------------------------------------------ papar / buang

    private boolean locked() {
        try { return km != null && km.isKeyguardLocked(); } catch (Throwable t) { return false; }
    }

    /** Telefon berdering / panggilan berjalan: skrin panggilan sistem mesti kelihatan. */
    private boolean inCall() {
        try {
            int m = ctx.getSystemService(android.media.AudioManager.class).getMode();
            return m == android.media.AudioManager.MODE_RINGTONE || m == android.media.AudioManager.MODE_IN_CALL
                    || m == android.media.AudioManager.MODE_IN_COMMUNICATION;
        } catch (Throwable t) { return false; }
    }

    private void maybeShow() {
        if (root != null || !screenOn) return;
        if (occluded || unlocking || powerMenu) {
            Log.i(TAG, "tidak dipapar: occluded=" + occluded + " unlocking=" + unlocking + " powerMenu=" + powerMenu);
            return;
        }
        if (!enabled(ctx) || !locked()) return;
        if (inCall()) { Log.i(TAG, "tidak dipapar: panggilan"); return; }
        SharedPreferences p = Features.prefs(ctx);
        int fails = p.getInt(PREF_FAIL, 0);
        if (fails >= MAX_FAIL) { Log.w(TAG, "tidak dipapar: gagal " + fails + " kali"); return; }
        // dikira sebelum papar (commit segera): proses yang ranap ketika dipapar tetap dikira,
        // dan hanya dikosongkan bila lapisan bertahan beberapa saat atau pengguna buka kunci
        p.edit().putInt(PREF_FAIL, fails + 1).commit();
        h.removeCallbacks(survived);
        h.postDelayed(survived, 5000);
        try {
            show();
        } catch (Throwable t) {
            fail("papar", t);
        }
    }

    /** Lapisan bertahan: kosongkan kiraan gagal. */
    private final Runnable survived = new Runnable() {
        @Override public void run() {
            if (root != null) Features.prefs(ctx).edit().putInt(PREF_FAIL, 0).apply();
        }
    };

    private void fail(String where, Throwable t) {
        Log.e(TAG, "ralat " + where + ": lapisan dibuang, skrin kunci sistem kekal", t);
        h.removeCallbacks(survived);
        remove("ralat");
        SharedPreferences p = Features.prefs(ctx);
        int n = Math.max(p.getInt(PREF_FAIL, 0), 1) + 1;
        p.edit().putInt(PREF_FAIL, n).commit();
        if (n >= MAX_FAIL) {
            Log.e(TAG, "gagal " + n + " kali: skrin kunci CusRom dimatikan");
            try { Settings.Global.putInt(ctx.getContentResolver(), KEY, 0); } catch (Exception ignored) { }
            syncPrivacy(ctx);
        }
    }

    private void remove(String why) {
        h.removeCallbacks(watch);
        Root r = root;
        root = null;
        notifBox = null;
        chip = null;
        clock = null;
        battery = null;
        torchBtn = null;
        bgView = null;
        if (r == null) return;
        // dibuang dengan teratur (bukan ralat): paparan tadi tidak dikira sebagai kegagalan
        if (!"ralat".equals(why)) {
            h.removeCallbacks(survived);
            Features.prefs(ctx).edit().putInt(PREF_FAIL, 0).apply();
        }
        try { my.cusrom.assistant.cc.Cc.closeLocked(); } catch (Throwable ignored) { }
        try { ctx.unregisterReceiver(batRx); } catch (Exception ignored) { }
        try { wm.removeViewImmediate(r); } catch (Exception ignored) { }
        Log.i(TAG, "lapisan dibuang: " + why);
    }

    /** Skrin kunci sistem hilang (wajah / trust / cap jari): buang lapisan segera. */
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            if (root == null) return;
            if (!locked()) { remove("tidak berkunci"); return; }
            if (inCall()) { occluded = true; remove("panggilan"); return; }
            h.postDelayed(this, 1000);
        }
    };

    private final BroadcastReceiver batRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { paintBattery(i); }
    };

    private void show() {
        Ui.Pal p = Ui.pal(ctx);
        accent = ctx.getColor(p.dark ? android.R.color.system_accent1_100 : android.R.color.system_accent1_50);
        fg = 0xFFFFFFFF;
        dim = 0xCCFFFFFF;
        card = (p.surface & 0x00FFFFFF) | 0xD9000000;
        cardFg = p.onSurface;

        root = new Root(ctx);
        root.setBackgroundColor(0xFF000000);
        ImageView bg = new ImageView(ctx);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgView = bg;
        if (wall != null) bg.setImageBitmap(wall);
        else bg.setImageDrawable(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{p.primaryC, p.bg, p.tertiaryC}));
        root.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        View shade = new View(ctx);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x66000000, 0x1A000000, 0x1A000000, 0x8C000000}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        int sb = statusBarH(), nav = navBarH();
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(16), sb, dp(16), 0);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        // bar status ringkas: kunci + bateri
        LinearLayout top = new LinearLayout(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(8), dp(4), dp(8), 0);
        ImageView lockIc = icon(R.drawable.ic_m_lock, fg, dp(16));
        top.addView(lockIc, new LinearLayout.LayoutParams(dp(16), dp(16)));
        View sp = new View(ctx);
        top.addView(sp, new LinearLayout.LayoutParams(0, 1, 1));
        battery = text("", 13, fg, true);
        top.addView(battery);
        col.addView(top, new LinearLayout.LayoutParams(-1, -2));

        // tarikh + jam (tekan lama jam: tukar saiz)
        TextClock date = new TextClock(ctx);
        String pat = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM");
        date.setFormat12Hour(pat);
        date.setFormat24Hour(pat);
        date.setTextSize(18);
        date.setTextColor(fg);
        date.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        date.setShadowLayer(dp(6), 0, dp(1), 0x40000000);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-2, -2);
        dl.topMargin = dp(28);
        col.addView(date, dl);
        clock = new TextClock(ctx);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("H:mm");
        clock.setTextColor(accent);
        clock.setIncludeFontPadding(false);
        clock.setShadowLayer(dp(10), 0, dp(2), 0x4D000000);
        clock.setLongClickable(true);
        clock.setOnLongClickListener(v -> {
            int s = (Features.prefs(ctx).getInt(PREF_SIZE, 0) + 1) % 3;
            Features.prefs(ctx).edit().putInt(PREF_SIZE, s).apply();
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            sizeClock();
            return true;
        });
        sizeClock();
        col.addView(clock, new LinearLayout.LayoutParams(-2, -2));

        // pemberitahuan (kandungan disorok sehingga buka kunci)
        View gap = new View(ctx);
        col.addView(gap, new LinearLayout.LayoutParams(1, 0, 1));
        chip = text("", 13, fg, true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(16), 0, dp(16), 0);
        GradientDrawable cg = new GradientDrawable();
        cg.setColor(0x4D000000);
        cg.setCornerRadius(dp(18));
        chip.setBackground(cg);
        chip.setClickable(true);
        chip.setOnClickListener(v -> setHidden(false));
        col.addView(chip, new LinearLayout.LayoutParams(-2, dp(36)));
        notifBox = new LinearLayout(ctx);
        notifBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(Math.min(dp(440), ctx.getResources().getDisplayMetrics().widthPixels - dp(32)), -2);
        col.addView(notifBox, nl);
        View bottomSpace = new View(ctx);
        col.addView(bottomSpace, new LinearLayout.LayoutParams(1, nav + dp(120)));

        // lampu suluh, kamera, pemegang buka kunci
        FrameLayout bar = new FrameLayout(ctx);
        bar.setPadding(dp(36), 0, dp(36), nav + dp(28));
        torchBtn = roundBtn(R.drawable.ic_m_flashlight, R.string.cc_t_torch, this::torch);
        bar.addView(torchBtn, new FrameLayout.LayoutParams(dp(54), dp(54), Gravity.START | Gravity.BOTTOM));
        bar.addView(roundBtn(R.drawable.ic_m_camera, R.string.cc_t_camera, this::camera),
                new FrameLayout.LayoutParams(dp(54), dp(54), Gravity.END | Gravity.BOTTOM));
        LinearLayout handle = new LinearLayout(ctx);
        handle.setOrientation(LinearLayout.VERTICAL);
        handle.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView hint = text(ctx.getString(R.string.ls_swipe_unlock), 13, dim, false);
        handle.addView(hint);
        View grip = new View(ctx);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fg);
        gd.setCornerRadius(dp(3));
        grip.setBackground(gd);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(dp(130), dp(5));
        gl.topMargin = dp(10);
        handle.addView(grip, gl);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        hl.bottomMargin = dp(4);
        bar.addView(handle, hl);
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.handle = handle;

        fill();
        paintTorch();

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.OPAQUE);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setFitInsetsTypes(0);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setTitle("CusRomLockscreen");
        wm.addView(root, lp);
        Intent b = ctx.registerReceiver(batRx, new IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_EXPORTED);
        if (b != null) paintBattery(b);
        h.postDelayed(watch, 1000);
        Log.i(TAG, "dipapar");
    }

    private void sizeClock() {
        if (clock == null) return;
        int s = Features.prefs(ctx).getInt(PREF_SIZE, 0);
        clock.setTextSize(s == 0 ? 112 : s == 1 ? 88 : 64);
        clock.setTypeface(Typeface.create(Typeface.DEFAULT, s == 0 ? 700 : 600, false));
        clock.setLetterSpacing(s == 0 ? -0.03f : 0f);
    }

    private void paintBattery(Intent i) {
        if (battery == null || i == null) return;
        int lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        boolean chg = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        if (lvl < 0) return;
        int pc = Math.round(lvl * 100f / Math.max(1, sc));
        battery.setText(pc + "%");
        Drawable d = chg ? ctx.getDrawable(R.drawable.ic_m_bolt) : null;
        if (d != null) { d.setTint(fg); d.setBounds(0, 0, dp(14), dp(14)); }
        battery.setCompoundDrawables(d, null, null, null);
        battery.setCompoundDrawablePadding(dp(3));
    }

    // ------------------------------------------------------------------ pemberitahuan

    private static final class Group {
        String pkg;
        int count;
        long when;
        List<StatusBarNotification> items = new ArrayList<>();
    }

    private boolean hidden() { return Features.prefs(ctx).getBoolean(PREF_HIDDEN, false); }

    private void setHidden(boolean v) {
        Features.prefs(ctx).edit().putBoolean(PREF_HIDDEN, v).apply();
        fill();
    }

    /** Pemberitahuan yang boleh dipapar di skrin kunci, dikumpul ikut app (terkini dahulu). */
    private List<Group> groups() {
        List<Group> out = new ArrayList<>();
        if (Settings.Secure.getInt(ctx.getContentResolver(), "lock_screen_show_notifications", 1) == 0) return out;
        StatusBarNotification[] all = NotifListener.active();
        if (all == null) return out;
        NotificationListenerService.RankingMap rm = NotifListener.ranking();
        NotificationListenerService.Ranking rk = new NotificationListenerService.Ranking();
        Map<String, Group> m = new LinkedHashMap<>();
        for (StatusBarNotification n : all) {
            Notification x = n.getNotification();
            if ((x.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
            if (x.visibility == Notification.VISIBILITY_SECRET) continue;
            if (rm != null && rm.getRanking(n.getKey(), rk)) {
                if (rk.getLockscreenVisibilityOverride() == Notification.VISIBILITY_SECRET) continue;
                if (rk.getImportance() <= android.app.NotificationManager.IMPORTANCE_MIN) continue;
            }
            if (n.isOngoing() && x.category != null && (Notification.CATEGORY_SERVICE.equals(x.category)
                    || Notification.CATEGORY_PROGRESS.equals(x.category) || Notification.CATEGORY_SYSTEM.equals(x.category))) continue;
            Group g = m.get(n.getPackageName());
            if (g == null) { g = new Group(); g.pkg = n.getPackageName(); m.put(g.pkg, g); }
            g.count++;
            g.items.add(n);
            g.when = Math.max(g.when, n.getPostTime());
        }
        out.addAll(m.values());
        out.sort((a, b) -> Long.compare(b.when, a.when));
        return out;
    }

    private void fill() {
        if (notifBox == null) return;
        try {
            notifBox.removeAllViews();
            List<Group> gs = groups();
            int total = 0;
            for (Group g : gs) total += g.count;
            boolean hide = hidden();
            chip.setVisibility(total > 0 && hide ? View.VISIBLE : View.GONE);
            chip.setText(ctx.getResources().getQuantityString(R.plurals.ls_count, total, total));
            if (hide) return;
            int shown = 0;
            for (Group g : gs) {
                if (shown == 4) {
                    int rest = 0;
                    for (int k = 4; k < gs.size(); k++) rest += gs.get(k).count;
                    TextView more = text(ctx.getResources().getQuantityString(R.plurals.ls_more, rest, rest), 13, dim, true);
                    more.setGravity(Gravity.CENTER);
                    more.setPadding(0, dp(6), 0, 0);
                    notifBox.addView(more, new LinearLayout.LayoutParams(-1, -2));
                    break;
                }
                notifBox.addView(row(g));
                shown++;
            }
        } catch (Throwable t) {
            Log.w(TAG, "pemberitahuan", t);
        }
    }

    /** Kad satu app: ikon, nama, bilangan. Leret kiri: Pilihan / Padam; leret penuh: padam. */
    private View row(Group g) {
        PackageManager pm = ctx.getPackageManager();
        CharSequence name = g.pkg;
        Drawable icon = null;
        try {
            ApplicationInfo ai = pm.getApplicationInfo(g.pkg, 0);
            name = pm.getApplicationLabel(ai);
            icon = pm.getApplicationIcon(ai);
        } catch (Exception ignored) { }
        boolean clearable = false;
        for (StatusBarNotification n : g.items) clearable |= n.isClearable();

        SwipeRow wrap = new SwipeRow(ctx);
        // tindakan di belakang kad
        LinearLayout acts = new LinearLayout(ctx);
        acts.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        TextView opt = actBtn(ctx.getString(R.string.ls_options), (card & 0x00FFFFFF) | 0xE6000000, cardFg);
        opt.setOnClickListener(v -> unlock(() -> openSettings(g.pkg)));
        acts.addView(opt, new LinearLayout.LayoutParams(dp(78), -1));
        if (clearable) {
            TextView del = actBtn(ctx.getString(R.string.ls_clear), RED, 0xFFFFFFFF);
            del.setOnClickListener(v -> clear(g));
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(78), -1);
            dl.leftMargin = dp(8);
            acts.addView(del, dl);
        }
        wrap.addView(acts, new FrameLayout.LayoutParams(-1, -1));
        wrap.acts = acts;
        acts.setAlpha(0f);   // kad lut sinar: butang tembus nampak jika tidak disorok
        acts.setVisibility(View.INVISIBLE);
        wrap.actW = dp(78) * (clearable ? 2 : 1) + dp(clearable ? 8 : 0);

        LinearLayout c = new LinearLayout(ctx);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable cb = new GradientDrawable();
        cb.setColor(card);
        cb.setCornerRadius(dp(22));
        c.setBackground(new RippleDrawable(ColorStateList.valueOf((cardFg & 0x00FFFFFF) | 0x26000000), cb, null));
        ImageView iv = new ImageView(ctx);
        if (icon != null) iv.setImageDrawable(icon);
        c.addView(iv, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout tc = new LinearLayout(ctx);
        tc.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r1 = new LinearLayout(ctx);
        TextView an = text(name, 15, cardFg, true);
        r1.addView(an, new LinearLayout.LayoutParams(0, -2, 1));
        r1.addView(text(DateFormat.getTimeFormat(ctx).format(new java.util.Date(g.when)), 12,
                (cardFg & 0x00FFFFFF) | 0x99000000, false));
        tc.addView(r1);
        tc.addView(text(ctx.getResources().getQuantityString(R.plurals.ls_count, g.count, g.count), 13,
                (cardFg & 0x00FFFFFF) | 0xB3000000, false));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1);
        tl.leftMargin = dp(12);
        c.addView(tc, tl);
        c.setClickable(true);
        c.setOnClickListener(v -> {
            if (wrap.open) { wrap.snap(0); return; }
            StatusBarNotification latest = g.items.get(0);
            for (StatusBarNotification n : g.items) if (n.getPostTime() > latest.getPostTime()) latest = n;
            final StatusBarNotification t = latest;
            unlock(() -> openNotif(t));
        });
        c.setContentDescription(name + ", " + ctx.getResources().getQuantityString(R.plurals.ls_count, g.count, g.count));
        wrap.front = c;
        wrap.onFull = clearable ? () -> clear(g) : null;
        wrap.addView(c, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-1, -2);
        wl.bottomMargin = dp(8);
        wrap.setLayoutParams(wl);
        return wrap;
    }

    private void clear(Group g) {
        for (StatusBarNotification n : g.items) if (n.isClearable()) NotifListener.dismiss(n);
        h.postDelayed(this::fill, 200);
    }

    private void openNotif(StatusBarNotification n) {
        Notification x = n.getNotification();
        if (x.contentIntent != null) {
            send(x.contentIntent);
            if ((x.flags & Notification.FLAG_AUTO_CANCEL) != 0) NotifListener.dismiss(n);
        } else {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(n.getPackageName());
            if (i != null) start(i);
        }
    }

    private void openSettings(String pkg) {
        start(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg));
    }

    private void send(PendingIntent pi) {
        try {
            android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
            o.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            pi.send(ctx, 0, null, null, null, null, o.toBundle());
        } catch (Exception e) { Log.w(TAG, "buka pemberitahuan", e); }
    }

    private void start(Intent i) {
        try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception e) { Log.w(TAG, "lancar " + i, e); }
    }

    // ------------------------------------------------------------------ tindakan

    /** Buang lapisan dahulu, kemudian minta sistem buka kunci (PIN / cap jari / terus jika tiada). */
    private void unlock(Runnable after) {
        afterUnlock = after;
        afterUnlockAt = SystemClock.uptimeMillis();
        unlocking = true;
        remove("buka kunci");
        try {
            Intent b = new Intent(ctx, my.cusrom.assistant.face.BouncerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            ctx.startActivity(b);
        } catch (Exception e) {
            Log.w(TAG, "bouncer", e);
        }
    }

    private void torch() {
        my.cusrom.assistant.torch.Torch t = my.cusrom.assistant.torch.Torch.get(ctx);
        if (!t.available()) return;
        t.toggle();
        h.postDelayed(this::paintTorch, 150);
    }

    private void paintTorch() {
        if (torchBtn == null) return;
        boolean on = false;
        try { on = my.cusrom.assistant.torch.Torch.get(ctx).isOn(); } catch (Throwable ignored) { }
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(on ? 0xFFFFFFFF : 0x4D000000);
        torchBtn.setBackground(g);
        torchBtn.setImageTintList(ColorStateList.valueOf(on ? 0xFF000000 : fg));
    }

    private void camera() {
        remove("kamera");
        occluded = true;   // kamera selamat dibuka di atas skrin kunci; kembali = papar semula
        try {
            ctx.startActivity(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Log.w(TAG, "kamera selamat", e);
            occluded = false;
            maybeShow();
        }
    }

    /** Leret dari tepi atas: Pusat Kawalan (jubin sensitif dikunci). */
    private void openCc() {
        try {
            if (!my.cusrom.assistant.cc.Cc.openLocked()) Log.i(TAG, "pusat kawalan tiada");
        } catch (Throwable t) { Log.w(TAG, "pusat kawalan", t); }
    }

    // ------------------------------------------------------------------ binaan

    private int dp(float v) { return Math.round(v * ctx.getResources().getDisplayMetrics().density); }

    private int statusBarH() {
        int id = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? ctx.getResources().getDimensionPixelSize(id) : dp(24);
    }

    private int navBarH() {
        int id = ctx.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        return id > 0 ? ctx.getResources().getDimensionPixelSize(id) : 0;
    }

    private TextView text(CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        return t;
    }

    private ImageView icon(int res, int color, int size) {
        ImageView v = new ImageView(ctx);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(color));
        return v;
    }

    private ImageView roundBtn(int res, int desc, Runnable r) {
        ImageView b = new ImageView(ctx);
        b.setImageResource(res);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setImageTintList(ColorStateList.valueOf(fg));
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x4D000000);
        b.setBackground(g);
        b.setContentDescription(ctx.getString(desc));
        // tekan lama (seperti iOS): elak tersentuh dalam poket
        b.setLongClickable(true);
        b.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            try { r.run(); } catch (Throwable t) { Log.w(TAG, "butang", t); }
            return true;
        });
        b.setOnClickListener(v -> v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(90)
                .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()).start());
        return b;
    }

    private TextView actBtn(String label, int bg, int color) {
        TextView t = text(label, 13, color, true);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(dp(22));
        t.setBackground(g);
        t.setClickable(true);
        return t;
    }

    private void loadWall() {
        if (wall != null || wallLoading) return;
        wallLoading = true;
        Context app = ctx.getApplicationContext();
        new Thread(() -> {
            Bitmap b = null;
            try {
                WallpaperManager w = WallpaperManager.getInstance(app);
                ParcelFileDescriptor fd = w.getWallpaperFile(WallpaperManager.FLAG_LOCK);
                if (fd == null) fd = w.getWallpaperFile(WallpaperManager.FLAG_SYSTEM);
                if (fd != null) {
                    try {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        BitmapFactory.decodeFileDescriptor(fd.getFileDescriptor(), null, o);
                        int target = Math.max(app.getResources().getDisplayMetrics().widthPixels,
                                app.getResources().getDisplayMetrics().heightPixels);
                        int ss = 1;
                        while (Math.max(o.outWidth, o.outHeight) / (ss * 2) >= target) ss *= 2;
                        o = new BitmapFactory.Options();
                        o.inSampleSize = ss;
                        // deskriptor yang sama: buka semula untuk baca dari awal
                        fd.close();
                        fd = w.getWallpaperFile(WallpaperManager.FLAG_LOCK);
                        if (fd == null) fd = w.getWallpaperFile(WallpaperManager.FLAG_SYSTEM);
                        if (fd != null) b = BitmapFactory.decodeFileDescriptor(fd.getFileDescriptor(), null, o);
                    } finally {
                        if (fd != null) try { fd.close(); } catch (Exception ignored) { }
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "kertas dinding (latar tema digunakan): " + t);
            }
            final Bitmap fb = b;
            h.post(() -> {
                wall = fb;
                wallLoading = false;
                if (fb != null && bgView != null) bgView.setImageBitmap(fb);
            });
        }, "ls-wall").start();
    }

    // ------------------------------------------------------------------ gerakan

    /**
     * Akar: leret dari tepi atas = Pusat Kawalan; leret ke atas dari pemegang bawah = buka kunci;
     * leret ke atas / bawah di tengah = papar / sorok pemberitahuan.
     */
    private final class Root extends FrameLayout {
        private final int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        private float x0, y0;
        private int zone;   // 0 tengah, 1 atas, 2 bawah
        private boolean dragging;
        View handle;

        Root(Context c) { super(c); }

        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            try { return super.dispatchTouchEvent(e); }
            catch (Throwable t) { fail("sentuhan", t); return true; }
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    dragging = false;
                    int hgt = getHeight();
                    zone = y0 < statusBarH() + dp(28) ? 1 : y0 > hgt - navBarH() - dp(110) ? 2 : 0;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                    if (Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx) * 1.2f) { dragging = true; return true; }
                    return false;
                default:
                    return false;
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    int hgt = getHeight();
                    zone = y0 < statusBarH() + dp(28) ? 1 : y0 > hgt - navBarH() - dp(110) ? 2 : 0;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dy = e.getRawY() - y0;
                    if (zone == 2 && handle != null) handle.setTranslationY(Math.min(0, dy * 0.5f));
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    float dy = e.getRawY() - y0;
                    if (handle != null) handle.animate().translationY(0).setDuration(180).start();
                    if (zone == 1 && dy > dp(48)) openCc();
                    else if (zone == 2 && dy < -dp(70)) unlock(null);
                    else if (zone == 2 && Math.abs(dy) < slop && handle != null) {
                        // ketik pemegang: tunjuk arah leretan
                        handle.animate().translationY(-dp(14)).setDuration(140)
                                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                                .withEndAction(() -> handle.animate().translationY(0).setDuration(220).start()).start();
                    } else if (zone == 0 && dy < -dp(60)) setHidden(false);
                    else if (zone == 0 && dy > dp(60)) setHidden(true);
                    return true;
                }
                default:
                    if (handle != null) handle.animate().translationY(0).setDuration(180).start();
                    return true;
            }
        }
    }

    /** Kad yang dileret ke kiri untuk dedahkan Pilihan / Padam. */
    private final class SwipeRow extends FrameLayout {
        View front, acts;
        int actW;
        boolean open;
        Runnable onFull;
        private final int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        private float x0, y0, base;
        private boolean drag;

        SwipeRow(Context c) { super(c); }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    base = front == null ? 0 : front.getTranslationX();
                    drag = false;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                        drag = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    return false;
                default:
                    return false;
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (front == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    front.setTranslationX(Math.min(0, base + e.getRawX() - x0));
                    reveal();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    float tx = front.getTranslationX();
                    if (onFull != null && tx < -getWidth() * 0.6f) {
                        front.animate().translationX(-getWidth()).alpha(0f).setDuration(160)
                            .setUpdateListener(a -> reveal()).withEndAction(onFull).start();
                    } else if (tx < -actW / 2f) {
                        snap(-actW);
                    } else {
                        snap(0);
                    }
                    return true;
                default:
                    return true;
            }
        }

        void snap(float to) {
            open = to != 0;
            front.animate().translationX(to).setDuration(180).setUpdateListener(a -> reveal()).start();
        }

        /** Butang tindakan hanya kelihatan sekadar kad dileret (legap penuh bila terbuka). */
        void reveal() {
            if (acts == null || front == null) return;
            float f = actW <= 0 ? 0f : Math.min(1f, -front.getTranslationX() / actW);
            acts.setAlpha(f);
            acts.setVisibility(f > 0.01f ? View.VISIBLE : View.INVISIBLE);
        }
    }
}
