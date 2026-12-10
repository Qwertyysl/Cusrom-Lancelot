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
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.json.JSONArray;
import org.json.JSONObject;

/** Servis latar depan muat turun: booster berbilang sambungan, simpan ke folder Download. */
public final class DlService extends Service {
    static final String CH = "downloads";
    static final int RUN = 0, DONE = 1, FAIL = 2, CANCELLED = 3;

    static final class Item {
        long id;
        String name, url, mime;
        Uri uri;
        volatile int state = RUN;
        volatile long total = -1, done;
        volatile long speed, baseline = -1;      // bait/s
        long started, finished;
        long avgBps, avgBoostBps;
        volatile boolean ranges;
        volatile String error;
        volatile SegDownload dl;
    }

    static final List<Item> items = new CopyOnWriteArrayList<>();
    static final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static long nextId = System.currentTimeMillis();
    private static boolean loaded;

    private Network cell;
    private ConnectivityManager.NetworkCallback cellCb;
    private boolean ticking;

    // ------------------------------------------------------------------ API
    static void start(Context c, String url, String ua, String referer, String cd, String mime, String name) {
        Intent i = new Intent(c, DlService.class)
                .putExtra("url", url).putExtra("ua", ua).putExtra("ref", referer)
                .putExtra("cd", cd).putExtra("mime", mime).putExtra("name", name);
        c.startForegroundService(i);
    }

