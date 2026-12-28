package my.cusrom.assistant.game;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityManager;
import android.app.AutomaticZenRule;
import android.app.GameManager;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.Condition;
import android.service.notification.ZenPolicy;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.window.TaskFpsCallback;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.Executor;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;

/**
 * Game Space CusRom. Bila game di depan:
 *  - Mod game Android (GameManager: Prestasi/Standard/Jimat) — power HAL turut dapat mod GAME
 *  - Mod "Game Space" (DND sendiri): sekat notifikasi timbul & (pilihan) panggilan
 *  - Kunci kecerahan (matikan auto) & panel terapung: FPS sebenar (WindowManager), suhu, butang pantas
 */
public final class GameSpace {
    static final String TAG = "CusRomGame";
    static final String RULE_URI = "cusrom://gamespace";
    private final AccessibilityService svc;
    private final WindowManager wm;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** Handler berasingan: hidePanel() mengosongkan semua mesej pada h. */
    private final Handler sh = new Handler(Looper.getMainLooper());
    private String game;
    private volatile float fps = -1;
    private Object fpsCb;
    private int savedBrightMode = -1;
    /** Rakaman sesi (masa, FPS, mod) — lihat GameStats. */
    private final GameStats.Probe probe = new GameStats.Probe() {
        @Override public float fps() { return fps; }
        @Override public int mode() {
            int k = modeKind();
            return k == K_BOOST ? GameStats.M_BOOST : k == K_PERF ? GameStats.M_PERF
                    : k == K_SAVER ? GameStats.M_SAVER : GameStats.M_STD;
        }
        @Override public boolean dnd() { return dndOn; }
        @Override public boolean bright() { return brightOn; }
    };
    private final GameStats stats;
    /** Mod kecerahan asal disimpan juga dalam prefs supaya boleh dipulihkan jika proses mati semasa game. */
    private static final String KEY_SAVED_BRIGHT = "game_saved_bright_mode";

    public GameSpace(AccessibilityService s) {
        svc = s;
        stats = new GameStats(s, probe);
        wm = s.getSystemService(WindowManager.class);
        recoverStaleState();
    }

    /**
     * Dipanggil bila servis pembantu bersambung (tiada game aktif lagi): bersihkan keadaan yang
     * tersangkut jika proses mati semasa bermain (bendera game & mod kecerahan).
     */
    private void recoverStaleState() {
        gameFlag(false);
        // proses mati semasa bermain: Jangan Ganggu hanya untuk app Game Space
        if (Features.prefs(svc).getString("zen_rule", null) != null) dnd(false);
        soundNow(false);
        try {
            int saved = Features.prefs(svc).getInt(KEY_SAVED_BRIGHT, -1);
            if (saved >= 0) {
                Settings.System.putInt(svc.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, saved);
                Log.i(TAG, "mod kecerahan dipulihkan selepas proses mati: " + saved);
            }
            Features.prefs(svc).edit().remove(KEY_SAVED_BRIGHT).apply();
        } catch (Exception e) { Log.w(TAG, "pulih kecerahan", e); }
    }

    /** Pustaka enjin game: banyak game tidak mengisytiharkan kategori GAME dalam manifes. */
    private static final String[] ENGINE_LIBS = {"libunity.so", "libil2cpp.so", "libUE4.so", "libUnreal.so",
            "libcocos2dcpp.so", "libcocos2djs.so", "libcocos.so", "libgodot_android.so", "libgdx.so"};
    private static final String PREF_ENGINE = "game_engine_";

    /** Game: senarai pengguna, kategori GAME, atau enjin game dalam APK (imbasan disimpan per versi). */
    public static boolean isGame(Context c, String pkg) {
        Boolean q = quick(c, pkg);
        return q != null ? q : scanEngine(c, pkg);
    }

