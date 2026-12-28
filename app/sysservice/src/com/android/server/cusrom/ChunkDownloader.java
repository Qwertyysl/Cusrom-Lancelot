package com.android.server.cusrom;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Muat turun fail besar dengan 8 sambungan serentak.
 *
 * Setiap sambungan membaca satu bahagian panjang (hingga SPAN cebisan berturutan) dalam satu permintaan, supaya jabat
 * tangan TLS, tunggu bait pertama dan permulaan perlahan TCP dibayar sekali sahaja, bukan setiap 4 MB. Sambungan yang
 * merangkak berbanding sambungan lain, atau jatuh jauh dari kelajuannya sendiri, diganti. Jika penggantian terbukti
 * lebih laju selepas kejatuhan (pelayan mengehadkan sambungan lama), bahagian dipendekkan; jika tidak (rangkaian
 * sendiri yang perlahan), penggantian dijarangkan. Pekerja tanpa kerja mengambil separuh baki pekerja lain.
 *
 * Kemajuan disimpan setiap cebisan 4 MB (bait bersambung dari awal cebisan) dalam fail ".parts" supaya boleh disambung
 * selepas batal/reboot. Tiada kebergantungan Android: diuji oleh app/sysservice/uji pada JVM dan emulator.
 *
 * Enjin utama ialah Rust (MuatRust); kod Java di sini mengambil alih, dari kemajuan yang sama, jika pustaka itu tiada,
 * panik, atau tidak menerima sijil pelayan, dan apabila sistem memakai proksi HTTP.
 */
final class ChunkDownloader {
    interface Log { void i(String m); void w(String m); }
    interface Progress { void update(long done, long speed, int conns); }
    interface Cancel { boolean cancelled(); }

    static final int CHUNK = 4 << 20;
    static final int WORKERS = 8;
    private static final String UA = "CusRom-OTA";
    /** Pautan bertandatangan GitHub luput kira-kira 5 minit: diminta semula selepas 3 minit. */
    private static final long URL_TTL_MS = 3 * 60_000L;
    /** Tiada kemajuan langsung selama ini (rangkaian putus) = gagal. */
    private static final long STALL_FAIL_MS = 10 * 60_000L;
    /** Ralat HTTP bukan rangkaian (4xx dsb.) berturut-turut tanpa kemajuan = gagal. */
    private static final int HARD_FAILS = 30;
    /** Cebisan berturutan dalam satu permintaan (64 MB). */
    private static final int SPAN = 16;
    /** Kadar diukur setiap tetingkap; NEED tetingkap perlahan berturut-turut = sambungan diganti. */
    private static final long WINDOW_MS = 2000, SLOW_ABS = 256L << 10;
    private static final int NEED = 2, NEED_MAX = 30;
    /** Tiada satu bait pun selama ini = sambungan tergantung. */
    private static final int READ_MS = 12_000;
    /** Simpan ke storan (fsync) dan catat kelajuan dalam log. */
    private static final long SAVE_MS = 5000, LOG_MS = 10_000;

    private final String url;
    private final File tmp, parts;
    private final long size;
    private final Log log;
    private final Cancel cancel;

    private final Object urlLock = new Object();
    private String signed;
    private long signedAt;
    private boolean ranges = true;

    private final int n;
    private final AtomicLongArray got;          // bait bersambung ditulis dalam setiap cebisan
    private final AtomicInteger active = new AtomicInteger();
    private final AtomicInteger hardFails = new AtomicInteger();
    private volatile long lastProgressAt;
    private volatile Throwable fatal;

