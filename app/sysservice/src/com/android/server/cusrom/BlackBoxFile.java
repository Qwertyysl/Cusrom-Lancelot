package com.android.server.cusrom;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Fail rakaman BlackBox: "baru.log" berpusing ke "lama.log" pada `seg` bait, jadi ruang paling
 * banyak dua kali `seg`. Baris dari beberapa pembaca tidak bercampur (Lines menulis baris penuh).
 * Ralat storan (penuh) mematikan penulisan, tidak pernah dilempar. Tiada kebergantungan Android.
 */
final class BlackBoxFile {
    static final int SEG = 3 << 20;

    private final File cur, old;
    private final int seg;
    private FileOutputStream out;
    private long size;
    private boolean dirty, closed;

    BlackBoxFile(File dir, int seg) throws IOException {
        dir.mkdirs();
        cur = new File(dir, "baru.log");
        old = new File(dir, "lama.log");
        this.seg = seg;
        out = new FileOutputStream(cur, true);
        size = cur.length();
    }

    /** Segmen sedia ada, paling lama dahulu. */
    static File[] segments(File dir) {
        java.util.List<File> l = new java.util.ArrayList<>();
        for (String n : new String[]{"lama.log", "baru.log"}) {
            File f = new File(dir, n);
            if (f.length() > 0) l.add(f);
        }
        return l.toArray(new File[0]);
    }

    synchronized void write(byte[] b, int off, int len) {
        if (closed || len <= 0) return;
        try {
            if (size > 0 && size + len > seg) {
                out.getFD().sync();
                out.close();
                cur.renameTo(old);
                out = new FileOutputStream(cur);
                size = 0;
            }
            out.write(b, off, len);
            size += len;
            dirty = true;
        } catch (IOException e) {
            close();
        }
    }

    static boolean has(byte[] b, int len, byte[] w) {
        for (int i = 0; i + w.length <= len; i++) {
            int j = 0;
            while (j < w.length && b[i + j] == w[j]) j++;
            if (j == w.length) return true;
        }
        return false;
    }

    void note(String s) {
        byte[] b = ("\n##### " + s + "\n").getBytes(StandardCharsets.UTF_8);
        write(b, 0, b.length);
    }

    /** fsync di luar kunci: storan perlahan tidak menahan pembaca logcat. */
    void sync() {
        FileOutputStream o;
        synchronized (this) {
            if (closed || !dirty) return;
            dirty = false;
            o = out;
        }
        try { o.getFD().sync(); } catch (IOException ignored) { }   // baru sahaja berpusing: sudah disync
    }

    synchronized void close() {
        if (closed) return;
        closed = true;
        try { out.close(); } catch (IOException ignored) { }
    }

    Lines lines() { return new Lines(); }

    /** Menulis baris penuh sahaja; baki disimpan sehingga baris baharu tiba. */
    final class Lines {
        private byte[] rest = new byte[8192];
        private int n;

        void write(byte[] b, int len) {
            int nl = len - 1;
            while (nl >= 0 && b[nl] != '\n') nl--;
            if (nl >= 0) {
                if (n > 0) {
                    byte[] j = new byte[n + nl + 1];
                    System.arraycopy(rest, 0, j, 0, n);
                    System.arraycopy(b, 0, j, n, nl + 1);
                    BlackBoxFile.this.write(j, 0, j.length);
                    n = 0;
                } else BlackBoxFile.this.write(b, 0, nl + 1);
            }
            int left = len - nl - 1;
            if (n + left > rest.length) rest = java.util.Arrays.copyOf(rest, n + left + 8192);
            System.arraycopy(b, nl + 1, rest, n, left);
            n += left;
        }
    }

    static String head(String path, int max) {
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] b = new byte[max];
            int n = 0, r;
            while (n < max && (r = in.read(b, n, max - n)) > 0) n += r;
            return new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "(" + e.getMessage() + ")";
        }
    }
}
