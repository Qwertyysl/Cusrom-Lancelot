package com.android.server.cusrom;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.provider.Settings;
import android.util.Slog;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import com.android.server.SystemService;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Screenshot "leret 3 jari ke bawah" (seperti MIUI/OxygenOS), berjalan dalam system_server.
 *
 * Dimulakan oleh SystemServer melalui config_deviceSpecificSystemServices (overlay CusRom) —
 * tiada kod Android asal diubah. Ia hanya MEMERHATI sentuhan (PointerEventListener WindowManager,
 * mekanisme sama yang digunakan gerak isyarat sistem) dan menyuntik KEYCODE_SYSRQ, yang
 * PhoneWindowManager tukar kepada screenshot biasa (bunyi, pratonton & simpan seperti biasa).
 * Sebarang ralat di sini hanya dilog; SystemServer menangkap ralat permulaan (reportWtf).
 */
public final class CusRomGestureService extends SystemService {
    static final String TAG = "CusRomGesture";
    static final String KEY_ON = "cusrom_three_finger_screenshot";
    static final String KEY_GAME = "cusrom_game_active";
    static final String KEY_READY = "cusrom_gesture_service";
    /** Mod PC (Assistant) menulis tetapan ini; 1 = mod desktop dihidupkan. */
    static final String KEY_PC = "override_desktop_mode_features";
    /** Phone layak mod desktop hanya bila "false" (dibaca SystemUI/WM semasa boot). */
    static final String PROP_DESKTOP = "persist.wm.debug.desktop_mode_enforce_device_restrictions";
    /**
     * Assistant minta Mod PC digunakan tanpa reboot penuh: "ui:<masa>" = mula semula SystemUI +
     * launcher (kedua-duanya baca prop sekali per proses); "soft:<masa>" = mula semula lembut
     * system_server (semua app ditutup, konsisten penuh). system_server sendiri baca prop sekali
     * (DesktopModeHelper static) -> mod "ui" sedikit kurang lengkap sehingga boot seterusnya.
     */
    static final String KEY_PC_APPLY = "cusrom_pc_apply";
    /**
     * Permintaan Assistant (Mod PC): beri akses pemberitahuan kepada pendengar CusRom sahaja.
     * MANAGE_NOTIFICATION_LISTENERS ialah signature|installer, jadi app sistem tak boleh beri
     * sendiri; system_server boleh. Komponen dikod tetap -> app lain tak boleh guna jalan ini.
     */
    static final String KEY_NLS = "cusrom_nls_grant";
    static final android.content.ComponentName NLS = new android.content.ComponentName(
            "my.cusrom.assistant", "my.cusrom.assistant.pc.shell.NotifListener");
    /**
     * Mod Tablet (tanpa restart): Assistant tulis ketumpatan sasaran (dpi; 0 = asal). Servis ini
     * memanggil WMS.setForcedDisplayDensityForUser dalam proses (uid sistem) — konfigurasi baharu
     * dihantar terus ke SystemUI/launcher/app (lebar terkecil >= 600dp = susun atur tablet + bar tugas).
     */
    static final String KEY_TABLET_DENSITY = "cusrom_tablet_density";

    private Handler handler;
    private volatile GameScaler gameScaler;
    private volatile RefreshRate hz;
    /** Untuk mencuri sentuhan 3 jari daripada app (supaya skrin tidak meleret). */
    private volatile GestureMonitor gmon;
    /** Pusat Kawalan CusRom (leret dari kanan atas). */
    private volatile ControlCentre cc;
    private volatile boolean pcOn;
    /** Kunci diagnostik build lama; dikosongkan setiap boot (status kini dalam logcat sahaja). */
    static final String KEY_STAGE = "cusrom_gesture_stage";
    static final String KEY_ERROR = "cusrom_gesture_error";
    /** Pemerhati Mod PC sedia (bebas daripada pendaftaran sentuhan 3 jari). */
    static final String KEY_PC_READY = "cusrom_pc_service";
    private volatile boolean enabled = true, inGame;
    private float threshold, slop;    // jarak leret / slop sebelum mencuri sentuhan (px)

    // keadaan gerak isyarat (dipanggil pada satu thread input sahaja)
    private boolean tracking, fired;
    private long downTime;
    private final float[] startY = new float[3], startX = new float[3];

    public CusRomGestureService(Context context) {
        super(context);
        stage("dimuatkan");
    }