    // ---- keadaan setiap sambungan (baca sahaja dari luar, untuk paparan butiran)
    static final byte W_IDLE = 0, W_CONNECT = 1, W_RECV = 2, W_WAIT = 3, W_DONE = 4;
    private final byte[] wState = new byte[WORKERS];
    private final int[] wChunk = new int[WORKERS];
    private final int[] wRetries = new int[WORKERS];
    private final String[] wErr = new String[WORKERS];
    private final java.util.concurrent.atomic.AtomicLongArray wBytes = new java.util.concurrent.atomic.AtomicLongArray(WORKERS);
    private final long[] wSpeed = new long[WORKERS], wLast = new long[WORKERS];
    // ---- pembahagian kerja: pekerja w memiliki cebisan [wChunk[w], wEnd[w]) (dikunci oleh `plan`)
    private final Object plan = new Object();
    private final byte[] owner;                 // 0 = bebas, w + 1 = milik pekerja w
    private final int[] wEnd = new int[WORKERS];
    private volatile int span = SPAN;
    /** Bahagian yang dipendekkan dicuba panjang semula selepas tempoh ini, digandakan setiap kali had itu terbukti. */
    static long spanWaitMs = 30_000;            // dipendekkan oleh ujian sahaja
    private volatile long spanAt, spanWait = spanWaitMs, fleet;
    // ---- ukuran sambungan (ditulis pekerja sendiri, dibaca pekerja lain)
    private final AtomicLongArray wRate = new AtomicLongArray(WORKERS);
    private final long[] wOld = new long[WORKERS], wLived = new long[WORKERS];
    private final int[] wNeed = new int[WORKERS];
    private final AtomicInteger opened = new AtomicInteger(), replaced = new AtomicInteger();
    private final AtomicInteger retries = new AtomicInteger(), relinks = new AtomicInteger();

    ChunkDownloader(String url, File tmp, File parts, long size, Log log, Cancel cancel) {
        this.url = url; this.tmp = tmp; this.parts = parts; this.size = size; this.log = log; this.cancel = cancel;
        this.n = (int) ((size + CHUNK - 1) / CHUNK);
        this.got = new AtomicLongArray(n);
        this.owner = new byte[n];
        java.util.Arrays.fill(wNeed, NEED);
        java.util.Arrays.fill(wOld, -1);
        java.util.Arrays.fill(wChunk, -1);
    }

    private long start(int i) { return (long) i * CHUNK; }
    private long len(int i) { return Math.min(CHUNK, size - start(i)); }

    // ------------------------------------------------------------------ fail kemajuan

    /** Bait yang sudah dimuat turun mengikut fail kemajuan (0 jika tiada / format lain). */
    static long partial(File tmp, File parts, long size) {
        long[] g = read(tmp, parts, size);
        if (g == null) return 0;
        long s = 0;
        for (long x : g) s += x;
        return s;
    }

    private static long[] read(File tmp, File parts, long size) {
        if (!tmp.exists() || !parts.exists()) return null;
        try {
            String[] l = new String(Files.readAllBytes(parts.toPath()), StandardCharsets.US_ASCII).trim().split("\n");
            String[] h = l[0].trim().split(" ");
            if (l.length < 2 || h.length != 3 || !"v2".equals(h[0]) || Long.parseLong(h[1]) != size
                    || Integer.parseInt(h[2]) != CHUNK) return null;
            String[] v = l[1].trim().split(" ");
            int cnt = (int) ((size + CHUNK - 1) / CHUNK);
            if (v.length != cnt) return null;
            long[] g = new long[cnt];
            for (int i = 0; i < cnt; i++) {
                g[i] = Long.parseLong(v[i]);
                long len = Math.min(CHUNK, size - (long) i * CHUNK);
                if (g[i] < 0 || g[i] > len) return null;
            }
            return g;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Data dahulu, kemudian kemajuan: kiraan diambil SEBELUM fsync, jadi kuasa terputus tidak meninggalkan cebisan
     * yang ditanda siap tetapi datanya belum sampai ke storan.
     */
    private void save(FileChannel ch) {
        long[] g = new long[n];
        for (int i = 0; i < n; i++) g[i] = got.get(i);
        try { ch.force(false); } catch (IOException e) { return; }
        StringBuilder b = new StringBuilder("v2 ").append(size).append(' ').append(CHUNK).append('\n');
        for (int i = 0; i < n; i++) b.append(i == 0 ? "" : " ").append(g[i]);
        b.append('\n');
        File t = new File(parts.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(t)) {
            o.write(b.toString().getBytes(StandardCharsets.US_ASCII));
            o.getFD().sync();
        } catch (Throwable e) {
            return;
        }
        t.renameTo(parts);
    }

    // ------------------------------------------------------------------ pautan

    /** Ikut lencongan (https sahaja) ke URL akhir; juga semak sokongan Range. */
    private String[] resolve() throws IOException {
        String u = url;
        boolean probed200 = false;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
            h.setConnectTimeout(20000);
            h.setReadTimeout(30000);
            h.setInstanceFollowRedirects(false);
            h.setRequestProperty("User-Agent", UA);
            h.setRequestProperty("Connection", "close");
            h.setRequestProperty("Range", "bytes=0-0");
            try {
                int code = h.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = h.getHeaderField("Location");
                    if (loc == null || !loc.startsWith("https://")) throw new IOException("lencongan tak sah");
                    u = loc;
                    continue;
                }
                if (code == 206) return new String[]{u, "1"};
                // 200 untuk Range: semak sekali lagi sebelum jatuh ke satu aliran (pelayan/proksi sekali-sekala)
                if (code == 200 && !probed200) { probed200 = true; hop--; continue; }
                if (code == 200) return new String[]{u, "0"};
                throw new HttpError(code);
            } finally {
                h.disconnect();
            }
        }
        throw new IOException("terlalu banyak lencongan");
    }

