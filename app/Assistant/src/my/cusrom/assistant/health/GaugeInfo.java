package my.cusrom.assistant.health;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kapasiti yang "dipelajari" pengawal bateri MediaTek (Qmax daemon gauge -> health HAL
 * batteryFullChargeUah -> BatteryStats). App tak boleh baca /sys bateri (SELinux priv_app), jadi
 * dibaca dari dump batterystats (perlu DUMP + PACKAGE_USAGE_STATS, diberi melalui privapp xml).
 * Jangan panggil di thread UI.
 */
public final class GaugeInfo {
    private static final Pattern P = Pattern.compile("(Last|Min|Max) learned battery capacity: ([0-9.,]+)\\s*mAh");

    /** {terakhir, min, maks} dalam mAh; -1 jika tiada. */
    public static int[] learned() {
        int[] out = {-1, -1, -1};
        ParcelFileDescriptor[] pipe = null;
        try {
            IBinder b = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "batterystats");
            if (b == null) return out;
            pipe = ParcelFileDescriptor.createPipe();
            b.dumpAsync(pipe[1].getFileDescriptor(), new String[0]);
            pipe[1].close();
            pipe[1] = null;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    new ParcelFileDescriptor.AutoCloseInputStream(pipe[0])))) {
                pipe[0] = null;
                String line;
                int found = 0;
                while ((line = r.readLine()) != null) {
                    Matcher m = P.matcher(line);
                    if (!m.find()) continue;
                    int v = (int) Math.round(Double.parseDouble(m.group(2).replace(",", "")));
                    out["Last".equals(m.group(1)) ? 0 : "Min".equals(m.group(1)) ? 1 : 2] = v;
                    if (++found == 3) break;
                }
            }
        } catch (Throwable t) {
            Log.w(HealthMeter.TAG, "gauge", t);
        } finally {
            if (pipe != null) for (ParcelFileDescriptor p : pipe) if (p != null) try { p.close(); } catch (Exception ignored) { }
        }
        return out;
    }
}
