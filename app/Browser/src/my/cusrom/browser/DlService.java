package my.cusrom.browser;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;
import android.webkit.MimeTypeMap;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Servis latar depan muat turun: booster berbilang sambungan (ChunkDl), jeda/sambung, simpan ke
 * folder Download. Muat turun berjalan/dijeda disimpan (prefs "active") supaya selamat bila app
 * ditutup: selepas itu ia muncul sebagai dijeda dan boleh disambung.
 */
public final class DlService extends Service {
    static final String CH = "downloads", CH_DONE = "downloads_done";
    static final String ACT_CANCEL = "my.cusrom.browser.DL_CANCEL", ACT_PAUSE = "my.cusrom.browser.DL_PAUSE",
            ACT_RESUME = "my.cusrom.browser.DL_RESUME";
    static final int NID = 1, NID_DONE = 2;
    static final int RUN = 0, DONE = 1, FAIL = 2, CANCELLED = 3, PAUSED = 4;
    static final int STOP_NONE = 0, STOP_PAUSE = 1, STOP_CANCEL = 2;
    static final String APK = "application/vnd.android.package-archive";

    static final class Item {
        long id;
        String name, url, mime, dir, ua, ref;
        Uri uri;
        volatile int state = RUN;
        volatile long total = -1, done;
        volatile long speed, baseline = -1;      // bait/s
        /** Kelajuan langsung sambungan tunggal terpantas (-1 = tiada booster). */
        volatile long single = -1;
        long started, finished;
        long avgBps, avgBoostBps;
        volatile boolean ranges;
        volatile String error;
        volatile ChunkDl dl;
        // kemajuan untuk sambung (dari enjin bila dijeda, atau dari simpanan)
        long chunk;
        long[] got;
        String etag, lastModified;
        /** Rangkaian kedua (data mudah alih) dipakai oleh pekerja ganjil. */
        volatile boolean cell;
        volatile int stop = STOP_NONE;
        volatile Thread runner;
        volatile boolean resumeWanted;

        boolean active() { return state == RUN || state == PAUSED; }
        boolean pausable() { return ranges && total > 0; }
    }

    static final List<Item> items = new CopyOnWriteArrayList<>();
    static final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static long nextId = System.currentTimeMillis();
    private static boolean loaded;

    private Network cell;
    private ConnectivityManager.NetworkCallback cellCb;
    private boolean ticking;
    private int tickNo;
    /** Muat turun yang dimulakan sejak servis ini hidup (untuk pemberitahuan akhir). */
    private final java.util.Set<Long> session = new java.util.HashSet<>();

    // ------------------------------------------------------------------ API
    static void start(Context c, String url, String ua, String referer, String cd, String mime, String name) {
        Intent i = new Intent(c, DlService.class)
                .putExtra("url", url).putExtra("ua", ua).putExtra("ref", referer)
                .putExtra("cd", cd).putExtra("mime", mime).putExtra("name", name);
        c.startForegroundService(i);
    }

    static void pause(Context c, Item it) {
        if (it.state != RUN || !it.pausable()) return;
        it.resumeWanted = false;
        it.stop = STOP_PAUSE;
        ChunkDl d = it.dl;
        if (d != null) d.cancel();
        fire();
    }

    static void resume(Context c, Item it) {
        // Sambung ditekan semasa jeda belum selesai: sambung sebaik enjin lama berhenti
        if (it.state == RUN && it.stop == STOP_PAUSE) { it.resumeWanted = true; return; }
        if (it.state != PAUSED) return;
        c.startForegroundService(new Intent(c, DlService.class).setAction(ACT_RESUME).putExtra("id", it.id));
    }

