package my.cusrom.assistant.cc;

import android.accessibilityservice.AccessibilityService;
import android.app.AlarmManager;
import android.app.Notification;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.provider.MediaStore;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import my.cusrom.assistant.R;
import my.cusrom.assistant.pc.shell.NotifListener;
import my.cusrom.assistant.pc.shell.NotifPanel;

/**
 * Pusat Pemberitahuan CusRom (gaya iOS): leret ke bawah dari kiri atas. Tarikh, jam besar, penggera
 * seterusnya, pemberitahuan dikumpul ikut app (ketik timbunan untuk kembangkan, leret ke tepi untuk
 * ketepikan), lampu suluh dan kamera di bawah. Servis sistem CusRom mengesan leretan seperti Pusat
 * Kawalan; jika panel ini tidak sedia (gaya dimatikan, tiada akses pemberitahuan) laci Android biasa
 * kekal.
 */
final class Nc {
    /** Settings.Global: 1 = Pusat Pemberitahuan CusRom (lalai), 0 = laci Android. */
    static final String KEY_STYLE = "cusrom_nc";
    static final String KEY_READY = "cusrom_nc_ready", KEY_OPEN = "cusrom_nc_open", KEY_ACK = "cusrom_nc_ack";

    private static final PathInterpolator CURTAIN = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static final PathInterpolator LIFT = new PathInterpolator(0.4f, 0f, 1f, 1f);

    private final Cc cc;
    private final AccessibilityService svc;
    private final Context ctx;
    private final WindowManager wm;
    private final ContentResolver cr;
    private final android.os.Handler h;
    private boolean active;

