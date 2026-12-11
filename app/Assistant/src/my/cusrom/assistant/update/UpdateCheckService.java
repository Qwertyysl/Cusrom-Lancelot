package my.cusrom.assistant.update;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.text.format.DateFormat;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import my.cusrom.assistant.R;
import my.cusrom.assistant.about.ContributorsActivity;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Semak kemas kini CusRom sekali sehari (Wi-Fi sahaja, ikut JobScheduler — tiada wakelock sendiri).
 * Membaca JSON OTA yang sama digunakan app Updater (lineage.updater.uri, cawangan 'ota' GitHub).
 * Jika ada build lebih baharu: satu notifikasi; ketik -> skrin Kemas kini CusRom (pasang melalui
 * lancelot-tool di PC — OTA dari phone dimatikan).
 */
public class UpdateCheckService extends JobService {
    static final String TAG = "CusRomUpdate";
    static final int JOB_ID = 4201;
    static final String CH = "update";

    public static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null || js.getPendingJob(JOB_ID) != null) return;
        JobInfo ji = new JobInfo.Builder(JOB_ID, new ComponentName(c, UpdateCheckService.class))
                .setPeriodic(24 * 3600_000L, 6 * 3600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPersisted(true)
                .build();
        js.schedule(ji);
    }

    @Override
    public boolean onStartJob(JobParameters p) {
        new Thread(() -> {
            try { check(this); } catch (Throwable t) { Log.w(TAG, "semak", t); }
            jobFinished(p, false);
        }, "update-check").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return true; }

    /**
     * Build terbaru dalam JSON OTA. Pulang null HANYA bila senarai kosong ([] = tiada kemas kini);
     * URI tiada atau JSON tak sah -> Exception (tidak dapat menyemak).
     */
    /** Fail sampingan {device}.changelog.json di sebelah feed OTA; null bila tiada / gagal. */
    public static JSONObject changelog() {
        try {
            String uri = ContributorsActivity.prop("lineage.updater.uri");
            if (!uri.endsWith(".json")) return null;
            String dev = ContributorsActivity.prop("ro.lineage.device");
            if (dev.isEmpty()) dev = ContributorsActivity.prop("ro.product.device");
            uri = uri.substring(0, uri.length() - 5) + ".changelog.json";
            return new JSONObject(get(uri.replace("{device}", dev)));
        } catch (Exception e) {
            return null;
        }
    }

    public static JSONObject latest() throws Exception {
        String uri = ContributorsActivity.prop("lineage.updater.uri");
        if (uri.isEmpty()) throw new Exception("lineage.updater.uri tiada");
        String dev = ContributorsActivity.prop("ro.lineage.device");
        if (dev.isEmpty()) dev = ContributorsActivity.prop("ro.product.device");
        String body = get(uri.replace("{device}", dev));
        JSONArray arr = body.trim().startsWith("[") ? new JSONArray(body)
                : new JSONObject(body).optJSONArray("response");
        if (arr == null) throw new Exception("JSON OTA tak sah");
        if (arr.length() == 0) return null;
        JSONObject best = null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (best == null || o.optLong("datetime") > best.optLong("datetime")) best = o;
        }
        return best;
    }

    public static long localDate() {
        String d = ContributorsActivity.prop("ro.build.date.utc");
        return d.isEmpty() ? 0 : Long.parseLong(d);
    }

    static void check(Context c) throws Exception {
        JSONObject best = latest();
        if (best == null) return;
        long remote = best.optLong("datetime");
        long local = localDate();
        long shown = c.getSharedPreferences("update", MODE_PRIVATE).getLong("notified", 0);
        Log.i(TAG, "tempatan " + local + " jauh " + remote);
        if (remote <= local || remote == shown) return;
        notify(c, best.optString("version", ""), best.optString("name", ""), remote);
        c.getSharedPreferences("update", MODE_PRIVATE).edit().putLong("notified", remote).apply();
    }

    static String get(String u) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(15000);
        h.setRequestProperty("User-Agent", "CusRom-Assistant");
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) > 0 && (total += n) < 1 << 20) b.write(buf, 0, n);
            return b.toString("UTF-8");
        } finally { h.disconnect(); }
    }

    static void notify(Context c, String version, String name, long datetime) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, c.getString(R.string.update_title), NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription(c.getString(R.string.update_channel_desc));
        nm.createNotificationChannel(ch);
        Intent i = new Intent(c, UpdateActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE);
        String date = DateFormat.format("d MMM yyyy", datetime * 1000).toString();
        nm.notify(42, new Notification.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_m_update)
                .setContentTitle(c.getString(R.string.update_notif_title))
                .setContentText((name.isEmpty()
                        ? (version.isEmpty() ? "" : c.getString(R.string.update_version_fmt, version) + " · ")
                                + c.getString(R.string.update_build_fmt, date)
                        : name) + " · " + c.getString(R.string.update_notif_tap))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build());
    }
}
