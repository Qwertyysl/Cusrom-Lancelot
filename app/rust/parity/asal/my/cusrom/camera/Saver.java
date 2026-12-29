/* Kod Java asal, tidak lagi dalam ROM: rujukan bagi app/rust/parity sahaja. */
package my.cusrom.camera;

import android.graphics.Bitmap;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

final class Saver {
    static final class Job { Looks.Look look; byte[] lut; float mix, grain, hal; }
    private final ExecutorService pool = null;

    private static void boxBlur(int[] px, int w, int h, int r) {
        int[] tmp = new int[px.length];
        for (int pass = 0; pass < 3; pass++) {
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int rs = 0, gs = 0, bs = 0, n = 0;
                for (int k = -r; k <= r; k++) {
                    int xx = Math.min(w - 1, Math.max(0, x + k)); int p = px[y * w + xx];
                    rs += (p >> 16) & 255; gs += (p >> 8) & 255; bs += p & 255; n++;
                }
                tmp[y * w + x] = 0xff000000 | (rs / n << 16) | (gs / n << 8) | bs / n;
            }
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int rs = 0, gs = 0, bs = 0, n = 0;
                for (int k = -r; k <= r; k++) {
                    int yy = Math.min(h - 1, Math.max(0, y + k)); int p = tmp[yy * w + x];
                    rs += (p >> 16) & 255; gs += (p >> 8) & 255; bs += p & 255; n++;
                }
                px[y * w + x] = 0xff000000 | (rs / n << 16) | (gs / n << 8) | bs / n;
            }
        }
    }

    // ------------------------------------------------------------------ gaya (sama dengan shader)

    private void grade(Bitmap b, Job j) throws Exception {
        boolean anyLook = j.lut != null && j.mix > 0.001f && j.look != null && !"none".equals(j.look.id);
        if (!anyLook && j.grain <= 0 && j.hal <= 0) return;
        final int w = b.getWidth(), h = b.getHeight();
        // halasi: topeng highlight kabur pada 1/8 resolusi
        final int sw = Math.max(1, w / 8), sh = Math.max(1, h / 8);
        final float[] halo;
        if (j.hal > 0) {
            Bitmap small = Bitmap.createScaledBitmap(b, sw, sh, true);
            int[] px = new int[sw * sh];
            small.getPixels(px, 0, sw, 0, 0, sw, sh);
            small.recycle();
            for (int i = 0; i < px.length; i++) {
                int p = px[i];
                int m = Math.max((p >> 16) & 255, Math.max((p >> 8) & 255, p & 255));
                float t = Math.max(0, Math.min(1, (m / 255f - 0.78f) / 0.22f));
                int v = Math.round(t * t * (3 - 2 * t) * 255);
                px[i] = 0xff000000 | (v << 16) | (v << 8) | v;
            }
            boxBlur(px, sw, sh, 3);
            halo = new float[sw * sh];
            for (int i = 0; i < px.length; i++) halo[i] = (px[i] & 255) / 255f;
        } else halo = null;
        final byte[] lut = anyLook ? j.lut : null;
        final float mix = j.mix, grain = j.grain, hal = j.hal;
        List<Future<?>> fut = new ArrayList<>();
        int bands = 8;
        for (int band = 0; band < bands; band++) {
            final int y0 = h * band / bands, y1 = h * (band + 1) / bands;
            fut.add(pool.submit(() -> {
                int[] a = new int[w];
                for (int y = y0; y < y1; y++) {
                    b.getPixels(a, 0, w, 0, y, w, 1);
                    float hy = Math.min(sh - 1.001f, y / 8f);
                    int hy0 = (int) hy; float fy = hy - hy0;
                    for (int x = 0; x < w; x++) {
                        int p = a[x];
                        if (halo != null) {
                            float hx = Math.min(sw - 1.001f, x / 8f);
                            int hx0 = (int) hx; float fx = hx - hx0;
                            int i0 = hy0 * sw + hx0;
                            float v = (halo[i0] * (1 - fx) + halo[i0 + 1] * fx) * (1 - fy)
                                    + (halo[i0 + sw] * (1 - fx) + halo[i0 + sw + 1] * fx) * fy;
                            float k = v * hal * 0.45f * 255;
                            int r = Math.min(255, ((p >> 16) & 255) + Math.round(k));
                            int g = Math.min(255, ((p >> 8) & 255) + Math.round(k * 0.28f));
                            int bb = Math.min(255, (p & 255) + Math.round(k * 0.12f));
                            p = 0xff000000 | (r << 16) | (g << 8) | bb;
                        }
                        if (lut != null) p = Looks.sample(lut, p, mix);
                        if (grain > 0) {
                            int hsh = ((x >> 1) * 73856093) ^ ((y >> 1) * 19349663);
                            hsh ^= hsh >>> 13; hsh *= 0x5bd1e995; hsh ^= hsh >>> 15;
                            float n = ((hsh & 1023) / 1023f) - 0.5f;
                            int r = (p >> 16) & 255, g = (p >> 8) & 255, bb = p & 255;
                            float l = (0.299f * r + 0.587f * g + 0.114f * bb) / 255f;
                            int d = Math.round(n * grain * 0.16f * 255 * (1 - Math.abs(l - 0.5f) * 1.2f));
                            r = Math.max(0, Math.min(255, r + d)); g = Math.max(0, Math.min(255, g + d)); bb = Math.max(0, Math.min(255, bb + d));
                            p = 0xff000000 | (r << 16) | (g << 8) | bb;
                        }
                        a[x] = p;
                    }
                    b.setPixels(a, 0, w, 0, y, w, 1);
                }
            }));
        }
        for (Future<?> f : fut) f.get();
    }
}
