package com.android.server.cusrom;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Uji ChunkDownloader terhadap pelayan tiruan dalam proses yang sama (JVM dan emulator): kelewatan sambungan,
 * permulaan perlahan TCP, had kelajuan selepas beberapa saat, sambungan merangkak, rangkaian putus, pautan ditolak dan
 * jeda/sambung. Setiap bait diperiksa. Guna: UjiMuatTurun <folder> [senario...]; kod keluar 1 = gagal.
 */
public final class UjiMuatTurun {
    static byte at(long p) { return (byte) ((p * 0x9E3779B97F4A7C15L) >>> 56); }

    static final class Net {
        int size = 160 << 20, delayMs = 400, rttMs = 120;      // tunggu bait pertama; pusingan TCP
        double conn = 3 << 20, shared = 20 << 20;              // had setiap sambungan dan jumlah, bait/s
        long capAfterMs = -1; double capped;                   // pelayan mengehadkan sambungan yang lama
        Set<Integer> crawl = Set.of();                         // nombor sambungan yang merangkak 8 KB/s
        long dropAt = -1, dropFor = 2000;                      // rangkaian putus
        Set<Integer> deny = Set.of();                          // 403
    }

    static final class Server implements AutoCloseable {
        final Net c; final ServerSocket ss; final long t0 = System.nanoTime();
        final AtomicInteger conns = new AtomicInteger();
        final Set<Socket> live = ConcurrentHashMap.newKeySet();
        private double bucket; private long bucketAt = System.nanoTime();
        volatile boolean dropped;

