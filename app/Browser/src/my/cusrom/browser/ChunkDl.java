package my.cusrom.browser;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Muat turun berbilang sambungan (booster) berasaskan kepingan: fail dipecah kepada kepingan
 * (HTTP Range), setiap kepingan dimuat dengan sambungan TCP baharu ("Connection: close") oleh N
 * pekerja dari satu baris gilir. Sambungan yang gagal, tamat awal atau menjadi terlalu perlahan
 * dipulangkan ke baris gilir (bait separa dikekalkan) dan dicuba semula; pekerja yang gagal
 * berulang meminta pautan baharu (ikut lencongan semula, cth. pautan CDN bertandatangan baharu).
 * Pautan baharu hanya dipakai jika fail yang sama (saiz + ETag). Boleh dijeda: kemajuan setiap
 * kepingan (got) disimpan pemanggil dan diberi semula untuk sambung.
 *
 * Kelajuan "biasa" = satu sambungan diukur dahulu (1.5 s), "boost" = selebihnya.
 * Kod Java tulen (tiada Android) supaya boleh diuji di JVM.
 */
final class ChunkDl {
    interface Opener {
        /** Buka sambungan untuk pekerja ke-w (w ganjil boleh guna rangkaian lain, cth. data mudah alih). */
        HttpURLConnection open(URL u, int w) throws IOException;
    }
    interface Headers { Map<String, String> get(); }

    static final long MIN_CHUNK = 256L << 10, MAX_CHUNK = 4L << 20;
    static final long BASELINE_MS = 1500;
    private static final long STALL_FAIL_MS = 3 * 60_000L;
    private static final int HARD_FAILS = 30;
    /** Kepingan berturutan dalam satu permintaan (hingga 64 MB): sambungan yang sudah laju tidak dibuang setiap 4 MB. */
    private static final int SPAN = 16;
    private static final long WINDOW_MS = 5000, SLOW_ABS = 256L << 10;

    static final byte W_IDLE = 0, W_CONNECT = 1, W_RECV = 2, W_WAIT = 3, W_DONE = 4;

    final String url;
    final Headers headers;
    final int conns;
    final Opener opener;
    final FileChannel out;

    // ---- maklumat fail (dari respons pertama, atau dari simpanan bila sambung)
    volatile long length = -1;
    volatile boolean ranges;
    volatile String etag, lastModified, finalUrl, contentType, disposition;
    volatile long chunk;
    volatile AtomicLongArray got;          // bait bersambung ditulis dalam setiap kepingan
    /** Fail di pelayan berubah sejak jeda: kemajuan lama dibuang, muat dari awal. */
    volatile boolean restarted;

    volatile boolean cancelled;
    volatile String error;
    volatile long baselineBps = -1;
    final AtomicLong done = new AtomicLong();
    final AtomicInteger retries = new AtomicInteger(), relinks = new AtomicInteger();
    /** Dipanggil sekali selepas respons pertama (nama/jenis fail sebenar) sebelum data ditulis. */
    volatile Runnable onMeta;

    // ---- keadaan setiap sambungan (paparan butiran)
    final byte[] wState;
    final int[] wChunk, wRetries;
    final String[] wErr;
    final long[] wSpeed;
    final AtomicLongArray wBytes;
    private final long[] wLast;
    private final String[] wUrl;

    private int n;
    private volatile boolean[] busy = new boolean[0];
    /** Kepingan yang belum diambil pekerja dan belum siap. Dikunci dengan `free`. */
    private final java.util.BitSet free = new java.util.BitSet();
    private final AtomicInteger active = new AtomicInteger(), hardFails = new AtomicInteger();
    private volatile long lastProgressAt;

    ChunkDl(String url, Headers headers, int conns, Opener opener, FileChannel out) {
        this.url = url;
        this.headers = headers;
        this.conns = Math.max(1, conns);
        this.opener = opener;
        this.out = out;
        int w = this.conns;
        wState = new byte[w];
        wChunk = new int[w];
        wRetries = new int[w];
        wErr = new String[w];
        wSpeed = new long[w];
        wLast = new long[w];
        wUrl = new String[w];
        wBytes = new AtomicLongArray(w);
        java.util.Arrays.fill(wChunk, -1);
    }

