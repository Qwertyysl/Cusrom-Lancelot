/* Kod Java asal, tidak lagi dalam ROM: rujukan bagi app/rust/parity sahaja. */
package my.cusrom.camera;

import android.graphics.Bitmap;
import android.media.Image;
import android.util.Log;
import java.nio.ByteBuffer;

/**
 * Mod malam: purata beberapa bingkai YUV resolusi penuh. Setiap bingkai dijajarkan ke bingkai
 * pertama (anjakan global, kasar 1/8 kemudian halus), dan piksel yang berbeza terlalu jauh dari
 * rujukan (subjek bergerak) diganti nilai rujukan supaya tiada bayang berganda.
 * Dikira oleh Rust (Rs, app/rust/core/src/night.rs); kod Java di sini ialah sandaran.
 */
final class Night {
    private static final String TAG = "CusRomCam";
    private final int w, h, cw, ch;
    private final short[] accY, accU, accV;
    private final byte[] refY, refU, refV;
    private byte[] refSmall;
    private int n;
    private final byte[] row, rowU, rowV;
    private final Rs.Handle nat;

    Night(int w, int h) {
        this.w = w; this.h = h; cw = w / 2; ch = h / 2;
        nat = Rs.OK ? new Rs.Handle(Rs.nightNew(w, h), Rs::nightFree) : null;
        if (nat != null) {
            accY = accU = accV = null;
            refY = refU = refV = null;
            row = rowU = rowV = null;
            return;
        }
        accY = new short[w * h]; refY = new byte[w * h];
        accU = new short[cw * ch]; accV = new short[cw * ch];
        refU = new byte[cw * ch]; refV = new byte[cw * ch];
        row = new byte[w]; rowU = new byte[cw]; rowV = new byte[cw];
    }

    static long bytesNeeded(int w, int h) { return (long) w * h * 2 + (long) w * h + (long) w * h; }

    private static void readRow(Image.Plane p, int y, byte[] out, int len) {
        ByteBuffer b = p.getBuffer();
        int ps = p.getPixelStride(), rs = p.getRowStride();
        if (ps == 1) {
            b.position(y * rs);
            b.get(out, 0, len);
        } else {
            int base = y * rs;
            for (int x = 0; x < len; x++) out[x] = b.get(base + x * ps);
        }
    }

    private byte[] small(Image.Plane yp) {
        int sw = w / 8, sh = h / 8;
        byte[] s = new byte[sw * sh];
        ByteBuffer b = yp.getBuffer();
        int rs = yp.getRowStride();
        for (int y = 0; y < sh; y++) for (int x = 0; x < sw; x++) s[y * sw + x] = b.get((y * 8 + 4) * rs + x * 8 + 4);
        return s;
    }

