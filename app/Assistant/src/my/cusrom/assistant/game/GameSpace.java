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
        try { my.cusrom.assistant.charge.ChargeGuard.get(svc).setGame(true); } catch (Throwable t) { Log.w(TAG, "bypass", t); }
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
        try { my.cusrom.assistant.charge.ChargeGuard.get(svc).setGame(false); } catch (Throwable t) { Log.w(TAG, "bypass", t); }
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

    // ---------------------------------------------------------------- pil penjuru + kad mini (reka bentuk D + G)
    // Warna ikut tema sistem (Monet), sentiasa tona gelap kerana di atas game. Dimuat setiap kali dipapar.
    private int TEAL, AMBER, BOOST_BG, BOOST_FG, GLASS, CELL, CELL_ON, TXT, DIM;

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
    }
    private final Handler tick = new Handler(Looper.getMainLooper());
    private LinearLayout hud;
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
        p.x = dp(10);   // jarak dari tepi kiri (untuk graviti tengah: anjakan dari tengah)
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

    /** Pil kecil di penjuru kiri atas (reka bentuk D): FPS, suhu, bateri. Sentuh untuk kad mini. */
    private void showHud() {
        if (hud != null) return;
        loadColors();
        LinearLayout pill = new LinearLayout(svc);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(9), dp(3), dp(9), dp(3));
        pill.setBackground(round(GLASS, 999));
        pill.setElevation(dp(4));
        hudFps = label("--", 14, TEAL, true);
        pill.addView(hudFps);
        gap(pill, 6);
        hudTemp = label("", 10, DIM, false);
        pill.addView(hudTemp);
        gap(pill, 5);
        hudBatt = label("", 10, DIM, false);
        pill.addView(hudBatt);
        pill.setOnClickListener(x -> { if (card == null) showCard(); else hideCard(); });
        try { wm.addView(pill, lp(Gravity.TOP | Gravity.START, dp(6))); hud = pill; }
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

    private int audio() { return Math.max(0, Math.min(3, Features.prefs(svc).getInt("game_audio", 0))); }

    private String soundName() {
        int[] n = {R.string.game_snd_normal, R.string.game_snd_steps, R.string.game_snd_immersive, R.string.game_snd_off};
        return svc.getString(n[audio()]);
    }

    private void updatePanel() { updateHud(); }

    private void updateHud() {
        if (hud == null) return;
        hudFps.setText(fps >= 0 ? String.format(java.util.Locale.US, "%.0f", fps) : "--");
        Intent bi = svc.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        float temp = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        int lvl = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
        hudTemp.setText(String.format(java.util.Locale.US, "%.0f°", temp));
        hudTemp.setTextColor(temp >= 45 ? 0xFFFF6B5B : temp >= 41 ? AMBER : DIM);
        hudBatt.setText(lvl + "%");
        hudBatt.setTextColor(lvl <= 15 ? 0xFFFF6B5B : DIM);
    }

    /**
     * Kad mini (reka bentuk G) di bawah pil: grid 4x2 ikon tanpa label + satu baris mod semasa.
     * Ikon berwarna = hidup. Tutup sendiri selepas 6 s; setiap sentuhan melanjutkan masa.
     */
    private void showCard() {
        if (card != null) return;
        loadColors();
        LinearLayout box = new LinearLayout(svc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(10), dp(10), dp(8));
        box.setBackground(round(GLASS, 22));
        box.setElevation(dp(8));

        boolean b = boost();
        int m = mode(), a = audio();
        boolean calls = Features.on(svc, "game_block_calls", false);
        View[] t = {
            tile(R.drawable.ic_m_bolt, b ? 2 : 0, () -> {
                put("game_boost", !boost());
                applyStates();
                refreshCard();
            }),
            tile(R.drawable.ic_m_speed, m == 2 ? 3 : m == 3 ? 0 : 1, () -> {
                if (boost()) put("game_boost", false);   // pilih mod sendiri = keluar BOOST
                int[] cyc = {3, 1, 2};
                int cur = Features.prefs(svc).getInt("game_mode", 2), i = 0;
                while (i < 3 && cyc[i] != cur) i++;
                Features.prefs(svc).edit().putInt("game_mode", cyc[(i + 1) % 3]).apply();
                applyStates();
                refreshCard();
            }),
            tile(R.drawable.ic_m_sound, a == 3 ? 0 : 1, () -> {
                Features.prefs(svc).edit().putInt("game_audio", (audio() + 1) % 4).apply();
                my.cusrom.assistant.sound.SoundEngine.get(svc).apply();
                refreshCard();
            }),
            tile(R.drawable.ic_m_dnd, dndOn ? 1 : 0, () -> {
                put("game_dnd", !dndOn);          // ikut apa yang kelihatan, bukan pref tersimpan
                if (boost()) put("game_boost", false);
                applyStates();
                refreshCard();
            }),
            tile(R.drawable.ic_m_call_off, calls ? 1 : 0, () -> {
                put("game_block_calls", !Features.on(svc, "game_block_calls", false));
                try { ruleId(svc, svc.getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
                refreshCard();
            }),
            tile(R.drawable.ic_m_camera, 0, () -> {
                hideHud();   // pil & kad tidak masuk dalam tangkapan skrin
                h.postDelayed(() -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT), 300);
                new Handler(Looper.getMainLooper()).postDelayed(() -> { if (game != null && Features.on(svc, "game_panel", true)) showHud(); }, 1500);
            }),
            tile(R.drawable.ic_m_record, 0, () -> {
                hideCard();
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
            }),
            tile(R.drawable.ic_m_sun, brightOn ? 1 : 0, () -> {
                put("game_bright", !brightOn);
                if (boost()) put("game_boost", false);
                applyStates();
                refreshCard();
            }),
        };
        int[] desc = {R.string.game_boost, R.string.game_card_perf, R.string.game_card_sound, R.string.game_btn_dnd,
                R.string.game_btn_calls, R.string.game_btn_screenshot, R.string.game_btn_record, R.string.game_btn_bright};
        for (int i = 0; i < t.length; i++) {
            String d = svc.getString(desc[i]);
            t[i].setContentDescription(d);
            // label kecil di bawah ikon (butang 60x64 dp; dahulu 34 dp tanpa label)
            TextView l = label(d, 10, DIM, false);
            l.setSingleLine(true);
            l.setEllipsize(android.text.TextUtils.TruncateAt.END);
            l.setGravity(Gravity.CENTER);
            l.setPadding(dp(2), dp(4), dp(2), 0);
            ((LinearLayout) t[i]).addView(l, new LinearLayout.LayoutParams(-1, -2));
        }
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(svc);
            row.setOrientation(LinearLayout.HORIZONTAL);
            if (r > 0) row.setPadding(0, dp(6), 0, 0);
            for (int c = 0; c < 4; c++) {
                if (c > 0) gap(row, 6);
                row.addView(t[r * 4 + c], new LinearLayout.LayoutParams(dp(60), dp(64)));
            }
            box.addView(row);
        }
        TextView info = label((b ? svc.getString(R.string.game_boost) : modeName(m)) + " · " + soundName(), 12, DIM, false);
        info.setGravity(Gravity.CENTER);
        info.setPadding(0, dp(8), 0, 0);
        info.setSingleLine(true);
        info.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(info, new LinearLayout.LayoutParams(-1, -2));

        try {
            // Tepat di bawah pil (kedudukan sebenar pil pada skrin): dahulu y tetap 36 dp sedangkan
            // pil ditolak ke bawah bar status -> kad menindih pil.
            WindowManager.LayoutParams clp = lp(Gravity.TOP | Gravity.START, dp(36));
            if (hud != null && hud.isAttachedToWindow()) {
                int[] at = new int[2];
                hud.getLocationOnScreen(at);
                clp.setFitInsetsTypes(0);
                clp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                clp.x = at[0];
                clp.y = at[1] + hud.getHeight() + dp(8);
            }
            wm.addView(box, clp);
            card = box;
            h.removeCallbacksAndMessages(null);
            h.postDelayed(this::hideCard, 6000);
        } catch (Exception e) { Log.w(TAG, "kad", e); }
    }

    /** Bina semula kad selepas perubahan (kad kecil) & lanjutkan masa tutup. */
    private void refreshCard() {
        hideCard();
        showCard();
        updateHud();
    }

    /** Petak ikon. state: 0 = mati, 1 = hidup (teal), 2 = BOOST (gradien jingga), 3 = Prestasi (amber). */
    private View tile(int iconRes, int state, Runnable r) {
        LinearLayout q = new LinearLayout(svc);
        q.setOrientation(LinearLayout.VERTICAL);
        q.setGravity(Gravity.CENTER);
        int tint;
        if (state == 2) {
            q.setBackground(round(BOOST_BG, 16));
            tint = BOOST_FG;
        } else {
            q.setBackground(round(state == 0 ? CELL : CELL_ON, 16));
            tint = state == 3 ? AMBER : state == 1 ? TEAL : TXT;
        }
        q.addView(icon(iconRes, tint, 24));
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