    /** Sambung muat turun dijeda: maklumat fail + kemajuan setiap kepingan yang disimpan. */
    void resumeFrom(long length, long chunk, long[] got, String etag, String lastModified) {
        if (length <= 0 || chunk <= 0 || got == null || got.length != (int) ((length + chunk - 1) / chunk)) return;
        this.length = length;
        this.chunk = chunk;
        this.got = new AtomicLongArray(got);
        this.etag = etag;
        this.lastModified = lastModified;
    }

    int chunks() { return n; }
    long start(int i) { return i * chunk; }
    long len(int i) { return Math.min(chunk, length - start(i)); }
    boolean busy(int i) { boolean[] b = busy; return i < b.length && b[i]; }

    long[] gotArray() {
        AtomicLongArray g = got;
        if (g == null) return null;
        long[] r = new long[g.length()];
        for (int i = 0; i < r.length; i++) r[i] = g.get(i);
        return r;
    }

    static final class HttpError extends IOException {
        final int code;
        HttpError(int code) { super("HTTP " + code); this.code = code; }
    }

    private static final class Slow extends IOException {
        Slow(long rate) { super("perlahan " + rate / 1024 + " KB/s"); }
    }

    // ------------------------------------------------------------------ sambungan
    private HttpURLConnection connect(String u, int w, String range) throws IOException {
        HttpURLConnection h = opener.open(new URL(u), w);
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setInstanceFollowRedirects(false);
        Map<String, String> hd = headers == null ? null : headers.get();
        if (hd != null) for (Map.Entry<String, String> e : hd.entrySet()) h.setRequestProperty(e.getKey(), e.getValue());
        h.setRequestProperty("Accept-Encoding", "identity");
        h.setRequestProperty("Connection", "close");   // TCP baharu setiap kepingan: had per sambungan tidak terbawa
        if (range != null) h.setRequestProperty("Range", range);
        return h;
    }

    /**
     * Ikut lencongan dari URL asal (http/https). Pulang sambungan terbuka pada URL akhir
     * (kod respons sudah dibaca; URL akhir dalam `at[0]`), atau buang HttpError.
     */
    private HttpURLConnection follow(int w, String range, String[] at) throws IOException {
        String u = url;
        for (int hop = 0; hop < 8; hop++) {
            HttpURLConnection h = connect(u, w, range);
            int code = h.getResponseCode();
            if (code >= 300 && code < 400 && code != 304) {
                String loc = h.getHeaderField("Location");
                h.disconnect();
                if (loc == null) throw new HttpError(code);
                URL next = new URL(new URL(u), loc);
                if (!"https".equals(next.getProtocol()) && !"http".equals(next.getProtocol())) throw new IOException("lencongan tak sah");
                u = next.toString();
                continue;
            }
            at[0] = u;
            return h;
        }
        throw new IOException("terlalu banyak lencongan");
    }

