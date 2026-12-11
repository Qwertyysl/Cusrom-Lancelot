package com.android.server.cusrom;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.net.wifi.WifiManager;
import android.os.PowerManager;
import android.os.RecoverySystem;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.provider.Settings;
import android.util.Slog;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Enjin muat turun OTA CusRom (gantian Updater LineageOS yang tersembunyi), dalam system_server.
 *
 * Assistant (priv_app) tidak dibenarkan SELinux menulis fail OTA; system_server dibenarkan
 * (ota_package_file) dan uncrypt boleh membacanya. Jadi Assistant hanya menulis arahan, enjin ini
 * yang memuat turun ke /data/ota_package (bukan /data/lineageos_updates: Updater memadam fail yang
 * tak dikenalinya di situ), mengesahkan sha256 + tandatangan (otacerts CusRom), dan melapor keadaan.
 *
 * Arahan (Settings.Global cusrom_ota_cmd): "start:<masa>", "cancel:<masa>", "query:<masa>".
 * Tiada URL/nama fail dalam arahan: feed dibaca sendiri dari lineage.updater.uri.
 * Keadaan (Settings.Global cusrom_ota_state): "<keadaan>|<bait>|<jumlah>|<fail>|<datetime>|<mesej>"
 * keadaan = idle, checking, downloading, verifying, ready, failed, cancelled.
 * Semua ralat ditangkap (Throwable): ralat di sini tidak boleh menjatuhkan system_server.
 */
final class OtaDownloader {
    static final String TAG = "CusRomOta";
    static final String KEY_CMD = "cusrom_ota_cmd";
    static final String KEY_STATE = "cusrom_ota_state";
    static final String KEY_READY = "cusrom_ota_service";
    /**
     * 1 = sorok Updater LineageOS (Assistant menulis ini hanya selepas satu OTA yang dimuat turun
     * enjin ini berjaya dipasang); 0 = pulihkan. Boleh diterbalikkan bila-bila masa.
     */
    static final String KEY_HIDE = "cusrom_updater_hidden";
    static final String UPDATER = "org.lineageos.updater";
    static final File DIR = new File("/data/ota_package");
    static final String PREFIX = "CusRom-";
    /** Ruang bebas tambahan selepas zip (uncrypt + sistem). */
    static final long SPARE = 300L << 20;

    private final Context ctx;
    private final Handler handler;
    private volatile Thread worker;
    private volatile boolean cancel;
    private long lastWrite;

    OtaDownloader(Context c, Handler h) {
        ctx = c;
        handler = h;
    }

    void start() {
        try {
            ContentResolver cr = ctx.getContentResolver();
            // Keadaan "downloading" dari boot lalu tidak lagi benar; "ready" disahkan semula
            revalidate(true);
            cleanup();
            cr.registerContentObserver(Settings.Global.getUriFor(KEY_CMD), false,
                    new ContentObserver(handler) {
                        @Override public void onChange(boolean self) { command(); }
                    });
            cr.registerContentObserver(Settings.Global.getUriFor(KEY_HIDE), false,
                    new ContentObserver(handler) {
                        @Override public void onChange(boolean self) { syncUpdater(); }
                    });
            syncUpdater();
            Settings.Global.putInt(cr, KEY_READY, 1);
        } catch (Throwable t) {
            Slog.e(TAG, "mula", t);
        }
    }

    private void command() {
        try {
            String v = Settings.Global.getString(ctx.getContentResolver(), KEY_CMD);
            if (v == null) return;
            if (v.startsWith("start:")) startDownload();
            else if (v.startsWith("cancel:")) cancel = true;
            else if (v.startsWith("query:")) { if (worker == null) revalidate(false); }
            // Pasang ditekan: zip mungkin diubah uncrypt -> bukan lagi "ready" sehingga disemak semula
            else if (v.startsWith("consume:")) { if (worker == null) mark("used"); }
            // Pasang gagal dalam app: sedia untuk semakan semula (Sambung = sha256 + tandatangan sahaja)
            else if (v.startsWith("discard:")) { if (worker == null) mark("paused"); }
        } catch (Throwable t) {
            Slog.e(TAG, "arahan", t);
        }
    }

    private synchronized void startDownload() {
        if (worker != null && worker.isAlive()) return;   // satu muat turun sahaja
        cancel = false;
        worker = new Thread(this::run, "cusrom-ota");
        worker.start();
    }

