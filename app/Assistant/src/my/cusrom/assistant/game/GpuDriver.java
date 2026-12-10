package my.cusrom.assistant.game;

import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.util.Log;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Optional Vulkan driver per game (Mesa PanVK, package my.cusrom.gpudriver).
 *
 * Uses Android's own updatable graphics driver switch: an app listed in
 * Settings.Global "updatable_driver_production_opt_in_apps" loads Vulkan from the driver package
 * (ro.gfx.driver.0); every other app, and every system app, keeps the ROM's Mali driver. OpenGL ES
 * stays on the Mali driver for opted-in apps too (the package exposes libGLES_mali from sphal).
 * The choice takes effect the next time the app starts.
 */
public final class GpuDriver {
    static final String TAG = "CusRomGpu";
    static final String PKG = "my.cusrom.gpudriver";
    static final String KEY = "updatable_driver_production_opt_in_apps";

    private GpuDriver() { }

    /** Driver package present and registered as the production driver. */
    public static boolean available(Context c) {
        if (!PKG.equals(prop("ro.gfx.driver.0"))) return false;
        try {
            c.getPackageManager().getPackageInfo(PKG, PackageManager.MATCH_SYSTEM_ONLY);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** android.os.SystemProperties.get (hidden API; the app is exempted in sysconfig). */
    static String prop(String k) {
        try {
            return (String) Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class).invoke(null, k, "");
        } catch (Exception e) {
            return "";
        }
    }

    /** Human readable driver version, e.g. "Mesa PanVK 26.3.1". */
    public static String version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(PKG, 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    static List<String> list(Context c) {
        String v = Settings.Global.getString(c.getContentResolver(), KEY);
        List<String> out = new ArrayList<>();
        if (v == null || v.isEmpty()) return out;
        for (String p : v.split(",")) if (!p.trim().isEmpty()) out.add(p.trim());
        return out;
    }

    public static boolean uses(Context c, String pkg) {
        return list(c).contains(pkg);
    }

    /** true = this app uses PanVK for Vulkan, false = ROM driver (default). */
    public static void set(Context c, String pkg, boolean panvk) {
        List<String> l = list(c);
        l.remove(pkg);
        if (panvk) l.add(pkg);
        try {
            Settings.Global.putString(c.getContentResolver(), KEY, l.isEmpty() ? "" : String.join(",", l));
            Log.i(TAG, pkg + " -> " + (panvk ? "PanVK" : "ROM driver") + " (opt-in list " + l + ")");
        } catch (Exception e) {
            Log.w(TAG, "cannot write " + KEY, e);
        }
    }

    /** Apps currently on PanVK. */
    public static List<String> users(Context c) {
        return list(c);
    }
}