    @Override
    public void onStart() {
        HandlerThread t = new HandlerThread(TAG);
        t.start();
        handler = new Handler(t.getLooper());
        // Sebelum SystemUI bermula: garis "app handle" (mod desktop) hanya bila Mod PC dihidupkan
        syncDesktopProp();
        stage("mula");
    }

    /** Catat peringkat ke prop sistem (kekal walaupun buffer log berpusing) + buffer log "system". */
    /** Laluan pendaftaran yang berjaya (untuk status). */
    private static volatile String sVia = "?";

    private static void stage(String s) {
        if (s.startsWith("daftar: ")) sVia = s.substring(8);
        try { Slog.i(TAG, s); } catch (Throwable ignored) { }
    }

    private static void fail(String where, Throwable e) {
        try { Slog.e(TAG, where, e); } catch (Throwable ignored) { }
    }

    /**
     * Mod desktop Android 17 tidak boleh dimatikan melalui override_desktop_mode_features bila
     * phone layak; jadi kelayakan (prop persist) diikat pada suis Mod PC. Berkesan selepas reboot.
     */
    private void syncDesktopProp() {
        try {
            boolean pc = Settings.Global.getInt(getContext().getContentResolver(), KEY_PC, -1) == 1;
            pcOn = pc;
            String want = pc ? "false" : "true";
            if (!want.equals(SystemProperties.get(PROP_DESKTOP, "true"))) {
                SystemProperties.set(PROP_DESKTOP, want);
                Slog.i(TAG, "mod desktop " + (pc ? "layak" : "dimatikan") + " (berkesan selepas reboot)");
            }
        } catch (Throwable e) {
            try { Slog.w(TAG, "prop desktop", e); } catch (Throwable ignored) { }
        }
    }

    private static final String HELPER = "my.cusrom.assistant/my.cusrom.assistant.helper.SystemHelperService";
    private static final String KEY_HELPER_SEEDED = "cusrom_helper_seeded";

    /**
     * Fail CusRom ialah pengurus fail lalai: ikon dan pintasan Muat turun DocumentsUI dimatikan. DocumentsUI sendiri
     * kekal kerana ia pemilih fail (Buka / Simpan) untuk semua app. Tanpa Fail CusRom, kedua-duanya dipulihkan.
     */
    private static void failLalai(Context c) {
        android.content.pm.PackageManager pm = c.getPackageManager();
        int mahu;
        try {
            mahu = pm.getApplicationInfo("my.cusrom.files", 0).enabled ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) { mahu = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT; }
        for (String k : new String[] {"LauncherActivity", "ViewDownloadsActivity"}) try {
            android.content.ComponentName n = new android.content.ComponentName("com.android.documentsui", "com.android.documentsui." + k);
            if (pm.getComponentEnabledSetting(n) == mahu) continue;
            pm.setComponentEnabledSetting(n, mahu, android.content.pm.PackageManager.DONT_KILL_APP);
            Slog.i(TAG, "DocumentsUI " + k + " -> " + mahu);
        } catch (Throwable t) { Slog.w(TAG, "pengurus fail", t); }
    }

