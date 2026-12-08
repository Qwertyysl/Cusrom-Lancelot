package com.android.server.cusrom;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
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
        File file = null;
        String name = "";
        long datetime = 0;
        try {
            PowerManager pm = ctx.getSystemService(PowerManager.class);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CusRom:ota");
            wl.setReferenceCounted(false);
            wl.acquire(3 * 3600_000L);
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
            long have = file.exists() ? file.length() : 0;
            if (have > size) { file.delete(); have = 0; }
            if (have < size && DIR.getUsableSpace() < (size - have) + SPARE) {
                throw new IllegalStateException("ruang storan tidak cukup");
            }
            if (have < size) download(url, file, have, size, name, datetime);
            if (cancel) { state("cancelled", file.length(), size, name, datetime, "", true); return; }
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
            worker = null;
        }
    }

    private void download(String url, File file, long have, long size, String name, long dt) throws Exception {
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(20000);
            h.setReadTimeout(30000);
            h.setInstanceFollowRedirects(false);
            h.setRequestProperty("User-Agent", "CusRom-OTA");
            if (have > 0) h.setRequestProperty("Range", "bytes=" + have + "-");
            try {
                int code = h.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = h.getHeaderField("Location");
                    if (loc == null || !loc.startsWith("https://")) throw new IllegalStateException("lencongan tak sah");
                    url = loc;
                    continue;
                }
                boolean append;
                if (code == 206 && have > 0) append = true;
                else if (code == 200) { append = false; have = 0; }
                else if (code == 416 && have == size) return;
                else throw new IllegalStateException("HTTP " + code);
                try (InputStream in = h.getInputStream();
                     FileOutputStream out = new FileOutputStream(file, append)) {
                    byte[] buf = new byte[64 * 1024];
                    long done = have;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancel) return;
                        out.write(buf, 0, n);
                        done += n;
                        if (done > size) throw new IllegalStateException("saiz tidak sepadan");
                        state("downloading", done, size, name, dt, "", false);
                    }
                    out.getFD().sync();
                }
                return;
            } finally {
                h.disconnect();
            }
        }
        throw new IllegalStateException("terlalu banyak lencongan");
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
        long have = f.exists() ? f.length() : 0;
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
                long have = f != null && f.exists() ? f.length() : 0;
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
            if (n.startsWith(PREFIX) && n.endsWith(".zip") && !n.equals(keep)) {
                Slog.i(TAG, "padam " + n + ": " + f.delete());
            }
        }
    }

    private static long parse(String s) {
        try { return Long.parseLong(s); } catch (Throwable t) { return 0; }
    }
}