    /** Tanpa imbas APK; null = enjin belum diimbas untuk versi ini. */
    private static Boolean quick(Context c, String pkg) {
        if (Features.set(c, "games").contains(pkg)) return true;
        if (Features.set(c, "not_games").contains(pkg)) return false;
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            if (ai.category == ApplicationInfo.CATEGORY_GAME) return true;
            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) return false;
            String v = Features.prefs(c).getString(PREF_ENGINE + pkg, null);
            String want = version(c, pkg) + ":";
            if (v != null && v.startsWith(want)) return v.endsWith("1");
            return null;
        } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    private static long version(Context c, String pkg) {
        try { return c.getPackageManager().getPackageInfo(pkg, 0).getLongVersionCode(); }
        catch (PackageManager.NameNotFoundException e) { return -1; }
    }

    /** Cari pustaka enjin dalam folder lib dan APK (termasuk split). Disimpan supaya sekali sahaja. */
    static boolean scanEngine(Context c, String pkg) {
        boolean found = false;
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            String[] libs = ai.nativeLibraryDir == null ? null : new java.io.File(ai.nativeLibraryDir).list();
            if (libs != null) for (String l : libs) if (engineLib(l)) { found = true; break; }
            java.util.List<String> apks = new java.util.ArrayList<>();
            apks.add(ai.sourceDir);
            if (ai.splitSourceDirs != null) apks.addAll(java.util.Arrays.asList(ai.splitSourceDirs));
            for (int i = 0; i < apks.size() && !found; i++) {
                try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(apks.get(i))) {
                    java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
                    while (en.hasMoreElements() && !found) {
                        String n = en.nextElement().getName();
                        if (n.startsWith("lib/") && engineLib(n.substring(n.lastIndexOf('/') + 1))) found = true;
                        else if (n.startsWith("assets/bin/Data/")) found = true;   // data Unity
                    }
                } catch (Exception ignored) { }
            }
            Features.prefs(c).edit().putString(PREF_ENGINE + pkg, version(c, pkg) + ":" + (found ? 1 : 0)).apply();
            if (found) Log.i(TAG, "enjin game dikesan: " + pkg);
        } catch (Exception e) { Log.w(TAG, "imbas enjin " + pkg, e); }
        return found;
    }

    private static boolean engineLib(String name) {
        for (String l : ENGINE_LIBS) if (l.equals(name)) return true;
        return false;
    }

    private String lastFg;
    private final Handler scanH = new Handler(Looper.getMainLooper());   // berasingan: sh dikosongkan oleh sound()

    public void onForeground(String pkg) {
        lastFg = pkg;
        if (!Features.on(svc, "game_enabled", true)) { if (game != null) end(); return; }
        Boolean q = quick(svc, pkg);
        if (q == null) {
            // imbasan APK di latar (tiada lengah pada thread utama); mula sesi jika app masih di depan
            if (game != null) end();
            new Thread(() -> {
                boolean g = scanEngine(svc, pkg);
                if (g) scanH.post(() -> { if (pkg.equals(lastFg)) onForeground(pkg); });
            }, "game-scan").start();
            return;
        }
        if (q) {
            if (!pkg.equals(game)) { if (game != null) end(); begin(pkg); }
        } else if (game != null) {
            end();
        }
    }

    private void begin(String pkg) {
        game = pkg;
        Log.i(TAG, "mula: " + pkg);
        dndOn = false; brightOn = false;
        applyStates();   // mod game + Jangan Ganggu + kecerahan (BOOST memaksa ketiga-tiganya)
        if (Features.on(svc, "game_panel", true)) showHud();
        startFps();
        gameFlag(true);
        sound(true);
        try { my.cusrom.assistant.charge.ChargeGuard.get(svc).setGame(true); } catch (Throwable t) { Log.w(TAG, "bypass", t); }
        try { stats.begin(pkg); } catch (Throwable t) { Log.w(TAG, "stats", t); }
    }

    /** Jeda screenshot 3 jari (servis sistem) semasa bermain — kawalan 3 jari game tak terganggu. */
    private void gameFlag(boolean on) {
        try { android.provider.Settings.Secure.putInt(svc.getContentResolver(), "cusrom_game_active", on ? 1 : 0); }
        catch (Throwable t) { Log.w(TAG, "gameFlag", t); }
    }

    private void end() {
        Log.i(TAG, "tamat: " + game);
        try { stats.end(); } catch (Throwable t) { Log.w(TAG, "stats", t); }
        dnd(false);
        lockBrightness(false);
        dndOn = false; brightOn = false;
        hideHud();
        stopFps();
        gameFlag(false);
        sound(false);
        try { my.cusrom.assistant.charge.ChargeGuard.get(svc).setGame(false); } catch (Throwable t) { Log.w(TAG, "bypass", t); }
        game = null;
    }

    public void stop() {
        if (game != null) end();
        try { stats.stopNow(); } catch (Throwable t) { Log.w(TAG, "stats", t); }
    }

    /** Profil bunyi game (tapak kaki / imersif / tanpa kesan) — lihat SoundEngine. */
    private void sound(boolean on) {
        sh.removeCallbacksAndMessages(null);
        // Tamat ditangguh: tetingkap sementara (dialog kebenaran dsb.) tidak membina semula kesan bolak-balik
        if (on) soundNow(true); else sh.postDelayed(() -> soundNow(false), 1500);
    }

    private void soundNow(boolean on) {
        try { my.cusrom.assistant.sound.SoundEngine.get(svc).setGame(on); }
        catch (Throwable t) { Log.w(TAG, "bunyi", t); }
    }

    // ---------------------------------------------------------------- mod game (SystemApi melalui refleksi)
    private void setGameMode(String pkg, int mode) {
        try {
            GameManager gm = svc.getSystemService(GameManager.class);
            Method m = GameManager.class.getMethod("setGameMode", String.class, int.class);
            m.invoke(gm, pkg, mode);
        } catch (Throwable t) { Log.w(TAG, "setGameMode", t); }
    }

    // ---------------------------------------------------------------- DND: mod "Game Space" sendiri
    private void dnd(boolean on) {
        NotificationManager nm = svc.getSystemService(NotificationManager.class);
        if (!nm.isNotificationPolicyAccessGranted()) return;   // pengguna belum benarkan (lihat halaman Game Space)
        try {
            String id = ruleId(svc, nm);
            Uri uri = Uri.parse(RULE_URI);
            nm.setAutomaticZenRuleState(id, new Condition(uri, on ? svc.getString(R.string.game_zen_playing) : "",
                    on ? Condition.STATE_TRUE : Condition.STATE_FALSE));
        } catch (Throwable t) { Log.w(TAG, "dnd", t); }
    }

    /** Cipta/kemas kini peraturan "Game Space" (muncul dalam Settings > Mod/Jangan Ganggu). */
    public static String ruleId(Context c, NotificationManager nm) {
        boolean blockCalls = Features.on(c, "game_block_calls", false);
        ZenPolicy policy = new ZenPolicy.Builder()
                .allowAlarms(true).allowMedia(true).allowSystem(false)
                .allowCalls(blockCalls ? ZenPolicy.PEOPLE_TYPE_NONE : ZenPolicy.PEOPLE_TYPE_ANYONE)
                .allowRepeatCallers(!blockCalls)
                .allowMessages(ZenPolicy.PEOPLE_TYPE_NONE).allowReminders(false).allowEvents(false)
                .showPeeking(false).showFullScreenIntent(false).showLights(false)
                .showStatusBarIcons(true).showInNotificationList(true).build();
        AutomaticZenRule rule = new AutomaticZenRule("Game Space", null,
                new ComponentName(c, GameSpaceActivity.class), Uri.parse(RULE_URI), policy,
                NotificationManager.INTERRUPTION_FILTER_PRIORITY, true);
        String id = Features.prefs(c).getString("zen_rule", null);
        if (id != null && nm.getAutomaticZenRule(id) != null) {
            nm.updateAutomaticZenRule(id, rule);
            return id;
        }
        id = nm.addAutomaticZenRule(rule);
        Features.prefs(c).edit().putString("zen_rule", id).apply();
        return id;
    }

    // ---------------------------------------------------------------- kecerahan
    private void lockBrightness(boolean on) {
        try {
            if (on) {
                // simpan hanya mod asal (jangan tulis ganti dengan MANUAL yang kita set sendiri)
                if (savedBrightMode < 0) {
                    savedBrightMode = Settings.System.getInt(svc.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE);
                    Features.prefs(svc).edit().putInt(KEY_SAVED_BRIGHT, savedBrightMode).commit();
                }
                Settings.System.putInt(svc.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            } else if (savedBrightMode >= 0) {
                Settings.System.putInt(svc.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, savedBrightMode);
                savedBrightMode = -1;
                Features.prefs(svc).edit().remove(KEY_SAVED_BRIGHT).apply();
            }
        } catch (Exception e) { Log.w(TAG, "brightness", e); }
    }

    // ---------------------------------------------------------------- FPS (WindowManager.registerTaskFpsCallback)
    private void startFps() {
        try {
            List<ActivityManager.RunningTaskInfo> t = svc.getSystemService(ActivityManager.class).getRunningTasks(1);
            if (t.isEmpty()) return;
            int taskId = t.get(0).taskId;
            TaskFpsCallback cb = new TaskFpsCallback() {
                @Override public void onFpsReported(float f) { fps = f; h.post(GameSpace.this::updatePanel); }
            };
            Method m = WindowManager.class.getMethod("registerTaskFpsCallback", int.class, Executor.class, TaskFpsCallback.class);
            m.invoke(wm, taskId, (Executor) Runnable::run, cb);
            fpsCb = cb;
        } catch (Throwable e) { Log.w(TAG, "fps", e); }
    }

    private void stopFps() {
        if (fpsCb == null) return;
        try {
            WindowManager.class.getMethod("unregisterTaskFpsCallback", TaskFpsCallback.class).invoke(wm, fpsCb);
        } catch (Throwable ignored) { }
        fpsCb = null;
        fps = -1;
    }

    // ---------------------------------------------------------------- pil penjuru + kad mini (reka bentuk D + G)
    // Warna ikut tema sistem (Monet), sentiasa tona gelap kerana di atas game. Dimuat setiap kali dipapar.
    private int TEAL, AMBER, BOOST_BG, BOOST_FG, GLASS, CELL, CELL_ON, TXT, DIM, PERF_BG, PERF_FG, SAVER_LINE;

    private void loadColors() {
        TEAL = svc.getColor(android.R.color.system_accent1_200);
        AMBER = svc.getColor(android.R.color.system_accent3_200);
        BOOST_BG = svc.getColor(android.R.color.system_accent3_700);
        BOOST_FG = svc.getColor(android.R.color.system_accent3_100);
        GLASS = svc.getColor(android.R.color.system_neutral1_900);   // legap: game di belakang tidak tembus
        CELL = svc.getColor(android.R.color.system_neutral2_800);
        CELL_ON = svc.getColor(android.R.color.system_accent1_700);
        TXT = svc.getColor(android.R.color.system_neutral1_50);
        DIM = svc.getColor(android.R.color.system_neutral2_300);
        PERF_BG = svc.getColor(android.R.color.system_accent2_700);
        PERF_FG = svc.getColor(android.R.color.system_accent2_100);
        SAVER_LINE = svc.getColor(android.R.color.system_neutral2_400);
    }
    private final Handler tick = new Handler(Looper.getMainLooper());
    /** Tetingkap panel: mengandungi pil (biasa) atau tab nipis (disorok ke tepi). */
    private android.widget.FrameLayout hud;
    private LinearLayout pill;
    private android.widget.FrameLayout tab;
    private View tabBar;
    private WindowManager.LayoutParams hudLp;
    private boolean hudHidden;
    /** Kedudukan disimpan: sisi (kanan/kiri), Y sebagai pecahan tinggi skrin, disorok atau tidak. */
    private static final String P_RIGHT = "game_hud_right", P_Y = "game_hud_y", P_HIDDEN = "game_hud_hidden";
    private TextView hudFps, hudTemp, hudBatt;
    private LinearLayout card;
    private boolean dndOn, brightOn;

    private boolean boost() { return Features.on(svc, "game_boost", false); }

    /** Tulis terus (bukan Features.put): sync() menulis senarai kebolehcapaian & boleh mengikat semula servis ini. */
    private void put(String k, boolean v) { Features.prefs(svc).edit().putBoolean(k, v).apply(); }

    private int mode() { return boost() ? 2 : Features.prefs(svc).getInt("game_mode", 2); }

    /** Keadaan berkesan: BOOST memaksa Prestasi + Jangan Ganggu + kunci kecerahan. */
    private void applyStates() {
        if (game != null) setGameMode(game, mode());
        boolean wantDnd = boost() || Features.on(svc, "game_dnd", true);
        boolean wantBright = boost() || Features.on(svc, "game_bright", false);
        if (wantDnd != dndOn) {
            dnd(wantDnd);
            // tanpa akses Jangan Ganggu, dnd() tidak berbuat apa-apa: jangan tunjuk sebagai hidup
            dndOn = wantDnd && svc.getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted();
        }
        if (wantBright != brightOn) { lockBrightness(wantBright); brightOn = wantBright; }
    }

    private WindowManager.LayoutParams lp(int gravity, int y) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = gravity;
        p.x = dp(10);
        p.y = y;
        // koordinat = koordinat skrin penuh; kawasan takuk kamera dielak sendiri (avoidCutout)
        p.setFitInsetsTypes(0);
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        return p;
    }

    private int dp(int v) { return Math.round(v * svc.getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp((int) radiusDp));
        return g;
    }

    private android.widget.ImageView icon(int res, int tint, int sizeDp) {
        android.widget.ImageView v = new android.widget.ImageView(svc);
        v.setImageResource(res);
        v.setImageTintList(android.content.res.ColorStateList.valueOf(tint));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    private TextView label(String t, int sp, int color, boolean bold) {
        TextView v = new TextView(svc);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        if (bold) v.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        return v;
    }

    private void gap(LinearLayout row, int dpW) { row.addView(new View(svc), new LinearLayout.LayoutParams(dp(dpW), 1)); }

    /**
     * Pil kecil (reka bentuk D): FPS, suhu, bateri. Sentuh = kad mini. Seret = alih ke mana-mana
     * (melekat ke tepi kiri/kanan bila dilepas). Seret hingga ke tepi skrin = sorok jadi tab nipis;
     * sentuh tab (atau tarik keluar) untuk papar semula. Kedudukan diingat untuk sesi seterusnya.
     */
    private void showHud() {
        if (hud != null) return;
        loadColors();
        pill = new LinearLayout(svc);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(9), dp(3), dp(9), dp(3));
        pill.setBackground(round(GLASS, 999));
        pill.setElevation(dp(4));
        hudDot = new View(svc);   // titik warna mod semasa (BOOST / Prestasi / Standard / Jimat)
        pill.addView(hudDot, new LinearLayout.LayoutParams(dp(7), dp(7)));
        gap(pill, 6);
        hudFps = label("--", 14, TEAL, true);
        pill.addView(hudFps);
        gap(pill, 6);
        hudTemp = label("", 10, DIM, false);
        pill.addView(hudTemp);
        gap(pill, 5);
        hudBatt = label("", 10, DIM, false);
        pill.addView(hudBatt);

        // tab: kawasan sentuh 22x60dp, bar nipis 6x44dp rapat ke tepi skrin
        tab = new android.widget.FrameLayout(svc);
        tabBar = new View(svc);
        tabBar.setElevation(dp(4));
        tab.addView(tabBar, new android.widget.FrameLayout.LayoutParams(dp(6), dp(44), Gravity.CENTER_VERTICAL));
        tab.setContentDescription(svc.getString(R.string.game_hud_show));

        android.widget.FrameLayout root = new android.widget.FrameLayout(svc) {
            @Override protected void onConfigurationChanged(android.content.res.Configuration c) {
                super.onConfigurationChanged(c);
                post(GameSpace.this::placeHud);   // putar skrin: kekal di sisi & ketinggian relatif yang sama
            }
        };
        root.setClipChildren(false);
        root.setPadding(dp(4), dp(4), dp(4), dp(4));   // ruang bayang
        root.addView(pill, new android.widget.FrameLayout.LayoutParams(-2, -2));
        root.addView(tab, new android.widget.FrameLayout.LayoutParams(dp(22), dp(60)));
        // navigasi gerak isyarat: tarik tab dari tepi tidak dikira sebagai gerak isyarat Kembali
        tab.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                v.setSystemGestureExclusionRects(java.util.Collections.singletonList(
                        new android.graphics.Rect(0, 0, r - l, b - t))));
        pill.setOnTouchListener(drag);
        tab.setOnTouchListener(drag);
        hudHidden = Features.prefs(svc).getBoolean(P_HIDDEN, false);
        applyHidden();
        hudLp = lp(Gravity.TOP | Gravity.START, dp(6));
        try { wm.addView(root, hudLp); hud = root; }
        catch (Exception e) { Log.w(TAG, "hud", e); hudLp = null; return; }
        placeHud();
        updateHud();
        tick.post(new Runnable() {
            @Override public void run() { if (hud == null) return; updateHud(); tick.postDelayed(this, 5000); }
        });
    }

    private void hideHud() {
        tick.removeCallbacksAndMessages(null);
        hideCard();
        removeView(hud);
        hud = null; pill = null; tab = null; tabBar = null; hudLp = null;
    }

    private boolean hudRight() { return Features.prefs(svc).getBoolean(P_RIGHT, false); }

    private void applyHidden() {
        pill.setVisibility(hudHidden ? View.GONE : View.VISIBLE);
        tab.setVisibility(hudHidden ? View.VISIBLE : View.GONE);
        boolean right = hudRight();
        android.widget.FrameLayout.LayoutParams bl = (android.widget.FrameLayout.LayoutParams) tabBar.getLayoutParams();
        bl.gravity = Gravity.CENTER_VERTICAL | (right ? Gravity.END : Gravity.START);
        tabBar.setLayoutParams(bl);
        GradientDrawable g = round(TEAL, 3);
        g.setAlpha(200);
        tabBar.setBackground(g);
    }

    private android.graphics.Rect screenBounds() { return wm.getCurrentWindowMetrics().getBounds(); }

    private int[] hudSize() {
        hud.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        return new int[]{hud.getMeasuredWidth(), hud.getMeasuredHeight()};
    }

    /** Letak panel ikut pilihan tersimpan: rapat ke sisi, Y relatif, elak takuk kamera. */
    private void placeHud() {
        if (hud == null || hudLp == null) return;
        android.graphics.Rect b = screenBounds();
        int[] sz = hudSize();
        int m = hudHidden ? 0 : dp(6);
        float fy = Features.prefs(svc).getFloat(P_Y, -1f);
        int x = hudRight() ? b.width() - sz[0] - m : m;
        int y = fy < 0 ? topInset() + dp(4) : Math.round(fy * b.height());
        y = Math.max(0, Math.min(y, b.height() - sz[1]));
        y = avoidCutout(x, y, sz[0], sz[1], b.height());
        moveHud(x, y, true);
    }

    /** Kedudukan asal (belum pernah diseret): di bawah bar status / takuk atas. */
    private int topInset() {
        try {
            return wm.getCurrentWindowMetrics().getWindowInsets().getInsetsIgnoringVisibility(
                    android.view.WindowInsets.Type.statusBars() | android.view.WindowInsets.Type.displayCutout()).top;
        } catch (Throwable t) { return dp(24); }
    }

    private android.animation.ValueAnimator snapAnim;

    private void moveHud(int x, int y, boolean animate) {
        if (hud == null || hudLp == null) return;
        if (snapAnim != null) snapAnim.cancel();
        if (!animate || !hud.isAttachedToWindow()) {
            hudLp.x = x; hudLp.y = y;
            try { wm.updateViewLayout(hud, hudLp); } catch (Exception ignored) { }
            return;
        }
        final int x0 = hudLp.x, y0 = hudLp.y;
        snapAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        snapAnim.setDuration(180);
        snapAnim.setInterpolator(new android.view.animation.DecelerateInterpolator());
        snapAnim.addUpdateListener(a -> {
            if (hud == null || hudLp == null) return;
            float f = (float) a.getAnimatedValue();
            hudLp.x = Math.round(x0 + (x - x0) * f);
            hudLp.y = Math.round(y0 + (y - y0) * f);
            try { wm.updateViewLayout(hud, hudLp); } catch (Exception ignored) { }
        });
        snapAnim.start();
    }

    /** Jangan bertindih takuk kamera (lancelot: titisan air; dalam landskap di tepi kiri/kanan). */
    private int avoidCutout(int x, int y, int w, int hh, int height) {
        try {
            android.view.DisplayCutout dc = wm.getCurrentWindowMetrics().getWindowInsets().getDisplayCutout();
            if (dc == null) return y;
            for (android.graphics.Rect r : dc.getBoundingRects()) {
                android.graphics.Rect c = new android.graphics.Rect(r);
                c.inset(-dp(6), -dp(6));
                if (!android.graphics.Rect.intersects(c, new android.graphics.Rect(x, y, x + w, y + hh))) continue;
                int below = c.bottom, above = c.top - hh;
                boolean fitsBelow = below + hh <= height, fitsAbove = above >= 0;
                if (fitsBelow && (!fitsAbove || below - y <= y - above)) y = below;
                else if (fitsAbove) y = above;
            }
        } catch (Throwable t) { Log.w(TAG, "takuk", t); }
        return y;
    }

    private void setHidden(boolean hide) {
        hudHidden = hide;
        Features.prefs(svc).edit().putBoolean(P_HIDDEN, hide).apply();
        if (hide) hideCard();
        if (pill != null) applyHidden();
        placeHud();
    }

    /** Seret pil/tab. Sentuh tanpa gerak = kad mini (pil) atau papar semula (tab). */
    private final View.OnTouchListener drag = new View.OnTouchListener() {
        private float rx, ry;
        private int sx, sy, ux;
        private boolean moved;

        @Override public boolean onTouch(View v, android.view.MotionEvent e) {
            if (hud == null || hudLp == null) return false;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (snapAnim != null) snapAnim.cancel();
                    rx = e.getRawX(); ry = e.getRawY();
                    sx = hudLp.x; sy = hudLp.y; ux = sx;
                    moved = false;
                    return true;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - rx, dy = e.getRawY() - ry;
                    if (!moved && Math.hypot(dx, dy) < android.view.ViewConfiguration.get(svc).getScaledTouchSlop()) return true;
                    if (!moved) { moved = true; hideCard(); }
                    android.graphics.Rect b = screenBounds();
                    int[] sz = {hud.getWidth(), hud.getHeight()};
                    ux = Math.round(sx + dx);   // tanpa had: untuk kesan "tolak melepasi tepi"
                    moveHud(Math.max(0, Math.min(Math.round(sx + dx), b.width() - sz[0])),
                            Math.max(0, Math.min(Math.round(sy + dy), b.height() - sz[1])), false);
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP: {
                    if (!moved) {
                        if (hudHidden) setHidden(false);
                        else if (card == null) showCard(); else hideCard();
                        return true;
                    }
                    android.graphics.Rect b = screenBounds();
                    int w = hud.getWidth();
                    boolean right = hudLp.x + w / 2f > b.width() / 2f;
                    // sorok: panel ditolak melepasi tepi skrin; papar: tab ditarik keluar jauh dari tepi
                    boolean pastEdge = ux < -dp(16) || ux > b.width() - w + dp(16);
                    boolean awayFromEdge = ux > dp(40) && ux < b.width() - w - dp(40);
                    boolean hide = hudHidden ? !awayFromEdge : pastEdge;
                    Features.prefs(svc).edit()
                            .putBoolean(P_RIGHT, right)
                            .putFloat(P_Y, b.height() > 0 ? hudLp.y / (float) b.height() : 0f)
                            .apply();
                    if (hide != hudHidden) setHidden(hide);
                    else { if (pill != null) applyHidden(); placeHud(); }
                    Log.i(TAG, "panel: " + (right ? "kanan" : "kiri") + (hide ? ", disorok" : ""));
                    return true;
                }
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (moved) placeHud();
                    return true;
                default:
                    return true;
            }
        }
    };

    private String modeName(int m) {
        return svc.getString(m == 2 ? R.string.game_mode_perf : m == 3 ? R.string.game_mode_saver : R.string.game_mode_standard);
    }

    private int audio() { return Math.max(0, Math.min(3, Features.prefs(svc).getInt("game_audio", 0))); }

    private String soundName() {
        int[] n = {R.string.game_snd_normal, R.string.game_snd_steps, R.string.game_snd_immersive, R.string.game_snd_off};
        return svc.getString(n[audio()]);
    }

    private void updatePanel() { updateHud(); }

    private void updateHud() {
        if (hud == null) return;
        int mk = modeKind();
        hudDot.setBackground(mk == K_SAVER ? outline(0, SAVER_LINE, 4) : round(mk == K_STD ? TEAL : mk == K_PERF ? PERF_FG : fg(mk), 4));
        hudFps.setText(fps >= 0 ? String.format(java.util.Locale.US, "%.0f", fps) : "--");
        Intent bi = svc.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        float temp = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        int lvl = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
        hudTemp.setText(String.format(java.util.Locale.US, "%.0f°", temp));
        hudTemp.setTextColor(temp >= 45 ? 0xFFFF6B5B : temp >= 41 ? AMBER : DIM);
        hudBatt.setText(lvl + "%");
        hudBatt.setTextColor(lvl <= 15 ? 0xFFFF6B5B : DIM);
    }

    // ---- kad: setiap jubin = ikon + NILAI + kapsyen; jalur perubahan di atas kad (draf yang dipilih)
    /** Jenis warna jubin/jalur. */
    private static final int K_OFF = 0, K_ON = 1, K_BOOST = 2, K_PERF = 3, K_STD = 4, K_SAVER = 5, K_REC = 6;
    private static final int CARD_TIMEOUT = 30_000;
    /** Rakaman kekal merah (amaran), selain itu ikut tema sistem. */
    private static final int REC_BG = 0xFF8C1D18, REC_FG = 0xFFFFDAD6;
    private final Handler bandH = new Handler(Looper.getMainLooper());
    private LinearLayout grid;
    private TextView band, info;
    private View hudDot;

    private int bg(int k) {
        switch (k) {
            case K_BOOST: return BOOST_BG;
            case K_PERF: return PERF_BG;
            case K_REC: return REC_BG;
            case K_ON: case K_STD: return CELL_ON;
            default: return CELL;
        }
    }

    private int fg(int k) {
        switch (k) {
            case K_BOOST: return BOOST_FG;
            case K_PERF: return PERF_FG;
            case K_REC: return REC_FG;
            case K_ON: case K_STD: return TEAL;
            case K_SAVER: return TXT;
            default: return TXT;
        }
    }

    private int modeKind() { return boost() ? K_BOOST : mode() == 2 ? K_PERF : mode() == 3 ? K_SAVER : K_STD; }

    private String onOff(boolean on) { return svc.getString(on ? R.string.game_val_on : R.string.game_val_off); }

    private String soundShort() {
        int[] n = {R.string.game_snd_short_normal, R.string.game_snd_short_steps,
                R.string.game_snd_short_immersive, R.string.game_snd_short_off};
        return svc.getString(n[audio()]);
    }

    /** Kedudukan dalam kitaran mod (Jimat -> Standard -> Prestasi). */
    private int modeIdx() { int m = mode(); return m == 3 ? 0 : m == 1 ? 1 : 2; }

    /**
     * Kad mini di bawah pil: grid 4x2 jubin. Tutup sendiri selepas 30 s tanpa sentuhan pada kad;
     * setiap sentuhan (termasuk ruang kosong kad) memulakan semula masa.
     */
    private void showCard() {
        if (card != null) return;
        loadColors();
        LinearLayout box = new LinearLayout(svc) {
            @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) armTimeout();
                return super.dispatchTouchEvent(e);
            }
        };
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(10), dp(10), dp(8));
        box.setClipChildren(false);   // jubin berdenyut melepasi barisnya
        box.setBackground(round(GLASS, 22));
        box.setElevation(dp(8));

        band = label("", 13, TXT, true);
        band.setPadding(dp(12), dp(7), dp(12), dp(7));
        band.setSingleLine(true);
        band.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.bottomMargin = dp(8);
        box.addView(band, blp);

        grid = new LinearLayout(svc);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        box.addView(grid);

        info = label("", 12, DIM, false);
        info.setGravity(Gravity.CENTER);
        info.setPadding(0, dp(8), 0, 0);
        info.setSingleLine(true);
        info.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(info, new LinearLayout.LayoutParams(-1, -2));
        buildTiles();

        try {
            // Dekat pil: di bawahnya (atau di atas jika tak muat), sejajar dengan sisi pil, dalam skrin
            WindowManager.LayoutParams clp = lp(Gravity.TOP | Gravity.START, dp(36));
            if (hud != null && hudLp != null && hud.isAttachedToWindow()) {
                android.graphics.Rect b = screenBounds();
                box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
                int cw = box.getMeasuredWidth(), ch = box.getMeasuredHeight();
                int px = hudLp.x, py = hudLp.y, pw = hud.getWidth(), ph = hud.getHeight();
                int x = hudRight() ? px + pw - cw : px;
                int y = py + ph + dp(4);
                if (y + ch > b.height()) y = py - ch - dp(4);
                clp.x = Math.max(0, Math.min(x, b.width() - cw));
                clp.y = Math.max(0, Math.min(y, b.height() - ch));
            }
            wm.addView(box, clp);
            card = box;
            armTimeout();
        } catch (Exception e) { Log.w(TAG, "kad", e); grid = null; band = null; info = null; }
    }

    private void armTimeout() {
        h.removeCallbacksAndMessages(null);
        h.postDelayed(this::hideCard, CARD_TIMEOUT);
    }

    /** Bina semula jubin dalam kad yang sama (tetingkap tidak dibuang: denyut & jalur kekal). */
    private void buildTiles() {
        if (grid == null) return;
        grid.removeAllViews();
        boolean b = boost();
        int mk = modeKind();
        boolean calls = Features.on(svc, "game_block_calls", false);
        boolean rec = ScreenRecorder.running;
        View[] t = {
            tile(R.drawable.ic_m_bolt, b ? K_BOOST : K_OFF, onOff(b), R.string.game_boost, 0, 0, v -> {
                put("game_boost", !boost());
                applyStates();
                changed(v, R.string.game_boost, onOff(boost()), boost() ? K_BOOST : K_OFF);
            }),
            tile(R.drawable.ic_m_speed, mk, b ? svc.getString(R.string.game_boost) : modeName(mode()),
                    R.string.game_cap_mode, 3, modeIdx(), v -> {
                if (boost()) put("game_boost", false);   // pilih mod sendiri = keluar BOOST
                int[] cyc = {3, 1, 2};
                int cur = Features.prefs(svc).getInt("game_mode", 2), i = 0;
                while (i < 3 && cyc[i] != cur) i++;
                Features.prefs(svc).edit().putInt("game_mode", cyc[(i + 1) % 3]).apply();
                applyStates();
                changed(v, R.string.game_cap_mode, modeName(mode()), modeKind());
            }),
            tile(R.drawable.ic_m_sound, audio() == 3 ? K_OFF : K_ON, soundShort(), R.string.game_card_sound, 4, audio(), v -> {
                Features.prefs(svc).edit().putInt("game_audio", (audio() + 1) % 4).apply();
                my.cusrom.assistant.sound.SoundEngine.get(svc).apply();
                changed(v, R.string.game_card_sound, soundShort(), audio() == 3 ? K_OFF : K_ON);
            }),
            tile(R.drawable.ic_m_dnd, dndOn ? K_ON : K_OFF, onOff(dndOn), R.string.game_btn_dnd, 0, 0, v -> {
                put("game_dnd", !dndOn);          // ikut apa yang kelihatan, bukan pref tersimpan
                if (boost()) put("game_boost", false);
                applyStates();
                changed(v, R.string.game_btn_dnd, onOff(dndOn), dndOn ? K_ON : K_OFF);
            }),
            tile(R.drawable.ic_m_call_off, calls ? K_ON : K_OFF,
                    svc.getString(calls ? R.string.game_val_blocked : R.string.game_val_allowed),
                    R.string.game_btn_calls, 0, 0, v -> {
                boolean nb = !Features.on(svc, "game_block_calls", false);
                put("game_block_calls", nb);
                try { ruleId(svc, svc.getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
                changed(v, R.string.game_btn_calls,
                        svc.getString(nb ? R.string.game_val_blocked : R.string.game_val_allowed), nb ? K_ON : K_OFF);
            }),
            tile(R.drawable.ic_m_camera, K_OFF, svc.getString(R.string.game_val_take), R.string.game_btn_screenshot, 0, 0, v -> {
                hideHud();   // pil & kad tidak masuk dalam tangkapan skrin
                h.postDelayed(() -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT), 300);
                new Handler(Looper.getMainLooper()).postDelayed(() -> { if (game != null && Features.on(svc, "game_panel", true)) showHud(); }, 1500);
            }),
            tile(R.drawable.ic_m_record, rec ? K_REC : K_OFF,
                    svc.getString(rec ? R.string.game_val_stop : R.string.game_val_start), R.string.game_btn_record, 0, 0, v -> {
                if (ScreenRecorder.running) {
                    ScreenRecorder.stop(svc);
                    hideCard();
                    return;
                }
                hideCard();
                try {
                    svc.startActivity(new Intent(svc, RecordActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception e) { Log.w(TAG, "rakam", e); }
            }),
            tile(R.drawable.ic_m_sun, brightOn ? K_ON : K_OFF,
                    svc.getString(brightOn ? R.string.game_val_locked : R.string.game_val_auto),
                    R.string.game_btn_bright, 0, 0, v -> {
                put("game_bright", !brightOn);
                if (boost()) put("game_boost", false);
                applyStates();
                changed(v, R.string.game_btn_bright,
                        svc.getString(brightOn ? R.string.game_val_locked : R.string.game_val_auto), brightOn ? K_ON : K_OFF);
            }),
        };
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(svc);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setClipChildren(false);
            row.setClipToPadding(false);
            if (r > 0) row.setPadding(0, dp(6), 0, 0);
            for (int c = 0; c < 4; c++) {
                if (c > 0) gap(row, 6);
                t[r * 4 + c].setTag(r * 4 + c);
                row.addView(t[r * 4 + c], new LinearLayout.LayoutParams(dp(74), dp(80)));
            }
            grid.addView(row);
        }
        info.setText((b ? svc.getString(R.string.game_boost) : modeName(mode())) + " · " + soundName());
    }

    /** Selepas jubin ditekan: bina semula, denyut jubin itu & tunjuk jalur "Kapsyen: Nilai" 1.5 s. */
    private void changed(View tapped, int capRes, String value, int kind) {
        int idx = tapped.getTag() instanceof Integer ? (Integer) tapped.getTag() : -1;
        buildTiles();
        updateHud();
        View nt = idx >= 0 ? grid.findViewWithTag(idx) : null;
        if (nt != null) {
            nt.animate().cancel();
            nt.setScaleX(1.09f); nt.setScaleY(1.09f);
            nt.animate().scaleX(1f).scaleY(1f).setDuration(220).start();
        }
        if (band == null) return;
        band.setText(svc.getString(R.string.game_band_fmt, svc.getString(capRes), value));
        band.setBackground(kind == K_SAVER ? outline(CELL, SAVER_LINE, 12) : round(bg(kind), 12));
        band.setTextColor(fg(kind));
        band.setVisibility(View.VISIBLE);
        band.setAlpha(0f);
        band.setTranslationY(-dp(4));
        band.animate().alpha(1f).translationY(0).setDuration(250).start();
        bandH.removeCallbacksAndMessages(null);
        bandH.postDelayed(() -> { if (band != null) band.setVisibility(View.GONE); }, 1500);
    }

    private GradientDrawable outline(int fill, int line, float radiusDp) {
        GradientDrawable g = round(fill, radiusDp);
        g.setStroke(dp(1), line);
        return g;
    }

    /** Jubin: ikon, NILAI (tebal, warna jenis), kapsyen kecil & titik kitaran (jika dots > 0). */
    private View tile(int iconRes, int kind, String value, int capRes, int dots, int at, java.util.function.Consumer<View> r) {
        LinearLayout q = new LinearLayout(svc);
        q.setOrientation(LinearLayout.VERTICAL);
        q.setGravity(Gravity.CENTER);
        q.setPadding(dp(3), dp(4), dp(3), dp(4));
        q.setBackground(kind == K_SAVER ? outline(CELL, SAVER_LINE, 16) : round(bg(kind), 16));
        int tint = kind == K_OFF ? DIM : fg(kind);
        q.addView(icon(iconRes, kind == K_OFF ? TXT : tint, 22));
        TextView v = label(value, 12, kind == K_OFF ? TXT : tint, true);
        // nilai panjang ("Performance", "Tapak kaki") dikecilkan hingga 9sp supaya muat dalam jubin
        float avail = dp(74) - dp(6);
        for (float sp = 12f; sp >= 9f; sp -= 0.5f) {
            v.setTextSize(sp);
            if (v.getPaint().measureText(value) <= avail) break;
        }
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0, dp(4), 0, 0);
        q.addView(v, new LinearLayout.LayoutParams(-1, -2));
        String cap = svc.getString(capRes);
        TextView c = label(cap, 10, DIM, false);
        c.setSingleLine(true);
        c.setEllipsize(android.text.TextUtils.TruncateAt.END);
        c.setGravity(Gravity.CENTER);
        c.setPadding(0, dp(2), 0, 0);
        q.addView(c, new LinearLayout.LayoutParams(-1, -2));
        if (dots > 0) {
            LinearLayout d = new LinearLayout(svc);
            d.setGravity(Gravity.CENTER);
            d.setPadding(0, dp(3), 0, 0);
            for (int i = 0; i < dots; i++) {
                View dot = new View(svc);
                dot.setBackground(round(i == at ? (kind == K_OFF || kind == K_SAVER ? TXT : tint) : CELL_ON, 3));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(i == at ? 10 : 4), dp(4));
                if (i > 0) p.leftMargin = dp(3);
                d.addView(dot, p);
            }
            q.addView(d, new LinearLayout.LayoutParams(-1, -2));
        }
        q.setContentDescription(cap + ": " + value);
        q.setOnClickListener(r::accept);
        return q;
    }

    private void hideCard() {
        h.removeCallbacksAndMessages(null);
        bandH.removeCallbacksAndMessages(null);
        removeView(card);
        card = null;
        grid = null; band = null; info = null;
    }

    private void hidePanel() { hideCard(); }

    private void removeView(View v) {
        if (v == null) return;
        try { wm.removeView(v); } catch (Exception ignored) { }
    }
}