        Server(Net c) throws Exception {
            this.c = c;
            ss = new ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"));
            go(() -> { while (true) { Socket s = ss.accept(); go(() -> { serve(s); }); } });
            if (c.dropAt >= 0) go(() -> {
                Thread.sleep(c.dropAt);
                dropped = true;
                for (Socket s : live) s.close();
                Thread.sleep(c.dropFor);
                dropped = false;
            });
        }
        interface Job { void run() throws Exception; }
        static void go(Job j) {
            Thread t = new Thread(() -> { try { j.run(); } catch (Exception ignored) { } });
            t.setDaemon(true);
            t.start();
        }
        synchronized int grant(int want) {
            long now = System.nanoTime();
            bucket = Math.min(c.shared * 0.05, bucket + (now - bucketAt) / 1e9 * c.shared);
            bucketAt = now;
            int g = (int) Math.min(want, bucket);
            bucket -= g;
            return g;
        }
        void serve(Socket s) throws Exception {
            if (dropped) { s.close(); return; }
            live.add(s);
            try (s) {
                s.setSendBufferSize(64 << 10);
                InputStream in = new BufferedInputStream(s.getInputStream());
                StringBuilder b = new StringBuilder();
                while (b.indexOf("\r\n\r\n") < 0) { int r = in.read(); if (r < 0) return; b.append((char) r); }
                String h = b.toString().toLowerCase();
                String[] g = h.substring(h.indexOf("range: bytes=") + 13).split("\r\n")[0].split("-");
                long p = Long.parseLong(g[0]), end = Math.min(c.size - 1, Long.parseLong(g[1]));
                int id = p == 0 && end == 0 ? -1 : conns.getAndIncrement();
                OutputStream o = s.getOutputStream();
                Thread.sleep(c.delayMs);
                boolean no = c.deny.contains(id);
                o.write(((no ? "HTTP/1.1 403 Forbidden\r\nContent-Length: 0" : "HTTP/1.1 206 Partial Content\r\nContent-Length: "
                        + (end - p + 1) + "\r\nContent-Range: bytes " + p + "-" + end + "/" + c.size)
                        + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                if (no) return;
                long begun = System.nanoTime(), last = begun;
                double due = 0;
                byte[] buf = new byte[64 << 10];
                while (p <= end) {
                    Thread.sleep(5);
                    long now = System.nanoTime(), ms = (now - begun) / 1_000_000;
                    double rate = Math.min(c.conn, 14_000 * Math.pow(2, Math.min(30, ms / (double) c.rttMs)) * 1000 / c.rttMs);
                    if (c.capAfterMs >= 0 && ms > c.capAfterMs) rate = c.capped;
                    if (c.crawl.contains(id)) rate = 8 << 10;
                    due = Math.min(256 << 10, due + rate * (now - last) / 1e9);
                    last = now;
                    int want = (int) Math.min(due, end - p + 1);
                    want = want > 0 ? grant(want) : 0;
                    due -= want;
                    while (want > 0) {
                        int k = Math.min(want, buf.length);
                        for (int i = 0; i < k; i++) buf[i] = at(p + i);
                        o.write(buf, 0, k);
                        p += k;
                        want -= k;
                    }
                }
            } finally { live.remove(s); }
        }
        @Override public void close() throws Exception { ss.close(); for (Socket s : live) s.close(); }
    }

    static boolean ok = true;

    static void check(boolean c, String m) { if (!c) { ok = false; System.out.println("GAGAL: " + m); } }

    static double run(String name, Net c, File dir, long pauseAt, double maxSec) throws Exception {
        File tmp = new File(dir, name + ".part"), parts = new File(dir, name + ".parts");
        tmp.delete(); parts.delete();
        boolean verbose = System.getProperty("cakap") != null;
        ChunkDownloader.Log log = new ChunkDownloader.Log() {
            @Override public void i(String m) { if (verbose) System.out.println("   " + m); }
            @Override public void w(String m) { i(m); }
        };
        try (Server s = new Server(c)) {
            String url = "http://127.0.0.1:" + s.ss.getLocalPort() + "/rom.zip";
            long t0 = System.nanoTime();
            if (pauseAt > 0) {
                new ChunkDownloader(url, tmp, parts, c.size, log, () -> System.nanoTime() - t0 > pauseAt * 1_000_000L)
                        .run((d, v, k) -> { });
                long have = ChunkDownloader.partial(tmp, parts, c.size);
                check(have > 0 && have < c.size, name + ": kemajuan jeda " + have);
            }
            ChunkDownloader d = new ChunkDownloader(url, tmp, parts, c.size, log, () -> false);
            int[] shown = {0};
            d.run((done, v, k) -> { shown[0]++; check(d.snapshot().startsWith("v1 "), name + ": gambaran"); });
            double sec = (System.nanoTime() - t0) / 1e9;
            check(tmp.length() == c.size && ChunkDownloader.partial(tmp, parts, c.size) == c.size, name + ": saiz");
            long bad = 0;
            try (RandomAccessFile f = new RandomAccessFile(tmp, "r")) {
                byte[] b = new byte[1 << 20];
                long p = 0;
                for (int r; (r = f.read(b)) > 0; p += r) for (int i = 0; i < r; i++) if (b[i] != at(p + i)) bad++;
            }
            check(bad == 0, name + ": " + bad + " bait salah");
            check(System.getProperty("enjin", d.engine).equals(d.engine), name + ": enjin " + d.engine + ", " + MuatRust.SEBAB);
            check(maxSec <= 0 || sec <= maxSec, name + ": terlalu lambat, had " + maxSec + " s");
            System.out.printf("%-4s %-10s %5.1f s  %5.1f MB/s  %3d sambungan%n", d.engine, name, sec, c.size / sec / (1 << 20), s.conns.get());
            return sec;
        } finally { tmp.delete(); parts.delete(); }
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]);
        if (a.length == 4 && a[1].equals("nyata")) {   // <folder> nyata <url https> <saiz>: TLS, lencongan dan pelayan sebenar
            File tmp = new File(dir, "nyata.part"), parts = new File(dir, "nyata.parts");
            long size = Long.parseLong(a[3]), t0 = System.nanoTime();
            ChunkDownloader.Log log = new ChunkDownloader.Log() {
                @Override public void i(String m) { System.out.println("   " + m); }
                @Override public void w(String m) { i(m); }
            };
            ChunkDownloader d = new ChunkDownloader(a[2], tmp, parts, size, log, () -> false);
            d.run((x, v, k) -> { });
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            try (InputStream in = new java.io.FileInputStream(tmp)) {
                byte[] b = new byte[1 << 20];
                for (int r; (r = in.read(b)) > 0; ) md.update(b, 0, r);
            }
            System.out.printf("%s nyata %.1f s sha256 %064x%n", d.engine, (System.nanoTime() - t0) / 1e9,
                    new java.math.BigInteger(1, md.digest()));
            System.exit(System.getProperty("enjin", d.engine).equals(d.engine) ? 0 : 1);
        }
        Set<String> only = a.length > 1 ? Set.of(java.util.Arrays.copyOfRange(a, 1, a.length)) : null;
        double k = Double.parseDouble(System.getProperty("had", "0"));   // pendaraban had masa; 0 = tiada had
        for (String n : new String[] {"biasa", "jauh", "telefon", "dihad", "dihad2", "merangkak", "merangkak2", "putus", "jeda", "ditolak"}) {
            if (only != null && !only.contains(n)) continue;
            Net c = new Net();
            c.size = Integer.getInteger("mb", 160) << 20;
            long pause = 0;
            double max = 0;
            switch (n) {
                case "biasa": max = 12; break;
                case "jauh": c.delayMs = 900; c.rttMs = 250; max = 16; break;
                case "telefon": c.shared = 2 << 20; c.delayMs = 600; c.size = Math.min(c.size, 80 << 20); max = 50; break;
                // enjin lama (cebisan 4 MB) tidak pernah terkena had ini: 12.2 s; bezanya ialah masa belajar, sekali sahaja
                case "dihad": c.capAfterMs = 5000; c.capped = 60 << 10; max = 17; break;
                // bahagian pendek dicuba panjang semula beberapa kali semasa had masih ada
                case "dihad2": c.capAfterMs = 5000; c.capped = 60 << 10; max = 22; ChunkDownloader.spanWaitMs = 1000; break;
                case "merangkak": c.crawl = Set.of(1, 4, 9); max = 19; break;
                // sambungan pengganti pun merangkak: di hujung hanya yang perlahan tinggal, tiada yang laju untuk dibanding
                case "merangkak2": c.crawl = Set.of(1, 4, 8, 9, 10, 13); max = 24; break;
                case "putus": c.dropAt = 3000; max = 22; break;
                case "jeda": pause = 3000; max = 17; break;
                default: c.deny = Set.of(0, 3, 7); max = 17;
            }
            run(n, c, dir, pause, max * k);
            ChunkDownloader.spanWaitMs = 30_000;
        }
        System.out.println(ok ? "UJI MUAT TURUN: LULUS" : "UJI MUAT TURUN: GAGAL");
        System.exit(ok ? 0 : 1);
    }
}