    /** Pautan bertandatangan semasa; diminta semula bila tua atau bila `stale` (ditolak pelayan). */
    private String signedUrl(String stale) throws IOException {
        synchronized (urlLock) {
            boolean old = System.currentTimeMillis() - signedAt > URL_TTL_MS;
            if (signed == null || old || signed.equals(stale)) {
                String[] r = resolve();
                if (signed != null) relinks.incrementAndGet();
                signed = r[0];
                signedAt = System.currentTimeMillis();
                ranges = "1".equals(r[1]);
            }
            return signed;
        }
    }

    static final class HttpError extends IOException {
        final int code;
        HttpError(int code) { super("HTTP " + code); this.code = code; }
    }

    private static final class Slow extends IOException {
        Slow(String why) { super("sambungan diganti: " + why); }
    }

    // ------------------------------------------------------------------ muat turun

    /** Pemegang enjin Rust semasa ia berjalan (dikunci oleh urlLock), dan gambaran terakhirnya. */
    private long rust;
    private String lastShot;
    /** Enjin yang menyiapkan kerja ini: "rust" atau "java" (log dan ujian). */
    String engine = "java";

    /** Muat turun ke `tmp`; selesai = semua bait ditulis dan dipaksa ke storan. */
    void run(Progress progress) throws Exception {
        if (stuck != 0) {
            if (!stopped(stuck, 0)) throw new IOException("enjin Rust belum berhenti");
            MuatRust.lepas(stuck);
            stuck = 0;
        }
        String why = !MuatRust.OK ? MuatRust.SEBAB : System.getProperty("https.proxyHost") != null ? "proksi HTTP" : runRust(progress);
        if (why == null || cancel.cancelled()) return;
        log.w("enjin Java dipakai: " + why);
        engine = "java";
        runJava(progress);
    }

