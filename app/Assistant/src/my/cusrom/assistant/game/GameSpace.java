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
import android.widget.Button;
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
    /** Mod kecerahan asal disimpan juga dalam prefs supaya boleh dipulihkan jika proses mati semasa game. */
    private static final String KEY_SAVED_BRIGHT = "game_saved_bright_mode";

    public GameSpace(AccessibilityService s) {
        svc = s;
        wm = s.getSystemService(WindowManager.class);
        recoverStaleState();
    }

    /**
     * Dipanggil bila servis pembantu bersambung (tiada game aktif lagi): bersihkan keadaan yang
     * tersangkut jika proses mati semasa bermain (bendera game & mod kecerahan).
     */
    private void recoverStaleState() {
        gameFlag(false);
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

    public static boolean isGame(Context c, String pkg) {
        if (Features.set(c, "games").contains(pkg)) return true;
        if (Features.set(c, "not_games").contains(pkg)) return false;
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            return ai.category == ApplicationInfo.CATEGORY_GAME;
        } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    public void onForeground(String pkg) {
        if (!Features.on(svc, "game_enabled", true)) { if (game != null) end(); return; }
        if (isGame(svc, pkg)) {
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
    }

    /** Jeda screenshot 3 jari (servis sistem) semasa bermain — kawalan 3 jari game tak terganggu. */
    private void gameFlag(boolean on) {
        try { android.provider.Settings.Secure.putInt(svc.getContentResolver(), "cusrom_game_active", on ? 1 : 0); }
        catch (Throwable t) { Log.w(TAG, "gameFlag", t); }
    }

    private void end() {
        Log.i(TAG, "tamat: " + game);
        dnd(false);
        lockBrightness(false);
        dndOn = false; brightOn = false;
        hideHud();
        stopFps();
        gameFlag(false);
        sound(false);
        game = null;
    }

    public void stop() { if (game != null) end(); }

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

    // ---------------------------------------------------------------- HUD atas + kad (reka bentuk B + BOOST)
    private static final int TEAL = 0xFF3DD6C4, AMBER = 0xFFF2B33D, ORANGE = 0xFFE5763A,
            GLASS = 0xE00E1116, CELL = 0xFF232830, CELL_ON = 0xFF1F3B38, TXT = 0xFFE8ECF1, DIM = 0xFF9AA4B2;
    private final Handler tick = new Handler(Looper.getMainLooper());
    private LinearLayout hud;
    private TextView hudFps, hudTemp, hudBatt, hudMode;
    private android.widget.ImageView hudBolt;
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
        p.y = y;
        // jangan sekali-kali di kawasan takuk kamera (lancelot: titisan air tengah atas)
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;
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

    /** Pil kecil di tengah atas: FPS, suhu, bateri, mod. Sentuh untuk kad penuh. */
    private void showHud() {
        if (hud != null) return;
        LinearLayout pill = new LinearLayout(svc);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(14), dp(6), dp(14), dp(6));
        pill.setBackground(round(GLASS, 999));
        hudFps = label("--", 16, TEAL, true);
        pill.addView(hudFps);
        gap(pill, 4);
        pill.addView(label("FPS", 11, DIM, false));
        gap(pill, 12);
        pill.addView(icon(R.drawable.ic_m_thermo, DIM, 14));
        hudTemp = label("", 12, TXT, false);
        pill.addView(hudTemp);
        gap(pill, 10);
        pill.addView(icon(R.drawable.ic_m_battery, DIM, 14));
        hudBatt = label("", 12, TXT, false);
        pill.addView(hudBatt);
        gap(pill, 10);
        hudBolt = icon(R.drawable.ic_m_bolt, AMBER, 14);
        pill.addView(hudBolt);
        hudMode = label("", 12, AMBER, true);
        pill.addView(hudMode);
        pill.setOnClickListener(x -> { if (card == null) showCard(); else hideCard(); });
        try { wm.addView(pill, lp(Gravity.TOP | Gravity.CENTER_HORIZONTAL, dp(8))); hud = pill; }
        catch (Exception e) { Log.w(TAG, "hud", e); return; }
        updateHud();
        tick.post(new Runnable() {
            @Override public void run() { if (hud == null) return; updateHud(); tick.postDelayed(this, 5000); }
        });
    }

    private void hideHud() {
        tick.removeCallbacksAndMessages(null);
        hideCard();
        removeView(hud);
        hud = null;
    }

    private String modeName(int m) {
        return svc.getString(m == 2 ? R.string.game_mode_perf : m == 3 ? R.string.game_mode_saver : R.string.game_mode_standard);
    }

    private String soundName() {
        int[] n = {R.string.game_snd_normal, R.string.game_snd_steps, R.string.game_snd_immersive, R.string.game_snd_off};
        return svc.getString(n[Math.max(0, Math.min(3, Features.prefs(svc).getInt("game_audio", 0)))]);
    }

    private void updatePanel() { updateHud(); }

    private void updateHud() {
        if (hud == null) return;
        hudFps.setText(fps >= 0 ? String.format(java.util.Locale.US, "%.0f", fps) : "--");
        Intent bi = svc.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        float temp = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        int lvl = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
        hudTemp.setText(String.format(java.util.Locale.US, " %.0f°C", temp));
        hudTemp.setTextColor(temp >= 45 ? 0xFFFF6B5B : temp >= 41 ? AMBER : TXT);
        hudBatt.setText(" " + lvl + "%");
        int m = mode();
        boolean hot = boost() || m == 2;
        hudMode.setText(" " + (boost() ? svc.getString(R.string.game_boost) : modeName(m)));
        hudMode.setTextColor(hot ? AMBER : TXT);
        hudBolt.setImageTintList(android.content.res.ColorStateList.valueOf(hot ? AMBER : DIM));
    }

    /** Kad di bawah pil: BOOST, Prestasi, Bunyi, butang pantas Material. Tutup sendiri selepas 8 s. */
    private void showCard() {
        if (card != null) return;
        LinearLayout box = new LinearLayout(svc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(12), dp(12), dp(10));
        box.setBackground(round(GLASS, 20));
        box.setMinimumWidth(dp(320));

        // BOOST
        LinearLayout b = new LinearLayout(svc);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        boolean on = boost();
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                on ? new int[]{AMBER, ORANGE} : new int[]{CELL, CELL});
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        int fg = on ? 0xFF2A1503 : TXT;
        b.addView(icon(R.drawable.ic_m_bolt, on ? 0xFF2A1503 : AMBER, 22));
        gap(b, 8);
        LinearLayout bt = new LinearLayout(svc);
        bt.setOrientation(LinearLayout.VERTICAL);
        bt.addView(label(svc.getString(R.string.game_boost), 15, fg, true));
        TextView bs = label(svc.getString(R.string.game_boost_sub), 11, on ? 0xCC2A1503 : DIM, false);
        bs.setPadding(0, dp(3), 0, 0);
        bt.addView(bs);
        b.addView(bt, new LinearLayout.LayoutParams(0, -2, 1));
        TextView st = label(svc.getString(on ? R.string.state_on : R.string.state_off), 11, fg, true);
        st.setPadding(dp(10), dp(4), dp(10), dp(4));
        st.setBackground(round(on ? 0x2E000000 : 0xFF2E343D, 999));
        b.addView(st);
        b.setOnClickListener(x -> {
            put("game_boost", !boost());
            applyStates();
            refreshCard();
        });
        box.addView(b, new LinearLayout.LayoutParams(-1, -2));

        // Prestasi + Bunyi (sentuh untuk kitar)
        LinearLayout two = new LinearLayout(svc);
        two.setPadding(0, dp(8), 0, 0);
        two.addView(cell(svc.getString(R.string.game_card_perf), modeName(mode()), R.drawable.ic_m_bolt,
                boost() ? AMBER : (mode() == 2 ? AMBER : TXT), () -> {
                    if (boost()) put("game_boost", false);   // pilih mod sendiri = keluar BOOST
                    int[] cyc = {3, 1, 2};
                    int cur = Features.prefs(svc).getInt("game_mode", 2), i = 0;
                    while (i < 3 && cyc[i] != cur) i++;
                    Features.prefs(svc).edit().putInt("game_mode", cyc[(i + 1) % 3]).apply();
                    applyStates();
                    refreshCard();
                }), new LinearLayout.LayoutParams(0, -2, 1));
        gap(two, 8);
        two.addView(cell(svc.getString(R.string.game_card_sound), soundName(), R.drawable.ic_m_eq, TEAL, () -> {
            int m = (Features.prefs(svc).getInt("game_audio", 0) + 1) % 4;
            Features.prefs(svc).edit().putInt("game_audio", m).apply();
            my.cusrom.assistant.sound.SoundEngine.get(svc).apply();
            refreshCard();
        }), new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(two);

        // Butang pantas
        LinearLayout row = new LinearLayout(svc);
        row.setPadding(0, dp(10), 0, 0);
        row.addView(quick(R.drawable.ic_m_dnd, R.string.game_btn_dnd, dndOn, () -> {
            put("game_dnd", !dndOn);          // ikut apa yang kelihatan, bukan pref tersimpan
            if (boost()) put("game_boost", false);
            applyStates();
            refreshCard();
        }), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(quick(R.drawable.ic_m_call_off, R.string.game_btn_calls, Features.on(svc, "game_block_calls", false), () -> {
            put("game_block_calls", !Features.on(svc, "game_block_calls", false));
            try { ruleId(svc, svc.getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
            refreshCard();
        }), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(quick(R.drawable.ic_m_camera, R.string.game_btn_screenshot, false, () -> {
            hideHud();   // pil tidak masuk dalam tangkapan skrin
            h.postDelayed(() -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT), 300);
            new Handler(Looper.getMainLooper()).postDelayed(() -> { if (game != null && Features.on(svc, "game_panel", true)) showHud(); }, 1500);
        }), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(quick(R.drawable.ic_m_record, R.string.game_btn_record, false, () -> {
            hideCard();
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
        }), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(quick(R.drawable.ic_m_sun, R.string.game_btn_bright, brightOn, () -> {
            put("game_bright", !brightOn);
            if (boost()) put("game_boost", false);
            applyStates();
            refreshCard();
        }), new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(row, new LinearLayout.LayoutParams(-1, -2));

        try {
            wm.addView(box, lp(Gravity.TOP | Gravity.CENTER_HORIZONTAL, dp(52)));
            card = box;
            h.removeCallbacksAndMessages(null);
            h.postDelayed(this::hideCard, 8000);
        } catch (Exception e) { Log.w(TAG, "kad", e); }
    }

    /** Bina semula kad selepas perubahan (ringkas; kad kecil) & lanjutkan masa tutup. */
    private void refreshCard() {
        hideCard();
        showCard();
        updateHud();
    }

    private View cell(String title, String value, int iconRes, int valueColor, Runnable r) {
        LinearLayout c = new LinearLayout(svc);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(10), dp(8), dp(10), dp(8));
        c.setBackground(round(CELL, 12));
        TextView t = label(title.toUpperCase(java.util.Locale.ROOT), 9, DIM, false);
        t.setLetterSpacing(0.08f);
        c.addView(t);
        LinearLayout v = new LinearLayout(svc);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(0, dp(4), 0, 0);
        v.addView(icon(iconRes, valueColor, 16));
        gap(v, 4);
        v.addView(label(value, 13, valueColor, true));
        c.addView(v);
        c.setOnClickListener(x -> r.run());
        return c;
    }

    private View quick(int iconRes, int text, boolean active, Runnable r) {
        LinearLayout q = new LinearLayout(svc);
        q.setOrientation(LinearLayout.VERTICAL);
        q.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout circle = new LinearLayout(svc);
        circle.setGravity(Gravity.CENTER);
        circle.setBackground(round(active ? CELL_ON : CELL, 12));
        circle.addView(icon(iconRes, active ? TEAL : TXT, 18));
        q.addView(circle, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView t = label(svc.getString(text), 10, active ? TEAL : DIM, false);
        t.setPadding(0, dp(4), 0, 0);
        t.setSingleLine(true);
        q.addView(t);
        q.setOnClickListener(x -> r.run());
        return q;
    }

    private void hideCard() {
        h.removeCallbacksAndMessages(null);
        removeView(card);
        card = null;
    }

    private void hidePanel() { hideCard(); }

    private void removeView(View v) {
        if (v == null) return;
        try { wm.removeView(v); } catch (Exception ignored) { }
    }
}
