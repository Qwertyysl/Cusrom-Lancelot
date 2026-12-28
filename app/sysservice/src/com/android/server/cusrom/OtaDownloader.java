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
 * Arahan (Settings.Global cusrom_ota_cmd): "start:<masa>", "pause:<masa>" (simpan kemajuan),
 * "cancel:<masa>" (buang kemajuan), "query:<masa>".
 * Tiada URL/nama fail dalam arahan: feed dibaca sendiri dari lineage.updater.uri.
 * Keadaan (Settings.Global cusrom_ota_state): "<keadaan>|<bait>|<jumlah>|<fail>|<datetime>|<mesej>"
 * keadaan = idle, checking, downloading, paused, verifying, ready, failed, cancelled.
 * Butiran sambungan semasa memuat turun: Settings.Global cusrom_ota_conns (ChunkDownloader.snapshot).
 * Semua ralat ditangkap (Throwable): ralat di sini tidak boleh menjatuhkan system_server.
 */
final class OtaDownloader {
    static final String TAG = "CusRomOta";
    static final String KEY_CMD = "cusrom_ota_cmd";
    static final String KEY_STATE = "cusrom_ota_state";
    static final String KEY_READY = "cusrom_ota_service";
    static final String KEY_CONNS = "cusrom_ota_conns";
    /**
     * 1 = sorok Updater LineageOS (Assistant menulis ini hanya selepas satu OTA yang dimuat turun
     * enjin ini berjaya dipasang); 0 = pulihkan. Boleh diterbalikkan bila-bila masa.
     */
    static final String KEY_HIDE = "cusrom_updater_hidden";
    static final String UPDATER = "org.lineageos.updater";
    static final File DIR = new File("/data/ota_package");
    /** Ruang bebas tambahan selepas zip (uncrypt + sistem). */
    static final long SPARE = 300L << 20;

