package my.cusrom.assistant.about;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayDeque;
import my.cusrom.assistant.R;

/**
 * Kongsi log CusRom tanpa komputer: hanya baris bertag CusRom (app, servis system_server, crash
 * berkaitan) dari logcat. Perlu READ_LOGS (priv-app); Android mungkin bertanya sekali untuk izin.
 */
public final class LogShare {
    private static final int MAX_LINES = 2500, MAX_CHARS = 180_000;

    public static void share(Activity a) {
        Toast.makeText(a, R.string.log_collecting, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String text = collect(a.getApplicationContext());
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                if (text == null) {
                    Toast.makeText(a, R.string.log_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "CusRom log")
                        .putExtra(Intent.EXTRA_TEXT, text);
                a.startActivity(Intent.createChooser(i, a.getString(R.string.log_share)));
            });
        }, "CusRomLogShare").start();
    }

    private static String collect(android.content.Context c) {
        ArrayDeque<String> keep = new ArrayDeque<>();
        try {
            Process p = new ProcessBuilder("logcat", "-d", "-b", "main,system,crash", "-v", "time")
                    .redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String l;
                while ((l = r.readLine()) != null) {
                    // CusBrowser: tag pelayar + ralat pasang /product/app/CusBrowser; AndroidRuntime: baris "Caused by"
                    // crash yang tidak menyebut nama pakej.
                    if (!(l.contains("CusRom") || l.contains("my.cusrom") || l.contains("server.cusrom")
                            || l.contains("CusBrowser") || l.contains("AndroidRuntime"))) continue;
                    keep.addLast(l);
                    if (keep.size() > MAX_LINES) keep.removeFirst();
                }
            }
            p.waitFor();
        } catch (Exception e) {
            return null;
        }
        StringBuilder b = new StringBuilder();
        b.append(ContributorsActivity.prop("ro.cusrom.release")).append(" · ").append(Build.DISPLAY)
                .append(" · kernel ").append(System.getProperty("os.version", "")).append('\n');
        b.append(torchInfo(c)).append('\n');
        for (String l : keep) b.append(l).append('\n');
        if (b.length() > MAX_CHARS) b.delete(0, b.length() - MAX_CHARS);
        return b.toString();
    }

    /** Sokongan kecerahan lampu suluh (HAL kamera & LED kernel) untuk menilai ciri lampu suluh boleh laras. */
    private static String torchInfo(android.content.Context c) {
        StringBuilder b = new StringBuilder("torch:");
        try {
            android.hardware.camera2.CameraManager cm = c.getSystemService(android.hardware.camera2.CameraManager.class);
            for (String id : cm.getCameraIdList()) {
                android.hardware.camera2.CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                if (!Boolean.TRUE.equals(ch.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE))) continue;
                b.append(" cam").append(id).append(" max=")
                        .append(ch.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL))
                        .append(" def=")
                        .append(ch.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_STRENGTH_DEFAULT_LEVEL));
            }
        } catch (Throwable t) { b.append(" ralat ").append(t.getClass().getSimpleName()); }
        String[] leds = new java.io.File("/sys/class/leds").list();
        b.append(" · leds: ").append(leds == null ? "-" : String.join(",", leds));
        b.append(" · pwm: ").append(my.cusrom.assistant.about.ContributorsActivity.prop("ro.cusrom.torch_pwm"));
        String ks = android.provider.Settings.Global.getString(c.getContentResolver(), "cusrom_torch_kstate");
        b.append(" · kernel: ").append(ks == null ? "-" : ks);
        return b.toString();
    }
}