    private void syncUpdater() {
        try {
            boolean hide = Settings.Global.getInt(ctx.getContentResolver(), KEY_HIDE, 0) == 1;
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            pm.getPackageInfo(UPDATER, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS);
            int want = hide ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            if (pm.getApplicationEnabledSetting(UPDATER) != want) {
                pm.setApplicationEnabledSetting(UPDATER, want, 0);
                Slog.i(TAG, "Updater LineageOS " + (hide ? "disorok" : "dipulihkan"));
            }
        } catch (Throwable t) {
            Slog.w(TAG, "updater", t);
        }
    }

    // ---------------------------------------------------------------------- muat turun
    private void run() {
        PowerManager.WakeLock wl = null;
        WifiManager.WifiLock wifi = null;
        File file = null;
        String name = "";
        long datetime = 0;
        try {
            PowerManager pm = ctx.getSystemService(PowerManager.class);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CusRom:ota");
            wl.setReferenceCounted(false);
            wl.acquire(3 * 3600_000L);
            // Wi-Fi tidak masuk mod jimat kuasa sepanjang muat turun (skrin padam / app di latar)
            try {
                WifiManager wm = ctx.getSystemService(WifiManager.class);
                if (wm != null) {
                    wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "CusRom:ota");
                    wifi.setReferenceCounted(false);
                    wifi.acquire();
                }
            } catch (Throwable t) { Slog.w(TAG, "wifilock", t); }
            state("checking", 0, 0, "", 0, "", true);
            JSONObject f = bestFile();
            if (f == null) { state("idle", 0, 0, "", 0, "none", true); return; }
            datetime = f.optLong("_datetime");
            String url = f.getString("url");
            if (!url.startsWith("https://")) throw new IllegalStateException("URL bukan https");
            name = new File(f.getString("filename")).getName();
            if (!name.startsWith(PREFIX) || !name.endsWith(".zip")) throw new IllegalStateException("nama fail: " + name);
            String sha = f.optString("sha256", "").toLowerCase();
            long size = f.optLong("size", 0);
            if (sha.length() != 64 || size <= 0) throw new IllegalStateException("sha256/saiz tiada dalam feed");
            file = new File(DIR, name);
            removeOthers(name);
            // Nama fail sama untuk semua build pada hari yang sama: fail/bahagian sedia ada hanya
            // digunakan jika milik build ini (sha256 dicatat dalam <fail>.sha). Jika tidak, buang dan
            // muat turun build terbaharu dari awal - bukan sambung atau pasang build yang dilangkau.
            File idf = new File(file.getPath() + ".sha");
            String had = "";
            try { had = new String(java.nio.file.Files.readAllBytes(idf.toPath()),
                    java.nio.charset.StandardCharsets.US_ASCII).trim(); } catch (Throwable ignored) { }
            if (!sha.equals(had)) {
                if (file.exists() || part(file).exists()) Slog.i(TAG, "buang fail build lain: " + name);
                file.delete();
                part(file).delete();
                parts(file).delete();
                try (FileOutputStream o = new FileOutputStream(idf)) {
                    o.write(sha.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                }
            }
            if (file.exists() && file.length() != size) {
                // fail separa dari build lama (muat turun berjujukan): sambung sebagai awalan siap
                if (file.length() < size && !part(file).exists()) file.renameTo(part(file));
                else file.delete();
            }
            if (!file.exists()) {
                long have = partial(file, size);
                if (DIR.getUsableSpace() < (size - have) + SPARE) {
                    throw new IllegalStateException("ruang storan tidak cukup");
                }
                download(url, file, size, name, datetime);
                if (cancel) { state("cancelled", partial(file, size), size, name, datetime, "", true); return; }
            }
            if (file.length() != size) throw new IllegalStateException("saiz tidak sepadan");

            state("verifying", size, size, name, datetime, "", true);
            if (!sha.equals(sha256(file))) throw new IllegalStateException("sha256 tidak sepadan");
            RecoverySystem.verifyPackage(file, null, null);   // sijil OTA CusRom (otacerts.zip)
            state("ready", size, size, name, datetime, "", true);
            Slog.i(TAG, "sedia: " + file);
        } catch (Throwable t) {
            Slog.e(TAG, "muat turun", t);
            // Fail separa disimpan untuk disambung; fail penuh yang gagal pengesahan dipadam
            try {
                if (file != null && !cancel && t.getMessage() != null
                        && (t.getMessage().contains("sha256") || t.getMessage().contains("saiz")
                        || t instanceof java.security.GeneralSecurityException)) file.delete();
            } catch (Throwable ignored) { }
            String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            if (cancel) state("cancelled", 0, 0, name, datetime, "", true);
            else state("failed", 0, 0, name, datetime, msg.replace('|', '/'), true);
        } finally {
            try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) { }
            try { if (wifi != null && wifi.isHeld()) wifi.release(); } catch (Throwable ignored) { }
            worker = null;
        }
    }

    // ------------------------------------------------------------------ muat turun berbilang sambungan
    /**
     * Pelayan fail GitHub menghadkan kelajuan setiap sambungan; satu sambungan sahaja sangat perlahan
     * walaupun internet laju. Fail dipecah kepada beberapa bahagian (Range) yang dimuat turun serentak
     * ke "<fail>.part"; kemajuan setiap bahagian disimpan dalam "<fail>.parts" supaya boleh disambung
     * selepas batal/reboot. Fail akhir hanya wujud selepas semua bahagian siap (rename).
     */
    private static final int CONNS = 4;
    private static final long MIN_SEG = 8L << 20;

    /**
     * Pelayan (CDN GitHub) kadang-kadang laju di awal lalu memperlahankan sambungan yang panjang.
     * Setiap sambungan diukur setiap 5 s; jika dua kali berturut-turut kurang daripada 1/4 kelajuan
     * terbaik yang dilihat (dan terbaik >= 512 KB/s), sambungan diputuskan dan dibuka semula dengan
     * URL baharu. Kemajuan bahagian kekal. Nilai terbaik susut perlahan supaya jika semua sambungan
     * memang perlahan (rangkaian sendiri), sambung semula berhenti selepas kira-kira seminit.
     */
    private static final long SLOW_WINDOW_MS = 5000, SLOW_MIN_BEST = 512L << 10;
    private final java.util.concurrent.atomic.AtomicLong bestRate = new java.util.concurrent.atomic.AtomicLong();

    private static final class SlowConnection extends java.io.IOException {
        SlowConnection(long rate, long best) { super("sambungan perlahan " + rate / 1024 + " KB/s (terbaik " + best / 1024 + " KB/s)"); }
    }

    static File part(File f) { return new File(f.getPath() + ".part"); }
    static File parts(File f) { return new File(f.getPath() + ".parts"); }

    /** Bait yang sudah dimuat turun untuk fail ini (fail akhir, atau jumlah kemajuan bahagian). */
    static long partial(File f, long size) {
        if (f.exists()) return f.length();
        long[][] seg = readParts(f, size);
        if (seg == null) return 0;
        long n = 0;
        for (long[] x : seg) n += x[2] - x[0];
        return n;
    }

    /** {mula, akhir (inklusif), kedudukan seterusnya} setiap bahagian; null jika tiada/tak sah. */
    private static long[][] readParts(File f, long size) {
        File pf = parts(f), tmp = part(f);
        if (!tmp.exists()) return null;
        if (!pf.exists()) {
            // .part tanpa senarai = awalan berjujukan dari build lama
            long have = Math.min(tmp.length(), size);
            return new long[][]{{0, size - 1, have}};
        }
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(pf))) {
            if (Long.parseLong(r.readLine().trim()) != size) return null;
            java.util.List<long[]> l = new java.util.ArrayList<>();
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.trim().split(" ");
                if (p.length != 3) continue;
                long a = Long.parseLong(p[0]), e = Long.parseLong(p[1]), pos = Long.parseLong(p[2]);
                if (a < 0 || e >= size || pos < a || pos > e + 1) return null;
                l.add(new long[]{a, e, pos});
            }
            return l.isEmpty() ? null : l.toArray(new long[0][]);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeParts(File f, long size, long[][] seg, java.util.concurrent.atomic.AtomicLongArray pos) {
        File pf = parts(f), tmp = new File(pf.getPath() + ".tmp");
        StringBuilder b = new StringBuilder().append(size).append('\n');
        for (int i = 0; i < seg.length; i++) {
            b.append(seg[i][0]).append(' ').append(seg[i][1]).append(' ').append(pos.get(i)).append('\n');
        }
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(b.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            o.getFD().sync();
        } catch (Throwable t) {
            return;
        }
        tmp.renameTo(pf);
    }

    /** Ikut lencongan (https sahaja) ke URL akhir; {url, "1" jika pelayan menyokong Range}. */
    private static String[] resolve(String url) throws Exception {
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(20000);
            h.setReadTimeout(30000);
            h.setInstanceFollowRedirects(false);
            h.setRequestProperty("User-Agent", "CusRom-OTA");
            h.setRequestProperty("Range", "bytes=0-0");
            try {
                int code = h.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = h.getHeaderField("Location");
                    if (loc == null || !loc.startsWith("https://")) throw new IllegalStateException("lencongan tak sah");
                    url = loc;
                    continue;
                }
                if (code == 206) return new String[]{url, "1"};
                if (code == 200) return new String[]{url, "0"};
                throw new IllegalStateException("HTTP " + code);
            } finally {
                h.disconnect();
            }
        }
        throw new IllegalStateException("terlalu banyak lencongan");
    }

    private void download(String url, File file, long size, String name, long dt) throws Exception {
        File tmp = part(file);
        bestRate.set(0);
        String[] r = null;
        // rangkaian terputus/DNS gagal semasa mula: cuba semula sehingga ~5 min sebelum gagal
        for (int i = 0; r == null; i++) {
            try {
                r = resolve(url);
            } catch (java.io.IOException e) {
                if (cancel) return;
                if (i >= 12) throw e;
                Slog.w(TAG, "mula: cuba semula " + e);
                Thread.sleep(Math.min(30000L, 2000L << Math.min(i, 4)));
            }
        }
        long[][] seg = readParts(file, size);
        if (!"1".equals(r[1])) {
            // tiada Range: satu sambungan dari awal
            seg = new long[][]{{0, size - 1, 0}};
            tmp.delete();
        } else if (seg == null) {
            tmp.delete();
            int k = (int) Math.max(1, Math.min(CONNS, size / MIN_SEG));
            seg = new long[k][];
            long step = size / k;
            for (int i = 0; i < k; i++) {
                long a = i * step, e = i == k - 1 ? size - 1 : (i + 1) * step - 1;
                seg[i] = new long[]{a, e, a};
            }
        } else if (seg.length == 1 && seg[0][2] - seg[0][0] < size - MIN_SEG * 2) {
            // awalan berjujukan lama: pecah baki kepada beberapa bahagian
            long have = seg[0][2], rest = size - have;
            int k = (int) Math.max(1, Math.min(CONNS, rest / MIN_SEG));
            long[][] ns = new long[k + 1][];
            ns[0] = new long[]{0, have - 1, have};
            long step = rest / k;
            for (int i = 0; i < k; i++) {
                long a = have + i * step, e = i == k - 1 ? size - 1 : have + (i + 1) * step - 1;
                ns[i + 1] = new long[]{a, e, a};
            }
            seg = have > 0 ? ns : java.util.Arrays.copyOfRange(ns, 1, ns.length);
        }
        final long[][] sg = seg;
        final java.util.concurrent.atomic.AtomicLongArray pos = new java.util.concurrent.atomic.AtomicLongArray(sg.length);
        for (int i = 0; i < sg.length; i++) pos.set(i, sg[i][2]);
        final String[] cur = {r[0]};
        final Throwable[] err = new Throwable[1];
        Slog.i(TAG, "muat turun " + name + ": " + sg.length + " sambungan");
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(tmp, "rw")) {
            if (raf.length() < size) raf.setLength(size);
            java.nio.channels.FileChannel ch = raf.getChannel();
            writeParts(file, size, sg, pos);
            Thread[] ts = new Thread[sg.length];
            for (int i = 0; i < sg.length; i++) {
                final int idx = i;
                ts[i] = new Thread(() -> {
                    int fails = 0;
                    long stuckSince = 0;
                    while (!cancel && pos.get(idx) <= sg[idx][1] && err[0] == null) {
                        long before = pos.get(idx);
                        try {
                            fetch(cur, idx, sg[idx][1], pos, ch);
                            fails = 0;
                            stuckSince = 0;
                        } catch (Throwable t) {
                            if (pos.get(idx) > before) { fails = 0; stuckSince = 0; }   // ada kemajuan: bukan kegagalan berulang
                            long now = SystemClock.elapsedRealtime();
                            if (stuckSince == 0) stuckSince = now;
                            // ralat rangkaian (DNS, putus, tamat masa): tunggu sehingga 10 min tanpa kemajuan;
                            // ralat lain (HTTP 4xx dsb.): 6 cubaan
                            boolean net = t instanceof java.io.IOException;
                            if (net ? now - stuckSince > 10 * 60_000L : ++fails > 5) {
                                synchronized (err) { if (err[0] == null) err[0] = t; }
                                return;
                            }
                            if (net) fails++;
                            Slog.w(TAG, "bahagian " + idx + " cuba semula: " + t);
                            try { Thread.sleep(Math.min(30000L, 1000L << Math.min(fails, 5))); } catch (InterruptedException ignored) { }
                            // URL bertandatangan GitHub luput selepas beberapa minit: dapatkan semula
                            try { synchronized (cur) { cur[0] = resolve(url)[0]; } } catch (Throwable ignored) { }
                        }
                    }
                }, "cusrom-ota-" + i);
                ts[i].start();
            }
            boolean alive = true;
            long lastAt = SystemClock.elapsedRealtime(), lastDone = -1, speed = 0;
            while (alive) {
                alive = false;
                for (Thread t : ts) { t.join(1000); alive |= t.isAlive(); }
                long have = 0;
                int conns = 0;
                for (int i = 0; i < sg.length; i++) {
                    have += pos.get(i);
                    if (ts[i].isAlive() && pos.get(i) <= sg[i][1]) conns++;
                }
                long done = 0;
                for (int i = 0; i < sg.length; i++) done += pos.get(i) - sg[i][0];
                // kelajuan (bait/s, purata bergerak) + sambungan aktif dalam medan mesej: "kelajuan,sambungan"
                long now = SystemClock.elapsedRealtime();
                if (lastDone >= 0 && now > lastAt) {
                    long inst = Math.max(0, have - lastDone) * 1000 / (now - lastAt);
                    speed = speed == 0 ? inst : (speed * 2 + inst) / 3;
                }
                if (lastDone < 0 || now - lastAt >= 900) { lastAt = now; lastDone = have; }
                state("downloading", done, size, name, dt, speed + "," + conns, false);
                writeParts(file, size, sg, pos);
            }
            if (cancel) return;
            if (err[0] != null) {
                if (err[0] instanceof Exception) throw (Exception) err[0];
                throw new IllegalStateException(String.valueOf(err[0]));
            }
            ch.force(true);
        }
        if (!tmp.renameTo(file)) throw new IllegalStateException("simpan fail gagal");
        parts(file).delete();
    }

    /** Satu permintaan Range untuk satu bahagian; menulis terus pada kedudukannya. */
    private void fetch(String[] cur, int idx, long end, java.util.concurrent.atomic.AtomicLongArray pos,
            java.nio.channels.FileChannel ch) throws Exception {
        String u;
        synchronized (cur) { u = cur[0]; }
        long p = pos.get(idx);
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        h.setInstanceFollowRedirects(false);
        h.setRequestProperty("User-Agent", "CusRom-OTA");
        h.setRequestProperty("Range", "bytes=" + p + "-" + end);
        try {
            int code = h.getResponseCode();
            if (code != 206 && !(code == 200 && p == 0)) throw new IllegalStateException("HTTP " + code);
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[128 * 1024];
                java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(buf);
                int n, slowWins = 0;
                long winAt = SystemClock.elapsedRealtime(), winFrom = p;
                while (!cancel && p <= end && (n = in.read(buf, 0, (int) Math.min(buf.length, end - p + 1))) > 0) {
                    bb.clear().limit(n);
                    long at = p;
                    while (bb.hasRemaining()) at += ch.write(bb, at);
                    p += n;
                    pos.set(idx, p);
                    long now = SystemClock.elapsedRealtime();
                    if (now - winAt >= SLOW_WINDOW_MS) {
                        long rate = (p - winFrom) * 1000 / (now - winAt);
                        long best;
                        while (true) {   // terbaik = max(kadar ini, terbaik susut 5%)
                            long old = bestRate.get();
                            best = Math.max(rate, old - old / 20);
                            if (bestRate.compareAndSet(old, best)) break;
                        }
                        slowWins = best >= SLOW_MIN_BEST && rate < best / 4 ? slowWins + 1 : 0;
                        if (slowWins >= 2 && end - p > (4L << 20)) throw new SlowConnection(rate, best);
                        winAt = now; winFrom = p;
                    }
                }
            }
        } finally {
            h.disconnect();
        }
    }

    /** Fail build terbaru dalam feed (sama seperti Updater): objek "files[0]" + "_datetime". */
    private JSONObject bestFile() throws Exception {
        String uri = SystemProperties.get("lineage.updater.uri", "");
        if (!uri.startsWith("https://")) throw new IllegalStateException("lineage.updater.uri tiada");
        String dev = SystemProperties.get("ro.lineage.device", "");
        if (dev.isEmpty()) dev = SystemProperties.get("ro.product.device", "");
        String body = get(uri.replace("{device}", dev));
        JSONArray arr = body.trim().startsWith("[") ? new JSONArray(body)
                : new JSONObject(body).optJSONArray("response");
        if (arr == null) throw new IllegalStateException("JSON OTA tak sah");
        JSONObject best = null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (best == null || o.optLong("datetime") > best.optLong("datetime")) best = o;
        }
        if (best == null || best.optLong("datetime") <= localDate()) return null;
        JSONArray files = best.optJSONArray("files");
        JSONObject f = files != null && files.length() > 0 ? files.getJSONObject(0) : best;
        f.put("_datetime", best.optLong("datetime"));
        return f;
    }

    private static String get(String u) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(15000);
        h.setRequestProperty("User-Agent", "CusRom-OTA");
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) > 0 && (total += n) < 1 << 20) b.write(buf, 0, n);
            return b.toString("UTF-8");
        } finally { h.disconnect(); }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    static long localDate() {
        try { return Long.parseLong(SystemProperties.get("ro.build.date.utc", "0")); }
        catch (Throwable t) { return 0; }
    }

    // ---------------------------------------------------------------------- keadaan & kemas
    private void state(String s, long done, long total, String file, long dt, String msg, boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastWrite < 1000) return;
        lastWrite = now;
        try {
            Settings.Global.putString(ctx.getContentResolver(), KEY_STATE,
                    s + "|" + done + "|" + total + "|" + file + "|" + dt + "|" + msg);
        } catch (Throwable t) {
            Slog.w(TAG, "keadaan", t);
        }
    }

    private void mark(String s) {
        String v = Settings.Global.getString(ctx.getContentResolver(), KEY_STATE);
        if (v == null) return;
        String[] p = v.split("\\|", -1);
        if (p.length < 6 || p[3].isEmpty()) return;
        File f = new File(DIR, new File(p[3]).getName());
        long have = partial(f, parse(p[2]));
        state(s, have, parse(p[2]), p[3], parse(p[4]), "", true);
    }

    /**
     * Sahkan semula keadaan selepas boot / bila Assistant bertanya: "ready" mesti masih ada fail
     * penuh; "downloading"/"checking"/"verifying"/"used" lama (tiada pekerja) menjadi "paused" —
     * Sambung menyemak semula sha256 + tandatangan fail sedia ada tanpa memuat turun semula.
     */
    private void revalidate(boolean boot) {
        String v = Settings.Global.getString(ctx.getContentResolver(), KEY_STATE);
        if (v == null) return;
        String[] p = v.split("\\|", -1);
        if (p.length < 6) { state("idle", 0, 0, "", 0, "", true); return; }
        String s = p[0], name = p[3];
        long total = parse(p[2]), dt = parse(p[4]);
        File f = name.isEmpty() ? null : new File(DIR, new File(name).getName());
        if (dt != 0 && dt <= localDate()) { state("idle", 0, 0, "", 0, "", true); return; }
        if ("ready".equals(s)) {
            if (f == null || !f.exists() || f.length() != total) state("idle", 0, 0, "", 0, "", true);
        } else if (boot || "downloading".equals(s) || "checking".equals(s) || "verifying".equals(s)) {
            if (!"failed".equals(s) && !"cancelled".equals(s) && !"idle".equals(s)) {
                long have = f != null ? partial(f, total) : 0;
                state("paused", have, total, name, dt, "", true);
            }
        }
    }

    /** Padam zip CusRom yang sudah dipasang (build semasa >= build zip) — 1.5 GB tidak tinggal. */
    private void cleanup() {
        String v = Settings.Global.getString(ctx.getContentResolver(), KEY_STATE);
        String keep = "";
        if (v != null) {
            String[] p = v.split("\\|", -1);
            if (p.length >= 6 && parse(p[4]) > localDate()) keep = p[3];
        }
        removeOthers(keep);
    }

    private static void removeOthers(String keep) {
        File[] fs = DIR.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            boolean ours = n.startsWith(PREFIX) && (n.endsWith(".zip") || n.endsWith(".zip.part")
                    || n.endsWith(".zip.parts") || n.endsWith(".zip.parts.tmp") || n.endsWith(".zip.sha"));
            boolean kept = !keep.isEmpty() && (n.equals(keep) || n.startsWith(keep + "."));
            if (ours && !kept) {
                Slog.i(TAG, "padam " + n + ": " + f.delete());
            }
        }
    }

    private static long parse(String s) {
        try { return Long.parseLong(s); } catch (Throwable t) { return 0; }
    }
}