    private final Context ctx;
    private final Handler handler;
    private volatile Thread worker;
    private volatile boolean cancel;
    /** Berhenti kerana Jeda (kemajuan disimpan) dan bukan Batal. */
    private volatile boolean pause;
    /** Mula/Sambung ditekan semasa pekerja lama masih berhenti: mula semula bila ia tamat. */
    private volatile boolean restart;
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
            else if (v.startsWith("pause:")) { restart = false; pause = true; cancel = true; }
            else if (v.startsWith("cancel:")) {
                restart = false;
                pause = false;
                cancel = true;
                if (worker == null) discardPartial();
            }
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
        if (worker != null && worker.isAlive()) {        // satu muat turun sahaja
            if (cancel) restart = true;                   // sedang berhenti (Jeda): sambung selepas itu
            return;
        }
        cancel = false;
        pause = false;
        restart = false;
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
        long datetime = 0, total = 0;
        // Muat turun yang sudah bermula: nama dan kemajuannya kekal dalam keadaan sebelum feed dibaca,
        // supaya gagal/jeda/reset ketika tiada internet tidak kehilangan fail separa.
        File prev = null;
        try {
            String[] p = saved();
            if (p != null && !p[3].isEmpty() && parse(p[4]) > localDate()) {
                name = new File(p[3]).getName();
                datetime = parse(p[4]);
                total = parse(p[2]);
                prev = new File(DIR, name);
            }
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
            state("checking", prev == null ? 0 : partial(prev, total), total, name, datetime, "", true);
            JSONObject f = bestFile();
            if (f == null) { state("idle", 0, 0, "", 0, "none", true); return; }
            if (cancel) { stopped(prev, total, name, datetime); return; }
            String url = f.getString("url");
            if (!url.startsWith("https://")) throw new IllegalStateException("URL bukan https");
            String fn = new File(f.getString("filename")).getName();
            if (!fn.startsWith(OtaFiles.PREFIX) || !fn.endsWith(".zip")) throw new IllegalStateException("nama fail: " + fn);
            String sha = f.optString("sha256", "").toLowerCase();
            long size = f.optLong("size", 0);
            if (sha.length() != 64 || size <= 0) throw new IllegalStateException("sha256/saiz tiada dalam feed");
            name = fn;
            datetime = f.optLong("_datetime");
            total = size;
            file = new File(DIR, name);
            removeOthers(java.util.Collections.singleton(name));
            // Nama fail sama untuk semua build pada hari yang sama: fail/bahagian sedia ada hanya
            // digunakan jika milik build ini (sha256 dicatat dalam <fail>.sha). Jika tidak, buang dan
            // muat turun build terbaharu dari awal - bukan sambung atau pasang build yang dilangkau.
            String[] had = OtaFiles.readId(file);
            if (!sha.equals(had[0])) {
                if (file.exists() || part(file).exists()) Slog.i(TAG, "buang fail build lain: " + name);
                OtaFiles.discard(file);
            }
            if (!sha.equals(had[0]) || parse(had[1]) != datetime) OtaFiles.writeId(file, sha, datetime);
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
                if (cancel) { stopped(file, size, name, datetime); return; }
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
            File cur = file != null ? file : prev;
            if (cancel) {
                try { stopped(cur, total, name, datetime); } catch (Throwable ignored) { }
            } else {
                state("failed", cur == null ? 0 : partial(cur, total), total, name, datetime, msg.replace('|', '/'), true);
            }
        } finally {
            try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) { }
            try { if (wifi != null && wifi.isHeld()) wifi.release(); } catch (Throwable ignored) { }
            conns("");
            synchronized (this) {
                worker = null;
                if (restart) handler.post(this::startDownload);
            }
        }
    }

    /** Pekerja berhenti kerana arahan: Jeda simpan kemajuan, Batal buang fail separa. */
    private void stopped(File file, long size, String name, long dt) {
        if (pause && file != null) {
            state("paused", partial(file, size), size, name, dt, "", true);
            Slog.i(TAG, "dijeda: " + name);
        } else {
            if (file != null) OtaFiles.discard(file);
            state("cancelled", 0, 0, name, dt, "", true);
            Slog.i(TAG, "dibatalkan: " + name);
        }
    }

    /** Batal ketika tiada pekerja (keadaan dijeda/gagal): buang fail separa build dalam keadaan. */
    private void discardPartial() {
        String v = Settings.Global.getString(ctx.getContentResolver(), KEY_STATE);
        if (v == null) return;
        String[] p = v.split("\\|", -1);
        if (p.length < 6) return;
        if ("ready".equals(p[0]) || "used".equals(p[0])) return;   // fail penuh disahkan: bukan untuk Batal
        if (!p[3].isEmpty()) {
            File f = new File(DIR, new File(p[3]).getName());
            if (f.getName().startsWith(OtaFiles.PREFIX)) OtaFiles.discard(f);
        }
        state("cancelled", 0, 0, p[3], parse(p[4]), "", true);
    }

    private void conns(String v) {
        try { Settings.Global.putString(ctx.getContentResolver(), KEY_CONNS, v); } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ muat turun cebisan
    /**
     * Muat turun ke "<fail>.part" dengan ChunkDownloader (8 sambungan, setiap satu membaca bahagian
     * panjang dan diganti jika merangkak); kemajuan dalam "<fail>.parts" supaya boleh disambung selepas batal/reboot.
     * Fail akhir hanya wujud selepas semua cebisan siap (rename).
     */
    static File part(File f) { return OtaFiles.part(f); }
    static File parts(File f) { return OtaFiles.parts(f); }

    /** Bait yang sudah dimuat turun untuk fail ini (fail akhir, atau kemajuan cebisan). */
    static long partial(File f, long size) {
        if (f.exists()) return f.length();
        return ChunkDownloader.partial(part(f), parts(f), size);
    }

    /** Jenis rangkaian untuk log kelajuan (tiada nama Wi-Fi). */
    private String network() {
        try {
            android.net.ConnectivityManager cm = ctx.getSystemService(android.net.ConnectivityManager.class);
            android.net.NetworkCapabilities c = cm.getNetworkCapabilities(cm.getActiveNetwork());
            if (c == null) return "tiada";
            return (c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ? "wifi"
                    : c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) ? "data" : "lain")
                    + (c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) ? "+vpn" : "")
                    + (c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ? "" : ", bermeter")
                    + ", isyarat " + c.getSignalStrength() + ", anggaran " + c.getLinkDownstreamBandwidthKbps() / 8 + " KB/s";
        } catch (Throwable t) {
            return "?";
        }
    }

    private void download(String url, File file, long size, String name, long dt) throws Exception {
        File tmp = part(file);
        ChunkDownloader d = new ChunkDownloader(url, tmp, parts(file), size,
                new ChunkDownloader.Log() {
                    @Override public void i(String m) { Slog.i(TAG, m.startsWith("kelajuan") ? m + ", rangkaian " + network() : m); }
                    @Override public void w(String m) { Slog.w(TAG, m); }
                }, () -> cancel);
        // kelajuan (bait/s) + sambungan aktif dalam medan mesej: "kelajuan,sambungan"
        d.run((done, speed, nc) -> {
            if (state("downloading", done, size, name, dt, speed + "," + nc, false)) conns(d.snapshot());
        });
        if (cancel) return;
        if (!tmp.renameTo(file)) throw new IllegalStateException("simpan fail gagal");
        parts(file).delete();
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
    private boolean state(String s, long done, long total, String file, long dt, String msg, boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastWrite < 1000) return false;
        lastWrite = now;
        try {
            Settings.Global.putString(ctx.getContentResolver(), KEY_STATE,
                    s + "|" + done + "|" + total + "|" + file + "|" + dt + "|" + msg);
        } catch (Throwable t) {
            Slog.w(TAG, "keadaan", t);
        }
        return true;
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
        removeOthers(OtaFiles.keep(DIR, Settings.Global.getString(ctx.getContentResolver(), KEY_STATE), localDate()));
    }

    private static void removeOthers(java.util.Set<String> keep) {
        for (String n : OtaFiles.removeOthers(DIR, keep)) Slog.i(TAG, "padam " + n);
    }

    /** Medan keadaan semasa (sekurang-kurangnya 6), atau null. */
    private String[] saved() {
        String v = Settings.Global.getString(ctx.getContentResolver(), KEY_STATE);
        String[] p = v == null ? new String[0] : v.split("\\|", -1);
        return p.length < 6 ? null : p;
    }

    private static long parse(String s) {
        try { return Long.parseLong(s); } catch (Throwable t) { return 0; }
    }
}