    /** null = selesai atau dibatalkan; teks = sebab enjin Java perlu mengambil alih. */
    private String runRust(Progress progress) throws Exception {
        long h = MuatRust.mula(url, tmp.getPath(), parts.getPath(), size, spanWaitMs);
        if (h == 0) return "Rust tidak bermula";
        synchronized (urlLock) { rust = h; }
        engine = "rust";
        try {
            long tick = 0;
            while (true) {
                if (cancel.cancelled()) MuatRust.batal(h);
                long[] s = MuatRust.keadaan(h);
                String l = MuatRust.log(h);
                if (l != null && !l.isEmpty()) {
                    for (String m : l.split("\n")) if (m.charAt(0) == 'w') log.w(m.substring(1)); else log.i(m.substring(1));
                }
                if (s == null) return "keadaan Rust tidak dapat dibaca";
                if (s[0] != 0) break;
                if (s[4] != tick) {
                    tick = s[4];
                    progress.update(s[1], s[2], (int) s[3]);
                }
                Thread.sleep(100);
            }
            String r = MuatRust.hasil(h);
            if (r == null) return "keputusan Rust tidak dapat dibaca";
            if (r.isEmpty()) return null;
            if (r.startsWith("!")) return r.substring(1);
            throw new IOException(r);
        } finally {
            synchronized (urlLock) {
                lastShot = MuatRust.gambaran(h);
                rust = 0;
            }
            MuatRust.batal(h);
            // Enjin mesti berhenti menulis sebelum Java (atau larian seterusnya) menyentuh fail yang sama. Biasanya di
            // bawah 1 s; panggilan rangkaian terakhir boleh memakan kira-kira 80 s. Tunggu di luar kunci paparan.
            if (stopped(h, 100_000)) {
                MuatRust.lepas(h);
            } else {
                stuck = h;   // tidak dilepaskan: larian seterusnya menyemaknya dahulu
                throw new IOException("enjin Rust belum berhenti");
            }
        }
    }

    /** Enjin yang tidak berhenti dalam masanya: tiada enjin lain boleh menulis selagi ia hidup. */
    private static long stuck;

    private static boolean stopped(long h, long ms) {
        long end = System.nanoTime() + ms * 1_000_000L;
        boolean cut = false, done = false;
        while (true) {
            long[] s = MuatRust.keadaan(h);
            done = s != null && s[0] != 0;
            if (done || System.nanoTime() >= end) break;
            try { Thread.sleep(50); } catch (InterruptedException e) { cut = true; }
        }
        if (cut) Thread.currentThread().interrupt();
        return done;
    }

