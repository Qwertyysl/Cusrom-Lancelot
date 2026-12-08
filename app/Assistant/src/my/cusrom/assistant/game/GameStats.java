package my.cusrom.assistant.game;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Rakaman sesi Game Space: masa main (skrin hidup sahaja), FPS (purata, 1% terendah, garis masa),
 * masa setiap mod, peristiwa, tetapan, suhu maks dan bateri. Disimpan dalam fail JSON (50 terkini).
 *
 * Tetingkap sementara (dialog rakaman, pemilih) menamatkan game seketika: sesi ditahan 5 s dan
 * disambung jika game yang sama kembali, supaya satu permainan tidak terpecah.
 */
public final class GameStats {
    static final String TAG = "CusRomGameStats";
    public static final int M_BOOST = 0, M_PERF = 1, M_STD = 2, M_SAVER = 3;
    /** Warna mod (sama dengan kad game: BOOST jingga, Prestasi biru, Standard kelabu, Jimat hijau). */
    public static final int[] MODE_COLOR = {0xFFFF9F43, 0xFF7FB2FF, 0xFF9AA0AC, 0xFF4FB8A2};
    public static final int[] MODE_NAME = {R.string.game_boost, R.string.game_mode_perf,
            R.string.game_mode_standard, R.string.game_mode_saver};
    /** Peristiwa: mod (val = mod), jangan ganggu, kecerahan, bypass, rakaman (val 1 = mula). */
    public static final int E_MODE = 0, E_DND = 1, E_BRIGHT = 2, E_BYPASS = 3, E_REC = 4;

    static final long MIN_SAVE = 60_000, MIN_SUMMARY = 120_000, GRACE = 5_000;
    private static final int KEEP = 50, MAX_FPS = 120, BUCKETS = 120, MAX_EVENTS = 40;
    private static final String FILE = "game_sessions.json";
    private static final String CH = "cusrom_game_summary";
    private static final Object LOCK = new Object();

    /** Keadaan semasa dari Game Space. */
    public interface Probe {
        float fps();
        int mode();
        boolean dnd();
        boolean bright();
    }

    // ------------------------------------------------------------------ data
    public static final class Session {
        public String pkg, label;
        public long start, end, playMs;
        public int fpsN;              // bilangan sampel FPS
        public long fpsSum;
        public int low1 = -1;         // FPS 1% terendah
        public long[] modeMs = new long[4];
        public int[] tl = new int[0], tlMode = new int[0];
        public int tlSpan = 10;       // saat setiap bar garis masa
        public final List<int[]> events = new ArrayList<>();   // {saat, jenis, nilai}
        public boolean dnd, calls, bright;
        public int sound, scale = 100, recCount;
        public long bypassMs;
        public float tempMax;
        public int battStart = -1, battEnd = -1;

        public int avgFps() { return fpsN > 0 ? Math.round((float) fpsSum / fpsN) : -1; }

        public int mainMode() {
            int b = M_PERF; long best = -1;
            for (int i = 0; i < 4; i++) if (modeMs[i] > best) { best = modeMs[i]; b = i; }
            return b;
        }

        JSONObject json() throws Exception {
            JSONObject o = new JSONObject();
            o.put("pkg", pkg).put("label", label).put("start", start).put("end", end).put("play", playMs)
                    .put("fn", fpsN).put("fs", fpsSum).put("low", low1).put("span", tlSpan)
                    .put("dnd", dnd).put("calls", calls).put("bright", bright).put("snd", sound)
                    .put("scale", scale).put("rec", recCount).put("bp", bypassMs)
                    .put("tmax", (double) tempMax).put("b0", battStart).put("b1", battEnd);
            JSONArray m = new JSONArray(); for (long v : modeMs) m.put(v); o.put("modes", m);
            JSONArray t = new JSONArray(); for (int v : tl) t.put(v); o.put("tl", t);
            JSONArray tm = new JSONArray(); for (int v : tlMode) tm.put(v); o.put("tlm", tm);
            JSONArray e = new JSONArray();
            for (int[] ev : events) e.put(new JSONArray().put(ev[0]).put(ev[1]).put(ev[2]));
            o.put("ev", e);
            return o;
        }

