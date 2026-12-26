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
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Muat turun fail besar dalam cebisan kecil, setiap cebisan dengan sambungan TCP baharu.
 *
 * CDN release GitHub mengehadkan kelajuan setiap sambungan selepas beberapa saat (laju di awal,
 * kemudian ratusan kbps). Cebisan 4 MB, setiap satu dengan "Connection: close", tidak hidup cukup
 * lama untuk dihadkan; 8 pekerja mengambil cebisan dari satu baris gilir. Kemajuan setiap cebisan
 * (bait bersambung dari awal cebisan) disimpan dalam fail ".parts" supaya boleh disambung selepas
 * batal/reboot; cubaan semula bermula dari bait terakhir yang ditulis, bukan dari awal cebisan.
 *
 * Tiada kebergantungan Android (boleh diuji pada JVM biasa).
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
    /** Cebisan diputuskan jika kadar 5 s terkini < 1/4 kadar awalnya dan < 256 KB/s. */
    private static final long WINDOW_MS = 5000, SLOW_ABS = 256L << 10;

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
    private final ConcurrentLinkedQueue<Integer> queue = new ConcurrentLinkedQueue<>();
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
    private final boolean[] busy;
    private final AtomicInteger retries = new AtomicInteger(), relinks = new AtomicInteger();

    ChunkDownloader(String url, File tmp, File parts, long size, Log log, Cancel cancel) {
        this.url = url; this.tmp = tmp; this.parts = parts; this.size = size; this.log = log; this.cancel = cancel;
        this.n = (int) ((size + CHUNK - 1) / CHUNK);
        this.got = new AtomicLongArray(n);
        this.busy = new boolean[n];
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

    private void save() {
        StringBuilder b = new StringBuilder("v2 ").append(size).append(' ').append(CHUNK).append('\n');
        for (int i = 0; i < n; i++) b.append(i == 0 ? "" : " ").append(got.get(i));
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
        Slow(long rate) { super("cebisan perlahan " + rate / 1024 + " KB/s, sambung semula"); }
    }

    // ------------------------------------------------------------------ muat turun

    /** Muat turun ke `tmp`; selesai = semua bait ditulis dan dipaksa ke storan. */
    void run(Progress progress) throws Exception {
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
        for (int i = 0; i < n; i++) if (got.get(i) < len(i)) queue.add(i);
        log.i("muat turun: " + n + " cebisan " + (CHUNK >> 20) + " MB, " + queue.size() + " berbaki, "
                + WORKERS + " pekerja");
        lastProgressAt = System.currentTimeMillis();
        try (RandomAccessFile raf = new RandomAccessFile(tmp, "rw")) {
            if (raf.length() < size) raf.setLength(size);
            FileChannel ch = raf.getChannel();
            save();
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
            long lastAt = System.currentTimeMillis(), lastDone = sum(), speed = 0;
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
                    // data dahulu, kemudian kemajuan: kuasa terputus tidak meninggalkan cebisan "siap" yang kosong
                    try { ch.force(false); } catch (IOException ignored) { }
                    save();
                    progress.update(done, speed, active.get());
                }
            }
            try { ch.force(false); } catch (IOException ignored) { }
            save();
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

    private void work(FileChannel ch, int w) throws Exception {
        int backoff = 0, netFails = 0;
        try {
            while (!cancel.cancelled() && fatal == null) {
                Integer idx = queue.poll();
                if (idx == null) {
                    // baris gilir kosong: tunggu jika pekerja lain masih ada cebisan (mungkin dipulangkan)
                    if (active.get() == 0) return;
                    wState[w] = W_IDLE;
                    wChunk[w] = -1;
                    Thread.sleep(200);
                    continue;
                }
                active.incrementAndGet();
                busy[idx] = true;
                wChunk[w] = idx;
                wState[w] = W_CONNECT;
                String u = null;
                try {
                    u = signedUrl(null);
                    fetch(u, idx, ch, w);
                    backoff = 0;
                    netFails = 0;
                    hardFails.set(0);
                    wErr[w] = null;
                } catch (Throwable t) {
                    busy[idx] = false;
                    wChunk[w] = -1;
                    queue.add(idx);   // cebisan dipulangkan; kemajuan separa kekal
                    retries.incrementAndGet();
                    wRetries[w]++;
                    if (t instanceof Slow) {
                        wErr[w] = "slow";
                        log.i(t.getMessage());
                        continue;
                    }
                    long now = System.currentTimeMillis();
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
                        backoff = Math.min(backoff + 1, 5);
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
                    busy[idx] = false;
                    active.decrementAndGet();
                }
            }
        } finally {
            wState[w] = W_DONE;
            wChunk[w] = -1;
            wSpeed[w] = 0;
        }
    }

    /**
     * Gambaran keadaan untuk paparan (tiada '|'). Baris 1: "v1 siap jumlah cubaan pautanBaharu";
     * baris 2: peta cebisan ('#' siap, '>' sedang dimuat, '-' separa, '.' belum); seterusnya satu
     * baris setiap sambungan: "keadaan cebisan peratusCebisan bait/s cubaan ralat".
     */
    String snapshot() {
        StringBuilder b = new StringBuilder();
        int done = 0;
        StringBuilder map = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            long g = got.get(i);
            boolean full = g >= len(i);
            if (full) done++;
            map.append(full ? '#' : busy[i] ? '>' : g > 0 ? '-' : '.');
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

    /** Satu permintaan Range untuk baki cebisan, dengan sambungan baharu. */
    private void fetch(String u, int idx, FileChannel ch, int w) throws IOException {
        long p = start(idx) + got.get(idx), end = start(idx) + len(idx) - 1;
        if (p > end) return;
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        h.setInstanceFollowRedirects(false);
        h.setRequestProperty("User-Agent", UA);
        h.setRequestProperty("Connection", "close");   // TCP baharu: had sambungan tidak dibawa ke cebisan lain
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
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[64 * 1024];
                ByteBuffer bb = ByteBuffer.wrap(buf);
                long t0 = System.currentTimeMillis(), winAt = t0, winFrom = p, first = -1;
                int r;
                while (!cancel.cancelled() && p <= end
                        && (r = in.read(buf, 0, (int) Math.min(buf.length, end - p + 1))) > 0) {
                    bb.clear().limit(r);
                    long at = p;
                    while (bb.hasRemaining()) at += ch.write(bb, at);
                    p += r;
                    got.set(idx, p - start(idx));
                    wBytes.addAndGet(w, r);
                    long now = System.currentTimeMillis();
                    lastProgressAt = now;
                    if (now - winAt >= WINDOW_MS) {
                        long rate = (p - winFrom) * 1000 / (now - winAt);
                        if (first < 0) first = rate;
                        else if (rate < first / 4 && rate < SLOW_ABS && end - p > (512 << 10)) throw new Slow(rate);
                        winAt = now; winFrom = p;
                    }
                }
            }
            // aliran tamat sebelum hujung cebisan (sambungan diputus tanpa ralat): cuba semula
            if (!cancel.cancelled() && p <= end) throw new IOException("sambungan tamat awal");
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