    private void runJava(Progress progress) throws Exception {
        // permintaan pertama juga dicuba semula (rangkaian / 429 / 5xx), bukan terus gagal
        for (int tryNo = 0; ; tryNo++) {
            try {
                signedUrl(null);
                break;
            } catch (IOException e) {
                int code = e instanceof HttpError ? ((HttpError) e).code : 0;
                boolean again = code == 0 || code == 408 || code == 429 || code >= 500;
                if (!again || tryNo >= 5 || cancel.cancelled()) throw e;
                log.w("pautan: " + e + ", cuba semula");
                nap(1000L << tryNo);
            }
        }
        if (cancel.cancelled()) return;
        long[] have = ranges ? read(tmp, parts, size) : null;
        if (have == null) {
            tmp.delete();
            parts.delete();
        } else {
            for (int i = 0; i < n; i++) got.set(i, have[i]);
        }
        if (!ranges) {
            log.w("pelayan tiada Range: satu sambungan dari awal");
            single(progress);
            return;
        }
        long left = size - sum(), begun = System.currentTimeMillis();
        log.i("muat turun: " + (left >> 20) + " daripada " + (size >> 20) + " MB, " + WORKERS + " sambungan, bahagian "
                + (SPAN * (CHUNK >> 20)) + " MB");
        lastProgressAt = begun;
        try (RandomAccessFile raf = new RandomAccessFile(tmp, "rw")) {
            if (raf.length() < size) raf.setLength(size);
            FileChannel ch = raf.getChannel();
            save(ch);
            Thread[] ts = new Thread[WORKERS];
            for (int w = 0; w < WORKERS; w++) {
                final int wi = w;
                ts[w] = new Thread(() -> {
                    try {
                        work(ch, wi);
                    } catch (Throwable t) {   // jangan biar pengecualian keluar dari thread system_server
                        synchronized (this) { if (fatal == null) fatal = t; }
                    }
                }, "cusrom-ota-" + w);
                ts[w].start();
            }
            long lastAt = begun, lastDone = size - left, speed = 0;
            long savedAt = begun, logAt = begun, logDone = lastDone;
            boolean alive = true;
            while (alive) {
                alive = false;
                for (Thread t : ts) { t.join(250); alive |= t.isAlive(); }
                long now = System.currentTimeMillis(), done = sum();
                if (now - lastAt >= 900) {
                    long inst = Math.max(0, done - lastDone) * 1000 / (now - lastAt);
                    speed = speed == 0 ? inst : (speed * 2 + inst) / 3;
                    for (int w = 0; w < WORKERS; w++) {
                        long b = wBytes.get(w);
                        long ws = Math.max(0, b - wLast[w]) * 1000 / (now - lastAt);
                        wSpeed[w] = wState[w] == W_RECV ? (wSpeed[w] == 0 ? ws : (wSpeed[w] + ws) / 2) : 0;
                        wLast[w] = b;
                    }
                    lastAt = now; lastDone = done;
                    progress.update(done, speed, active.get());
                    if (now - savedAt >= SAVE_MS) { save(ch); savedAt = System.currentTimeMillis(); }
                    if (now - logAt >= LOG_MS) {
                        StringBuilder b = new StringBuilder("kelajuan ").append((done - logDone) * 1000 / (now - logAt) >> 10)
                                .append(" KB/s, siap ").append(done * 100 / size).append("%, sambungan KB/s");
                        for (int w = 0; w < WORKERS; w++) b.append(' ').append(wState[w] == W_RECV ? wRate.get(w) >> 10 : 0);
                        log.i(b.append(", dibuka ").append(opened.get()).append(", diganti ").append(replaced.get())
                                .append(", cubaan semula ").append(retries.get()).append(", bahagian ").append(span).toString());
                        logAt = now; logDone = done;
                    }
                }
            }
            save(ch);
            long took = Math.max(1, System.currentTimeMillis() - begun), have2 = sum() - (size - left);
            log.i("berhenti: " + (have2 >> 20) + " MB dalam " + took / 1000 + " s, purata " + (have2 * 1000 / took >> 10)
                    + " KB/s, dibuka " + opened.get() + ", diganti " + replaced.get());
            if (cancel.cancelled()) return;
            if (fatal != null) {
                if (fatal instanceof Exception) throw (Exception) fatal;
                throw new IllegalStateException(String.valueOf(fatal));
            }
            for (int i = 0; i < n; i++) {
                if (got.get(i) < len(i)) throw new IOException("cebisan " + i + " tidak lengkap");
            }
            ch.force(true);
        }
    }

    /** Tunggu sebelum cuba semula, tetapi berhenti segera bila Jeda/Batal ditekan. */
    private void nap(long ms) throws InterruptedException {
        long end = System.nanoTime() + ms * 1_000_000L, left;
        while (!cancel.cancelled() && (left = (end - System.nanoTime()) / 1_000_000L) > 0) {
            Thread.sleep(Math.min(200, left));
        }
    }

    private long sum() {
        long s = 0;
        for (int i = 0; i < n; i++) s += got.get(i);
        return s;
    }

    /** Tuntut kerja: bahagian bebas pertama, atau separuh baki pekerja lain. Pulang -1 jika tiada. */
    private int claim(int w) {
        synchronized (plan) {
            for (int i = 0; i < n; i++) {
                if (owner[i] != 0 || got.get(i) >= len(i)) continue;
                // hanya cebisan pertama boleh separa: selepasnya aliran bermula di awal cebisan
                int e = i + 1;
                while (e < n && e - i < span && owner[e] == 0 && got.get(e) == 0) e++;
                return take(w, i, e);
            }
            int v = -1, most = 1;
            for (int o = 0; o < WORKERS; o++) {
                int c = wChunk[o];
                if (o != w && c >= 0 && wEnd[o] - c - 1 >= most) { most = wEnd[o] - c - 1; v = o; }
            }
            if (v < 0) return -1;
            int e = wEnd[v], at = e - (most + 1) / 2;
            wEnd[v] = at;
            return take(w, at, e);
        }
    }

