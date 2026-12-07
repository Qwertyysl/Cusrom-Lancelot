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
    private View handle, panel;
    private TextView fpsView, infoView;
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
        setGameMode(pkg, Features.prefs(svc).getInt("game_mode", 2 /* PERFORMANCE */));
        if (Features.on(svc, "game_dnd", true)) dnd(true);
        if (Features.on(svc, "game_bright", false)) lockBrightness(true);
        if (Features.on(svc, "game_panel", true)) showHandle();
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
        hidePanel();
        removeView(handle); handle = null;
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

    // ---------------------------------------------------------------- panel terapung
    private WindowManager.LayoutParams lp(int w, int hgt, int gravity) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, hgt,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = gravity;
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        return p;
    }

    private int dp(int v) { return Math.round(v * svc.getResources().getDisplayMetrics().density); }

    private void showHandle() {
        if (handle != null) return;
        View v = new View(svc);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x99FFFFFF);
        g.setCornerRadius(dp(3));
        v.setBackground(g);
        v.setOnClickListener(x -> { if (panel == null) showPanel(); else hidePanel(); });
        WindowManager.LayoutParams p = lp(dp(6), dp(56), Gravity.START | Gravity.CENTER_VERTICAL);
        try { wm.addView(v, p); handle = v; } catch (Exception e) { Log.w(TAG, "handle", e); }
    }

    private void showPanel() {
        LinearLayout box = new LinearLayout(svc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE6202124);
        bg.setCornerRadius(dp(18));
        box.setBackground(bg);
        fpsView = text(box, 22);
        infoView = text(box, 13);
        LinearLayout row = new LinearLayout(svc);
        row.addView(btn(svc.getString(R.string.game_btn_screenshot), () -> { hidePanel(); h.postDelayed(() ->
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT), 300); }));
        row.addView(btn(svc.getString(R.string.game_btn_record), () -> { hidePanel(); svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS); }));
        box.addView(row);
        LinearLayout row2 = new LinearLayout(svc);
        int[] modes = {R.string.game_mode_saver, R.string.game_mode_standard, R.string.game_mode_perf};
        int[] ids = {3, 1, 2};
        for (int i = 0; i < 3; i++) {
            final int m = ids[i];
            row2.addView(btn(svc.getString(modes[i]), () -> {
                Features.prefs(svc).edit().putInt("game_mode", m).apply();
                if (game != null) setGameMode(game, m);
                updatePanel();
            }));
        }
        box.addView(row2);
        // Bunyi game: tekan untuk kitar Ikut Bunyi -> Tapak kaki -> Imersif -> Tanpa kesan
        LinearLayout row3 = new LinearLayout(svc);
        final Button[] sb = new Button[1];
        sb[0] = btn(soundLabel(), () -> {
            int m = (Features.prefs(svc).getInt("game_audio", 0) + 1) % 4;
            Features.prefs(svc).edit().putInt("game_audio", m).apply();
            my.cusrom.assistant.sound.SoundEngine.get(svc).apply();
            sb[0].setText(soundLabel());
            h.removeCallbacksAndMessages(null);
            h.postDelayed(this::hidePanel, 8000);
        });
        row3.addView(sb[0]);
        box.addView(row3);
        try {
            wm.addView(box, lp(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    Gravity.START | Gravity.CENTER_VERTICAL));
            panel = box;
            updatePanel();
            h.postDelayed(this::hidePanel, 8000);
        } catch (Exception e) { Log.w(TAG, "panel", e); }
    }

    private String soundLabel() {
        int[] n = {R.string.game_snd_normal, R.string.game_snd_steps, R.string.game_snd_immersive, R.string.game_snd_off};
        int m = Math.max(0, Math.min(3, Features.prefs(svc).getInt("game_audio", 0)));
        return "♪ " + svc.getString(n[m]);
    }

    private TextView text(LinearLayout box, int size) {
        TextView t = new TextView(svc);
        t.setTextColor(Color.WHITE);
        t.setTextSize(size);
        box.addView(t);
        return t;
    }

    private Button btn(String label, Runnable r) {
        Button b = new Button(svc, null, android.R.attr.borderlessButtonStyle);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private void updatePanel() {
        if (panel == null) return;
        fpsView.setText(fps >= 0 ? String.format("%.0f FPS", fps) : "FPS: …");
        android.content.Intent bi = svc.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        float temp = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        int lvl = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
        int mode = Features.prefs(svc).getInt("game_mode", 2);
        String m = svc.getString(mode == 2 ? R.string.game_mode_perf : mode == 3 ? R.string.game_mode_saver : R.string.game_mode_standard);
        infoView.setText(svc.getString(R.string.game_info, lvl, temp, m));
    }

    private void hidePanel() {
        h.removeCallbacksAndMessages(null);
        removeView(panel);
        panel = null;
    }

    private void removeView(View v) {
        if (v == null) return;
        try { wm.removeView(v); } catch (Exception ignored) { }
    }
}
