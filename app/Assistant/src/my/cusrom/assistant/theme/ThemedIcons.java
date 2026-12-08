package my.cusrom.assistant.theme;

import android.app.ActivityManager;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.util.Log;

/**
 * Ikon bertema skrin utama (Trebuchet): overlay my.cusrom.overlay.themed.* menggantikan
 * res/xml/grayscale_icon_map Trebuchet (Lawnicons / Arcticons, dijana overlays/themedicons).
 *
 * Trebuchet membaca peta itu sekali bagi setiap proses dan cache ikon tidak tahu overlay berubah,
 * jadi selepas tukar overlay: proses pelancar dihentikan (forceStopPackage), kemudian "Ikon bertema" dimatikan &
 * dihidupkan semula melalui provider grid_control (perlu BIND_WALLPAPER) -> semua ikon dilukis semula.
 */
public final class ThemedIcons {
    private static final String TAG = "CusRomThemed";
    public static final String LAUNCHER = "com.android.launcher3";
    /** {pakej overlay, label}; susunan = susunan dalam UI. */
    public static final String[][] PACKS = {
        {"my.cusrom.overlay.themed.lawnicons", "Lawnicons"},
        {"my.cusrom.overlay.themed.arcticons", "Arcticons"},
    };
    private static final Uri GRID = Uri.parse("content://" + LAUNCHER + ".grid_control");

    private ThemedIcons() { }

    private static Object om(Context c) { return c.getSystemService("overlay"); }

    public static boolean installed(Context c, String pkg) {
        try { c.getPackageManager().getPackageInfo(pkg, 0); return true; }
        catch (Exception e) { return false; }
    }

    static boolean enabled(Context c, String pkg) {
        try {
            Object info = om(c).getClass().getMethod("getOverlayInfo", String.class, UserHandle.class)
                    .invoke(om(c), pkg, Process.myUserHandle());
            return info != null && (Boolean) info.getClass().getMethod("isEnabled").invoke(info);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Pek aktif (pakej overlay) atau null. */
    public static String current(Context c) {
        for (String[] p : PACKS) if (enabled(c, p[0])) return p[0];
        return null;
    }

    private static void setEnabled(Context c, String pkg, boolean on) throws Exception {
        om(c).getClass().getMethod("setEnabled", String.class, boolean.class, UserHandle.class)
                .invoke(om(c), pkg, on, Process.myUserHandle());
    }

    /** Hidup/mati "Ikon bertema" Trebuchet; null = tidak dapat dibaca. */
    public static Boolean themedOn(Context c) {
        try (Cursor cur = c.getContentResolver().query(Uri.withAppendedPath(GRID, "icon_themed"),
                null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getInt(0) == 1;
        } catch (Throwable t) {
            Log.w(TAG, "icon_themed", t);
        }
        return null;
    }

    private static boolean setThemed(Context c, boolean on) {
        try {
            ContentValues v = new ContentValues();
            v.put("boolean_value", on);
            return c.getContentResolver().update(Uri.withAppendedPath(GRID, "set_icon_themed"), v, null, null) > 0;
        } catch (Throwable t) {
            Log.w(TAG, "set_icon_themed", t);
            return false;
        }
    }

    /**
     * Guna pek (null = tiada). Jalankan di benang latar (beberapa saat).
     * @return true jika berjaya sepenuhnya.
     */
    public static boolean apply(Context c, String pkg) {
        try {
            for (String[] p : PACKS) {
                if (!installed(c, p[0])) continue;
                boolean want = p[0].equals(pkg);
                if (enabled(c, p[0]) != want) setEnabled(c, p[0], want);
            }
        } catch (Throwable t) {
            Log.e(TAG, "overlay", t);
            return false;
        }
        // "Tiada" = keadaan Ikon bertema dikekalkan (app yang ada ikon bertema sendiri kekal bertema)
        Boolean on = themedOn(c);
        return refresh(c, pkg != null || on == null || on);
    }

    /** Muat semula ikon pelancar; themed = keadaan akhir "Ikon bertema". */
    public static boolean refresh(Context c, boolean themed) {
        SystemClock.sleep(800); // biar OverlayManager siap kemas kini laluan aset
        // forceStopPackage (@SystemApi, FORCE_STOP_PACKAGES): killBackgroundProcesses tak mematikan
        // pelancar kerana SystemUI mengikatnya (oom_adj < SERVICE_ADJ) -> peta ikon lama kekal
        try {
            ActivityManager am = c.getSystemService(ActivityManager.class);
            am.getClass().getMethod("forceStopPackage", String.class).invoke(am, LAUNCHER);
        } catch (Throwable t) {
            Log.w(TAG, "forceStop", t);
            return false;
        }
        SystemClock.sleep(1500);
        boolean ok = setThemed(c, false);   // keadaan tema berubah -> cache ikon tidak sah
        SystemClock.sleep(2500);
        if (themed) ok &= setThemed(c, true);
        return ok;
    }
}