    private int take(int w, int from, int to) {
        for (int i = from; i < to; i++) owner[i] = (byte) (w + 1);
        wEnd[w] = to;
        wChunk[w] = from;
        return from;
    }

    /** Cebisan siap: teruskan aliran ke cebisan berikutnya jika masih milik kita. */
    private boolean advance(int w) {
        synchronized (plan) {
            int c = wChunk[w];
            owner[c] = 0;
            if (c + 1 >= wEnd[w]) return false;
            wChunk[w] = c + 1;
            return true;
        }
    }

    private void release(int w) {
        synchronized (plan) {
            for (int i = 0; i < n; i++) if (owner[i] == w + 1) owner[i] = 0;
            wChunk[w] = -1;
            wEnd[w] = 0;
        }
        wRate.set(w, 0);
    }

    private void work(FileChannel ch, int w) throws Exception {
        int backoff = 0, netFails = 0;
        try {
            while (!cancel.cancelled() && fatal == null) {
                // dikira aktif sebelum menuntut: pekerja lain tidak boleh menyangka semuanya sudah selesai
                active.incrementAndGet();
                int first = claim(w);
                if (first < 0) {
                    // tiada kerja: tunggu jika pekerja lain masih memuat turun (cebisannya mungkin dipulangkan)
                    wState[w] = W_IDLE;
                    if (active.decrementAndGet() == 0) return;
                    Thread.sleep(200);
                    continue;
                }
                wState[w] = W_CONNECT;
                String u = null;
                long before = wBytes.get(w);
                try {
                    u = signedUrl(null);
                    fetch(u, ch, w);
                    backoff = 0;
                    netFails = 0;
                    hardFails.set(0);
                    wErr[w] = null;
                } catch (Throwable t) {
                    int idx = wChunk[w];
                    release(w);               // cebisan dipulangkan; kemajuan separa kekal
                    retries.incrementAndGet();
                    wRetries[w]++;
                    long now = System.currentTimeMillis();
                    // sambungan tergantung sedangkan yang lain masih berjalan: ganti terus, tanpa menunggu
                    boolean hung = t instanceof java.net.SocketTimeoutException && now - lastProgressAt < 2000;
                    if (t instanceof Slow || hung) {
                        wErr[w] = "slow";
                        replaced.incrementAndGet();
                        log.i(hung ? "sambungan diganti: tiada data " + READ_MS / 1000 + " s" : t.getMessage());
                        continue;
                    }
                    if (wBytes.get(w) - before > CHUNK) { backoff = 0; netFails = 0; }   // sempat maju: bukan gagal berulang
                    int code = t instanceof HttpError ? ((HttpError) t).code : 0;
                    wErr[w] = code != 0 ? String.valueOf(code) : "net";
                    wState[w] = W_WAIT;
                    if (code == 401 || code == 403 || code == 410) {
                        try { signedUrl(u); } catch (Throwable ignored) { }   // pautan luput
                    } else if (code == 429 || code == 503) {
                        backoff = Math.min(backoff + 1, 5);                    // pelayan minta perlahan
                    } else if (code != 0 && hardFails.incrementAndGet() > HARD_FAILS) {
                        throw rethrow(t);
                    } else {
                        // rangkaian putus: jangan tunggu lama, ia biasanya kembali dalam beberapa saat
                        backoff = Math.min(backoff + 1, code == 0 ? 2 : 5);
                        // sambungan ini gagal berulang: minta pautan baharu (pelayan/tepi CDN lain)
                        if (code == 0 && ++netFails >= 2) {
                            netFails = 0;
                            try { signedUrl(u); } catch (Throwable ignored) { }
                        }
                    }
                    if (now - lastProgressAt > STALL_FAIL_MS) throw rethrow(t);
                    log.w("cebisan " + idx + " cuba semula: " + t);
                    nap(Math.min(30000L, 1000L << backoff));
                } finally {
                    release(w);
                    active.decrementAndGet();
                }
            }
        } finally {
            wState[w] = W_DONE;
            wSpeed[w] = 0;
        }
    }

