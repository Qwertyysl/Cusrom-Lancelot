package com.android.server.cusrom;

import android.content.Context;
import android.database.ContentObserver;
import android.os.DropBoxManager;
import android.os.Handler;
import android.provider.Settings;
import android.util.Slog;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

/**
 * Log penuh untuk "Kongsi log" Assistant tanpa dialog persetujuan Android.
 *
 * Sejak Android 13 app (walaupun priv-app dengan READ_LOGS) perlu persetujuan pengguna setiap kali
 * membaca log proses lain, dan dialog itu kadang-kadang tidak muncul langsung. system_server (uid
 * system, kumpulan log) dibenarkan terus oleh logd, sama seperti ActivityManager yang menjalankan
 * logcat untuk rekod DropBox. Di sini: Assistant menulis nonce ke KEY_REQ; kita jalankan logcat
 * (semua penimbal + kernel), simpan hasilnya (gzip) sebagai entri DropBox TAG, kemudian tulis nonce
 * yang sama ke KEY_DONE. Assistant membaca DropBox (ia sudah ada READ_LOGS untuk DropBox).
 */
final class LogDump {
    static final String TAG = "CusRomLogDump";
    static final String KEY_REQ = "cusrom_logdump_req";
    static final String KEY_DONE = "cusrom_logdump_done";
    static final String KEY_READY = "cusrom_logdump_ready";
    static final String DB_TAG = "cusrom_logdump";
    /** Had keluaran setiap logcat (teks belum dimampat). */
    private static final long MAX_BYTES = 24L * 1024 * 1024;

    private final Context ctx;
    private final Handler handler;
    private volatile boolean busy;

    LogDump(Context c, Handler h) {
        ctx = c;
        handler = h;
    }

    void start() {
        ctx.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY_REQ), false,
                new ContentObserver(handler) {
                    @Override public void onChange(boolean self) { request(); }
                });
        Settings.Global.putInt(ctx.getContentResolver(), KEY_READY, 1);
    }

    private void request() {
        String nonce = Settings.Global.getString(ctx.getContentResolver(), KEY_REQ);
        if (nonce == null || nonce.isEmpty() || busy) return;
        busy = true;
        new Thread(() -> {
            try {
                dump(nonce);
            } catch (Throwable t) {
                Slog.e(TAG, "dump", t);
                done(nonce + ":fail");
            } finally {
                busy = false;
            }
        }, TAG).start();
    }

    private void dump(String nonce) throws Exception {
        File dir = new File("/data/system/cusrom");
        dir.mkdirs();
        File tmp = new File(dir, "logdump.gz");
        try (OutputStream out = new GZIPOutputStream(new FileOutputStream(tmp), 65536)) {
            section(out, "logcat -b main,system,crash,events,radio",
                    "/system/bin/logcat", "-d", "-b", "main,system,crash,events,radio", "-v", "threadtime");
            section(out, "logcat -b kernel",
                    "/system/bin/logcat", "-d", "-b", "kernel", "-v", "threadtime");
        }
        DropBoxManager db = ctx.getSystemService(DropBoxManager.class);
        db.addFile(DB_TAG, tmp, DropBoxManager.IS_TEXT | DropBoxManager.IS_GZIPPED);
        tmp.delete();
        Slog.i(TAG, "log penuh disimpan ke DropBox");
        done(nonce);
    }

    /** Satu bahagian: tajuk "===== nama =====" diikuti keluaran arahan (dihadkan). */
    private static void section(OutputStream out, String name, String... argv) throws Exception {
        out.write(("===== " + name + " =====\n").getBytes(StandardCharsets.UTF_8));
        Process p = new ProcessBuilder(argv).redirectErrorStream(true).start();
        long n = 0;
        try (InputStream in = p.getInputStream()) {
            byte[] b = new byte[65536];
            int r;
            while ((r = in.read(b)) > 0) {
                if (n < MAX_BYTES) out.write(b, 0, r);
                n += r;
            }
        }
        p.waitFor();
        if (n > MAX_BYTES) out.write(("\n[dipotong: " + n + " bait]\n").getBytes(StandardCharsets.UTF_8));
    }

    private void done(String v) {
        try { Settings.Global.putString(ctx.getContentResolver(), KEY_DONE, v); } catch (Throwable ignored) { }
    }
}
