package com.android.server.cusrom;

import android.content.Context;
import android.database.ContentObserver;
import android.os.DropBoxManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Slog;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Date;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Rakaman hang: log berterusan yang kekal selepas telefon dipaksa mula semula.
 *
 * Log kernel boot sebelumnya (pstore) telefon ini tidak boleh diharap selepas reset butang kuasa,
 * dan logcat hilang bersama RAM. Di sini log ditulis ke /data/system/cusrom/bb dan dipaksa ke
 * storan (fsync) setiap 5 s bila skrin hidup, 30 s bila padam. Dua fail 3 MB berpusing.
 * Boot seterusnya: fail lama dihantar ke DropBox (TAG), dibawa oleh "Kongsi log" Assistant.
 *
 * Pengesan tersekat: denyut ke Looper utama, Looper paparan sendiri dan SurfaceFlinger. Tiada
 * jawapan 8 s -> tindanan semua thread system_server, tekanan memori/IO dan status GPU direkod
 * terus. Tidak memulakan semula apa-apa: Watchdog Android kekal yang membuat keputusan itu.
 *
 * Suis: Settings.Global cusrom_blackbox (lalai hidup). Hanya untuk kegunaan setempat.
 */
final class BlackBox {
    static final String TAG = "CusRomBlackBox";
    static final String KEY = "cusrom_blackbox";
    static final String DB_TAG = "cusrom_blackbox";
    static final File DIR = new File("/data/system/cusrom/bb");
    private static final long BEAT_MS = 4000, STALL_MS = 8000, SYNC_ON = 5000, SYNC_OFF = 30000;

    /** Ditulis oleh kernel/patches/0007 di awal dan akhir senarai tugas tersekat. */
    private static final byte[] SYNC_STUCK = "CusRom: filesystem sync stuck".getBytes();

    private final Context ctx;
    private final Handler handler;
    private volatile Session cur;

    BlackBox(Context c, Handler h) {
        ctx = c;
        handler = h;
    }

