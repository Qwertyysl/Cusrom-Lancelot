package my.cusrom.browser;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Muat turun berbilang sambungan (booster) gaya IDM/ADM: fail dipecah kepada bahagian (HTTP Range)
 * yang dimuat serentak, bahagian yang selesai "mencuri" separuh bahagian terbesar yang tinggal.
 *
 * Kelajuan "biasa" = kelajuan satu sambungan yang diukur dahulu (sebelum bahagian lain bermula),
 * "boost" = jumlah semasa tolak garis dasar itu. Tiada Range -> satu sambungan, tanpa boost.
 * Kod Java tulen (tiada Android) supaya boleh diuji di JVM.
 */
final class SegDownload {
    interface Opener {
        /** Buka sambungan untuk pekerja ke-i (i>0 boleh guna rangkaian lain, cth. data mudah alih). */
        HttpURLConnection open(URL u, int worker) throws IOException;
    }

    static final class Seg {
        final long start;
        long pos;
        volatile long end;      // eksklusif
        Seg(long p, long e) { start = p; pos = p; end = e; }
    }

    static final long MIN_SPLIT = 512 * 1024;
    static final long BASELINE_MS = 1500;

    final String url;
    final Map<String, String> headers;
    final int conns;
    final Opener opener;
    final FileChannel out;

    volatile long length = -1;
    volatile boolean ranges;
    volatile boolean cancelled;
    volatile String error;
    volatile long baselineBps = -1;
    volatile String finalUrl;
    volatile String contentType;
    volatile String disposition;
    final AtomicLong done = new AtomicLong();
    final List<Seg> segs = new ArrayList<>();
    private final List<Thread> workers = new ArrayList<>();
    private int nextWorker;

    SegDownload(String url, Map<String, String> headers, int conns, Opener opener, FileChannel out) {
        this.url = url;
        this.headers = headers;
        this.conns = Math.max(1, conns);
        this.opener = opener;
        this.out = out;
    }