        static Session from(JSONObject o) {
            Session s = new Session();
            s.pkg = o.optString("pkg"); s.label = o.optString("label", s.pkg);
            s.start = o.optLong("start"); s.end = o.optLong("end"); s.playMs = o.optLong("play");
            s.fpsN = o.optInt("fn"); s.fpsSum = o.optLong("fs"); s.low1 = o.optInt("low", -1);
            s.tlSpan = Math.max(1, o.optInt("span", 10));
            s.dnd = o.optBoolean("dnd"); s.calls = o.optBoolean("calls"); s.bright = o.optBoolean("bright");
            s.sound = o.optInt("snd"); s.scale = o.optInt("scale", 100); s.recCount = o.optInt("rec");
            s.bypassMs = o.optLong("bp"); s.tempMax = (float) o.optDouble("tmax", 0);
            s.battStart = o.optInt("b0", -1); s.battEnd = o.optInt("b1", -1);
            JSONArray m = o.optJSONArray("modes");
            if (m != null) for (int i = 0; i < 4 && i < m.length(); i++) s.modeMs[i] = m.optLong(i);
            JSONArray t = o.optJSONArray("tl"), tm = o.optJSONArray("tlm");
            if (t != null) {
                s.tl = new int[t.length()]; s.tlMode = new int[t.length()];
                for (int i = 0; i < t.length(); i++) {
                    s.tl[i] = t.optInt(i);
                    s.tlMode[i] = tm != null && i < tm.length() ? tm.optInt(i) : M_PERF;
                }
            }
            JSONArray e = o.optJSONArray("ev");
            if (e != null) for (int i = 0; i < e.length(); i++) {
                JSONArray a = e.optJSONArray(i);
                if (a != null && a.length() >= 3) s.events.add(new int[]{a.optInt(0), a.optInt(1), a.optInt(2)});
            }
            return s;
        }
    }

