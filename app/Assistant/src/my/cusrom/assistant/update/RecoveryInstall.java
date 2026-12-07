package my.cusrom.assistant.update;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.RecoverySystem;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Pasang kemas kini CusRom dari phone dengan recovery Lineage ASAL (recovery tidak diubah).
 *
 * Recovery asal hanya mengenal kunci LineageOS, jadi zip CusRom gagal pengesahan tandatangan.
 * Jika arahan recovery mengandungi --show_text (build userdebug), recovery bertanya
 * "Signature verification failed — Install anyway?" dan bukan terus menolak. Langkah:
 *  1. Updater LineageOS asal memuat turun zip ke /data/lineageos_updates/ (ota_package_file — satu-
 *     satunya tempat yang boleh dibaca uncrypt) & mengesahkannya dengan sijil CusRom dalam
 *     /system/etc/security/otacerts.zip.
 *  2. RecoverySystem.processPackage (uncrypt) -> /cache/recovery/block.map.
 *  3. Tulis arahan BCB (--update_package=@/cache/recovery/block.map --show_text) & reboot ke recovery.
 * Perlu kebenaran android.permission.RECOVERY (privileged) & pengecualian API tersembunyi (sysconfig).
 */
public final class RecoveryInstall {
    static final String TAG = "CusRomUpdate";
    static final String DOWNLOAD_DIR = "/data/lineageos_updates/";
    static final String BLOCK_MAP = "@/cache/recovery/block.map";
    /** Paras bateri minimum jika tidak mengecas. */
    public static final int MIN_BATTERY = 30;

    public interface Progress { void onProgress(int percent); }

    private RecoveryInstall() { }

    public static File packageFile(String filename) {
        return new File(DOWNLOAD_DIR + new File(filename).getName());
    }

    /** true jika bateri cukup (>= MIN_BATTERY) atau sedang mengecas. */
    public static boolean batteryOk(Context c) {
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return true;
        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        if (plugged != 0 || level < 0 || scale <= 0) return true;
        return level * 100 / scale >= MIN_BATTERY;
    }

    /**
     * Sediakan zip (uncrypt) & reboot ke recovery. Berjalan lama (beberapa minit) — panggil dari
     * thread latar. Tidak pulang jika berjaya (phone reboot). Ralat -> IOException.
     */
    public static void install(Context c, File zip, Progress progress) throws IOException {
        // 1. uncrypt (RecoverySystem.processPackage ialah @SystemApi -> refleksi)
        try {
            Method pp = RecoverySystem.class.getMethod("processPackage", Context.class, File.class,
                    RecoverySystem.ProgressListener.class);
            RecoverySystem.ProgressListener l = p -> { if (progress != null) progress.onProgress(p); };
            pp.invoke(null, c, zip, l);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable t = e.getCause() != null ? e.getCause() : e;
            Log.e(TAG, "uncrypt", t);
            throw new IOException(t.getMessage() != null ? t.getMessage() : t.toString(), t);
        } catch (ReflectiveOperationException e) {
            throw new IOException("processPackage tiada: " + e, e);
        }
        // 2. arahan recovery + reboot (RecoverySystem#rebootRecoveryWithCommand ialah peribadi)
        String cmd = "--update_package=" + BLOCK_MAP + "\n"
                + "--show_text\n"
                + "--locale=" + Locale.getDefault().toLanguageTag() + "\n";
        try {
            RecoverySystem rs = c.getSystemService(RecoverySystem.class);
            Method m = RecoverySystem.class.getDeclaredMethod("rebootRecoveryWithCommand", String.class);
            m.setAccessible(true);
            Log.w(TAG, "reboot ke recovery untuk pasang " + zip);
            m.invoke(rs, cmd);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable t = e.getCause() != null ? e.getCause() : e;
            Log.e(TAG, "reboot recovery", t);
            throw new IOException(t.getMessage() != null ? t.getMessage() : t.toString(), t);
        } catch (ReflectiveOperationException e) {
            throw new IOException("rebootRecoveryWithCommand tiada: " + e, e);
        }
        // Jika sampai sini, reboot tidak berlaku (contoh: BCB gagal ditulis)
        throw new IOException("reboot ke recovery gagal");
    }
}