    void add(Image img) {
        Image.Plane[] p = img.getPlanes();
        if (nat != null) {
            Rs.check(Rs.nightAdd(nat.h, p[0].getBuffer(), p[0].getRowStride(), p[0].getPixelStride(),
                    p[1].getBuffer(), p[1].getRowStride(), p[1].getPixelStride(),
                    p[2].getBuffer(), p[2].getRowStride(), p[2].getPixelStride()));
            return;
        }
        if (n == 0) {
            refSmall = small(p[0]);
            for (int y = 0; y < h; y++) {
                readRow(p[0], y, row, w);
                System.arraycopy(row, 0, refY, y * w, w);
                for (int x = 0; x < w; x++) accY[y * w + x] = (short) (row[x] & 255);
            }
            for (int y = 0; y < ch; y++) {
                readRow(p[1], y, rowU, cw); readRow(p[2], y, rowV, cw);
                System.arraycopy(rowU, 0, refU, y * cw, cw); System.arraycopy(rowV, 0, refV, y * cw, cw);
                for (int x = 0; x < cw; x++) { accU[y * cw + x] = (short) (rowU[x] & 255); accV[y * cw + x] = (short) (rowV[x] & 255); }
            }
            n = 1;
            return;
        }
        int[] d = align(p[0]);
        int dx = d[0], dy = d[1];
        int rej = 0;
        for (int y = 0; y < h; y++) {
            int sy = Math.min(h - 1, Math.max(0, y + dy));
            readRow(p[0], sy, row, w);
            int o = y * w;
            for (int x = 0; x < w; x++) {
                int sx = x + dx;
                int r = refY[o + x] & 255;
                int v = (sx < 0 || sx >= w) ? r : row[sx] & 255;
                if (Math.abs(v - r) > 28) { v = r; rej++; }
                accY[o + x] += v;
            }
        }
        int cdx = dx / 2, cdy = dy / 2;
        for (int y = 0; y < ch; y++) {
            int sy = Math.min(ch - 1, Math.max(0, y + cdy));
            readRow(p[1], sy, rowU, cw); readRow(p[2], sy, rowV, cw);
            int o = y * cw;
            for (int x = 0; x < cw; x++) {
                int sx = x + cdx;
                int ru = refU[o + x] & 255, rv = refV[o + x] & 255;
                int u = (sx < 0 || sx >= cw) ? ru : rowU[sx] & 255;
                int v = (sx < 0 || sx >= cw) ? rv : rowV[sx] & 255;
                if (Math.abs(u - ru) > 20 || Math.abs(v - rv) > 20) { u = ru; v = rv; }
                accU[o + x] += u; accV[o + x] += v;
            }
        }
        n++;
        Log.i(TAG, "malam: bingkai " + n + " anjakan=" + dx + "," + dy + " tolak=" + (rej * 100L / ((long) w * h)) + "%");
    }

    /** Anjakan (dx, dy) piksel penuh yang menjajarkan bingkai ini ke rujukan. */
    private int[] align(Image.Plane yp) {
        int sw = w / 8, sh = h / 8;
        byte[] s = small(yp);
        int best = Integer.MAX_VALUE, bx = 0, by = 0;
        for (int oy = -4; oy <= 4; oy++) for (int ox = -4; ox <= 4; ox++) {
            long sad = 0;
            for (int y = 8; y < sh - 8; y += 2) for (int x = 8; x < sw - 8; x += 2)
                sad += Math.abs((refSmall[y * sw + x] & 255) - (s[(y + oy) * sw + x + ox] & 255));
            if (sad < best) { best = (int) Math.min(sad, Integer.MAX_VALUE); bx = ox * 8; by = oy * 8; }
        }
        // halus: +-7 px di sekitar anjakan kasar, sampel setiap 16 px
        ByteBuffer b = yp.getBuffer();
        int rs = yp.getRowStride();
        long fb = Long.MAX_VALUE; int fx = bx, fy = by;
        for (int oy = by - 7; oy <= by + 7; oy++) for (int ox = bx - 7; ox <= bx + 7; ox++) {
            long sad = 0;
            for (int y = 64; y < h - 64; y += 16) {
                int yy = y + oy;
                for (int x = 64; x < w - 64; x += 16)
                    sad += Math.abs((refY[y * w + x] & 255) - (b.get(yy * rs + x + ox) & 255));
            }
            if (sad < fb) { fb = sad; fx = ox; fy = oy; }
        }
        return new int[]{fx, fy};
    }