    void start() {
        ctx.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new ContentObserver(handler) {
                    @Override public void onChange(boolean self) { apply(); }
                });
        new Thread(() -> {
            try { handOver(); } catch (Throwable t) { Slog.w(TAG, "serah", t); }
            handler.post(this::apply);
        }, TAG).start();
    }

    /** Hanya dipanggil pada thread `handler`. */
    private void apply() {
        try {
            boolean on = Settings.Global.getInt(ctx.getContentResolver(), KEY, 1) == 1;
            if (on && cur == null) {
                cur = new Session(new BlackBoxFile(DIR, BlackBoxFile.SEG));
                cur.begin();
                Slog.i(TAG, "rakaman bermula");
            } else if (!on && cur != null) {
                cur.stop();
                cur = null;
                Slog.i(TAG, "rakaman berhenti");
            }
        } catch (Throwable t) {
            Slog.e(TAG, "mula", t);
        }
    }

    /** Rakaman sesi lalu -> satu entri DropBox (gzip), kemudian fail asal dipadam. */
    private void handOver() throws Exception {
        File[] fs = BlackBoxFile.segments(DIR);
        if (fs.length == 0) return;
        File tmp = new File(DIR, "serah.gz");
        try (OutputStream o = new GZIPOutputStream(new FileOutputStream(tmp), 65536)) {
            byte[] b = new byte[65536];
            for (File f : fs) try (InputStream in = new FileInputStream(f)) {
                int r;
                while ((r = in.read(b)) > 0) o.write(b, 0, r);
            }
        }
        ctx.getSystemService(DropBoxManager.class)
                .addFile(DB_TAG, tmp, DropBoxManager.IS_TEXT | DropBoxManager.IS_GZIPPED);
        tmp.delete();
        for (File f : fs) f.delete();
        Slog.i(TAG, "rakaman sesi lalu disimpan");
    }

    private final class Session {
        final BlackBoxFile file;
        final PowerManager pm = ctx.getSystemService(PowerManager.class);
        final java.util.List<Process> procs = new java.util.ArrayList<>();
        HandlerThread disp;
        volatile boolean stop;
        volatile long mainAt, dispAt, sfAt;
        volatile boolean sfBusy, saving;

        Session(BlackBoxFile f) { file = f; }

        void begin() {
            file.note("rakaman bermula " + new Date());
            // kernel, sistem dan crash penuh; main hanya amaran ke atas (app terlalu banyak menulis)
            reader("sys", "/system/bin/logcat", "-b", "system,crash,kernel", "-v", "threadtime", "-T", "1");
            reader("main", "/system/bin/logcat", "-b", "main", "-v", "threadtime", "-T", "1", "*:W");
            disp = new HandlerThread("CusRomBBDisp", android.os.Process.THREAD_PRIORITY_DISPLAY);
            disp.start();
            thread("sync", this::syncLoop);
            thread("beat", this::beatLoop);
        }

        void stop() {
            stop = true;
            synchronized (procs) { for (Process p : procs) p.destroy(); }
            disp.quitSafely();
            file.close();
        }

        private void thread(String n, Runnable r) {
            Thread t = new Thread(() -> {
                try { r.run(); } catch (Throwable e) { Slog.w(TAG, n, e); }
            }, "CusRomBB-" + n);
            t.setDaemon(true);
            t.start();
        }

        private void reader(String n, String... argv) {
            thread(n, () -> {
                byte[] b = new byte[32768];
                while (!stop) {
                    Process p = null;
                    try {
                        p = new ProcessBuilder(argv).redirectErrorStream(true).start();
                        synchronized (procs) { procs.add(p); }
                        if (stop) p.destroy();
                        BlackBoxFile.Lines ls = file.lines();
                        try (InputStream in = p.getInputStream()) {
                            int r;
                            while (!stop && (r = in.read(b)) > 0) {
                                ls.write(b, r);
                                if (BlackBoxFile.has(b, r, SYNC_STUCK)) urgent();
                            }
                        }
                    } catch (Throwable t) {
                        if (!stop) Slog.w(TAG, n, t);
                    } finally {
                        if (p != null) {
                            p.destroy();
                            synchronized (procs) { procs.remove(p); }
                        }
                    }
                    if (!stop) SystemClock.sleep(10000);
                }
            });
        }

        /** Kernel melapor storan tersekat: simpan sekarang, sebelum storan dalaman turut terhenti. */
        private void urgent() {
            if (saving) return;
            saving = true;
            thread("segera", () -> {
                try {
                    for (int i = 0; i < 4; i++) { SystemClock.sleep(250); file.sync(); }
                } finally {
                    saving = false;
                }
            });
        }

        private void syncLoop() {
            while (!stop) {
                SystemClock.sleep(pm.isInteractive() ? SYNC_ON : SYNC_OFF);
                file.sync();
            }
        }

        private void beatLoop() {
            Handler main = new Handler(Looper.getMainLooper()), d = new Handler(disp.getLooper());
            boolean stalled = false;
            int left = 6;          // had laporan setiap sesi: storan tidak dipenuhi jika ia berulang
            resetBeats();
            while (!stop) {
                if (!pm.isInteractive()) {      // telefon tidur: thread beku, denyut tidak bermakna
                    SystemClock.sleep(BEAT_MS);
                    resetBeats();
                    continue;
                }
                main.post(() -> mainAt = SystemClock.uptimeMillis());
                d.post(() -> android.view.Choreographer.getInstance()
                        .postFrameCallback(x -> dispAt = SystemClock.uptimeMillis()));
                pingSf();
                SystemClock.sleep(BEAT_MS);
                long now = SystemClock.uptimeMillis();
                String bad = (now - mainAt > STALL_MS ? " main=" + (now - mainAt) : "")
                        + (now - dispAt > STALL_MS ? " vsync=" + (now - dispAt) : "")
                        + (now - sfAt > STALL_MS ? " surfaceflinger=" + (now - sfAt) : "");
                if (bad.isEmpty()) {
                    if (stalled) { file.note("pulih"); file.sync(); }
                    stalled = false;
                } else if (!stalled && pm.isInteractive()) {
                    stalled = true;
                    if (left-- > 0) report(bad);
                }
            }
        }

        private void resetBeats() { mainAt = dispAt = sfAt = SystemClock.uptimeMillis(); }

        /** Panggilan binder boleh tersekat selama-lamanya: di thread sendiri, satu pada satu masa. */
        private void pingSf() {
            if (sfBusy) return;
            sfBusy = true;
            thread("sf", () -> {
                try {
                    IBinder b = (IBinder) Class.forName("android.os.ServiceManager")
                            .getMethod("checkService", String.class).invoke(null, "SurfaceFlinger");
                    if (b != null && b.pingBinder()) sfAt = SystemClock.uptimeMillis();
                } catch (Exception e) {
                    sfAt = SystemClock.uptimeMillis();   // pengesan rosak bukan bukti tersekat
                } finally {
                    sfBusy = false;
                }
            });
        }

        private void report(String bad) {
            StringBuilder s = new StringBuilder(32768);
            s.append("TERSEKAT (ms):").append(bad).append('\n');
            for (String f : new String[]{"/proc/pressure/cpu", "/proc/pressure/io", "/proc/pressure/memory",
                    "/proc/loadavg", "/proc/meminfo", "/proc/mtk_mali/gpu_memory"}) {
                s.append("== ").append(f).append('\n').append(BlackBoxFile.head(f, 3000)).append('\n');
            }
            file.note(s.toString());
            file.sync();          // simpan dahulu; tindanan di bawah mengambil masa lebih lama
            s.setLength(0);
            for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                if (e.getValue().length == 0) continue;
                s.append('"').append(e.getKey().getName()).append("\" ").append(e.getKey().getState()).append('\n');
                for (StackTraceElement x : e.getValue()) s.append("  at ").append(x).append('\n');
            }
            file.note(s.toString());
            file.sync();
            Slog.w(TAG, "tersekat:" + bad);
        }
    }
}