    // ------------------------------------------------------------------ simpanan
    public static List<Session> load(Context c) {
        List<Session> out = new ArrayList<>();
        synchronized (LOCK) {
            File f = new File(c.getFilesDir(), FILE);
            if (!f.exists()) return out;
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] b = new byte[(int) f.length()];
                int n = 0, r;
                while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
                JSONArray a = new JSONArray(new String(b, 0, n, StandardCharsets.UTF_8));
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o != null) out.add(Session.from(o));
                }
            } catch (Exception e) { Log.w(TAG, "baca", e); }
        }
        return out;   // terbaru dahulu
    }

    public static Session find(Context c, long start) {
        for (Session s : load(c)) if (s.start == start) return s;
        return null;
    }

    private static void save(Context c, Session s) {
        synchronized (LOCK) {
            List<Session> all = load(c);
            all.add(0, s);
            try {
                JSONArray a = new JSONArray();
                for (int i = 0; i < all.size() && i < KEEP; i++) a.put(all.get(i).json());
                File f = new File(c.getFilesDir(), FILE), tmp = new File(c.getFilesDir(), FILE + ".tmp");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(a.toString().getBytes(StandardCharsets.UTF_8));
                    out.getFD().sync();
                }
                if (!tmp.renameTo(f)) Log.w(TAG, "rename gagal");
            } catch (Exception e) { Log.w(TAG, "simpan", e); }
        }
    }

    public static void clear(Context c) {
        synchronized (LOCK) { new File(c.getFilesDir(), FILE).delete(); }
    }

    // ------------------------------------------------------------------ perakam
    private final Context ctx;
    private final Probe probe;
    private final Handler h = new Handler(Looper.getMainLooper());
    private Session cur;
    private boolean paused;
    private long lastTick;
    private int[] hist;
    private int bucketSum, bucketN, bucketMode, bucketSec;
    private int[] tlBuf, tlModeBuf;
    private int tlLen;
    private int lastMode = -1, lastBypass = -1, lastRec = -1;
    private int lastDnd = -1, lastBright = -1;
    private int battTick;

    public GameStats(Context c, Probe p) { ctx = c; probe = p; }

    /** Game bermula (atau kembali dalam tempoh tangguh). */
    public void begin(String pkg) {
        h.removeCallbacks(finishPending);
        if (cur != null && paused && pkg.equals(cur.pkg)) {
            paused = false;
            lastTick = SystemClock.elapsedRealtime();
            h.removeCallbacks(tick);
            h.post(tick);
            return;
        }
        if (cur != null) finish();
        Session s = new Session();
        s.pkg = pkg;
        try {
            PackageManager pm = ctx.getPackageManager();
            s.label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) { s.label = pkg; }
        s.start = System.currentTimeMillis();
        Intent bi = battery();
        s.battStart = bi == null ? -1 : level(bi);
        cur = s;
        paused = false;
        hist = new int[MAX_FPS + 1];
        bucketSum = bucketN = bucketSec = 0; bucketMode = probe.mode();
        tlBuf = new int[BUCKETS]; tlModeBuf = new int[BUCKETS]; tlLen = 0;
        lastMode = lastBypass = lastRec = lastDnd = lastBright = -1;
        battTick = 0;
        lastTick = SystemClock.elapsedRealtime();
        h.removeCallbacks(tick);
        h.post(tick);
    }

    /** Game ke belakang: tahan sesi 5 s; selesai jika tiada sambungan. */
    public void end() {
        if (cur == null || paused) return;
        sample();
        paused = true;
        h.removeCallbacks(tick);
        h.postDelayed(finishPending, GRACE);
    }

    /** Servis berhenti: selesaikan terus (pengendali tertangguh mungkin tidak sempat jalan). */
    public void stopNow() {
        h.removeCallbacks(finishPending);
        h.removeCallbacks(tick);
        if (cur != null) finish();
    }

    private final Runnable finishPending = () -> { if (cur != null && paused) finish(); };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (cur == null || paused) return;
            sample();
            h.postDelayed(this, 1000);
        }
    };

    private void sample() {
        Session s = cur;
        long now = SystemClock.elapsedRealtime();
        long dt = Math.max(0, Math.min(5000, now - lastTick));   // kekang: lompatan masa / tidur
        lastTick = now;
        boolean on = ctx.getSystemService(PowerManager.class).isInteractive();
        int mode = probe.mode();
        if (on && dt > 0) {
            s.playMs += dt;
            s.modeMs[mode] += dt;
        }
        int sec = (int) (s.playMs / 1000);
        if (mode != lastMode) { event(sec, E_MODE, mode); lastMode = mode; }
        int d = probe.dnd() ? 1 : 0;
        if (d != lastDnd) { if (lastDnd >= 0 || d == 1) event(sec, E_DND, d); lastDnd = d; if (d == 1) s.dnd = true; }
        int b = probe.bright() ? 1 : 0;
        if (b != lastBright) { if (lastBright >= 0 || b == 1) event(sec, E_BRIGHT, b); lastBright = b; if (b == 1) s.bright = true; }
        int bp = 0;
        try { bp = my.cusrom.assistant.charge.ChargeGuard.get(ctx).reason() == 2 ? 1 : 0; } catch (Throwable ignored) { }
        if (bp == 1 && on) s.bypassMs += dt;
        if (bp != lastBypass) { if (lastBypass >= 0 || bp == 1) event(sec, E_BYPASS, bp); lastBypass = bp; }
        int rec = ScreenRecorder.isRunning() ? 1 : 0;
        if (rec != lastRec) {
            if (lastRec >= 0 || rec == 1) event(sec, E_REC, rec);
            if (rec == 1) s.recCount++;
            lastRec = rec;
        }
        if (!on) return;
        float f = probe.fps();
        if (f >= 1) {
            int v = Math.min(MAX_FPS, Math.round(f));
            hist[v]++;
            s.fpsN++;
            s.fpsSum += v;
            bucketSum += v;
            bucketN++;
        }
        bucketMode = mode;
        if (++bucketSec >= s.tlSpan) pushBucket();
        if (++battTick >= 15) { battTick = 0; temp(s); }
    }

    private void pushBucket() {
        if (tlLen == BUCKETS) {   // penuh: gabung berpasangan, gandakan tempoh setiap bar
            for (int i = 0; i < BUCKETS / 2; i++) {
                int a = tlBuf[2 * i], b = tlBuf[2 * i + 1];
                tlBuf[i] = a > 0 && b > 0 ? (a + b) / 2 : Math.max(a, b);
                tlModeBuf[i] = tlModeBuf[2 * i + 1];
            }
            tlLen = BUCKETS / 2;
            cur.tlSpan *= 2;
        }
        tlBuf[tlLen] = bucketN > 0 ? Math.round((float) bucketSum / bucketN) : 0;
        tlModeBuf[tlLen] = bucketMode;
        tlLen++;
        bucketSum = bucketN = bucketSec = 0;
    }

    private void event(int sec, int type, int val) {
        if (cur.events.size() < MAX_EVENTS) cur.events.add(new int[]{sec, type, val});
    }

    private void temp(Session s) {
        Intent bi = battery();
        if (bi == null) return;
        float t = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        if (t > s.tempMax) s.tempMax = t;
    }

    private Intent battery() {
        try { return ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); }
        catch (Exception e) { return null; }
    }

    private static int level(Intent bi) {
        return bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
    }

    private void finish() {
        Session s = cur;
        if (s == null) return;
        if (bucketSec > 0) pushBucket();
        cur = null;
        paused = false;
        s.tl = java.util.Arrays.copyOf(tlBuf, tlLen);
        s.tlMode = java.util.Arrays.copyOf(tlModeBuf, tlLen);
        s.end = System.currentTimeMillis();
        temp(s);
        Intent bi = battery();
        s.battEnd = bi == null ? -1 : level(bi);
        // 1% terendah: FPS di bawahnya terletak 1% sampel
        if (s.fpsN > 0) {
            int need = Math.max(1, s.fpsN / 100), acc = 0;
            for (int v = 1; v <= MAX_FPS; v++) { acc += hist[v]; if (acc >= need) { s.low1 = v; break; } }
        }
        try {
            s.calls = Features.on(ctx, "game_block_calls", false);
            s.sound = Math.max(0, Math.min(3, Features.prefs(ctx).getInt("game_audio", 0)));
            String e = GameScale.effective(ctx, s.pkg);
            if (e == null) e = GameScale.get(ctx, s.pkg);
            s.scale = e.startsWith("-") ? 100 : Math.round(Float.parseFloat(e) * 100);
        } catch (Throwable t) { Log.w(TAG, "tetapan", t); }
        Log.i(TAG, "sesi tamat: " + s.pkg + " main=" + s.playMs / 1000 + "s fps=" + s.avgFps() + " low=" + s.low1);
        if (s.playMs < MIN_SAVE) return;
        Context app = ctx.getApplicationContext();
        new Thread(() -> save(app, s), "game-stats").start();
        if (s.playMs >= MIN_SUMMARY && Features.on(ctx, "game_summary", true)) {
            try { notifySummary(app, s); } catch (Throwable t) { Log.w(TAG, "ringkasan", t); }
        }
    }

    // ------------------------------------------------------------------ ringkasan
    private static void notifySummary(Context c, Session s) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, c.getString(R.string.gs_channel), NotificationManager.IMPORTANCE_HIGH);
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        int id = 5000 + (int) ((s.start / 1000) % 1000);
        PendingIntent open = PendingIntent.getActivity(c, id,
                new Intent(c, GameSessionActivity.class).putExtra(GameSessionActivity.EXTRA_START, s.start)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        int avg = s.avgFps();
        String line = c.getString(R.string.gs_n_line, dur(c, s.playMs), avg > 0 ? String.valueOf(avg) : "--",
                c.getString(MODE_NAME[s.mainMode()]));
        Notification n = new Notification.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_m_game)
                .setContentTitle(c.getString(R.string.gs_n_title, s.label))
                .setContentText(line)
                .setStyle(new Notification.BigTextStyle().bigText(line + "\n" + modesLine(c, s)))
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, c.getString(R.string.gs_n_view), open).build())
                .setAutoCancel(true)
                .setTimeoutAfter(8000)
                .setCategory(Notification.CATEGORY_STATUS)
                .build();
        nm.notify(id, n);
    }

    /** "BOOST 42 min, Prestasi 30 min" — mod yang digunakan sekurang-kurangnya 1 minit. */
    public static String modesLine(Context c, Session s) {
        StringBuilder b = new StringBuilder();
        Integer[] order = {0, 1, 2, 3};
        java.util.Arrays.sort(order, (x, y) -> Long.compare(s.modeMs[y], s.modeMs[x]));
        for (int i : order) {
            if (s.modeMs[i] < 60_000) continue;
            if (b.length() > 0) b.append(", ");
            b.append(c.getString(MODE_NAME[i])).append(' ').append(dur(c, s.modeMs[i]));
        }
        return b.toString();
    }

    public static String dur(Context c, long ms) {
        long m = ms / 60_000, hr = m / 60;
        return hr > 0 ? c.getString(R.string.gs_dur_hm, hr, m % 60) : c.getString(R.string.gs_dur_m, Math.max(1, m));
    }
}