    /**
     * Hasil ARGB, gaya "Night Sight": bingkai yang dipuratakan kurang hingar, jadi boleh dicerahkan
     * dengan kuat tanpa nampak seperti siang. Langkah:
     * 1. ketepatan penuh: jumlah Y (bukan purata integer) supaya bayang tidak berjalur;
     * 2. titik hitam dari persentil 0.5% (hitam kekal hitam, kabus hingar dibuang);
     * 3. gandaan auto ke kecerahan purata sasaran ~0.30-0.36 (masih kelihatan malam), had 6x;
     * 4. lengkung filmik: bahagian terang digulung lembut (lampu jalan tidak terbakar);
     * 5. warna ikut gandaan setempat (tepu terkawal) dan kroma dilicinkan 3x3 (hingar warna).
     * lift (0..1) = betapa gelap adegan: menentukan sasaran kecerahan.
     */
    Bitmap finish(float lift) {
        if (nat != null) {
            try (Rs.Handle k = nat) {
                Rs.check(Rs.nightFinish(k.h, lift));
                Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                int[] px = new int[w * 128];
                for (int y = 0; y < h; y += 128) {
                    int rows = Math.min(128, h - y);
                    Rs.check(Rs.nightRender(k.h, y, px, rows * w));
                    out.setPixels(px, 0, w, 0, y, w, rows);
                }
                Log.i(TAG, "malam (rust):" + Rs.nightNote(k.h));
                return out;
            }
        }
        int max = 255 * n;
        // histogram Y (jumlah) untuk titik hitam & purata
        int[] hist = new int[256];
        long sum = 0;
        int total = w * h;
        for (int i = 0; i < total; i += 7) {
            int v = accY[i] * 255 / max;
            hist[v]++;
            sum += v;
        }
        int samples = (total + 6) / 7;
        int black = 0;
        for (int acc = 0, i = 0; i < 256; i++) { acc += hist[i]; if (acc > samples / 200) { black = i; break; } }
        black = Math.min(black, 24);
        double mean = Math.max(1, (double) sum / samples - black) / (255.0 - black);
        double target = 0.30 + 0.06 * lift;
        // gandaan dicari supaya kecerahan purata SELEPAS lengkung filmik mencapai sasaran (had 6x)
        double lo = 1, hi = 6;
        for (int it = 0; it < 30; it++) {
            double g = (lo + hi) / 2, x = mean * g, W = g;
            if (x * (1 + x / (W * W)) / (1 + x) < target) lo = g; else hi = g;
        }
        double gain = lo;
        // LUT atas jumlah Y: ketepatan 8 + log2(n) bit
        int[] tone = new int[max + 1];
        float[] ratio = new float[max + 1];
        double bl = black / 255.0, white = 1.0;
        for (int i = 0; i <= max; i++) {
            double v = Math.max(0, (double) i / max - bl) / (1 - bl);
            double x = v * gain;
            // filmik (Reinhard dengan titik putih): y = x(1 + x/W^2)/(1 + x)
            double W = gain * white;
            double y = x * (1 + x / (W * W)) / (1 + x);
            // kontras S ringan di tengah supaya tidak pudar
            y = y + 0.10 * y * (1 - y) * (2 * y - 1);
            y = Math.max(0, Math.min(1, y));
            tone[i] = (int) Math.round(y * 255);
            double in = (double) i / max;
            ratio[i] = (float) Math.min(1.6, in <= 0.004 ? 1 : y / in);
        }
        Log.i(TAG, "malam: bingkai=" + n + " hitam=" + black + " purata=" + String.format(java.util.Locale.ROOT, "%.3f", mean)
                + " gandaan=" + String.format(java.util.Locale.ROOT, "%.2f", gain));
        // kroma dilicinkan 3x3 (purata bingkai sudah membuang hingar luma; hingar warna masih kasar)
        short[] su = blur(accU), sv = blur(accV);
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        int[] line = new int[w];
        for (int y = 0; y < h; y++) {
            int o = y * w, co = (y / 2) * cw;
            for (int x = 0; x < w; x++) {
                int s = Math.min(max, accY[o + x]);
                int Y = tone[s];
                int ci = co + Math.min(cw - 1, x / 2);
                // tepu ikut gandaan setempat, dikurangkan sedikit dalam bayang (hingar)
                float k = ratio[s] * (Y < 40 ? 0.75f : 0.95f);
                int U = (int) ((su[ci] / (float) n - 128) * k), V = (int) ((sv[ci] / (float) n - 128) * k);
                int r = Y + (int) (1.402f * V), g = Y - (int) (0.344f * U + 0.714f * V), bb = Y + (int) (1.772f * U);
                line[x] = 0xff000000 | (clamp(r) << 16) | (clamp(g) << 8) | clamp(bb);
            }
            out.setPixels(line, 0, w, 0, y, w, 1);
        }
        return out;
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

    private static int clamp(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
}