    /**
     * Daftar servis pembantu Assistant (hos Pusat Kawalan, pulau, Game Space) dalam senarai
     * kebolehcapaian SEBELUM pengguna dimulakan, sekali sahaja. Dulu hanya Assistant sendiri yang
     * mendaftarkannya, dalam penerima BOOT_COMPLETED. Pada boot pertama isyarat itu lambat sampai,
     * jadi panel Android asal yang turun bila status bar ditarik. Selepas ini pilihan Assistant
     * (Features.sync) dihormati; tanda di Settings.Global supaya ia tidak dipaksa semula.
     */
    private static void seedHelper(Context c) {
        android.content.ContentResolver cr = c.getContentResolver();
        try {
            if (Settings.Global.getInt(cr, KEY_HELPER_SEEDED, 0) == 1) return;
            android.content.ComponentName me = android.content.ComponentName.unflattenFromString(HELPER);
            String cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            boolean have = false;
            if (cur != null) for (String s : cur.split(":")) {
                android.content.ComponentName cn = android.content.ComponentName.unflattenFromString(s);
                if (me.equals(cn)) have = true;
            }
            if (!have) {
                String out = cur == null || cur.isEmpty() ? HELPER : cur + ":" + HELPER;
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, out);
            }
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            Settings.Global.putInt(cr, KEY_HELPER_SEEDED, 1);
            Slog.i(TAG, "pembantu Assistant didaftar awal" + (have ? " (sudah ada)" : ""));
        } catch (Throwable t) {
            Slog.w(TAG, "pembantu", t);
        }
    }

    @Override
    public void onBootPhase(int phase) {
        if (phase == PHASE_BOOT_COMPLETED) {
            // Tetapan GameManager pengguna sudah dimuat pada fasa ini (sebelumnya override senyap gagal)
            GameScaler gs = gameScaler;
            if (gs != null) handler.post(gs::apply);
            // Optimumkan app (thread sendiri, 90 s selepas boot) dengan pemberitahuan kemajuan
            handler.post(() -> failLalai(getContext()));
            if (hz != null) hz.boot();
            try { new BootDexopt(getContext()).start(); } catch (Throwable t) { Slog.e(TAG, "dexopt", t); }
            return;
        }
        if (phase != PHASE_THIRD_PARTY_APPS_CAN_START) return;
        String step = "fasa600";
        try {
            Context c = getContext();
            // jangan biar nilai 1 lama kekal bila boot ini gagal (ralat di sini tak halang pemerhati)
            try {
                Settings.Secure.putInt(c.getContentResolver(), KEY_READY, 0);
                Settings.Global.putInt(c.getContentResolver(), KEY_PC_READY, 0);
                Settings.Global.putInt(c.getContentResolver(), OtaDownloader.KEY_READY, 0);
                // heads-up sistem hidup setiap boot; Assistant mematikannya semula hanya bila pil/Mod PC sedia
                Settings.Global.putInt(c.getContentResolver(), "heads_up_notifications_enabled", 1);
                // buang sisa diagnostik build lama (kini hanya dalam logcat)
                for (String k : new String[]{KEY_STAGE, KEY_ERROR, "cusrom_desktop_decision",
                        MemDiag.KEY_QUERY, MemDiag.KEY_OUT}) {
                    Settings.Global.putString(c.getContentResolver(), k, null);
                }
            } catch (Throwable ignored) { }
            step = "pembantu";
            seedHelper(c);
            step = "skrin";
            threshold = 110 * c.getResources().getDisplayMetrics().density;
            slop = 16 * c.getResources().getDisplayMetrics().density;
            step = "pemerhati";
            ContentObserver obs = new ContentObserver(handler) {
                @Override public void onChange(boolean self) { readSettings(); }
            };
            c.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(KEY_ON), false, obs);
            c.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(KEY_GAME), false, obs);
            c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY_PC), false,
                    new ContentObserver(handler) {
                        @Override public void onChange(boolean self) { syncDesktopProp(); }
                    });
            c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY_TABLET_DENSITY), false,
                    new ContentObserver(handler) {
                        @Override public void onChange(boolean self) { applyTabletDensity(); }
                    });
            c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY_PC_APPLY), false,
                    new ContentObserver(handler) {
                        @Override public void onChange(boolean self) { applyPc(); }
                    });
            c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY_NLS), false,
                    new ContentObserver(handler) {
                        @Override public void onChange(boolean self) { grantNls(); }
                    });
            readSettings();
            grantNls();
            step = "ota";
            // Enjin OTA (try sendiri: ralat di sini tidak menghalang ciri lain)
            try { new OtaDownloader(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "ota", t); }
            try { new MemDiag(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "mem", t); }
            try { new LogDump(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "logdump", t); }
            try { new BlackBox(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "blackbox", t); }
            try { new DnsStats(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "dns", t); }
            try { new TorchLevel(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "torch", t); }
            try { hz = new RefreshRate(c); hz.start(); } catch (Throwable t) { Slog.e(TAG, "hz", t); }
            try { new RecentsFlag(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "recents", t); }
            try { new RumahLalai(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "rumah", t); }
            try { new IslandPromote(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "island", t); }
            try { new CameraAux(handler).start(); } catch (Throwable t) { Slog.e(TAG, "camaux", t); }
            try { new FourGIcon(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "4g", t); }
            try { new VolumePanel(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "volume", t); }
            try { new LiftWake(c, handler).start(); } catch (Throwable t) { Slog.e(TAG, "lift", t); }
            try {
                ControlCentre x = new ControlCentre(c, handler);
                x.start();
                cc = x;
            } catch (Throwable t) { Slog.e(TAG, "cc", t); }
            try {
                GameScaler gs = new GameScaler(c, handler);
                gs.start();
                gameScaler = gs;
            } catch (Throwable t) { Slog.e(TAG, "game", t); }
            grantProjection(c);
            Settings.Global.putInt(c.getContentResolver(), KEY_PC_READY, 1);
            step = "daftar";
            // Monitor dahulu (boleh menghalang app meleret); pendengar lama hanya jika monitor gagal.
            try { gmon = GestureMonitor.create(c, this::onPointer); }
            catch (Throwable t) { Slog.w(TAG, "monitor", t); }
            if (gmon != null) stage("daftar: GestureMonitor"); else register();
            try { Settings.Global.putInt(c.getContentResolver(), ControlCentre.KEY_CAPABLE, gmon != null ? 1 : 0); }
            catch (Throwable t) { Slog.w(TAG, "cc capable", t); }
            step = "simpan";
            Settings.Secure.putInt(c.getContentResolver(), KEY_READY, 1);
            stage("sedia (ambang " + Math.round(threshold) + " px, " + sVia + ")");
        } catch (Throwable e) {
            fail(step, e);
        }
    }

    /**
     * Rakam skrin terus dari Game Space: app op PROJECT_MEDIA = dibenar untuk Assistant, maka
     * dialog kebenaran SystemUI dilangkau (hasProjectionPermission). Gagal = dialog biasa muncul.
     */
    private static void grantProjection(Context c) {
        try {
            String pkg = "my.cusrom.assistant";
            int uid = c.getPackageManager().getPackageUid(pkg, 0);
            Object ao = c.getSystemService(Context.APP_OPS_SERVICE);
            ao.getClass().getMethod("setMode", String.class, int.class, String.class, int.class)
                    .invoke(ao, "android:project_media", uid, pkg, 0 /* MODE_ALLOWED */);
            Slog.i(TAG, "project_media dibenar untuk " + pkg);
        } catch (Throwable t) { Slog.w(TAG, "project_media", t); }
    }

    private void grantNls() {
        try {
            String v = Settings.Global.getString(getContext().getContentResolver(), KEY_NLS);
            if (v == null || !v.startsWith("1")) return;
            // komponen mesti wujud; semasa boot telefon masih berkunci dan servis ini bukan direct-boot
            getContext().getPackageManager().getServiceInfo(NLS, android.content.pm.PackageManager.MATCH_DIRECT_BOOT_AWARE
                    | android.content.pm.PackageManager.MATCH_DIRECT_BOOT_UNAWARE);
            android.app.NotificationManager nm = getContext().getSystemService(android.app.NotificationManager.class);
            if (nm.isNotificationListenerAccessGranted(NLS)) return;
            nm.getClass().getMethod("setNotificationListenerAccessGranted", android.content.ComponentName.class, boolean.class)
                    .invoke(nm, NLS, true);
            Slog.i(TAG, "akses pemberitahuan diberi kepada " + NLS.flattenToShortString());
        } catch (Throwable t) {
            Slog.w(TAG, "akses pemberitahuan", t);
        }
    }

    private void applyTabletDensity() {
        android.content.ContentResolver cr = getContext().getContentResolver();
        int dpi = Settings.Global.getInt(cr, KEY_TABLET_DENSITY, 0);
        boolean on = dpi > 0;
        // Hidup: bar tugas dahulu, kemudian ketumpatan (launcher bina semula sekali). Mati: sebaliknya.
        String tb = "";
        if (on) tb = setTaskbar(cr, true);
        String den = setDensity(dpi);
        if (!on) tb = setTaskbar(cr, false);
        stage("mod tablet: " + den + tb);
    }

    private String setDensity(int dpi) {
        try {
            Object wm = Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, Context.WINDOW_SERVICE);
            int user = -2; // UserHandle.USER_CURRENT
            if (dpi < 0) dpi = -dpi;   // pulihkan "Saiz paparan" pengguna sebelum Mod Tablet
            if (dpi == 0) {
                Method m = findMethod(wm.getClass(), "clearForcedDisplayDensityForUser", int.class, int.class);
                if (m == null) throw new IllegalStateException("clearForcedDisplayDensityForUser tiada");
                m.invoke(wm, 0, user);
            } else {
                Method m = findMethod(wm.getClass(), "setForcedDisplayDensityForUser", int.class, int.class, int.class);
                if (m == null) throw new IllegalStateException("setForcedDisplayDensityForUser tiada");
                m.invoke(wm, 0, dpi, user);
            }
            return "ketumpatan " + (dpi == 0 ? "asal" : dpi + " dpi");
        } catch (Throwable e) {
            fail("ketumpatan tablet", e);
            return "ketumpatan gagal";
        }
    }

    /** Launcher Lineage hanya tunjuk bar tugas bila LineageSettings.System enable_taskbar=1. */
    private static String setTaskbar(android.content.ContentResolver cr, boolean on) {
        android.net.Uri uri = android.net.Uri.parse("content://lineagesettings/system");
        String prevKey = "cusrom_tablet_prev_taskbar";
        if (on && Settings.Global.getString(cr, prevKey) == null) {
            String prev = "0";
            try {   // bacaan pilihan: ralat di sini tidak menghalang penulisan
                android.os.Bundle got = cr.call(uri, "GET_system", "enable_taskbar", null);
                if (got != null && got.getString("value") != null) prev = got.getString("value");
            } catch (Throwable ignored) { }
            try { Settings.Global.putString(cr, prevKey, prev); } catch (Throwable ignored) { }
        }
        try {
            String v = on ? "1" : Settings.Global.getString(cr, prevKey);
            android.os.Bundle arg = new android.os.Bundle();
            arg.putString("value", v == null ? "0" : v);
            arg.putInt("_user", 0);
            cr.call(uri, "PUT_system", "enable_taskbar", arg);
            if (!on) Settings.Global.putString(cr, prevKey, null);
            return ", bar tugas " + (on ? "hidup" : "dipulihkan");
        } catch (Throwable t) {
            return ", bar tugas gagal: " + rootMsg(t);
        }
    }

    private void applyPc() {
        String req;
        try {
            req = Settings.Global.getString(getContext().getContentResolver(), KEY_PC_APPLY);
        } catch (Throwable e) { return; }
        if (req == null || req.isEmpty()) return;
        syncDesktopProp();
        if (req.startsWith("soft:")) {
            stage("mod PC: mula semula lembut");
            handler.postDelayed(() -> {
                try {
                    // getMethod pada kelas abstrak awam: kelas pelaksana (LocalService) bukan public
                    Class<?> amiCls = Class.forName("android.app.ActivityManagerInternal");
                    Object ami = Class.forName("com.android.server.LocalServices")
                            .getMethod("getService", Class.class).invoke(null, amiCls);
                    amiCls.getMethod("restart").invoke(ami);
                } catch (Throwable e) {
                    fail("restart lembut", e);
                    try { SystemProperties.set("ctl.restart", "zygote"); } catch (Throwable ignored) { }
                }
            }, 600);
        } else if (req.startsWith("ui:")) {
            stage("mod PC: mula semula SystemUI + launcher");
            handler.postDelayed(this::restartUi, 600);
        }
    }

    /** SystemUI (persistent -> AMS mulakan semula sendiri) + launcher (HOME, kembali sendiri). */
    private void restartUi() {
        Context c = getContext();
        try {
            android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
            String home = null;
            try {
                android.content.pm.ResolveInfo ri = c.getPackageManager().resolveActivity(
                        new android.content.Intent(android.content.Intent.ACTION_MAIN)
                                .addCategory(android.content.Intent.CATEGORY_HOME), 0);
                if (ri != null && ri.activityInfo != null) home = ri.activityInfo.packageName;
            } catch (Throwable ignored) { }
            if (home != null && !"android".equals(home)) {
                try {
                    am.getClass().getMethod("forceStopPackage", String.class).invoke(am, home);
                } catch (Throwable e) { fail("henti launcher", e); }
            }
            for (android.app.ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses()) {
                if ("com.android.systemui".equals(p.processName)) android.os.Process.killProcess(p.pid);
            }
        } catch (Throwable e) {
            fail("mula semula UI", e);
        }
    }

    private void readSettings() {
        try {
            enabled = Settings.Secure.getInt(getContext().getContentResolver(), KEY_ON, 1) == 1;
            inGame = Settings.Secure.getInt(getContext().getContentResolver(), KEY_GAME, 0) == 1;
        } catch (Throwable ignored) { }
    }

    /**
     * Daftar pendengar sentuhan paparan lalai. services.jar ROM asas dioptimumkan R8: kaedah
     * WindowManagerService.registerPointerEventListener(listener, displayId) telah dibuang
     * ("tiada" pada lancelot), jadi cuba beberapa laluan dalaman mengikut JENIS, bukan nama sahaja:
     *   1. WMS.registerPointerEventListener(l, 0)          (jika wujud)
     *   2. DisplayContent.registerPointerEventListener(l)   (paparan lalai melalui mRoot)
     *   3. DisplayContent.<PointerEventDispatcher>.registerInputEventListener(l)
     */
    private void register() throws Exception {
        Object wm = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, Context.WINDOW_SERVICE);
        Class<?> iface = Class.forName("android.view.WindowManagerPolicyConstants$PointerEventListener");
        Object listener = makeListener(iface);
        StringBuilder why = new StringBuilder();

        Method m = findMethod(wm.getClass(), "registerPointerEventListener", iface, int.class);
        if (m != null) {
            try { m.invoke(wm, listener, 0 /* DEFAULT_DISPLAY */); stage("daftar: WMS"); return; }
            catch (Throwable t) { why.append("WMS:").append(rootMsg(t)).append("; "); }
        } else why.append("WMS:tiada; ");

        why.append(wm.getClass().getName()).append(pointerMembers(wm.getClass())).append("; ");
        Object dc = defaultDisplay(wm, why);
        if (dc == null) throw new IllegalStateException("DisplayContent tiada — " + why);
        why.append("DC").append(pointerMembers(dc.getClass())).append("; ");
        m = findMethod(dc.getClass(), "registerPointerEventListener", iface);
        if (m != null) {
            try { m.invoke(dc, listener); stage("daftar: DisplayContent"); return; }
            catch (Throwable t) { why.append("DC:").append(rootMsg(t)).append("; "); }
        } else why.append("DC:tiada; ");

        Object ped = fieldOfType(dc, "PointerEventDispatcher");
        if (ped == null) throw new IllegalStateException("PointerEventDispatcher tiada — " + why);
        m = findMethod(ped.getClass(), "registerInputEventListener", iface);
        if (m == null) throw new IllegalStateException("registerInputEventListener tiada — " + why);
        m.invoke(ped, listener);
        stage("daftar: PointerEventDispatcher");
    }

    /** DisplayContent lalai: mRoot.getDisplayContent(0), atau WMS.getDefaultDisplayContentLocked(). */
    private static Object defaultDisplay(Object wm, StringBuilder why) {
        try {
            Object root = fieldOfType(wm, "RootWindowContainer");
            if (root != null) {
                Method g = findMethod(root.getClass(), "getDisplayContent", int.class);
                if (g == null) g = findMethod(root.getClass(), "getDefaultDisplay");
                if (g != null) {
                    Object dc = g.getParameterCount() == 1 ? g.invoke(root, 0) : g.invoke(root);
                    if (dc != null) return dc;
                }
                why.append("root:tiada kaedah; ");
            } else why.append("mRoot:tiada; ");
        } catch (Throwable t) { why.append("root:").append(rootMsg(t)).append("; "); }
        try {
            Method g = findMethod(wm.getClass(), "getDefaultDisplayContentLocked");
            if (g != null) return g.invoke(wm);
            why.append("getDefaultDisplayContentLocked:tiada; ");
        } catch (Throwable t) { why.append("defDC:").append(rootMsg(t)).append("; "); }
        return null;
    }

    /** Kaedah diisytihar (termasuk bukan awam) dalam kelas atau induknya. */
    private static Method findMethod(Class<?> c, String name, Class<?>... params) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                Method m = k.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) { }
        }
        return null;
    }

    /** Nilai medan pertama yang nama jenisnya berakhir dengan simpleName (kelas & induk). */
    private static Object fieldOfType(Object o, String simpleName) throws IllegalAccessException {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            for (java.lang.reflect.Field f : k.getDeclaredFields()) {
                if (f.getType().getName().endsWith("." + simpleName)) {
                    f.setAccessible(true);
                    Object v = f.get(o);
                    if (v != null) return v;
                }
            }
        }
        return null;
    }

    /** Nama kaedah & jenis medan mengandungi "Pointer" (diagnostik bila semua laluan gagal). */
    private static String pointerMembers(Class<?> c) {
        StringBuilder b = new StringBuilder("[");
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Method m : k.getDeclaredMethods())
                if (m.getName().contains("Pointer")) b.append(m.getName()).append('/').append(m.getParameterCount()).append(' ');
            for (java.lang.reflect.Field f : k.getDeclaredFields())
                if (f.getType().getName().contains("Pointer")) b.append(f.getName()).append(':').append(f.getType().getSimpleName()).append(' ');
        }
        return b.append(']').toString();
    }

    private static String rootMsg(Throwable t) {
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        return t.getClass().getSimpleName() + ":" + t.getMessage();
    }

    private Object makeListener(Class<?> iface) {
        return Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "onPointerEvent":
                    // Berjalan dalam thread input system_server: JANGAN biar sebarang ralat terlepas
                    // (ralat di sini akan menjatuhkan system_server setiap kali skrin disentuh).
                    try {
                        if (args != null && args.length > 0 && args[0] instanceof MotionEvent) {
                            onPointer((MotionEvent) args[0]);
                        }
                    } catch (Throwable t) {
                        tracking = false;
                        fail("sentuhan", t);
                    }
                    return null;
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return args != null && args.length > 0 && proxy == args[0];
                case "toString": return TAG;
                default: {
                    // kaedah antara muka baharu (versi Android akan datang): pulangkan nilai lalai
                    // yang sah supaya tiada NPE semasa unboxing
                    Class<?> r = method.getReturnType();
                    if (r == boolean.class) return Boolean.FALSE;
                    if (r == int.class) return 0;
                    if (r == long.class) return 0L;
                    if (r == float.class) return 0f;
                    if (r == double.class) return 0d;
                    if (r == short.class) return (short) 0;
                    if (r == byte.class) return (byte) 0;
                    if (r == char.class) return (char) 0;
                    return null;
                }
            }
        });
    }

    private boolean pilfered;

    private void pilfer() {
        GestureMonitor g = gmon;
        if (g != null) g.pilfer();
    }

    private void onPointer(MotionEvent e) {
        // Pusat Kawalan dahulu: tidak bergantung pada suis screenshot 3 jari
        ControlCentre x = cc;
        if (x != null && x.onPointer(e, gmon != null, inGame || pcOn)) pilfer();
        if (!enabled || inGame) { tracking = false; return; }
        int act = e.getActionMasked();
        int n = e.getPointerCount();
        switch (act) {
            case MotionEvent.ACTION_DOWN:
                tracking = false; fired = false;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (n == 3 && !fired) {
                    tracking = true;
                    pilfered = false;
                    downTime = e.getEventTime();
                    for (int i = 0; i < 3; i++) { startX[i] = e.getX(i); startY[i] = e.getY(i); }
                } else if (n > 3) {
                    tracking = false;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (!tracking || n != 3) break;
                if (e.getEventTime() - downTime > 1000) { tracking = false; break; }
                float minDy = Float.MAX_VALUE, maxDx = 0;
                for (int i = 0; i < 3; i++) {
                    minDy = Math.min(minDy, e.getY(i) - startY[i]);
                    maxDx = Math.max(maxDx, Math.abs(e.getX(i) - startX[i]));
                }
                // Ketiga-tiga jari sudah turun melepasi slop: gerak isyarat ini milik kita, batalkan
                // sentuhan app (app baru sahaja mula meleret). Sentuhan 3 jari lain tidak terjejas.
                if (!pilfered && minDy > slop && maxDx < threshold) {
                    pilfered = true;
                    pilfer();
                }
                if (minDy > threshold && maxDx < threshold) {
                    tracking = false;
                    fired = true;
                    Slog.d(TAG, "leret dikesan");
                    handler.post(this::screenshot);
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if (n <= 3) tracking = false;
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                break;
            default:
        }
    }

    private void screenshot() {
        try {
            Object im = getContext().getSystemService(Context.INPUT_SERVICE);
            Method inject = im.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            long now = SystemClock.uptimeMillis();
            for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                KeyEvent k = new KeyEvent(now, now, action, KeyEvent.KEYCODE_SYSRQ, 0, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
                inject.invoke(im, k, 0 /* INJECT_INPUT_EVENT_MODE_ASYNC */);
            }
            stage("screenshot 3 jari");
        } catch (Throwable t) {
            fail("screenshot", t);
        }
    }
}
