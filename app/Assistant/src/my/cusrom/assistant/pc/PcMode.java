package my.cusrom.assistant.pc;

import android.content.ContentResolver;
import android.content.Context;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.Process;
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
    public static final int[] DENSITY = {0, 300, 280, 260};
    /** Label DENSITY (R.string). */
    public static final int[] DENSITY_LABEL = {
        R.string.pc_density_default, R.string.pc_density_medium, R.string.pc_density_pc, R.string.pc_density_wide,
    };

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

    public static void set(Context c, boolean on) {
        ContentResolver cr = c.getContentResolver();
        Settings.Global.putInt(cr, OVERRIDE, on ? 1 : 0);
        Settings.Global.putInt(cr, "enable_freeform_support", on ? 1 : 0);
        Settings.Global.putInt(cr, "force_resizable_activities", on ? 1 : 0);
        applyDensity(c, on ? prefs(c).getInt("density", 2) : 0);
    }

    /** idx ke dalam DENSITY; 0 = ketumpatan asal peranti. */
    public static void applyDensity(Context c, int idx) {
        try {
            Object wm = wm();
            int user = Process.myUserHandle().hashCode();
            if (idx <= 0) {
                wm.getClass().getMethod("clearForcedDisplayDensityForUser", int.class, int.class)
                        .invoke(wm, 0, user);
            } else {
                wm.getClass().getMethod("setForcedDisplayDensityForUser", int.class, int.class, int.class)
                        .invoke(wm, 0, DENSITY[idx], user);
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