    /**
     * Kadar biasa sambungan lain (dua pertiga dari bawah: tahan walaupun separuh merangkak). Dikemas kini hanya semasa
     * semua pekerja menerima: di hujung muat turun yang laju habis dahulu dan yang merangkak jadi majoriti.
     */
    private long peers(int w) {
        long[] r = new long[WORKERS];
        int k = 0;
        for (int o = 0; o < WORKERS; o++) if (o != w && wState[o] == W_RECV && wRate.get(o) > 0) r[k++] = wRate.get(o);
        boolean penuh = k == WORKERS - 1;
        if (k < 3 || !penuh && fleet > 0) return fleet;
        java.util.Arrays.sort(r, 0, k);
        if (penuh) fleet = r[k * 2 / 3];
        return r[k * 2 / 3];
    }

    /** Penggantian lepas berbaloi? Kesabaran dan panjang bahagian belajar daripada jawapannya. */
    private void learn(int w, long rate) {
        if (wOld[w] < 0) return;
        if (rate > 2 * wOld[w]) {
            wNeed[w] = Math.max(NEED, wNeed[w] / 2);
            if (wLived[w] > 0) {
                int s = (int) Math.max(1, wLived[w] / CHUNK);
                synchronized (plan) {
                    if (s < span) { span = s; spanWait = Math.min(480_000, spanWait * 2); }
                    spanAt = System.currentTimeMillis();
                }
            }
        } else {
            wNeed[w] = Math.min(NEED_MAX, wNeed[w] * 2);
        }
        wOld[w] = -1;
    }

    /**
     * Gambaran keadaan untuk paparan (tiada '|'). Baris 1: "v1 siap jumlah cubaan pautanBaharu";
     * baris 2: peta cebisan ('#' siap, '>' sedang dimuat, '-' separa, '.' belum); seterusnya satu
     * baris setiap sambungan: "keadaan cebisan peratusCebisan bait/s cubaan ralat".
     */
    String snapshot() {
        if ("rust".equals(engine)) {
            synchronized (urlLock) {
                String s = rust != 0 ? MuatRust.gambaran(rust) : lastShot;
                if (s != null) return s;
            }
        }
        StringBuilder b = new StringBuilder();
        int done = 0;
        StringBuilder map = new StringBuilder(n);
        boolean[] now = new boolean[n];
        for (int w = 0; w < WORKERS; w++) { int c = wChunk[w]; if (c >= 0 && c < n) now[c] = true; }
        for (int i = 0; i < n; i++) {
            long g = got.get(i);
            boolean full = g >= len(i);
            if (full) done++;
            map.append(full ? '#' : now[i] ? '>' : g > 0 ? '-' : '.');
        }
        b.append("v1 ").append(done).append(' ').append(n).append(' ').append(retries.get())
                .append(' ').append(relinks.get()).append('\n').append(map);
        for (int w = 0; w < WORKERS; w++) {
            int c = wChunk[w];
            long pct = c >= 0 && c < n ? got.get(c) * 100 / Math.max(1, len(c)) : 0;
            String e = wErr[w];
            b.append('\n').append(wState[w]).append(' ').append(c).append(' ').append(pct).append(' ')
                    .append(wSpeed[w]).append(' ').append(wRetries[w]).append(' ').append(e == null ? "-" : e);
        }
        return b.toString();
    }

    private static Exception rethrow(Throwable t) {
        return t instanceof Exception ? (Exception) t : new IllegalStateException(String.valueOf(t), t);
    }

