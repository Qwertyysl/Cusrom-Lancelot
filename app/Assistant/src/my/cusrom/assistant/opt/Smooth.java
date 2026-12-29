package my.cusrom.assistant.opt;

import android.content.Context;
import android.graphics.Point;
import android.os.IBinder;
import android.util.Log;
import java.lang.reflect.Method;

/**
 * Mod Lancar: render UI pada 720p (asal 1080p) supaya GPU Mali-G52 MC2 melukis ~56% kurang piksel.
 * Analisa pada peranti: p90 masa GPU 18 ms (> 16.6 ms bajet 60 fps) pada 1080p. Penskalaan ke
 * panel penuh dibuat semasa komposisi (HWC jika disokong; belum diukur pada peranti).
 *
 * Saiz DAN ketumpatan ditukar bersama dengan nisbah yang sama, jadi susun atur (dp) kekal sama;
 * hanya ketajaman berkurang sedikit. WindowManager menyimpan kedua-duanya merentas reboot.
 * Keadaan dibaca terus daripada WindowManager (bukan pilihan app), jadi 'wm size' manual dikesan.
 * Perlu WRITE_SECURE_SETTINGS (priv-app, disenarai putih).
 */
public final class Smooth {
    static final String TAG = "CusRomSmooth";
    /** Lebar sasaran (piksel, sisi pendek). */
    static final int TARGET_W = 720;

    private Smooth() { }

    private static Object wm() throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "window");
        Method asI = Class.forName("android.view.IWindowManager$Stub").getMethod("asInterface", IBinder.class);
        return asI.invoke(null, b);
    }

    private static Point size(Object wm, String name) throws Exception {
        Point p = new Point();
        wm.getClass().getMethod(name, int.class, Point.class).invoke(wm, 0, p);
        return p;
    }

    private static int density(Object wm, String name) throws Exception {
        return (int) wm.getClass().getMethod(name, int.class).invoke(wm, 0);
    }

    /** Nisbah lebar semasa / lebar asal panel (1 = tiada skala). */
    public static float scale() {
        try {
            Object w = wm();
            Point init = size(w, "getInitialDisplaySize"), base = size(w, "getBaseDisplaySize");
            int iw = Math.min(init.x, init.y), bw = Math.min(base.x, base.y);
            return iw > 0 && bw > 0 ? bw / (float) iw : 1f;
        } catch (Throwable t) {
            Log.w(TAG, "skala", t);
            return 1f;
        }
    }

    public static boolean on() {
        return scale() < 0.95f;
    }

    /** Hidup/mati. Pulang false jika WindowManager menolak. */
    public static boolean set(Context c, boolean on) {
        Object w = null;
        Point init = null, base = null;
        try {
            w = wm();
            init = size(w, "getInitialDisplaySize");
            base = size(w, "getBaseDisplaySize");
            int iw = Math.min(init.x, init.y), ih = Math.max(init.x, init.y);
            int bw = Math.min(base.x, base.y);
            int initDpi = density(w, "getInitialDisplayDensity");
            int baseDpi = density(w, "getBaseDisplayDensity");
            int user = userId();
            // ketumpatan dinormalkan ke panel penuh: kekalkan pilihan "Saiz paparan" pengguna.
            // base == initial = tiada ketumpatan dipaksa (contoh 'wm size' tanpa 'wm density'):
            // jangan skala, kalau tidak 'mati' akan memaksa ketumpatan besar (440 -> 660).
            int fullDpi = baseDpi == initDpi ? initDpi : Math.round(baseDpi * iw / (float) bw);
            if (on) {
                int tw = Math.min(TARGET_W, iw);
                int th = Math.round(ih * tw / (float) iw);
                int dpi = Math.round(fullDpi * tw / (float) iw);
                boolean portrait = init.x <= init.y;
                w.getClass().getMethod("setForcedDisplaySize", int.class, int.class, int.class)
                        .invoke(w, 0, portrait ? tw : th, portrait ? th : tw);
                w.getClass().getMethod("setForcedDisplayDensityForUser", int.class, int.class, int.class)
                        .invoke(w, 0, dpi, user);
                Log.i(TAG, "hidup: " + tw + "x" + th + " @" + dpi + " dpi (penuh " + fullDpi + ")");
            } else {
                w.getClass().getMethod("clearForcedDisplaySize", int.class).invoke(w, 0);
                if (Math.abs(fullDpi - initDpi) <= 2) {
                    w.getClass().getMethod("clearForcedDisplayDensityForUser", int.class, int.class).invoke(w, 0, user);
                } else {
                    w.getClass().getMethod("setForcedDisplayDensityForUser", int.class, int.class, int.class)
                            .invoke(w, 0, fullDpi, user);
                }
                Log.i(TAG, "mati: saiz asal @" + fullDpi + " dpi");
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "tukar mod lancar", t);
            if (base != null) try {   // jangan tinggalkan saiz tanpa ketumpatan yang sepadan: semua paparan jadi besar
                if (base.equals(init)) w.getClass().getMethod("clearForcedDisplaySize", int.class).invoke(w, 0);
                else w.getClass().getMethod("setForcedDisplaySize", int.class, int.class, int.class).invoke(w, 0, base.x, base.y);
            } catch (Throwable x) {
                Log.e(TAG, "pulihkan saiz", x);
            }
            return false;
        }
    }

    /** Pengguna app ini. WindowManager menolak USER_CURRENT (-2) daripada app tanpa INTERACT_ACROSS_USERS_FULL. */
    public static int userId() {
        return android.os.Process.myUid() / 100000;
    }
}