    private Root root;
    private View scrim;
    private ScrollView scroll;
    private LinearLayout list;
    private TextView clearBtn, alarm;
    private boolean closing, clearArmed, touching, pending;
    private int orientation, uiMode;
    private final Set<String> expanded = new HashSet<>();
    private final Runnable rebuild = this::fill;
    private final BroadcastReceiver closer = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { hide(); }
    };

    Nc(Cc cc) {
        this.cc = cc;
        svc = cc.svc;
        ctx = cc.ctx;
        wm = ctx.getSystemService(WindowManager.class);
        cr = ctx.getContentResolver();
        h = new android.os.Handler(android.os.Looper.getMainLooper());
    }

    static boolean enabled(Context c) { return Settings.Global.getInt(c.getContentResolver(), KEY_STYLE, 1) == 1; }

    static void setEnabled(Context c, boolean on) {
        Settings.Global.putInt(c.getContentResolver(), KEY_STYLE, on ? 1 : 0);
        if (on) NotifListener.ensureAccess(c);
    }

    boolean ready() { return active; }

    /** Sedia hanya bila keadaan asas (tidak dikunci, bukan game/PC, monitor wujud) dan pendengar bersambung. */
    void apply(boolean base) {
        boolean style = enabled(ctx);
        boolean now = base && style && NotifListener.connected();
        if (style && base && !NotifListener.connected()) NotifListener.ensureAccess(ctx);
        try {
            if (Settings.Global.getInt(cr, KEY_READY, -1) != (now ? 1 : 0)) Settings.Global.putInt(cr, KEY_READY, now ? 1 : 0);
        } catch (Exception e) { Log.w(Cc.TAG, "nc ready", e); }
        if (now != active) Log.i(Cc.TAG, now ? "Pusat Pemberitahuan CusRom aktif" : "laci pemberitahuan Android");
        active = now;
        if (!now) hideNow();
    }

    void stop() {
        try { Settings.Global.putInt(cr, KEY_READY, 0); } catch (Exception ignored) { }
        active = false;
        hideNow();
    }

    void onOpenRequest() {
        String n = Settings.Global.getString(cr, KEY_OPEN);
        if (n == null) return;
        try { Settings.Global.putString(cr, KEY_ACK, n); } catch (Exception e) { Log.w(Cc.TAG, "nc ack", e); }
        if (!enabled(ctx)) return;
        cc.hideNow();
        show(true);
    }

    boolean isOpen() { return root != null; }

    /** Pemberitahuan berubah: bina semula senarai (dihimpun 150 ms). */
    void changed() {
        if (root == null) return;
        if (touching) { pending = true; return; }
        h.removeCallbacks(rebuild);
        h.postDelayed(rebuild, 150);
    }

    private int dp(float v) { return Cc.dp(ctx, v); }

    // ------------------------------------------------------------------ tetingkap
    private final class Root extends FrameLayout {
        private static final int NONE = 0, DRAG = 1, CC = 2;
        private float dx0, dy0, grab;
        private int mode;
        private boolean topRight, fromBottom;
        private VelocityTracker vt;
        private final int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();

        Root(Context c) { super(c); }

        /** Jari di skrin: bina semula senarai ditangguh sehingga dilepaskan (leretan tidak terganggu). */
        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) touching = true;
            boolean r = super.dispatchTouchEvent(e);
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                touching = false;
                if (pending) { pending = false; changed(); }
            }
            return r;
        }

        @Override public boolean dispatchKeyEvent(KeyEvent e) {
            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if (e.getAction() == KeyEvent.ACTION_UP) hide();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }

        private void track(MotionEvent e) {
            if (vt == null) vt = VelocityTracker.obtain();
            vt.addMovement(e);
        }

        private void down(MotionEvent e) {
            dx0 = e.getX();
            dy0 = e.getY();
            mode = NONE;
            topRight = e.getY() < cc.statusBarH() + dp(10) && e.getX() > getWidth() * 0.62f;
            // zon bawah (butang lampu/kamera + pemegang): leret ke atas sentiasa menutup,
            // walaupun senarai panjang belum sampai ke hujung
            fromBottom = e.getY() > getHeight() - cc.navBarH() - dp(110);
        }

        private boolean decide(MotionEvent e) {
            float dy = e.getY() - dy0, dx = Math.abs(e.getX() - dx0);
            if (topRight && dy > dp(32) && dy > dx) {
                mode = CC;
                hideNow();
                // kanan atas semasa terbuka: terus ke Pusat Kawalan (atau Tetapan Pantas Android)
                if (Cc.enabled(ctx)) cc.show();
                else svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
                return true;
            }
            if (!closing && dy < -slop && -dy > dx && (fromBottom || !scroll.canScrollVertically(1))) {
                mode = DRAG;
                grab = e.getY() - scroll.getTranslationY();
                scroll.animate().cancel();
                scrim.animate().cancel();
                return true;
            }
            return false;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            track(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: down(e); return false;
                case MotionEvent.ACTION_MOVE: return mode == NONE && decide(e);
                default: return false;
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            track(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: down(e); return true;
                case MotionEvent.ACTION_MOVE:
                    if (mode == NONE) decide(e);
                    if (mode == DRAG) follow(Math.min(0f, e.getY() - grab));
                    return true;
                case MotionEvent.ACTION_UP:
                    if (mode == DRAG && scroll != null) {
                        vt.computeCurrentVelocity(1000);
                        float t = -scroll.getTranslationY();
                        if (t > scroll.getHeight() * 0.25f || vt.getYVelocity() < -dp(900)) hide();
                        else settle();
                    } else if (mode == NONE && Math.abs(e.getY() - dy0) < slop && Math.abs(e.getX() - dx0) < slop) {
                        hide();
                    }
                    release();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (mode == DRAG) settle();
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
            if ((c.uiMode & Configuration.UI_MODE_NIGHT_MASK) != uiMode) {
                hideNow();
                h.post(() -> show(false));
            }
        }
    }

    private void follow(float ty) {
        if (scroll == null || scrim == null) return;
        scroll.setTranslationY(ty);
        scrim.setAlpha(Math.max(0f, 1f + ty / Math.max(1, scroll.getHeight())));
    }

    private void settle() {
        if (scroll == null || scrim == null) return;
        scroll.animate().translationY(0).setDuration(260).setInterpolator(CURTAIN).start();
        scrim.animate().alpha(1f).setDuration(200).start();
    }

    void show(boolean animate) {
        if (root != null) return;
        closing = false;
        clearArmed = false;
        expanded.clear();
        touching = false;
        pending = false;
        Cc.theme(ctx);
        root = new Root(ctx);
        Configuration conf = ctx.getResources().getConfiguration();
        orientation = conf.orientation;
        uiMode = conf.uiMode & Configuration.UI_MODE_NIGHT_MASK;

        scrim = new View(ctx);
        scrim.setBackgroundColor(Cc.SCRIM);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        int screenH = wm.getCurrentWindowMetrics().getBounds().height();
        int maxW = Math.min(ctx.getResources().getDisplayMetrics().widthPixels, dp(460));
        scroll = new ScrollView(ctx);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), cc.statusBarH() + dp(20), dp(16), cc.navBarH() + dp(110));
        content.setClickable(true);
        content.setOnClickListener(v -> hide());
        scroll.addView(content, new FrameLayout.LayoutParams(maxW, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(maxW, -1, Gravity.CENTER_HORIZONTAL));

        // tarikh, jam, penggera
        TextClock date = new TextClock(ctx);
        String pat = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM");
        date.setFormat12Hour(pat);
        date.setFormat24Hour(pat);
        date.setTextSize(20);
        date.setTextColor(Cc.FG);
        date.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        date.setGravity(Gravity.CENTER);
        content.addView(date, new LinearLayout.LayoutParams(-1, -2));
        TextClock clock = new TextClock(ctx);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("H:mm");
        clock.setTextSize(84);
        clock.setTextColor(Cc.FG);
        clock.setTypeface(Typeface.create(Typeface.DEFAULT, 700, false));
        clock.setGravity(Gravity.CENTER);
        clock.setIncludeFontPadding(false);
        content.addView(clock, new LinearLayout.LayoutParams(-1, -2));
        alarm = Tile.text(ctx, "", 15, Cc.FG, false);
        alarm.setGravity(Gravity.CENTER);
        alarm.setPadding(dp(16), 0, dp(18), 0);
        alarm.setCompoundDrawablePadding(dp(8));
        GradientDrawable ag = new GradientDrawable();
        ag.setColor(Cc.OFF);
        ag.setCornerRadius(dp(20));
        alarm.setBackground(ag);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, dp(40));
        al.gravity = Gravity.CENTER_HORIZONTAL;
        al.topMargin = dp(12);
        content.addView(alarm, al);

        // tajuk + kosongkan
        LinearLayout head = new LinearLayout(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Tile.text(ctx, ctx.getString(R.string.nc_title), 26, Cc.FG, true);
        title.setSingleLine(false);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        clearBtn = Tile.text(ctx, "", 14, Cc.FG, true);
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setClickable(true);
        clearBtn.setOnClickListener(v -> clearTap());
        head.addView(clearBtn, new LinearLayout.LayoutParams(-2, dp(40)));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = dp(28);
        hl.bottomMargin = dp(10);
        hl.leftMargin = dp(4);
        content.addView(head, hl);

        list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        content.addView(list, new LinearLayout.LayoutParams(-1, -2));

        // lampu suluh & kamera (tetap di bawah)
        FrameLayout bar = new FrameLayout(ctx);
        bar.setPadding(dp(40), 0, dp(40), cc.navBarH() + dp(20));
        bar.addView(roundBtn(R.drawable.ic_m_flashlight, R.string.cc_t_torch, this::torch),
                new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.START | Gravity.BOTTOM));
        bar.addView(roundBtn(R.drawable.ic_m_camera, R.string.cc_t_camera,
                () -> { hideNow(); cc.launch(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)); }),
                new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.END | Gravity.BOTTOM));
        // pemegang: tanda leret ke atas untuk tutup
        View grip = new View(ctx);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor((Cc.FG & 0x00FFFFFF) | 0x99000000);
        gd.setCornerRadius(dp(3));
        grip.setBackground(gd);
        FrameLayout.LayoutParams gl = new FrameLayout.LayoutParams(dp(120), dp(5), Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        gl.bottomMargin = cc.navBarH() + dp(4);
        bar.addView(grip, gl);
        root.addView(bar, new FrameLayout.LayoutParams(maxW, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));

        fill();

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("CusRomNotificationCentre");
        if (animate) {
            scroll.setTranslationY(-screenH);
            bar.setAlpha(0f);
            scrim.setAlpha(0f);
        }
        try {
            wm.addView(root, lp);
        } catch (Exception e) {
            Log.w(Cc.TAG, "nc tetingkap", e);
            root = null;
            try { Settings.Global.putInt(cr, KEY_READY, 0); } catch (Exception ignored) { }
            active = false;
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
            return;
        }
        try {
            ctx.registerReceiver(closer, new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS), Context.RECEIVER_EXPORTED);
        } catch (Exception e) { Log.w(Cc.TAG, "nc penerima", e); }
        try {
            android.window.OnBackInvokedDispatcher d = root.findOnBackInvokedDispatcher();
            if (d != null) d.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::hide);
        } catch (Throwable t) { Log.w(Cc.TAG, "nc back", t); }
        // bar bawah ikut panel semasa tirai / seretan
        final View s = scroll, sc = scrim;
        s.getViewTreeObserver().addOnDrawListener(() -> {
            bar.setTranslationY(Math.max(0f, -s.getTranslationY() * 0.5f));
            bar.setAlpha(sc.getAlpha());
        });
        if (animate) {
            s.post(() -> {
                s.animate().translationY(0).setDuration(420).setInterpolator(CURTAIN).withLayer().start();
                sc.animate().alpha(1f).setDuration(300).start();
            });
        }
        Log.i(Cc.TAG, "pusat pemberitahuan dibuka");
    }

    void hide() {
        if (root == null || closing) return;
        closing = true;
        int hgt = Math.max(scroll.getHeight(), dp(400));
        scroll.animate().translationY(-hgt).setDuration(240).setInterpolator(LIFT).withLayer().start();
        scrim.animate().alpha(0f).setDuration(240).withEndAction(this::hideNow).start();
    }

    void hideNow() {
        h.removeCallbacks(rebuild);
        if (root == null) return;
        try { ctx.unregisterReceiver(closer); } catch (Exception ignored) { }
        try { wm.removeViewImmediate(root); } catch (Exception ignored) { }
        root = null;
        scroll = null;
        scrim = null;
        list = null;
        closing = false;
    }

    private View roundBtn(int icon, int desc, Runnable r) {
        FrameLayout b = new FrameLayout(ctx);
        b.addView(Tile.icon(ctx, icon, Cc.FG, dp(24)), new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(Cc.OFF);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), g, null));
        b.setClickable(true);
        b.setContentDescription(ctx.getString(desc));
        b.setOnClickListener(v -> cc.safe(r));
        return b;
    }

    private void torch() {
        my.cusrom.assistant.torch.Torch t = my.cusrom.assistant.torch.Torch.get(ctx);
        if (t.available()) t.toggle();
    }

    private void clearTap() {
        if (!clearArmed) {
            clearArmed = true;
            styleClear();
            h.postDelayed(() -> { clearArmed = false; styleClear(); }, 3000);
            return;
        }
        clearArmed = false;
        NotifListener.clearAll();
        Log.i(Cc.TAG, "pusat pemberitahuan: kosongkan semua");
        changed();
    }

    /** Butang X; ketik sekali bertukar kepada "Kosongkan", ketik lagi untuk kosongkan (seperti iOS). */
    private void styleClear() {
        if (clearBtn == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setColor(Cc.OFF);
        g.setCornerRadius(dp(20));
        clearBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), g, null));
        if (clearArmed) {
            clearBtn.setText(R.string.nc_clear);
            clearBtn.setCompoundDrawables(null, null, null, null);
            clearBtn.setPadding(dp(16), 0, dp(16), 0);
            clearBtn.setMinWidth(0);
        } else {
            clearBtn.setText("");
            Drawable x = ctx.getDrawable(R.drawable.ic_m_close).mutate();
            x.setTint(Cc.FG);
            x.setBounds(0, 0, dp(20), dp(20));
            clearBtn.setCompoundDrawables(x, null, null, null);
            clearBtn.setPadding(dp(10), 0, dp(10), 0);
            clearBtn.setMinWidth(dp(40));
        }
        clearBtn.setContentDescription(ctx.getString(R.string.nc_clear));
    }

    // ------------------------------------------------------------------ kandungan
    private void fill() {
        if (list == null) return;
        if (touching) { pending = true; return; }
        // penggera seterusnya
        AlarmManager.AlarmClockInfo next = null;
        try { next = ctx.getSystemService(AlarmManager.class).getNextAlarmClock(); } catch (Throwable ignored) { }
        if (next != null) {
            alarm.setText(DateFormat.getTimeFormat(ctx).format(new java.util.Date(next.getTriggerTime())));
            Drawable a = ctx.getDrawable(R.drawable.ic_m_timer).mutate();
            a.setTint(Cc.FG);
            a.setBounds(0, 0, dp(18), dp(18));
            alarm.setCompoundDrawables(a, null, null, null);
            alarm.setVisibility(View.VISIBLE);
        } else {
            alarm.setVisibility(View.GONE);
        }

        list.removeAllViews();
        List<StatusBarNotification> all = visible();
        boolean anyClear = false;
        for (StatusBarNotification n : all) anyClear |= n.isClearable();
        clearBtn.setVisibility(anyClear ? View.VISIBLE : View.GONE);
        styleClear();
        if (all.isEmpty()) {
            TextView none = Tile.text(ctx, ctx.getString(R.string.nc_empty), 15, Cc.DIM, false);
            none.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
            nl.topMargin = dp(40);
            list.addView(none, nl);
            return;
        }
        // kumpul ikut app, app dengan pemberitahuan terbaru dahulu
        Map<String, List<StatusBarNotification>> groups = new LinkedHashMap<>();
        for (StatusBarNotification n : all) groups.computeIfAbsent(n.getPackageName(), k -> new ArrayList<>()).add(n);
        for (Map.Entry<String, List<StatusBarNotification>> g : groups.entrySet()) {
            List<StatusBarNotification> items = g.getValue();
            String pkg = g.getKey();
            if (items.size() > 1 && expanded.contains(pkg)) {
                LinearLayout gh = new LinearLayout(ctx);
                gh.setGravity(Gravity.CENTER_VERTICAL);
                gh.setPadding(dp(8), dp(6), dp(4), dp(6));
                gh.addView(Tile.text(ctx, appLabel(pkg), 17, Cc.FG, true), new LinearLayout.LayoutParams(0, -2, 1));
                TextView less = Tile.text(ctx, ctx.getString(R.string.nc_less), 13, Cc.FG, true);
                less.setGravity(Gravity.CENTER);
                less.setPadding(dp(14), 0, dp(14), 0);
                GradientDrawable lg = new GradientDrawable();
                lg.setColor(Cc.OFF);
                lg.setCornerRadius(dp(16));
                less.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), lg, null));
                less.setClickable(true);
                less.setOnClickListener(v -> { expanded.remove(pkg); fill(); });
                gh.addView(less, new LinearLayout.LayoutParams(-2, dp(32)));
                list.addView(gh, new LinearLayout.LayoutParams(-1, -2));
                for (StatusBarNotification n : items) list.addView(card(n, 0, null));
            } else {
                list.addView(card(items.get(0), items.size() - 1, items.size() > 1 ? pkg : null));
            }
        }
    }

    /** Pemberitahuan dipapar: terbaru dahulu, ringkasan kumpulan disembunyi bila anak ada. */
    private List<StatusBarNotification> visible() {
        StatusBarNotification[] arr = NotifListener.active();
        List<StatusBarNotification> out = new ArrayList<>();
        if (arr == null) return out;
        Set<String> withChildren = new HashSet<>();
        for (StatusBarNotification n : arr) {
            if ((n.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) == 0 && n.getNotification().getGroup() != null)
                withChildren.add(n.getPackageName() + "|" + n.getNotification().getGroup());
        }
        for (StatusBarNotification n : arr) {
            Notification x = n.getNotification();
            if ((x.flags & Notification.FLAG_GROUP_SUMMARY) != 0 && x.getGroup() != null
                    && withChildren.contains(n.getPackageName() + "|" + x.getGroup())) continue;
            if (NotifPanel.title(n).length() == 0 && NotifPanel.body(n).length() == 0) continue;
            out.add(n);
        }
        out.sort((a, b) -> Long.compare(b.getPostTime(), a.getPostTime()));
        return out;
    }

    private String appLabel(String pkg) {
        try {
            return ctx.getPackageManager().getApplicationLabel(ctx.getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    /** Kad satu pemberitahuan; more > 0 = timbunan (ketik untuk kembangkan). */
    private View card(StatusBarNotification n, int more, String stackPkg) {
        Notification x = n.getNotification();
        SwipeCard wrap = new SwipeCard(ctx, n.isClearable() ? () -> dismiss(n, stackPkg != null) : null);
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout c = new LinearLayout(ctx);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(14), dp(14), dp(16), dp(14));
        c.setMinimumHeight(dp(72));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Cc.OFF);
        bg.setCornerRadius(dp(24));
        c.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), bg, null));

        ImageView ic = new ImageView(ctx);
        ic.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ic.setClipToOutline(true);
        GradientDrawable ib = new GradientDrawable();
        ib.setShape(GradientDrawable.OVAL);
        ib.setColor((Cc.FG & 0x00FFFFFF) | 0x14000000);
        ic.setBackground(ib);
        Drawable d = null;
        try { if (x.getLargeIcon() != null) d = x.getLargeIcon().loadDrawable(ctx); } catch (Throwable ignored) { }
        if (d == null) d = NotifPanel.appIcon(ctx, n.getPackageName());
        ic.setImageDrawable(d);
        c.addView(ic, new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout txt = new LinearLayout(ctx);
        txt.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(ctx);
        CharSequence t = NotifPanel.title(n);
        if (t.length() == 0) t = appLabel(n.getPackageName());
        top.addView(Tile.text(ctx, t, 15, Cc.FG, true), new LinearLayout.LayoutParams(0, -2, 1));
        CharSequence when = DateUtils.getRelativeTimeSpanString(n.getPostTime(), System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE);
        TextView tw = Tile.text(ctx, when, 12, Cc.DIM, false);
        LinearLayout.LayoutParams twl = new LinearLayout.LayoutParams(-2, -2);
        twl.leftMargin = dp(8);
        top.addView(tw, twl);
        txt.addView(top);
        CharSequence body = NotifPanel.body(n);
        if (body.length() > 0) {
            TextView b = Tile.text(ctx, body, 14, Cc.FG, false);
            b.setSingleLine(false);
            b.setMaxLines(expanded.contains(n.getPackageName()) || more == 0 ? 4 : 2);
            txt.addView(b);
        }
        if (more > 0) {
            TextView m = Tile.text(ctx, ctx.getResources().getQuantityString(R.plurals.nc_more, more, more), 12, Cc.DIM, false);
            m.setPadding(0, dp(4), 0, 0);
            txt.addView(m);
        }
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1);
        tl.leftMargin = dp(12);
        c.addView(txt, tl);
        c.setClickable(true);
        c.setOnClickListener(v -> {
            if (stackPkg != null) { expanded.add(stackPkg); fill(); return; }
            open(n);
        });
        col.addView(c, new LinearLayout.LayoutParams(-1, -2));

        // timbunan: dua jalur di bawah kad (gaya iOS)
        if (more > 0) {
            for (int k = 1; k <= Math.min(2, more); k++) {
                View layer = new View(ctx);
                GradientDrawable lg = new GradientDrawable();
                lg.setColor((Cc.OFF & 0x00FFFFFF) | (k == 1 ? 0xB3000000 : 0x66000000));
                float r = dp(14);
                lg.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
                layer.setBackground(lg);
                LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, dp(8));
                ll.leftMargin = ll.rightMargin = dp(12 * k);
                col.addView(layer, ll);
            }
        }
        wrap.addView(col, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-1, -2);
        wl.bottomMargin = dp(10);
        wrap.setLayoutParams(wl);
        return wrap;
    }

    private void open(StatusBarNotification n) {
        Notification x = n.getNotification();
        hideNow();
        if (x.contentIntent != null) {
            NotifPanel.send(ctx, x.contentIntent);
            if ((x.flags & Notification.FLAG_AUTO_CANCEL) != 0) NotifListener.dismiss(n);
        } else {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(n.getPackageName());
            if (i != null) cc.launch(i);
        }
    }

    /** Leret ke tepi: ketepikan (timbunan: semua pemberitahuan app itu). */
    private void dismiss(StatusBarNotification n, boolean stack) {
        if (stack) {
            for (StatusBarNotification o : visible()) if (o.getPackageName().equals(n.getPackageName()) && o.isClearable()) NotifListener.dismiss(o);
        } else {
            NotifListener.dismiss(n);
        }
        changed();
    }

    /** Bekas kad yang boleh dileret ke tepi untuk ketepikan (ketikan tetap sampai ke kad). */
    private final class SwipeCard extends FrameLayout {
        private final Runnable onDismiss;
        private final int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        private float x0, y0;
        private boolean dragging;
        private VelocityTracker vt;

        SwipeCard(Context c, Runnable onDismiss) {
            super(c);
            this.onDismiss = onDismiss;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (onDismiss == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    dragging = false;
                    vt = VelocityTracker.obtain();
                    vt.addMovement(e);
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    if (vt != null) vt.addMovement(e);
                    float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        dragging = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    return false;
                }
                default:
                    if (!dragging && vt != null) { vt.recycle(); vt = null; }
                    return false;
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!dragging) return false;
            if (vt != null) vt.addMovement(e);
            float dx = e.getRawX() - x0;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    setTranslationX(dx);
                    setAlpha(Math.max(0.2f, 1f - Math.abs(dx) / Math.max(1, getWidth())));
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    float v = 0;
                    if (vt != null) { vt.computeCurrentVelocity(1000); v = vt.getXVelocity(); vt.recycle(); vt = null; }
                    boolean out = e.getActionMasked() == MotionEvent.ACTION_UP
                            && (Math.abs(dx) > getWidth() * 0.35f || (Math.abs(v) > dp(1000) && Math.signum(v) == Math.signum(dx)));
                    dragging = false;
                    if (out) {
                        animate().translationX(Math.signum(dx) * getWidth()).alpha(0f).setDuration(180)
                                .withEndAction(onDismiss).start();
                    } else {
                        animate().translationX(0).alpha(1f).setDuration(180).start();
                    }
                    return true;
                }
                default:
                    return true;
            }
        }
    }
}