    static void load(Context c) {
        if (loaded) return;
        loaded = true;
        android.content.SharedPreferences sp = c.getSharedPreferences("downloads", MODE_PRIVATE);
        try {
            // muat turun yang belum siap (app ditutup / dijeda): kembali sebagai dijeda
            JSONArray a = new JSONArray(sp.getString("active", "[]"));
            for (int i = 0; i < a.length(); i++) {
                Item it = fromJson(a.getJSONObject(i));
                if (it.uri == null || it.got == null) continue;
                it.state = PAUSED;
                it.ranges = true;
                items.add(it);
            }
        } catch (Exception e) {
            Log.w(Glue.TAG, "muat turun aktif: " + e);
        }
        try {
            JSONArray a = new JSONArray(sp.getString("done", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Item it = new Item();
                it.id = o.getLong("id");
                it.name = o.getString("n");
                it.uri = Uri.parse(o.getString("u"));
                it.mime = o.optString("m", "*/*");
                it.total = o.getLong("t");
                it.done = it.total;
                it.finished = o.getLong("f");
                it.avgBps = o.optLong("a");
                it.avgBoostBps = o.optLong("b");
                it.dir = o.optString("p", "Download");
                it.state = DONE;
                items.add(it);
            }
        } catch (Exception ignored) { }
    }

    private static Item fromJson(JSONObject o) throws Exception {
        Item it = new Item();
        it.id = o.getLong("id");
        it.name = o.getString("n");
        it.url = o.getString("url");
        it.uri = o.has("u") ? Uri.parse(o.getString("u")) : null;
        it.mime = o.optString("m", "application/octet-stream");
        it.dir = o.optString("p", "Download");
        it.ua = o.optString("ua", null);
        it.ref = o.optString("ref", null);
        it.total = o.optLong("t", -1);
        it.chunk = o.optLong("c", 0);
        it.etag = o.optString("e", null);
        it.lastModified = o.optString("lm", null);
        it.started = o.optLong("s", System.currentTimeMillis());
        it.cell = o.optBoolean("cell");
        String g = o.optString("g", "");
        if (!g.isEmpty()) {
            String[] v = g.split(",");
            it.got = new long[v.length];
            long sum = 0;
            for (int i = 0; i < v.length; i++) { it.got[i] = Long.parseLong(v[i]); sum += it.got[i]; }
            it.done = sum;
        }
        return it;
    }

    /** Kemajuan semasa item (dari enjin jika berjalan). */
    private static void capture(Item it) {
        ChunkDl d = it.dl;
        if (d == null || !d.ranges) return;
        long[] g = d.gotArray();
        if (g == null) return;
        it.got = g;
        it.chunk = d.chunk;
        it.total = d.length;
        it.etag = d.etag;
        it.lastModified = d.lastModified;
        it.ranges = true;
    }

    static void persist(Context c) {
        JSONArray a = new JSONArray(), act = new JSONArray();
        try {
            for (Item it : items) {
                if (it.active()) {
                    if (it.state == RUN) capture(it);
                    if (it.uri == null || it.got == null || !it.ranges) continue;
                    StringBuilder g = new StringBuilder();
                    for (int i = 0; i < it.got.length; i++) g.append(i == 0 ? "" : ",").append(it.got[i]);
                    JSONObject o = new JSONObject().put("id", it.id).put("n", it.name).put("url", it.url)
                            .put("u", it.uri.toString()).put("m", it.mime).put("p", it.dir).put("t", it.total)
                            .put("c", it.chunk).put("g", g.toString()).put("s", it.started).put("cell", it.cell);
                    if (it.ua != null) o.put("ua", it.ua);
                    if (it.ref != null) o.put("ref", it.ref);
                    if (it.etag != null) o.put("e", it.etag);
                    if (it.lastModified != null) o.put("lm", it.lastModified);
                    act.put(o);
                    continue;
                }
                if (it.state != DONE || it.uri == null || a.length() >= 60) continue;
                a.put(new JSONObject().put("id", it.id).put("n", it.name).put("u", it.uri.toString())
                        .put("m", it.mime).put("t", it.total).put("f", it.finished)
                        .put("a", it.avgBps).put("b", it.avgBoostBps).put("p", it.dir));
            }
        } catch (Exception ignored) { }
        c.getSharedPreferences("downloads", MODE_PRIVATE).edit()
                .putString("done", a.toString()).putString("active", act.toString()).apply();
    }

    /** Batal: hentikan (jika berjalan) dan padam fail separa. */
    static void cancel(Context c, Item it) {
        if (it.state == RUN) {
            it.resumeWanted = false;
            it.stop = STOP_CANCEL;
            it.state = CANCELLED;          // runItem menyemak keadaan ini selepas it.dl ditetapkan
            ChunkDl d = it.dl;
            if (d != null) d.cancel();
        } else if (it.state == PAUSED) {
            it.state = CANCELLED;
            Context app = c.getApplicationContext();
            Uri u = it.uri;
            if (u != null) new Thread(() -> {
                try { app.getContentResolver().delete(u, null, null); } catch (Exception ignored) { }
            }, "dl-del").start();
            it.got = null;
            persist(c);
        }
        fire();
    }

    /** Buang semua yang sudah tamat (siap/gagal/dibatal) dari senarai; fail tidak disentuh. */
    static void clearFinished(Context c) {
        for (Item it : items) if (!it.active()) items.remove(it);
        persist(c);
        fire();
    }

    /**
     * Padam fail muat turun. Pulang null jika selesai (atau fail sudah tiada), atau IntentSender
     * pengesahan sistem bila MediaStore tidak mengiktiraf app ini sebagai pemilik (cth. selepas pasang semula).
     */
    static android.content.IntentSender deleteFile(Context c, Item it) {
        if (it.uri == null) return null;
        try {
            c.getContentResolver().delete(it.uri, null, null);
            return null;
        } catch (SecurityException e) {
            try {
                return MediaStore.createDeleteRequest(c.getContentResolver(),
                        java.util.Collections.singletonList(it.uri)).getIntentSender();
            } catch (Exception e2) {
                Log.w(Glue.TAG, "padam fail: " + e2);
                return null;
            }
        } catch (Exception e) {
            Log.w(Glue.TAG, "padam fail: " + e);   // fail sudah dipadam di tempat lain
            return null;
        }
    }

    static void remove(Context c, Item it) {
        if (it.active()) { cancel(c, it); }
        items.remove(it);
        persist(c);
        fire();
    }

    /** Intent membuka fail siap; APK terus ke pemasang pakej. */
    static Intent openIntent(Item it) {
        String mime = it.mime;
        if (it.name != null && it.name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) mime = APK;
        else if (mime == null || mime.isEmpty() || "application/octet-stream".equals(mime)) {
            String m = mimeOf(it.name);
            if (m != null) mime = m;
        }
        return new Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    static String mimeOf(String name) {
        if (name == null) return null;
        int d = name.lastIndexOf('.');
        if (d < 0) return null;
        String ext = name.substring(d + 1).toLowerCase(java.util.Locale.ROOT);
        if ("apk".equals(ext)) return APK;
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
    }

    private static void fire() { for (Runnable r : listeners) H.post(r); }

    // ------------------------------------------------------------------ servis
    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        load(this);
        channel();
        String act = intent == null ? null : intent.getAction();
        if (ACT_CANCEL.equals(act) || ACT_PAUSE.equals(act)) {
            // butang pada pemberitahuan: satu (id) atau semua (-1)
            long id = intent.getLongExtra("id", -1);
            for (Item it : items) {
                if (id != -1 && it.id != id) continue;
                if (ACT_PAUSE.equals(act)) pause(this, it);
                else cancel(this, it);
            }
            if (!ticking) stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NID, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (ACT_RESUME.equals(act)) {
            long id = intent.getLongExtra("id", -1);
            for (Item it : items) if (it.id == id) begin(it);
        } else if (intent != null && intent.getStringExtra("url") != null) {
            beginNew(intent);
        }
        if (!ticking && active()) { ticking = true; H.post(tick); }
        else if (!active()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); }
        return START_NOT_STICKY;
    }

    private void channel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH, getString(R.string.downloads),
                    NotificationManager.IMPORTANCE_LOW));
        }
        if (nm.getNotificationChannel(CH_DONE) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH_DONE, getString(R.string.dl_ch_done),
                    NotificationManager.IMPORTANCE_DEFAULT));
        }
    }

    private static boolean active() {
        for (Item it : items) if (it.state == RUN) return true;
        return false;
    }

    /**
     * Pemberitahuan semasa memuat turun. Bila bar kemajuan dipapar, Android menyembunyikan teks
     * kandungan dalam paparan kecil, jadi peratus + nama di tajuk dan kelajuan (biasa + boost) di
     * subteks kepala; butiran penuh (saiz, baki masa, sambungan) dalam paparan kembang.
     */
    private Notification note() {
        long tot = 0, dn = 0, sp = 0, base = 0;
        int n = 0, conns = 0;
        boolean unknown = false, canPause = true;
        Item one = null;
        for (Item it : items) {
            if (it.state != RUN) continue;
            n++;
            one = it;
            if (it.total <= 0) unknown = true;
            if (!it.pausable()) canPause = false;
            tot += Math.max(0, it.total);
            dn += it.done;
            sp += it.speed;
            base += normal(it);
            ChunkDl d = it.dl;
            if (d != null) for (byte s : d.wState) if (s == ChunkDl.W_RECV || s == ChunkDl.W_CONNECT) conns++;
        }
        int pct = tot > 0 ? (int) Math.min(100, dn * 100 / tot) : 0;
        String title = n <= 1
                ? (one == null ? getString(R.string.dl_running_one)
                        : (unknown ? "" : pct + "% · ") + one.name)
                : getString(R.string.dl_running_many, n) + (unknown ? "" : " · " + pct + "%");
        String speed = sp <= 0 ? "" : fmtSpeed(base) + (sp > base ? " + " + fmtSpeed(sp - base) + " boost" : "");
        StringBuilder detail = new StringBuilder();
        detail.append(fmtSize(dn)).append(" / ").append(unknown ? "?" : fmtSize(tot));
        if (!unknown && sp > 0 && tot > dn) {
            long secs = (tot - dn) / Math.max(1, sp);
            detail.append(" · ").append(secs >= 60 ? getString(R.string.dl_min_left, secs / 60)
                    : getString(R.string.dl_sec_left, secs));
        }
        if (!speed.isEmpty()) detail.append("\n").append(getString(R.string.dl_speed_line, speed));
        if (conns > 1) detail.append("\n").append(getString(R.string.dl_conns, conns));
        else if (one != null && one.dl != null && one.done > 0 && !one.ranges) detail.append("\n").append(getString(R.string.dl_no_boost));
        Intent open = new Intent(this, DownloadsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        long target = n == 1 && one != null ? one.id : -1L;
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(detail.toString().replace('\n', ' '))
                .setStyle(new Notification.BigTextStyle().bigText(detail))
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_PROGRESS)
                // tanpa ini Android menangguh pemberitahuan servis latar depan ~10 s (muat turun pendek tidak nampak)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE));
        if (!speed.isEmpty()) b.setSubText(speed);
        if (n > 0) {
            b.setProgress(100, pct, unknown);
            if (canPause) {
                Intent pause = new Intent(this, DlService.class).setAction(ACT_PAUSE).putExtra("id", target);
                b.addAction(new Notification.Action.Builder(null, getString(R.string.dl_pause),
                        PendingIntent.getService(this, 3, pause, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
            }
            Intent stop = new Intent(this, DlService.class).setAction(ACT_CANCEL).putExtra("id", target);
            b.addAction(new Notification.Action.Builder(null, getString(R.string.cancel),
                    PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        }
        return b.build();
    }

    /**
     * Pemberitahuan akhir ikut keputusan sesi ini: siap -> nama, saiz, purata + boost (ketik buka
     * fail); gagal -> sebab; dibatalkan/dijeda -> tiada pemberitahuan.
     */
    private void finalNote() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        List<Item> ok = new ArrayList<>(), bad = new ArrayList<>();
        for (Item it : items) {
            if (!session.contains(it.id)) continue;
            if (it.state == DONE) ok.add(it);
            else if (it.state == FAIL || it.state == PAUSED && it.error != null) bad.add(it);
        }
        session.clear();
        if (ok.isEmpty() && bad.isEmpty()) return;
        Notification.Builder b = new Notification.Builder(this, CH_DONE).setAutoCancel(true);
        Intent tap = new Intent(this, DownloadsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!ok.isEmpty()) {
            Item a = ok.get(0);
            b.setSmallIcon(android.R.drawable.stat_sys_download_done);
            if (ok.size() == 1 && bad.isEmpty()) {
                b.setContentTitle(getString(R.string.dl_n_done_one, a.name));
                String t = fmtSize(a.total);
                if (a.avgBps > 0) t += " · " + getString(R.string.dl_avg, fmtSpeed(a.avgBps));
                if (a.avgBoostBps > 0) t += " (boost " + fmtSpeed(a.avgBoostBps) + ")";
                t += " · " + (a.dir == null ? "Download" : a.dir);
                b.setContentText(t).setStyle(new Notification.BigTextStyle().bigText(t));
                tap = openIntent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            } else {
                b.setContentTitle(getString(R.string.dl_n_done_many, ok.size()));
                StringBuilder t = new StringBuilder();
                for (Item it : ok) t.append(it.name).append(" · ").append(fmtSize(it.total)).append('\n');
                for (Item it : bad) t.append(it.name).append(" · ").append(getString(R.string.dl_failed)).append('\n');
                b.setContentText(ok.get(0).name).setStyle(new Notification.BigTextStyle().bigText(t.toString().trim()));
            }
        } else {
            Item a = bad.get(0);
            b.setSmallIcon(android.R.drawable.stat_notify_error);
            b.setContentTitle(bad.size() == 1 ? getString(R.string.dl_n_failed_one, a.name)
                    : getString(R.string.dl_n_failed_many, bad.size()));
            String why = a.error == null ? null : a.state == PAUSED ? getString(R.string.dl_failed_resume, a.error) : a.error;
            if (why != null) b.setContentText(why).setStyle(new Notification.BigTextStyle().bigText(why));
        }
        b.setContentIntent(PendingIntent.getActivity(this, 2, tap,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        nm.notify(NID_DONE, b.build());
    }

    private final Runnable tick = new Runnable() {
        final Map<Long, Long> last = new HashMap<>();
        @Override public void run() {
            for (Item it : items) {
                if (it.state != RUN || it.dl == null) continue;
                ChunkDl d = it.dl;
                long dn = d.done.get();
                Long prev = last.get(it.id);
                long inst = prev == null ? 0 : Math.max(0, (dn - prev) * 2);   // setiap 500 ms
                it.speed = it.speed == 0 ? inst : (it.speed + inst) / 2;
                last.put(it.id, dn);
                it.done = dn;
                if (d.length > 0) it.total = d.length;
                it.baseline = d.baselineBps;
                long best = -1;
                int recv = 0;
                for (int w = 0; w < d.wSpeed.length; w++) {
                    if (d.wState[w] != ChunkDl.W_RECV) continue;
                    recv++;
                    best = Math.max(best, d.wSpeed[w]);
                }
                it.single = recv > 1 ? best : -1;
                it.ranges = d.ranges;
            }
            fire();
            // kemajuan disimpan setiap ~3 s: app ditutup paksa = muat turun dijeda, bukan hilang
            if (++tickNo % 6 == 0) persist(DlService.this);
            if (active()) {
                getSystemService(NotificationManager.class).notify(NID, note());
                H.postDelayed(this, 500);
            } else {
                ticking = false;
                persist(DlService.this);
                releaseCell();
                stopForeground(STOP_FOREGROUND_REMOVE);
                finalNote();
                stopSelf();
            }
        }
    };

    private void beginNew(Intent in) {
        Store st = new Store(this);
        Item it = new Item();
        it.id = nextId++;
        it.url = in.getStringExtra("url");
        it.mime = in.getStringExtra("mime");
        if (it.mime == null || it.mime.isEmpty()) it.mime = "application/octet-stream";
        it.name = safeName(in.getStringExtra("name"));
        String byName = mimeOf(it.name);
        if (byName != null && (it.mime.startsWith("application/octet-stream") || it.mime.equals("binary/octet-stream"))) it.mime = byName;
        it.started = System.currentTimeMillis();
        it.dir = st.dlDir();
        it.ua = in.getStringExtra("ua");
        String ref = in.getStringExtra("ref");
        it.ref = ref != null && ref.startsWith("http") ? ref : null;
        items.add(0, it);
        begin(it);
    }

    /** Mula / sambung item (tunggu enjin lama berhenti dahulu jika masih berjalan). */
    private void begin(Item it) {
        if (it.runner != null && it.runner.isAlive()) { it.resumeWanted = true; return; }
        Store st = new Store(this);
        it.state = RUN;
        it.stop = STOP_NONE;
        it.error = null;
        it.speed = 0;
        session.add(it.id);
        int conns = st.on(Store.BOOST) ? st.num(Store.BOOST_CONN, 8) : 1;
        if (st.on(Store.BOOST) && st.on(Store.BOOST_CELL)) { requestCell(); it.cell = true; }
        Context app = getApplicationContext();
        Thread t = new Thread(() -> runItem(app, it, conns), "dl-item");
        it.runner = t;
        t.start();
        fire();
    }

    private void runItem(Context app, Item it, int conns) {
        ContentResolver cr = app.getContentResolver();
        ParcelFileDescriptor pfd = null;
        boolean resume = it.uri != null && it.got != null;
        ChunkDl d = null;
        try {
            if (!resume) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, it.name);
                v.put(MediaStore.Downloads.MIME_TYPE, it.mime);
                v.put(MediaStore.Downloads.IS_PENDING, 1);
                v.put(MediaStore.Downloads.RELATIVE_PATH, it.dir + "/");
                try {
                    it.uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                } catch (IllegalArgumentException e) {
                    // folder pilihan ditolak MediaStore: simpan terus ke Download
                    Log.w(Glue.TAG, "folder " + it.dir + " ditolak: " + e.getMessage());
                    it.dir = "Download";
                    v.put(MediaStore.Downloads.RELATIVE_PATH, "Download/");
                    it.uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                }
                if (it.uri == null) throw new IllegalStateException("MediaStore");
            }
            try {
                pfd = cr.openFileDescriptor(it.uri, "rw");
            } catch (Exception e) {
                // fail separa dipadam (aplikasi fail / pembersihan sistem): mula semula
                if (!resume) throw e;
                Log.w(Glue.TAG, "fail separa hilang, mula semula: " + e);
                it.uri = null;
                it.got = null;
                runItem(app, it, conns);
                return;
            }
            FileOutputStream fos = new FileOutputStream(pfd.getFileDescriptor());
            final String ua = it.ua, ref = it.ref, url = it.url;
            d = new ChunkDl(url, () -> {
                Map<String, String> hdr = new HashMap<>();
                if (ua != null) hdr.put("User-Agent", ua);
                if (ref != null) hdr.put("Referer", ref);
                // kuki dibaca semasa (bukan disimpan): sesi yang dikemas kini semasa jeda kekal sah
                String ck = android.webkit.CookieManager.getInstance().getCookie(url);
                if (ck != null) hdr.put("Cookie", ck);
                return hdr;
            }, conns, this::open, fos.getChannel());
            if (resume) d.resumeFrom(it.total, it.chunk, it.got, it.etag, it.lastModified);
            final ChunkDl dd = d;
            d.onMeta = () -> meta(cr, it, dd);
            it.dl = d;
            if (it.state != RUN) d.cancel();      // dibatal sebelum sambungan bermula
            boolean ok = it.state == RUN && d.run();
            it.done = d.done.get();
            if (d.length > 0) it.total = d.length;
            it.ranges = d.ranges;
            fos.getChannel().force(false);
            if (d.restarted) Log.i(Glue.TAG, "fail di pelayan berubah sejak jeda: dimuat semula dari awal");
            if (ok && it.state == RUN) {
                ContentValues f = new ContentValues();
                f.put(MediaStore.Downloads.IS_PENDING, 0);
                cr.update(it.uri, f, null, null);
                it.finished = System.currentTimeMillis();
                long secs = Math.max(1, (it.finished - it.started) / 1000);
                it.avgBps = it.total / secs;
                it.avgBoostBps = d.baselineBps < 0 ? 0 : Math.max(0, it.avgBps - d.baselineBps);
                it.got = null;
                it.state = DONE;
                Log.i(Glue.TAG, "muat turun siap " + (it.total / 1024) + " KB, " + secs + " s, garis dasar "
                        + d.baselineBps / 1024 + " KB/s, purata " + it.avgBps / 1024 + " KB/s, range=" + d.ranges
                        + ", cubaan semula " + d.retries.get() + ", pautan baharu " + d.relinks.get());
            } else if (it.stop == STOP_CANCEL || it.state == CANCELLED) {
                it.state = CANCELLED;
                it.got = null;
                cr.delete(it.uri, null, null);
            } else if (d.ranges && d.gotArray() != null) {
                // dijeda, atau gagal selepas semua cubaan semula: kemajuan disimpan, boleh disambung
                capture(it);
                it.dl = null;
                if (it.stop != STOP_PAUSE) {
                    it.error = d.error;
                    Log.w(Glue.TAG, "muat turun terhenti (boleh disambung): " + d.error);
                }
                it.state = PAUSED;
            } else {
                it.state = FAIL;
                it.error = d.error;
                Log.w(Glue.TAG, "muat turun gagal: " + d.error);
                cr.delete(it.uri, null, null);
            }
        } catch (Exception e) {
            it.state = FAIL;
            it.error = ChunkDl.msg(e);
            Log.w(Glue.TAG, "muat turun: " + e);
            if (it.uri != null) try { cr.delete(it.uri, null, null); } catch (Exception ignored) { }
        } finally {
            if (pfd != null) try { pfd.close(); } catch (Exception ignored) { }
            it.speed = 0;
            if (it.state != RUN) it.dl = null;
            persist(app);
            fire();
            if (Thread.currentThread() == it.runner) {
                it.runner = null;
                if (it.resumeWanted && it.state == PAUSED) {
                    it.resumeWanted = false;
                    H.post(() -> resume(app, it));
                }
            }
        }
    }

    /**
     * Nama & jenis fail sebenar dari respons pertama (Content-Disposition / URL akhir selepas
     * lencongan), sebelum data ditulis. Membaiki fail ".bin": nama awal diteka sebelum respons, bila
     * pelayan hanya menyebut application/octet-stream.
     */
    private static void meta(ContentResolver cr, Item it, ChunkDl d) {
        try {
            String name = it.name;
            String cdName = nameFromDisposition(d.disposition);
            if (cdName != null) name = safeName(cdName);
            else if (!hasExt(name) || name.toLowerCase(java.util.Locale.ROOT).endsWith(".bin")) {
                String seg = lastSegment(d.finalUrl);
                if (seg != null && hasExt(seg)) name = safeName(seg);
            }
            String mime = mimeOf(name);
            if (mime == null && d.contentType != null) {
                String ct = d.contentType.split(";")[0].trim().toLowerCase(java.util.Locale.ROOT);
                if (!ct.isEmpty() && !ct.endsWith("octet-stream")) mime = ct;
            }
            if (mime == null) mime = it.mime;
            if (name.equals(it.name) && mime.equals(it.mime)) return;
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, mime);
            cr.update(it.uri, v, null, null);
            // MediaStore boleh menambah nombor bila nama sudah wujud: baca nama sebenar
            try (Cursor c = cr.query(it.uri, new String[]{MediaStore.Downloads.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) name = c.getString(0);
            }
            Log.i(Glue.TAG, "nama fail dari pelayan: " + name + " (" + mime + ")");
            it.name = name;
            it.mime = mime;
            fire();
        } catch (Exception e) {
            Log.w(Glue.TAG, "nama fail: " + e);
        }
    }

    static boolean hasExt(String n) {
        int d = n == null ? -1 : n.lastIndexOf('.');
        return d > 0 && n.length() - d >= 2 && n.length() - d <= 6;
    }

    static String lastSegment(String url) {
        if (url == null) return null;
        try {
            String p = Uri.parse(url).getLastPathSegment();   // sudah dinyahkod
            return p == null || p.isEmpty() ? null : p;
        } catch (Exception e) {
            return null;
        }
    }

    /** filename*=UTF-8''... (RFC 5987) diutamakan, kemudian filename="...". */
    static String nameFromDisposition(String cd) {
        if (cd == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("filename\\*\\s*=\\s*([\\w-]+)'[^']*'([^;]+)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(cd);
        if (m.find()) {
            try { return java.net.URLDecoder.decode(m.group(2).trim().replace("+", "%2B"), m.group(1)); }
            catch (Exception ignored) { }
        }
        m = java.util.regex.Pattern.compile("filename\\s*=\\s*(\"([^\"]*)\"|([^;]+))", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(cd);
        if (m.find()) {
            String v = m.group(2) != null ? m.group(2) : m.group(3);
            v = v == null ? null : v.trim();
            return v == null || v.isEmpty() ? null : v;
        }
        return null;
    }

    /** Pekerja ganjil guna data mudah alih bila "Wi-Fi + data" hidup dan rangkaian selular sedia. */
    private HttpURLConnection open(java.net.URL u, int worker) throws java.io.IOException {
        Network n = cell;
        HttpURLConnection h = n != null && worker % 2 == 1
                ? (HttpURLConnection) n.openConnection(u) : (HttpURLConnection) u.openConnection();
        h.setUseCaches(false);   // fail muat turun tidak masuk cache HTTP penjimat data
        return h;
    }

    private void requestCell() {
        if (cellCb != null) return;
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network act = cm.getActiveNetwork();
        NetworkCapabilities caps = act == null ? null : cm.getNetworkCapabilities(act);
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return;
        cellCb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { cell = n; cellUp = true; Log.i(Glue.TAG, "booster: data mudah alih sedia"); }
            @Override public void onLost(Network n) { if (n.equals(cell)) { cell = null; cellUp = false; } }
        };
        try {
            cm.requestNetwork(new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cellCb);
        } catch (Exception e) {
            cellCb = null;
            Log.w(Glue.TAG, "booster selular: " + e);
        }
    }

    /** Data mudah alih booster sedia (pekerja ganjil memakainya). */
    static volatile boolean cellUp;

    private void releaseCell() {
        if (cellCb == null) return;
        try { getSystemService(ConnectivityManager.class).unregisterNetworkCallback(cellCb); } catch (Exception ignored) { }
        cellCb = null;
        cell = null;
        cellUp = false;
    }

    @Override public void onDestroy() {
        releaseCell();
        persist(this);
        super.onDestroy();
    }

    // ------------------------------------------------------------------ format
    static String safeName(String n) {
        if (n == null || n.trim().isEmpty()) n = "download";
        n = n.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").trim();
        while (n.startsWith(".")) n = n.substring(1);
        if (n.isEmpty()) n = "download";
        if (n.length() > 120) {
            int dot = n.lastIndexOf('.');
            String ext = dot > 0 && n.length() - dot <= 10 ? n.substring(dot) : "";
            n = n.substring(0, 120 - ext.length()) + ext;
        }
        return n;
    }

    /**
     * Bahagian "biasa" kelajuan: apa yang satu sambungan capai SEKARANG (sambungan terpantas,
     * diukur langsung), bukan garis dasar awal yang beku. Selebihnya = boost.
     */
    static long normal(Item it) {
        if (it.single > 0) return Math.min(it.single, it.speed);
        return it.speed;   // satu sambungan sahaja: semuanya kelajuan biasa
    }

    static String fmtSpeed(long bps) {
        if (bps >= 1024 * 1024) return String.format(java.util.Locale.US, "%.1f MB/s", bps / 1048576f);
        return (bps / 1024) + " KB/s";
    }

    static String fmtSize(long b) {
        if (b < 0) return "?";
        if (b >= 1024L * 1024 * 1024) return String.format(java.util.Locale.US, "%.2f GB", b / 1073741824f);
        if (b >= 1024 * 1024) return String.format(java.util.Locale.US, "%.1f MB", b / 1048576f);
        return Math.max(1, b / 1024) + " KB";
    }

    static List<Item> snapshot() { return new ArrayList<>(items); }
}
