/* Kod Java asal, tidak lagi dalam ROM: rujukan bagi app/rust/parity sahaja. */
package my.cusrom.camera;

/**
 * HDR gaya Pixel (HDR+): beberapa bingkai yang sengaja digelapkan (EV negatif, supaya langit dan
 * lampu tidak terbakar) dipuratakan untuk membuang hingar, kemudian bayang diangkat semula dengan
 * pemetaan nada setempat. Dikira oleh Rust (Rs, app/rust/core/src/hdr.rs); kod Java di sini ialah
 * sandaran bila pustaka asli gagal dimuat, dan diuji sepadan oleh app/rust/parity. Java tulen (tiada kelas Android) supaya boleh diuji di JVM.
 *
 * Langkah:
 * 1. tambah: setiap bingkai (Y penuh, U/V separuh) dijajarkan ke bingkai pertama (anjakan global,
 *    kasar 1/8 kemudian halus) dan piksel yang bergerak diganti nilai rujukan (tiada bayang berganda);
 * 2. linear: purata dinyahgamma (sRGB) dengan ketepatan jumlah bingkai;
 * 3. grid kecerahan: purata log2 luminans setiap sel 32 px, dilicinkan;
 * 4. nada setiap sel: dedahan dipulihkan (2^ev), kawasan gelap dicerahkan lagi ke arah kelabu
 *    tengah (had 4x), kemudian lengkung filmik (putih kekal putih, terang digulung lembut);
 * 5. gandaan setiap piksel: sel berjiran ditimbang ikut jarak DAN beza kecerahan piksel dengan sel
 *    (upsampling bilateral bersama: tiada halo di tepi langit/bangunan), dicampur gandaan piksel itu
 *    sendiri supaya lampu kecil dalam kawasan gelap tidak terbakar;
 * 6. RGB linear x gandaan, kembali ke sRGB dengan kontras S ringan; kroma dilicinkan 3x3.
 */
final class HdrPlus implements AutoCloseable {
    /** n baris ARGB bermula di y. */
    interface Rows { void rows(int y, int n, int[] argb); }

    static final int CELL = 32;
    private static final int BAND = 32;
    final int w, h, cw, ch;
    private final short[] accY, accU, accV;
    private final byte[] refY, refU, refV;
    private byte[] refSmall;
    private int n;
    /** Bingkai yang sedang diisi oleh argb(). */
    private byte[] inY, inU, inV;
    private int[] uvAcc;
    private final Rs.Handle nat;
    /** Ringkasan untuk log (diisi oleh add/finish). */
    String note = "";

    HdrPlus(int w, int h) {
        this.w = w; this.h = h; cw = w / 2; ch = h / 2;
        nat = Rs.OK ? new Rs.Handle(Rs.hdrNew(w, h), Rs::hdrFree) : null;
        if (nat != null) {
            accY = accU = accV = null;
            refY = refU = refV = null;
            return;
        }
        inY = new byte[w * h]; inU = new byte[cw * ch]; inV = new byte[cw * ch];
        uvAcc = new int[w];
        accY = new short[w * h]; refY = new byte[w * h];
        accU = new short[cw * ch]; accV = new short[cw * ch];
        refU = new byte[cw * ch]; refV = new byte[cw * ch];
    }

    /** Anggaran memori (bait) termasuk satu bingkai masuk. */
    static long bytesNeeded(int w, int h) { return (long) w * h * 5; }

    int frames() { return n; }

    /** Baris bingkai semasa (JPEG dinyahkod): y dan rows genap, piksel rapat. */
    void argb(int y, int rows, int[] px) {
        if (nat != null) { Rs.check(Rs.hdrRows(nat.h, y, px, rows * w)); return; }
        int[] line = new int[w];
        for (int i = 0; i < rows; i++) {
            System.arraycopy(px, i * w, line, 0, w);
            toYuv(line, w, y + i, inY, inU, inV, uvAcc);
        }
    }

    /** Bingkai semasa terus dari bitmap; false = tiada enjin Rust atau format lain (guna argb()). */
    boolean frame(android.graphics.Bitmap b) { return nat != null && Rs.hdrFrame(nat.h, b); }

    /** Seperti finish(), tetapi hasil ditulis terus ke bitmap w x h; false = guna finish(). */
    boolean finish(double ev, android.graphics.Bitmap out) {
        if (nat == null) return false;
        Rs.check(Rs.hdrFinish(nat.h, ev));
        if (!Rs.hdrRenderFrame(nat.h, out)) return false;
        note = Rs.hdrNote(nat.h);
        return true;
    }

