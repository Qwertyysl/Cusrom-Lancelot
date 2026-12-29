package my.cusrom.assistant.pc;

import android.content.ContentResolver;
import android.content.Context;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import java.lang.reflect.Method;
import my.cusrom.assistant.R;

/**
 * Mod PC CusRom = tetingkap desktop AOSP (desktop windowing) + bar tugas Launcher3.
 *  - override_desktop_mode_features=1 : hidupkan desktop windowing (dibaca sekali per proses -> reboot)
 *  - enable_freeform_support / force_resizable_activities : semua app boleh jadi tetingkap
 *  - ketumpatan paparan PC: lebar terkecil >= 600dp -> Launcher3 masuk mod tablet (bar tugas
 *    di bawah, butang desktop, app sebelah-menyebelah) — dipulihkan bila mod PC dimatikan.
 * Kelayakan (persist.wm.debug.desktop_mode_enforce_device_restrictions) diurus servis CusRom dalam
 * system_server ikut tetapan OVERRIDE: "false" hanya bila Mod PC dihidupkan -> tiada garis app handle
 * pada app biasa bila Mod PC mati.
 */
public final class PcMode {
    static final String TAG = "CusRomPc";
    public static final String OVERRIDE = "override_desktop_mode_features";
    /** Lebar terkecil sasaran (dp) Mod Tablet: >= 600dp = susun atur tablet Launcher3 + bar tugas. */
    // Launcher3: isLargeScreen = smallestScreenWidthDp > 600 (ketat) -> sasaran jelas di atas 600
    public static final int[] TABLET_SW = {620, 680, 740};
    public static final int[] TABLET_LABEL = {R.string.tab_size_600, R.string.tab_size_660, R.string.tab_size_720};
    public static final String KEY_TABLET_DENSITY = "cusrom_tablet_density";

    private PcMode() { }

    public static android.content.SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("pc", Context.MODE_PRIVATE);
    }

    public static boolean on(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), OVERRIDE, -1) == 1;
    }

    /** Mod PC aktif dalam proses ini (selepas reboot). */
    public static boolean live() {
        try {
            Class<?> f = Class.forName("android.window.DesktopModeFlags");
            Object v = f.getField("ENABLE_DESKTOP_WINDOWING_MODE").get(null);
            return (Boolean) v.getClass().getMethod("isTrue").invoke(v);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Kelayakan kini diurus servis CusRom dalam system_server (bukan prop ROM). */
    public static boolean eligible() {
        return true;
    }

    /** Tetingkap desktop (AOSP desktop windowing) — perlu mula semula SystemUI. */
    public static void setDesktop(Context c, boolean on) {
        Settings.Global.putInt(c.getContentResolver(), OVERRIDE, on ? 1 : 0);
        if (on) setResizable(c, true);
        else if (!tabletOn(c)) setResizable(c, false);
    }

    private static void setResizable(Context c, boolean on) {
        ContentResolver cr = c.getContentResolver();
        Settings.Global.putInt(cr, "enable_freeform_support", on ? 1 : 0);   // WMS memerhati: terus berkesan
        Settings.Global.putInt(cr, "force_resizable_activities", on ? 1 : 0);
    }

    public static boolean tabletOn(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), KEY_TABLET_DENSITY, 0) > 0;
    }

    /** dpi supaya lebar terkecil skrin = sw dp (dikira dari piksel sebenar paparan). */
    public static int densityFor(Context c, int sw) {
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        c.getSystemService(android.view.WindowManager.class).getDefaultDisplay().getRealMetrics(m);
        int minPx = Math.min(m.widthPixels, m.heightPixels);
        return Math.max(160, minPx * 160 / sw);
    }

    /**
     * Mod Tablet tanpa restart: servis CusRom (system_server) tukar ketumpatan paparan — SystemUI,
     * launcher & app menerima konfigurasi baharu serta-merta. Jika servis tiada, cuba terus dari app.
     */
    public static void setTablet(Context c, boolean on) {
        int idx = Math.max(0, Math.min(prefs(c).getInt("tablet_size", 0), TABLET_SW.length - 1));
        int dpi;
        if (on) {
            // simpan "Saiz paparan" pengguna sebelum Mod Tablet (sekali), untuk dipulihkan bila dimatikan
            if (!tabletOn(c)) {
                String cur = Settings.Secure.getString(c.getContentResolver(), "display_density_forced");
                int prev = 0;
                try { prev = cur == null || cur.isEmpty() ? 0 : Integer.parseInt(cur.trim()); } catch (NumberFormatException ignored) { }
                // Mod PC lama mungkin meninggalkan 300/280/260 dpi: itu bukan pilihan pengguna
                // (ambang diskala bila Mod Lancar 720p aktif: ketumpatannya sah walaupun < 340)
                if (prev > 0 && prev < Math.round(340 * my.cusrom.assistant.opt.Smooth.scale())) prev = 0;
                prefs(c).edit().putInt("prev_density", prev).apply();
            }
            dpi = densityFor(c, TABLET_SW[idx]);
        } else {
            int prev = prefs(c).getInt("prev_density", 0);
            dpi = prev > 0 ? -prev : 0;   // < 0 = pulihkan ketumpatan pengguna; 0 = asal peranti
        }
        setResizable(c, on || Settings.Global.getInt(c.getContentResolver(), OVERRIDE, -1) == 1);
        Settings.Global.putInt(c.getContentResolver(), KEY_TABLET_DENSITY, dpi);
        if (Settings.Global.getInt(c.getContentResolver(), "cusrom_pc_service", 0) != 1) applyDensityDirect(dpi);
    }

    private static void applyDensityDirect(int dpi) {
        if (dpi < 0) dpi = -dpi;
        try {
            Object wm = wm();
            int user = my.cusrom.assistant.opt.Smooth.userId();
            if (dpi <= 0) {
                wm.getClass().getMethod("clearForcedDisplayDensityForUser", int.class, int.class).invoke(wm, 0, user);
            } else {
                wm.getClass().getMethod("setForcedDisplayDensityForUser", int.class, int.class, int.class)
                        .invoke(wm, 0, dpi, user);
            }
        } catch (Throwable t) {
            Log.e(TAG, "density", t);
        }
    }

    static Object wm() throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "window");
        Method asI = Class.forName("android.view.IWindowManager$Stub").getMethod("asInterface", IBinder.class);
        return asI.invoke(null, b);
    }

    public static void reboot(Context c) {
        c.getSystemService(PowerManager.class).reboot(null);
    }
}