    static void load(Context c) {
        if (loaded) return;
        loaded = true;
        try {
            JSONArray a = new JSONArray(c.getSharedPreferences("downloads", MODE_PRIVATE).getString("done", "[]"));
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
                it.state = DONE;
                items.add(it);
            }
        } catch (Exception ignored) { }
    }

    static void persist(Context c) {
        JSONArray a = new JSONArray();
        try {
            for (Item it : items) {
                if (it.state != DONE || it.uri == null) continue;
                a.put(new JSONObject().put("id", it.id).put("n", it.name).put("u", it.uri.toString())
                        .put("m", it.mime).put("t", it.total).put("f", it.finished)
                        .put("a", it.avgBps).put("b", it.avgBoostBps));
                if (a.length() >= 60) break;
            }
        } catch (Exception ignored) { }
        c.getSharedPreferences("downloads", MODE_PRIVATE).edit().putString("done", a.toString()).apply();
    }

    static void cancel(Item it) {
        SegDownload d = it.dl;
        if (d != null) d.cancel();
        it.state = CANCELLED;
    }

    static void remove(Context c, Item it) {
        items.remove(it);
        persist(c);
        fire();
    }

    private static void fire() { for (Runnable r : listeners) H.post(r); }

    // ------------------------------------------------------------------ servis
    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        load(this);
        channel();
        startForeground(1, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (intent != null && intent.getStringExtra("url") != null) begin(intent);
        else if (!active()) stopSelf();
        if (!ticking) { ticking = true; H.post(tick); }
        return START_NOT_STICKY;
    }

    private void channel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH, getString(R.string.downloads),
                    NotificationManager.IMPORTANCE_LOW));
        }
    }

    private static boolean active() {
        for (Item it : items) if (it.state == RUN) return true;
        return false;
    }

    private Notification note() {
        long tot = 0, dn = 0, sp = 0, base = 0;
        int n = 0;
        for (Item it : items) {
            if (it.state != RUN) continue;
            n++;
            tot += Math.max(0, it.total);
            dn += it.done;
            sp += it.speed;
            base += it.baseline < 0 ? it.speed : Math.min(it.baseline, it.speed);
        }
        String text = n == 0 ? getString(R.string.dl_done_all)
                : fmtSpeed(base) + (sp > base ? "  +  " + fmtSpeed(sp - base) + " boost" : "");
        Intent open = new Intent(this, DownloadsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(n <= 1 ? getString(R.string.dl_running_one) : getString(R.string.dl_running_many, n))
                .setContentText(text)
                .setOnlyAlertOnce(true)
                .setOngoing(n > 0)
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE));
        if (n > 0) b.setProgress(100, tot > 0 ? (int) (dn * 100 / tot) : 0, tot <= 0);
        return b.build();
    }

    private final Runnable tick = new Runnable() {
        final Map<Long, Long> last = new HashMap<>();
        @Override public void run() {
            for (Item it : items) {
                if (it.state != RUN || it.dl == null) continue;
                long d = it.dl.done.get();
                Long prev = last.get(it.id);
                it.speed = prev == null ? 0 : Math.max(0, (d - prev) * 2);   // setiap 500 ms
                last.put(it.id, d);
                it.done = d;
                it.total = it.dl.length;
                it.baseline = it.dl.baselineBps;
                it.ranges = it.dl.ranges;
            }
            getSystemService(NotificationManager.class).notify(1, note());
            fire();
            if (active()) H.postDelayed(this, 500);
            else {
                ticking = false;
                releaseCell();
                stopForeground(STOP_FOREGROUND_DETACH);
                getSystemService(NotificationManager.class).notify(1, note());
                stopSelf();
            }
        }
    };

    private void begin(Intent in) {
        Store st = new Store(this);
        Item it = new Item();
        it.id = nextId++;
        it.url = in.getStringExtra("url");
        it.mime = in.getStringExtra("mime");
        if (it.mime == null || it.mime.isEmpty()) it.mime = "application/octet-stream";
        it.name = safeName(in.getStringExtra("name"));
        it.started = System.currentTimeMillis();
        items.add(0, it);
        Map<String, String> hdr = new HashMap<>();
        String ua = in.getStringExtra("ua");
        if (ua != null) hdr.put("User-Agent", ua);
        String ref = in.getStringExtra("ref");
        if (ref != null && ref.startsWith("http")) hdr.put("Referer", ref);
        String ck = android.webkit.CookieManager.getInstance().getCookie(it.url);
        if (ck != null) hdr.put("Cookie", ck);
        int conns = st.on(Store.BOOST) ? st.num(Store.BOOST_CONN, 8) : 1;
        if (st.on(Store.BOOST) && st.on(Store.BOOST_CELL)) requestCell();
        new Thread(() -> runItem(it, hdr, conns), "dl-item").start();
        fire();
    }

    private void runItem(Item it, Map<String, String> hdr, int conns) {
        ContentResolver cr = getContentResolver();
        ParcelFileDescriptor pfd = null;
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, it.name);
            v.put(MediaStore.Downloads.MIME_TYPE, it.mime);
            v.put(MediaStore.Downloads.IS_PENDING, 1);
            it.uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (it.uri == null) throw new IllegalStateException("MediaStore");
            pfd = cr.openFileDescriptor(it.uri, "rw");
            FileOutputStream fos = new FileOutputStream(pfd.getFileDescriptor());
            SegDownload d = new SegDownload(it.url, hdr, conns, this::open, fos.getChannel());
            it.dl = d;
            boolean ok = d.run();
            it.done = d.done.get();
            it.total = d.length > 0 ? d.length : it.done;
            fos.getChannel().force(false);
            if (ok && it.state == RUN) {
                ContentValues f = new ContentValues();
                f.put(MediaStore.Downloads.IS_PENDING, 0);
                cr.update(it.uri, f, null, null);
                it.finished = System.currentTimeMillis();
                long secs = Math.max(1, (it.finished - it.started) / 1000);
                it.avgBps = it.total / secs;
                it.avgBoostBps = d.baselineBps < 0 ? 0 : Math.max(0, it.avgBps - d.baselineBps);
                it.state = DONE;
                Log.i(Glue.TAG, "muat turun siap " + (it.total / 1024) + " KB, " + secs + " s, garis dasar "
                        + d.baselineBps / 1024 + " KB/s, purata " + it.avgBps / 1024 + " KB/s, range=" + d.ranges);
                persist(this);
            } else {
                if (it.state == RUN) { it.state = FAIL; it.error = d.error; }
                Log.w(Glue.TAG, "muat turun gagal: " + d.error);
                cr.delete(it.uri, null, null);
            }
        } catch (Exception e) {
            it.state = FAIL;
            it.error = e.toString();
            Log.w(Glue.TAG, "muat turun: " + e);
            if (it.uri != null) try { cr.delete(it.uri, null, null); } catch (Exception ignored) { }
        } finally {
            if (pfd != null) try { pfd.close(); } catch (Exception ignored) { }
            it.speed = 0;
            fire();
        }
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
            @Override public void onAvailable(Network n) { cell = n; Log.i(Glue.TAG, "booster: data mudah alih sedia"); }
            @Override public void onLost(Network n) { if (n.equals(cell)) cell = null; }
        };
        try {
            cm.requestNetwork(new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cellCb);
            // beri masa rangkaian selular naik sebelum pekerja tambahan bermula (garis dasar 1.5 s)
        } catch (Exception e) {
            cellCb = null;
            Log.w(Glue.TAG, "booster selular: " + e);
        }
    }

    private void releaseCell() {
        if (cellCb == null) return;
        try { getSystemService(ConnectivityManager.class).unregisterNetworkCallback(cellCb); } catch (Exception ignored) { }
        cellCb = null;
        cell = null;
    }

    @Override public void onDestroy() {
        releaseCell();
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