    /** Bingkai semasa lengkap: gabungkan. */
    void commit() {
        if (nat != null) { Rs.check(Rs.hdrAdd(nat.h)); n++; return; }
        add(inY, inU, inV);
    }

    @Override public void close() { if (nat != null) nat.close(); }

    private byte[] small(byte[] y) {
        int sw = w / 8, sh = h / 8;
        byte[] s = new byte[sw * sh];
        // purata blok 8x8 (bukan sampel titik: tiada aliasing, anjakan kasar boleh dipercayai)
        for (int yy = 0; yy < sh; yy++) for (int x = 0; x < sw; x++) {
            int sum = 0;
            for (int j = 0; j < 8; j++) {
                int o = (yy * 8 + j) * w + x * 8;
                for (int i = 0; i < 8; i++) sum += y[o + i] & 255;
            }
            s[yy * sw + x] = (byte) (sum >> 6);
        }
        return s;
    }

    /** y: w*h, u/v: (w/2)*(h/2), semua 0..255. */
    void add(byte[] y, byte[] u, byte[] v) {
        if (n == 0) {
            refSmall = small(y);
            System.arraycopy(y, 0, refY, 0, w * h);
            System.arraycopy(u, 0, refU, 0, cw * ch);
            System.arraycopy(v, 0, refV, 0, cw * ch);
            for (int i = 0; i < w * h; i++) accY[i] = (short) (y[i] & 255);
            for (int i = 0; i < cw * ch; i++) { accU[i] = (short) (u[i] & 255); accV[i] = (short) (v[i] & 255); }
            n = 1;
            return;
        }
        int[] d = align(y);
        int dx = d[0], dy = d[1];
        long rej = 0;
        for (int yy = 0; yy < h; yy++) {
            int sy = Math.min(h - 1, Math.max(0, yy + dy)) * w;
            int o = yy * w;
            for (int x = 0; x < w; x++) {
                int sx = x + dx;
                int r = refY[o + x] & 255;
                int val = (sx < 0 || sx >= w) ? r : y[sy + sx] & 255;
                // bingkai gelap: beza hingar lebih kecil, ambang lebih ketat dari mod malam
                if (Math.abs(val - r) > 20) { val = r; rej++; }
                accY[o + x] += val;
            }
        }
        int cdx = dx / 2, cdy = dy / 2;
        for (int yy = 0; yy < ch; yy++) {
            int sy = Math.min(ch - 1, Math.max(0, yy + cdy)) * cw;
            int o = yy * cw;
            for (int x = 0; x < cw; x++) {
                int sx = x + cdx;
                int ru = refU[o + x] & 255, rv = refV[o + x] & 255;
                boolean out = sx < 0 || sx >= cw;
                int uu = out ? ru : u[sy + sx] & 255, vv = out ? rv : v[sy + sx] & 255;
                if (Math.abs(uu - ru) > 16 || Math.abs(vv - rv) > 16) { uu = ru; vv = rv; }
                accU[o + x] += uu; accV[o + x] += vv;
            }
        }
        n++;
        note += " b" + n + "(" + dx + "," + dy + " tolak " + (rej * 100 / ((long) w * h)) + "%)";
    }

    private int[] align(byte[] y) {
        int sw = w / 8, sh = h / 8;
        byte[] s = small(y);
        // anjakan sifar dipilih melainkan anjakan lain jelas lebih baik (hingar sahaja tidak menggerakkan)
        long best = -1;
        int bx = 0, by = 0;
        long zero = 0;
        for (int oy = -4; oy <= 4; oy++) for (int ox = -4; ox <= 4; ox++) {
            long sad = 0;
            for (int yy = 8; yy < sh - 8; yy += 2) for (int x = 8; x < sw - 8; x += 2)
                sad += Math.abs((refSmall[yy * sw + x] & 255) - (s[(yy + oy) * sw + x + ox] & 255));
            if (ox == 0 && oy == 0) zero = sad;
            if (best < 0 || sad < best) { best = sad; bx = ox * 8; by = oy * 8; }
        }
        if (best >= zero * 0.97) { bx = 0; by = 0; }
        long fb = -1, fz = 0;
        int fx = bx, fy = by;
        for (int oy = by - 7; oy <= by + 7; oy++) for (int ox = bx - 7; ox <= bx + 7; ox++) {
            long sad = 0;
            for (int yy = 64; yy < h - 64; yy += 16) {
                int row = (yy + oy) * w;
                for (int x = 64; x < w - 64; x += 16)
                    sad += Math.abs((refY[yy * w + x] & 255) - (y[row + x + ox] & 255));
            }
            if (ox == bx && oy == by) fz = sad;
            if (fb < 0 || sad < fb) { fb = sad; fx = ox; fy = oy; }
        }
        if (fb >= fz * 0.97) { fx = bx; fy = by; }
        return new int[]{fx, fy};
    }