    private static long total(HttpURLConnection h) {
        String cr = h.getHeaderField("Content-Range");      // bytes A-B/TOTAL
        if (cr == null || !cr.contains("/") || cr.endsWith("/*")) return -1;
        try { return Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); }
        catch (NumberFormatException e) { return -1; }
    }

    /** Fail yang sama seperti sebelum ini (saiz + ETag/Last-Modified jika ada). */
    private boolean same(HttpURLConnection h, long tot) {
        if (tot != length) return false;
        String e = h.getHeaderField("ETag"), m = h.getHeaderField("Last-Modified");
        if (etag != null && e != null && !etag.equals(e)) return false;
        return lastModified == null || m == null || lastModified.equals(m);
    }

    // ------------------------------------------------------------------ jalan
    /** Jalankan hingga selesai / dibatal / dijeda (menyekat). Pulang true jika fail lengkap. */
    boolean run() {
        HttpURLConnection h = null;
        try {
            // respons pertama: Range dari 0 (atau dari kepingan pertama yang belum siap)
            for (int tryNo = 0; ; tryNo++) {
                try {
                    String[] at = new String[1];
                    h = follow(0, "bytes=0-", at);
                    finalUrl = at[0];
                    int code = h.getResponseCode();
                    if (code == 206 || code == 200) break;
                    h.disconnect();
                    h = null;
                    throw new HttpError(code);
                } catch (IOException e) {
                    int code = e instanceof HttpError ? ((HttpError) e).code : 0;
                    boolean again = code == 0 || code == 408 || code == 429 || code >= 500;
                    if (!again || tryNo >= 4 || cancelled) throw e;
                    sleep(1000L << tryNo);
                }
            }
            int code = h.getResponseCode();
            contentType = h.getContentType();
            disposition = h.getHeaderField("Content-Disposition");
            long tot = code == 206 ? total(h) : h.getContentLengthLong();
            boolean canRange = code == 206 && tot > 0;
            if (got != null && !(canRange && same(h, tot))) {
                // fail di pelayan berubah (atau tiada Range lagi): tidak boleh disambung dengan selamat
                restarted = true;
                got = null;
            }
            if (got == null) {
                length = tot;
                etag = h.getHeaderField("ETag");
                lastModified = h.getHeaderField("Last-Modified");
            }
            ranges = canRange;
            Runnable m = onMeta;
            if (m != null) m.run();
            if (cancelled) return false;
            if (!ranges) {
                if (code != 200) {
                    h.disconnect();
                    String[] at = new String[1];
                    h = follow(0, null, at);
                    if (h.getResponseCode() != 200) throw new HttpError(h.getResponseCode());
                }
                return single(h);
            }
            h.disconnect();
            h = null;
            return chunked();
        } catch (Exception e) {
            if (!cancelled && error == null) error = msg(e);
            return false;
        } finally {
            if (h != null) h.disconnect();
        }
    }

    static String msg(Throwable e) {
        if (e instanceof HttpError) return e.getMessage();
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m;
    }

    /** Tanpa Range: satu aliran dari awal (tiada jeda/sambung). */
    private boolean single(HttpURLConnection h) throws IOException {
        wState[0] = W_RECV;
        out.truncate(0);
        byte[] buf = new byte[64 * 1024];
        long p = 0;
        try (InputStream in = h.getInputStream()) {
            int r;
            while (!cancelled && (r = in.read(buf)) > 0) {
                ByteBuffer bb = ByteBuffer.wrap(buf, 0, r);
                while (bb.hasRemaining()) p += out.write(bb, p);
                done.set(p);
                wBytes.addAndGet(0, r);
            }
        } finally {
            wState[0] = W_DONE;
        }
        if (cancelled) return false;
        if (length > 0 && p != length) { error = "tidak lengkap"; return false; }
        length = p;
        return true;
    }

    private boolean chunked() throws Exception {
        if (got == null) {
            long c = length / (conns * 4L);
            c = Math.max(MIN_CHUNK, Math.min(MAX_CHUNK, c));
            chunk = (c + 0xFFFF) & ~0xFFFFL;   // gandaan 64 KB
            got = new AtomicLongArray((int) ((length + chunk - 1) / chunk));
        }
        n = got.length();
        busy = new boolean[n];
        // fail di pelayan berubah (mungkin lebih kecil): ekor lama tidak boleh kekal
        if (out.size() > length) out.truncate(length);
        long have = 0;
        for (int i = 0; i < n; i++) {
            have += got.get(i);
            if (got.get(i) < len(i)) free.set(i);
        }
        done.set(have);
        lastProgressAt = System.currentTimeMillis();
        Thread[] ts = new Thread[conns];
        long t0 = System.currentTimeMillis();
        for (int w = 0; w < conns; w++) {
            final int wi = w;
            ts[w] = new Thread(() -> {
                try {
                    work(wi);
                } catch (Throwable t) {
                    synchronized (this) { if (error == null) error = msg(t); }
                }
            }, "dl-" + w);
            ts[w].start();
            if (w == 0 && conns > 1) {
                // garis dasar satu sambungan dahulu, kemudian booster
                long from = done.get();
                long until = t0 + BASELINE_MS;
                while (!cancelled && ts[0].isAlive() && System.currentTimeMillis() < until) sleep(100);
                long el = Math.max(1, System.currentTimeMillis() - t0);
                baselineBps = (done.get() - from) * 1000 / el;
            }
        }
        long lastAt = System.currentTimeMillis();
        boolean alive = true;
        while (alive) {
            alive = false;
            for (Thread t : ts) { t.join(250); alive |= t.isAlive(); }
            long now = System.currentTimeMillis();
            if (now - lastAt >= 500) {
                for (int w = 0; w < conns; w++) {
                    long b = wBytes.get(w);
                    long ws = Math.max(0, b - wLast[w]) * 1000 / (now - lastAt);
                    wSpeed[w] = wState[w] == W_RECV ? (wSpeed[w] == 0 ? ws : (wSpeed[w] + ws) / 2) : 0;
                    wLast[w] = b;
                }
                lastAt = now;
            }
        }
        if (cancelled || error != null) return false;
        for (int i = 0; i < n; i++) if (got.get(i) < len(i)) { error = "tidak lengkap"; return false; }
        return true;
    }

    /**
     * Kepingan untuk pekerja yang menganggur: dalam lompang kosong terpanjang. Jika kepingan sebelum lompang itu sedang
     * dimuat turun, pekerjanya akan sampai ke situ sendiri, jadi mula dari tengah.
     */
    private int take() {
        synchronized (free) {
            int best = -1, size = 0;
            for (int a = free.nextSetBit(0); a >= 0; ) {
                int b = free.nextClearBit(a);
                boolean after = a > 0 && busy[a - 1];
                int l = after ? (b - a + 1) / 2 : b - a;
                if (l > size) { size = l; best = after ? b - l : a; }
                a = free.nextSetBit(b);
            }
            if (best >= 0) { free.clear(best); busy[best] = true; }
            return best;
        }
    }

    /** Sambung terus ke kepingan seterusnya pada sambungan yang sama; false = sudah diambil, siap atau di luar permintaan. */
    private boolean next(int idx, int last, int w) {
        synchronized (free) {
            busy[idx] = false;
            if (idx >= last || !free.get(idx + 1) || got.get(idx + 1) != 0) return false;
            free.clear(idx + 1);
            busy[idx + 1] = true;
            wChunk[w] = idx + 1;
            return true;
        }
    }

    private void work(int w) throws Exception {
        int backoff = 0, fails = 0;
        try {
            while (!cancelled && error == null) {
                int idx = take();
                if (idx < 0) {
                    if (active.get() == 0) return;
                    wState[w] = W_IDLE;
                    wChunk[w] = -1;
                    sleep(200);
                    continue;
                }
                active.incrementAndGet();
                wChunk[w] = idx;
                wState[w] = W_CONNECT;
                try {
                    fetch(idx, w);
                    backoff = 0;
                    fails = 0;
                    hardFails.set(0);
                    wErr[w] = null;
                } catch (Throwable t) {
                    int c = wChunk[w];
                    wChunk[w] = -1;
                    synchronized (free) { busy[c] = false; if (got.get(c) < len(c)) free.set(c); }   // kepingan dipulangkan; bait separa kekal
                    retries.incrementAndGet();
                    wRetries[w]++;
                    int code = t instanceof HttpError ? ((HttpError) t).code : 0;
                    wErr[w] = t instanceof Slow ? "slow" : code != 0 ? String.valueOf(code) : "net";
                    if (t instanceof Slow) continue;
                    wState[w] = W_WAIT;
                    if (code == 401 || code == 403 || code == 410 || code == 404) {
                        relink(w);    // pautan luput: ikut lencongan dari URL asal semula
                        if (code == 404 && hardFails.incrementAndGet() > HARD_FAILS) throw t;
                    } else if (code == 429 || code == 503) {
                        backoff = Math.min(backoff + 1, 5);
                    } else if (code != 0 && hardFails.incrementAndGet() > HARD_FAILS) {
                        throw t;
                    } else {
                        backoff = Math.min(backoff + 1, 5);
                        if (++fails >= 2) { fails = 0; relink(w); }   // gagal berulang: cari pautan lain
                    }
                    if (System.currentTimeMillis() - lastProgressAt > STALL_FAIL_MS) throw t;
                    sleep(Math.min(20000L, 500L << backoff));
                } finally {
                    if (wChunk[w] >= 0) busy[wChunk[w]] = false;
                    active.decrementAndGet();
                }
            }
        } finally {
            wState[w] = W_DONE;
            wChunk[w] = -1;
            wSpeed[w] = 0;
        }
    }

    /** Pautan baharu untuk pekerja ini; hanya dipakai jika fail sama (saiz + ETag). */
    private void relink(int w) {
        HttpURLConnection h = null;
        try {
            String[] at = new String[1];
            h = follow(w, "bytes=0-0", at);
            // hanya pekerja ini memakai pautan baharu, dan hanya jika fail yang sama
            if (h.getResponseCode() == 206 && same(h, total(h))) {
                if (!at[0].equals(wUrl[w] != null ? wUrl[w] : finalUrl)) relinks.incrementAndGet();
                wUrl[w] = at[0];
            }
        } catch (Exception ignored) {
            // kekal dengan pautan lama
        } finally {
            if (h != null) h.disconnect();
        }
    }

    /** Satu permintaan Range untuk baki kepingan dan kepingan kosong selepasnya, dengan sambungan baharu. */
    private void fetch(int idx, int w) throws IOException {
        long p = start(idx) + got.get(idx);
        if (got.get(idx) >= len(idx)) return;
        int last = idx;
        synchronized (free) { while (last + 1 < n && last - idx < SPAN - 1 && free.get(last + 1) && got.get(last + 1) == 0) last++; }
        long end = start(last) + len(last) - 1, stop = start(idx) + len(idx);
        String u = wUrl[w] != null ? wUrl[w] : finalUrl;
        HttpURLConnection h = connect(u, w, "bytes=" + p + "-" + end);
        try {
            int code = h.getResponseCode();
            if (code != 206) throw new HttpError(code);
            // kepingan mesti dari fail yang sama dan bermula di kedudukan diminta
            String cr = h.getHeaderField("Content-Range");
            String e = h.getHeaderField("ETag");
            if (cr == null || !cr.startsWith("bytes " + p + "-") || total(h) != length
                    || (etag != null && e != null && !etag.equals(e))) throw new HttpError(416);
            wState[w] = W_RECV;
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[64 * 1024];
                ByteBuffer bb = ByteBuffer.wrap(buf);
                long winAt = System.currentTimeMillis(), winFrom = p, first = -1;
                int r;
                while (!cancelled && p < stop && (r = in.read(buf, 0, (int) Math.min(buf.length, stop - p))) > 0) {
                    bb.clear().limit(r);
                    long at = p;
                    while (bb.hasRemaining()) at += out.write(bb, at);
                    p += r;
                    got.set(idx, p - start(idx));
                    done.addAndGet(r);
                    wBytes.addAndGet(w, r);
                    long now = System.currentTimeMillis();
                    lastProgressAt = now;
                    if (now - winAt >= WINDOW_MS) {
                        long rate = (p - winFrom) * 1000 / (now - winAt);
                        if (first < 0) first = rate;
                        else if (rate < first / 4 && rate < SLOW_ABS && end - p > (256 << 10)) throw new Slow(rate);
                        winAt = now;
                        winFrom = p;
                    }
                    if (p == stop && next(idx, last, w)) stop = start(++idx) + len(idx);
                }
            }
            if (!cancelled && p < stop) throw new IOException("sambungan tamat awal");
        } finally {
            h.disconnect();
        }
    }

    void cancel() { cancelled = true; }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }
}