    /** Satu permintaan Range untuk seluruh bahagian pekerja; berhenti lebih awal jika hujungnya diambil pekerja lain. */
    private void fetch(String u, FileChannel ch, int w) throws IOException {
        int idx = wChunk[w], first = idx, last;
        synchronized (plan) { last = wEnd[w] - 1; }
        long p = start(idx) + got.get(idx), end = start(last) + len(last) - 1;
        opened.incrementAndGet();
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(READ_MS);
        h.setInstanceFollowRedirects(false);
        h.setRequestProperty("User-Agent", UA);
        h.setRequestProperty("Accept-Encoding", "identity");
        h.setRequestProperty("Connection", "close");   // sambungan yang diganti mesti benar-benar baharu
        h.setRequestProperty("Range", "bytes=" + p + "-" + end);
        try {
            int code = h.getResponseCode();
            if (code != 206) throw new HttpError(code);
            // bahagian mesti dari fail yang sama (jumlah saiz) dan bermula di kedudukan diminta
            String cr = h.getHeaderField("Content-Range");
            if (cr == null || !cr.startsWith("bytes " + p + "-") || !cr.endsWith("/" + size)) {
                throw new HttpError(416);
            }
            wState[w] = W_RECV;
            InputStream in = h.getInputStream();   // ditutup oleh disconnect(): close() akan membaca baki dahulu
            byte[] buf = new byte[128 * 1024];
            ByteBuffer bb = ByteBuffer.wrap(buf);
            long from = p, winAt = System.currentTimeMillis(), winFrom = p, peak = 0, good = p;
            int slow = 0;
            while (!cancel.cancelled()) {
                long stop = start(idx) + len(idx);
                int r = in.read(buf, 0, (int) Math.min(buf.length, stop - p));
                if (r <= 0) throw new IOException("sambungan tamat awal");
                bb.clear().limit(r);
                long at = p;
                while (bb.hasRemaining()) at += ch.write(bb, at);
                p += r;
                got.set(idx, p - start(idx));
                wBytes.addAndGet(w, r);
                long now = System.currentTimeMillis();
                lastProgressAt = now;
                if (p == stop) {
                    // bahagian mungkin dipendekkan selepas dituntut: bakinya dilepaskan oleh work()
                    if (!advance(w) || idx + 1 - first >= span) return;
                    idx++;
                }
                if (now - winAt < WINDOW_MS) continue;
                long rate = (p - winFrom) * 1000 / (now - winAt), ref = peers(w);
                wRate.set(w, rate);
                learn(w, rate);
                peak = Math.max(peak, rate);
                boolean crawl = rate < ref / 4, sag = rate < peak / 4 && rate < SLOW_ABS;
                if (crawl || sag) slow++; else { slow = 0; good = p; }
                // baki sedikit: menghabiskannya lebih cepat daripada menyambung semula
                if (slow >= wNeed[w] && start(idx) + len(idx) - p > rate) {
                    wOld[w] = rate;
                    wLived[w] = sag ? Math.max(1, good - from) : 0;
                    throw new Slow((rate >> 10) + " KB/s (puncak " + (peak >> 10) + ", lain " + (ref >> 10) + ")");
                }
                if (span < SPAN && now - spanAt > spanWait) { span = Math.min(SPAN, span * 2); spanAt = now; }
                winAt = now; winFrom = p;
            }
        } finally {
            h.disconnect();
        }
    }

    /** Pelayan tanpa Range: satu aliran dari awal (tiada sambung semula). */
    private void single(Progress progress) throws Exception {
        String u = signedUrl(null);
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        h.setRequestProperty("User-Agent", UA);
        try (RandomAccessFile raf = new RandomAccessFile(tmp, "rw")) {
            raf.setLength(0);
            int code = h.getResponseCode();
            if (code != 200) throw new HttpError(code);
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[128 * 1024];
                long done = 0, lastAt = System.currentTimeMillis(), lastDone = 0;
                int r;
                while (!cancel.cancelled() && (r = in.read(buf)) > 0) {
                    raf.write(buf, 0, r);
                    done += r;
                    long now = System.currentTimeMillis();
                    if (now - lastAt >= 900) {
                        progress.update(done, (done - lastDone) * 1000 / (now - lastAt), 1);
                        lastAt = now; lastDone = done;
                    }
                }
                if (!cancel.cancelled() && done != size) throw new IOException("saiz tidak sepadan " + done);
            }
            raf.getFD().sync();
        } finally {
            h.disconnect();
        }
    }
}