    // ------------------------------------------------------------------ nada

    private static final int GQ = 16;                 // ketepatan indeks LUT gamma (1/16 tahap)
    private static final float[] DEGAMMA = new float[256 * GQ + 1];
    private static final int OUTQ = 4096;
    private static final int[] ENGAMMA = new int[OUTQ + 1];
    private static final int WQ = 32;                 // beza log2 dikuantum 1/32 stop
    private static final float[] RANGE_W = new float[8 * WQ + 1];
    private static final float SIGMA = 0.4f;          // stop
    private static final float SELF_W = 0.04f;

    static {
        for (int i = 0; i < DEGAMMA.length; i++) {
            double v = (double) i / (255 * GQ);
            DEGAMMA[i] = (float) (v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4));
        }
        for (int i = 0; i <= OUTQ; i++) {
            double l = (double) i / OUTQ;
            double g = l <= 0.0031308 ? l * 12.92 : 1.055 * Math.pow(l, 1 / 2.4) - 0.055;
            g = g + 0.08 * g * (1 - g) * (2 * g - 1);    // kontras S ringan
            ENGAMMA[i] = (int) Math.round(Math.max(0, Math.min(1, g)) * 255);
        }
        for (int i = 0; i < RANGE_W.length; i++) {
            double d = (double) i / WQ;
            RANGE_W[i] = (float) Math.exp(-d * d / (2 * SIGMA * SIGMA));
        }
    }

    /** Lengkung nada untuk luminans linear (bingkai gelap) -> luminans linear keluaran. Monoton. */
    static double tone(double lum, double ev) {
        double g = Math.pow(2, ev);
        double x = Math.max(lum, 1e-6) * g;
        // kawasan gelap dicerahkan ke arah kelabu tengah 0.18 (gaya HDR+: bayang nampak), had 4x
        if (x < 0.18) x *= Math.min(4, Math.pow(0.18 / x, 0.35));
        double W = g;                                  // putih bingkai (1.0) kekal putih
        return x * (1 + x / (W * W)) / (1 + x);
    }

    // log2/exp2 pantas (LUT mantissa 1/1024): ralat < 0.002 stop, cukup untuk gandaan
    private static final float[] LOG2M = new float[1025];
    private static final float[] EXP2F = new float[1025];
    static {
        for (int i = 0; i <= 1024; i++) {
            LOG2M[i] = (float) (Math.log(1 + i / 1024.0) * 1.4426950408889634);
            EXP2F[i] = (float) Math.pow(2, i / 1024.0);
        }
    }

    static float log2(float v) {
        if (!(v > 1e-6f)) v = 1e-6f;
        int bits = Float.floatToRawIntBits(v);
        int e = ((bits >>> 23) & 255) - 127;
        float m = Float.intBitsToFloat((bits & 0x7FFFFF) | 0x3F800000);
        return e + LOG2M[(int) ((m - 1) * 1024 + 0.5f)];
    }

    static float exp2(float v) {
        int i = (int) Math.floor(v);
        return Math.scalb(EXP2F[(int) ((v - i) * 1024 + 0.5f)], i);
    }

    /** log2 gandaan lengkung nada untuk log2 luminans piksel (LUT 1/64 stop, -24..+1). */
    private static float[] ownLut(double ev) {
        float[] t = new float[25 * 64 + 1];
        for (int i = 0; i < t.length; i++) {
            double l = Math.pow(2, i / 64.0 - 24);
            t[i] = (float) (Math.log(tone(l, ev) / l) * 1.4426950408889634);
        }
        return t;
    }

    /** ev = berapa stop bingkai digelapkan (cth. 1). Hasil ARGB baris demi baris. */
    void finish(double ev, Rows out) {
        if (nat != null) {
            Rs.check(Rs.hdrFinish(nat.h, ev));
            int[] px = new int[w * 128];
            for (int y = 0; y < h; y += 128) {
                int rows = Math.min(128, h - y);
                Rs.check(Rs.hdrRender(nat.h, y, px, rows * w));
                out.rows(y, rows, px);
            }
            note = Rs.hdrNote(nat.h);
            return;
        }
        int gw = (w + CELL - 1) / CELL, gh = (h + CELL - 1) / CELL;
        float inv = 1f / n;
        // 1. grid purata log2 luminans (sampel setiap 2 px)
        float[] base = new float[gw * gh];
        int[] cnt = new int[gw * gh];
        for (int y = 0; y < h; y += 2) {
            int co = (y / 2) * cw;
            for (int x = 0; x < w; x += 2) {
                int ci = co + Math.min(cw - 1, x / 2);
                float L = lum(accY[y * w + x] * inv, accU[ci] * inv - 128, accV[ci] * inv - 128);
                int g = (y / CELL) * gw + x / CELL;
                base[g] += log2(L);
                cnt[g]++;
            }
        }
        for (int i = 0; i < base.length; i++) base[i] = cnt[i] > 0 ? base[i] / cnt[i] : -10;
        base = blurGrid(blurGrid(base, gw, gh), gw, gh);
        // 2. log2 gandaan setiap sel
        float[] lg = new float[base.length];
        for (int i = 0; i < base.length; i++) {
            double lb = Math.pow(2, base[i]);
            lg[i] = (float) (Math.log(tone(lb, ev) / lb) * 1.4426950408889634);
        }
        // 3. kroma dilicinkan
        short[] su = blur(accU), sv = blur(accV);
        float[] own = ownLut(ev);
        final float[] lgF = lg, baseF = base;
        final int gwF = gw, ghF = gh;
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
        float[][] mmAll = new float[threads][];
        Thread[] ts = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            final float[] mm = mmAll[t] = new float[]{99, 0};
            ts[t] = new Thread(() -> {
                int[] line = new int[w];
                int band;
                while ((band = next.getAndAdd(BAND)) < h) {
                    for (int y = band; y < Math.min(h, band + BAND); y++) {
                int co = (y / 2) * cw;
                float gy = (y + 0.5f) / CELL - 0.5f;
                int y0 = Math.max(0, Math.min(ghF - 1, (int) Math.floor(gy))), y1 = Math.min(ghF - 1, y0 + 1);
                float fy = Math.max(0, Math.min(1, gy - y0));
                for (int x = 0; x < w; x++) {
                    int ci = co + Math.min(cw - 1, x / 2);
                    float Yf = accY[y * w + x] * inv;
                    float U = su[ci] * inv - 128, V = sv[ci] * inv - 128;
                    float r = Yf + 1.402f * V, gg = Yf - 0.344136f * U - 0.714136f * V, b = Yf + 1.772f * U;
                    float lr = DEGAMMA[idx(r)], lgc = DEGAMMA[idx(gg)], lb = DEGAMMA[idx(b)];
                    float L = 0.2126f * lr + 0.7152f * lgc + 0.0722f * lb;
                    float pl = log2(L);
                    float gx = (x + 0.5f) / CELL - 0.5f;
                    int x0 = Math.max(0, Math.min(gwF - 1, (int) Math.floor(gx))), x1 = Math.min(gwF - 1, x0 + 1);
                    float fx = Math.max(0, Math.min(1, gx - x0));
                    int c00 = y0 * gwF + x0, c01 = y0 * gwF + x1, c10 = y1 * gwF + x0, c11 = y1 * gwF + x1;
                    float w00 = (1 - fx) * (1 - fy) * rw(pl - baseF[c00]), w01 = fx * (1 - fy) * rw(pl - baseF[c01]);
                    float w10 = (1 - fx) * fy * rw(pl - baseF[c10]), w11 = fx * fy * rw(pl - baseF[c11]);
                    // gandaan piksel sendiri (untuk piksel yang berbeza jauh dari semua sel berjiran)
                    int oi = (int) ((pl + 24) * 64 + 0.5f);
                    float og0 = own[oi < 0 ? 0 : (oi >= own.length ? own.length - 1 : oi)];
                    float sw = w00 + w01 + w10 + w11 + SELF_W;
                    float lgain = (w00 * lgF[c00] + w01 * lgF[c01] + w10 * lgF[c10] + w11 * lgF[c11] + SELF_W * og0) / sw;
                    float G = exp2(lgain);
                    if (G > mm[1]) mm[1] = G;
                    if (G < mm[0]) mm[0] = G;
                    float orr = lr * G, og = lgc * G, ob = lb * G;
                    // terlebih putih: skala bersama (warna kekal), bukan klip setiap saluran
                    float mx = Math.max(orr, Math.max(og, ob));
                    if (mx > 1) { orr /= mx; og /= mx; ob /= mx; }
                    line[x] = 0xff000000 | (ENGAMMA[q(orr)] << 16) | (ENGAMMA[q(og)] << 8) | ENGAMMA[q(ob)];
                }
                synchronized (out) { out.rows(y, 1, line); }
                    }
                }
            }, "hdrplus-" + t);
            ts[t].start();
        }
        for (Thread t : ts) {
            try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        float minG = 99, maxG = 0;
        for (float[] mm : mmAll) { minG = Math.min(minG, mm[0]); maxG = Math.max(maxG, mm[1]); }
        note += String.format(java.util.Locale.ROOT, " ev=%.2f gandaan %.2f..%.2f", ev, minG, maxG);
    }

    private static int idx(float v) {
        int i = (int) (v * GQ + 0.5f);
        return i < 0 ? 0 : (i > 255 * GQ ? 255 * GQ : i);
    }

    private static int q(float l) {
        int i = (int) (l * OUTQ + 0.5f);
        return i < 0 ? 0 : (i > OUTQ ? OUTQ : i);
    }

    private static float rw(float d) {
        int i = (int) (Math.abs(d) * WQ);
        return i >= RANGE_W.length ? 0 : RANGE_W[i];
    }

    private static float lum(float Yf, float U, float V) {
        float r = Yf + 1.402f * V, g = Yf - 0.344136f * U - 0.714136f * V, b = Yf + 1.772f * U;
        return 0.2126f * DEGAMMA[idx(r)] + 0.7152f * DEGAMMA[idx(g)] + 0.0722f * DEGAMMA[idx(b)];
    }

    private static float[] blurGrid(float[] a, int gw, int gh) {
        float[] o = new float[a.length];
        for (int y = 0; y < gh; y++) for (int x = 0; x < gw; x++) {
            float s = 0, c = 0;
            for (int yy = Math.max(0, y - 1); yy <= Math.min(gh - 1, y + 1); yy++)
                for (int xx = Math.max(0, x - 1); xx <= Math.min(gw - 1, x + 1); xx++) {
                    float k = (yy == y && xx == x) ? 2 : 1;
                    s += a[yy * gw + xx] * k; c += k;
                }
            o[y * gw + x] = s / c;
        }
        return o;
    }

    private short[] blur(short[] a) {
        short[] o = new short[a.length];
        for (int y = 0; y < ch; y++) {
            int y0 = Math.max(0, y - 1), y1 = Math.min(ch - 1, y + 1);
            for (int x = 0; x < cw; x++) {
                int x0 = Math.max(0, x - 1), x1 = Math.min(cw - 1, x + 1);
                int s = 0, c = 0;
                for (int yy = y0; yy <= y1; yy++) for (int xx = x0; xx <= x1; xx++) { s += a[yy * cw + xx]; c++; }
                o[y * cw + x] = (short) (s / c);
            }
        }
        return o;
    }

    /** ARGB (baris) -> Y penuh + U/V separuh (JFIF), untuk bingkai JPEG yang dinyahkod. */
    static void toYuv(int[] argb, int w, int y, byte[] Y, byte[] U, byte[] V, int[] uvAcc) {
        int cw = w / 2;
        for (int x = 0; x < w; x++) {
            int c = argb[x];
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            Y[y * w + x] = (byte) Math.min(255, (int) (0.299f * r + 0.587f * g + 0.114f * b + 0.5f));
            if (x / 2 < cw) {
                uvAcc[(x / 2) * 2] += (int) (-0.168736f * r - 0.331264f * g + 0.5f * b);
                uvAcc[(x / 2) * 2 + 1] += (int) (0.5f * r - 0.418688f * g - 0.081312f * b);
            }
        }
        if ((y & 1) == 1 && y / 2 < Y.length / w / 2) {
            int row = (y / 2) * cw;
            for (int x = 0; x < cw; x++) {
                U[row + x] = (byte) Math.max(0, Math.min(255, 128 + Math.round(uvAcc[x * 2] / 4f)));
                V[row + x] = (byte) Math.max(0, Math.min(255, 128 + Math.round(uvAcc[x * 2 + 1] / 4f)));
                uvAcc[x * 2] = 0; uvAcc[x * 2 + 1] = 0;
            }
        }
    }
}