    private HttpURLConnection connect(long from, long to, int worker) throws IOException {
        HttpURLConnection h = opener.open(new URL(finalUrl != null ? finalUrl : url), worker);
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setInstanceFollowRedirects(true);
        if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) h.setRequestProperty(e.getKey(), e.getValue());
        if (from >= 0) h.setRequestProperty("Range", "bytes=" + from + "-" + (to > 0 ? String.valueOf(to - 1) : ""));
        h.setRequestProperty("Accept-Encoding", "identity");
        return h;
    }

    /** Jalankan hingga selesai (menyekat). Pulang true jika berjaya. */
    boolean run() {
        Seg first;
        HttpURLConnection h;
        try {
            h = connect(0, 0, 0);
            int code = h.getResponseCode();
            finalUrl = h.getURL().toString();
            contentType = h.getContentType();
            disposition = h.getHeaderField("Content-Disposition");
            if (code == 206) {
                String cr = h.getHeaderField("Content-Range");      // bytes 0-N/TOTAL
                if (cr != null && cr.contains("/") && !cr.endsWith("/*")) {
                    length = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
                    ranges = true;
                }
            } else if (code == 200) {
                length = h.getContentLengthLong();
            } else {
                error = "HTTP " + code;
                h.disconnect();
                return false;
            }
        } catch (Exception e) {
            error = e.toString();
            return false;
        }
        first = new Seg(0, length > 0 ? length : Long.MAX_VALUE);
        synchronized (segs) { segs.add(first); }
        final HttpURLConnection h0 = h;
        Thread t0 = new Thread(() -> pump(h0, first, 0), "dl-0");
        long startNs = System.nanoTime();
        t0.start();
        synchronized (workers) { workers.add(t0); nextWorker = 1; }

        boolean split = ranges && conns > 1 && length > 2 * MIN_SPLIT;
        if (split) {
            // ukur garis dasar satu sambungan dahulu
            sleep(BASELINE_MS);
            long el = Math.max(1, (System.nanoTime() - startNs) / 1_000_000);
            baselineBps = done.get() * 1000 / el;
            if (!cancelled && t0.isAlive()) {
                long pos, end;
                synchronized (first) { pos = first.pos; end = first.end; }
                long rem = end - pos;
                if (rem > 2 * MIN_SPLIT) {
                    int n = (int) Math.min(conns, rem / MIN_SPLIT);
                    long part = rem / n;
                    first.end = pos + part;
                    for (int i = 1; i < n; i++) {
                        long s = pos + part * i;
                        long e = i == n - 1 ? end : s + part;
                        spawn(new Seg(s, e));
                    }
                }
            }
        } else {
            baselineBps = -1;
        }
        // tunggu semua pekerja (termasuk yang dicipta semasa curi kerja)
        while (true) {
            Thread t;
            synchronized (workers) {
                t = null;
                for (Thread x : workers) if (x.isAlive()) { t = x; break; }
            }
            if (t == null) break;
            try { t.join(); } catch (InterruptedException ignored) { }
        }
        if (cancelled) return false;
        if (error != null) return false;
        if (length > 0 && done.get() < length) { error = "tidak lengkap"; return false; }
        return true;
    }

    private void spawn(Seg s) {
        synchronized (segs) { segs.add(s); }
        final int w;
        synchronized (workers) { w = nextWorker++; }
        Thread t = new Thread(() -> work(s, w), "dl-" + w);
        synchronized (workers) { workers.add(t); }
        t.start();
    }

    private void work(Seg s, int w) {
        int tries = 0;
        while (!cancelled && s.pos < s.end) {
            try {
                HttpURLConnection h = connect(s.pos, s.end, w);
                if (h.getResponseCode() != 206) { h.disconnect(); throw new IOException("tiada 206"); }
                pump(h, s, w);
                if (error != null) return;
                break;
            } catch (IOException e) {
                if (++tries > 3) { error = e.toString(); return; }
                sleep(800L * tries);
            }
        }
        steal(w);
    }

    /** Pekerja yang selesai mengambil separuh bahagian terbesar yang masih berbaki. */
    private void steal(int w) {
        if (cancelled || error != null || !ranges) return;
        Seg big = null;
        long bigRem = 0;
        synchronized (segs) {
            for (Seg s : segs) {
                long r;
                synchronized (s) { r = s.end - s.pos; }
                if (r > bigRem) { bigRem = r; big = s; }
            }
        }
        if (big == null || bigRem < 2 * MIN_SPLIT) return;
        long mid, end;
        synchronized (big) {
            end = big.end;
            mid = big.pos + (end - big.pos) / 2;
            if (end - mid < MIN_SPLIT) return;
            big.end = mid;
        }
        Seg ns = new Seg(mid, end);
        synchronized (segs) { segs.add(ns); }
        work(ns, w);
    }

    private void pump(HttpURLConnection h, Seg s, int w) {
        byte[] buf = new byte[64 * 1024];
        try (InputStream in = h.getInputStream()) {
            int r;
            while (!cancelled && (r = in.read(buf)) > 0) {
                int n;
                long at;
                synchronized (s) {
                    long room = s.end - s.pos;
                    if (room <= 0) break;
                    n = (int) Math.min(r, room);
                    at = s.pos;
                    s.pos += n;
                }
                ByteBuffer bb = ByteBuffer.wrap(buf, 0, n);
                while (bb.hasRemaining()) at += out.write(bb, at);
                done.addAndGet(n);
                if (n < r) break;          // bahagian ini dipendekkan oleh pekerja lain
            }
            if (s.end == Long.MAX_VALUE) { synchronized (s) { s.end = s.pos; } length = s.pos; }
        } catch (IOException e) {
            if (w == 0 && ranges) {
                // sambungan pertama terputus: sambung semula dari kedudukan semasa
                work(s, 0);
                return;
            }
            if (!cancelled) error = e.toString();
        } finally {
            h.disconnect();
        }
        if (w == 0) steal(0);
    }

    void cancel() { cancelled = true; }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }
}
