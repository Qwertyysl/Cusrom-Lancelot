package my.cusrom.camera;

import android.graphics.Bitmap;
import android.media.Image;
import android.util.Log;
import java.nio.ByteBuffer;

/**
 * Mod malam: purata beberapa bingkai YUV resolusi penuh. Setiap bingkai dijajarkan ke bingkai
 * pertama (anjakan global, kasar 1/8 kemudian halus), dan piksel yang berbeza terlalu jauh dari
 * rujukan (subjek bergerak) diganti nilai rujukan supaya tiada bayang berganda.
 */
final class Night {
    private static final String TAG = "CusRomCam";
    private final int w, h, cw, ch;
    private final short[] accY, accU, accV;
    private final byte[] refY, refU, refV;
    private byte[] refSmall;
    private int n;
    private final byte[] row, rowU, rowV;

    Night(int w, int h) {
        this.w = w; this.h = h; cw = w / 2; ch = h / 2;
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

    /** Hasil ARGB. lift = angkat bayang (0..1) untuk pemandangan gelap. */
    Bitmap finish(float lift) {
        int[] tone = new int[256];
        for (int i = 0; i < 256; i++) {
            double v = i / 255.0;
            v = Math.pow(v, 1 - 0.25 * lift);
            tone[i] = (int) Math.round(v * 255);
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        int[] line = new int[w];
        for (int y = 0; y < h; y++) {
            int o = y * w, co = (y / 2) * cw;
            for (int x = 0; x < w; x++) {
                int Y = tone[Math.min(255, accY[o + x] / n)];
                int ci = co + Math.min(cw - 1, x / 2);
                int U = accU[ci] / n - 128, V = accV[ci] / n - 128;
                int r = Y + (int) (1.402f * V), g = Y - (int) (0.344f * U + 0.714f * V), bb = Y + (int) (1.772f * U);
                line[x] = 0xff000000 | (clamp(r) << 16) | (clamp(g) << 8) | clamp(bb);
            }
            out.setPixels(line, 0, w, 0, y, w, 1);
        }
        return out;
    }

    private static int clamp(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
}
