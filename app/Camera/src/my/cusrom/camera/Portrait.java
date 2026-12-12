package my.cusrom.camera;

/**
 * Potret (kabur latar) tanpa model: topeng subjek dari kotak muka HAL, diperhalus ikut tepi gambar
 * dengan guided filter, dan latar dikaburkan dengan purata berwajaran (warna subjek tidak meleleh
 * ke latar). Semua kerja berat pada resolusi rendah (sisi panjang ~LOW px); gabungan akhir pada
 * resolusi penuh secara baris demi baris dengan sampel bilinear.
 *
 * Java tulen (tiada android.*) supaya boleh diuji di luar peranti.
 */
final class Portrait {
    static final int LOW = 768;
    /** Jejari kabur (nisbah sisi panjang, satu laluan kotak) pada kekuatan 1; lalai 0.6 = 0.018. */
    static final float BLUR = 0.03f;
    static final float DEFAULT_STRENGTH = 0.6f;

    /** Hasil resolusi rendah: topeng subjek 0..1 dan latar kabur (ARGB). */
    static final class Low {
        final int w, h;
        final float[] mask;
        final int[] bg;
        Low(int w, int h, float[] mask, int[] bg) { this.w = w; this.h = h; this.mask = mask; this.bg = bg; }
    }

    private Portrait() { }

    /**
     * @param px    piksel resolusi rendah (ARGB), sw x sh
     * @param faces kotak muka dalam koordinat resolusi rendah {left, top, right, bottom}; kosong = elips tengah
     */
    static Low build(int[] px, int sw, int sh, float[][] faces, float strength) {
        int n = sw * sh;
        float[] lum = new float[n];
        for (int i = 0; i < n; i++) {
            int p = px[i];
            lum[i] = (0.299f * ((p >> 16) & 255) + 0.587f * ((p >> 8) & 255) + 0.114f * (p & 255)) / 255f;
        }
        // bentuk: pasti subjek (bentuk dikecilkan), anggaran, dan had luar (bentuk dibesarkan)
        float[] prior = new float[n], core = new float[n], outer = new float[n];
        for (int y = 0; y < sh; y++)
            for (int x = 0; x < sw; x++) {
                int i = y * sw + x;
                prior[i] = subject(x, y, sw, sh, faces, 1f);
                core[i] = subject(x, y, sw, sh, faces, 0.62f);
                outer[i] = subject(x, y, sw, sh, faces, 1.45f);
            }

        // model warna (histogram RGB 16^3): subjek dari teras, latar dari luar had
        final int Q = 16;
        float[] hf = new float[Q * Q * Q], hb = new float[Q * Q * Q];
        float nf = 0, nb = 0;
        int[] bin = new int[n];
        for (int i = 0; i < n; i++) {
            int p = px[i];
            int k = (((p >> 20) & 15) * Q + ((p >> 12) & 15)) * Q + ((p >> 4) & 15);
            bin[i] = k;
            if (core[i] >= 0.999f) { hf[k]++; nf++; }
            else if (outer[i] <= 0.001f) { hb[k]++; nb++; }
        }
        float[] m = new float[n];
        boolean colour = nf > 200 && nb > 200;
        if (colour) {
            smoothHist(hf, Q); smoothHist(hb, Q);
            nf = sum(hf); nb = sum(hb);
        }
        for (int i = 0; i < n; i++) {
            if (core[i] >= 0.999f) { m[i] = 1; continue; }
            if (outer[i] <= 0.001f) { m[i] = 0; continue; }
            float pc = 0.5f;
            if (colour) {
                float a = hf[bin[i]] / nf, b = hb[bin[i]] / nb;
                pc = (a + 1e-6f) / (a + b + 2e-6f);
            }
            // gabung bukti warna dengan bentuk badan (bentuk menang bila warna samar)
            float conf = Math.abs(pc - 0.5f) * 2;
            m[i] = clamp(pc * conf * 0.75f + prior[i] * (1 - conf * 0.75f)) * smooth(clamp(outer[i] * 3));
        }

        // guided filter: buang bintik & ikut tepi sebenar (rambut, bahu)
        int gr = Math.max(3, Math.round(Math.max(sw, sh) * 0.008f));
        m = guided(lum, m, sw, sh, gr, 1e-3f);
        for (int i = 0; i < n; i++) {
            float t = clamp((m[i] - 0.3f) / 0.4f);
            m[i] = core[i] >= 0.999f ? 1 : t * t * (3 - 2 * t);
        }
        // lembutkan sedikit supaya tepi tidak bergerigi bila dibesarkan
        boxF(m, sw, sh, 1);

        // latar kabur berwajaran (1 - topeng): subjek tidak menyumbang warna ke latar di sekelilingnya
        int br = Math.max(1, Math.round(Math.max(sw, sh) * BLUR * clamp(strength)));
        float[] r = new float[n], g = new float[n], b = new float[n], wt = new float[n];
        for (int i = 0; i < n; i++) {
            int p = px[i];
            float k = 1 - m[i];
            k = k * k;
            r[i] = ((p >> 16) & 255) * k; g[i] = ((p >> 8) & 255) * k; b[i] = (p & 255) * k; wt[i] = k;
        }
        for (int pass = 0; pass < 3; pass++) {   // 3 laluan kotak ~ gaussian
            boxF(r, sw, sh, br); boxF(g, sw, sh, br); boxF(b, sw, sh, br); boxF(wt, sw, sh, br);
        }
        // kawasan subjek: latar diambil dari kabur biasa (tidak kelihatan kerana topeng ~1)
        float[] r2 = null, g2 = null, b2 = null;
        int[] bg = new int[n];
        for (int i = 0; i < n; i++) {
            float k = wt[i];
            int R, G, B;
            if (k > 0.02f) {
                R = Math.round(r[i] / k); G = Math.round(g[i] / k); B = Math.round(b[i] / k);
            } else {
                if (r2 == null) {
                    r2 = new float[n]; g2 = new float[n]; b2 = new float[n];
                    for (int j = 0; j < n; j++) { int p = px[j]; r2[j] = (p >> 16) & 255; g2[j] = (p >> 8) & 255; b2[j] = p & 255; }
                    for (int pass = 0; pass < 3; pass++) { boxF(r2, sw, sh, br); boxF(g2, sw, sh, br); boxF(b2, sw, sh, br); }
                }
                R = Math.round(r2[i]); G = Math.round(g2[i]); B = Math.round(b2[i]);
            }
            bg[i] = 0xff000000 | (c8(R) << 16) | (c8(G) << 8) | c8(B);
        }
        return new Low(sw, sh, m, bg);
    }

    /** Gabung satu baris resolusi penuh (w x h) dengan topeng & latar rendah (bilinear). */
    static void compositeRow(int[] row, int y, int w, int h, Low lo) {
        float sy = Math.max(0, Math.min(lo.h - 1, (y + 0.5f) * lo.h / h - 0.5f));
        int y0 = (int) sy, y1 = Math.min(lo.h - 1, y0 + 1);
        float fy = sy - y0;
        float kx = lo.w / (float) w;
        for (int x = 0; x < w; x++) {
            float sx = Math.max(0, Math.min(lo.w - 1, (x + 0.5f) * kx - 0.5f));
            int x0 = (int) sx, x1 = Math.min(lo.w - 1, x0 + 1);
            float fx = sx - x0;
            int i00 = y0 * lo.w + x0, i01 = y0 * lo.w + x1, i10 = y1 * lo.w + x0, i11 = y1 * lo.w + x1;
            float mk = bil(lo.mask[i00], lo.mask[i01], lo.mask[i10], lo.mask[i11], fx, fy);
            if (mk >= 0.999f) continue;
            int p = row[x];
            float br = bil(ch(lo.bg[i00], 16), ch(lo.bg[i01], 16), ch(lo.bg[i10], 16), ch(lo.bg[i11], 16), fx, fy);
            float bgc = bil(ch(lo.bg[i00], 8), ch(lo.bg[i01], 8), ch(lo.bg[i10], 8), ch(lo.bg[i11], 8), fx, fy);
            float bb = bil(ch(lo.bg[i00], 0), ch(lo.bg[i01], 0), ch(lo.bg[i10], 0), ch(lo.bg[i11], 0), fx, fy);
            int R = Math.round(br + (((p >> 16) & 255) - br) * mk);
            int G = Math.round(bgc + (((p >> 8) & 255) - bgc) * mk);
            int B = Math.round(bb + ((p & 255) - bb) * mk);
            row[x] = 0xff000000 | (c8(R) << 16) | (c8(G) << 8) | c8(B);
        }
    }

    // ------------------------------------------------------------------ pratonton langsung

    /**
     * Topeng pratonton (mw x mh, baris 0 = atas) dari bentuk subject() sahaja (tiada model warna:
     * pratonton ialah anggaran foto akhir). faces dalam koordinat kandungan ternormal 0..1.
     * deviceOrient (0/90/180/270): badan mengikut arah graviti bila telefon dipegang mendatar.
     * ema dikemas kini (alpha) supaya kotak muka yang bergetar / hilang sebentar tidak berkelip.
     */
    static void previewMask(byte[] out, float[] ema, int mw, int mh, float[][] faces, int deviceOrient, float alpha) {
        double a = Math.toRadians(-deviceOrient);
        float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
        // vektor kanan & bawah pengguna dalam koordinat skrin (y ke bawah, putaran ikut jam)
        float rx = cs, ry = sn, dx = -sn, dy = cs;
        boolean side = (deviceOrient % 180) != 0;
        int uw = side ? mh : mw, uh = side ? mw : mh;
        float cx = mw / 2f, cy = mh / 2f;
        float[][] fu = new float[faces == null ? 0 : faces.length][];
        for (int i = 0; i < fu.length; i++) {
            float[] f = faces[i];
            float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
            for (int k = 0; k < 4; k++) {
                float px = ((k & 1) == 0 ? f[0] : f[2]) * mw - cx, py = ((k & 2) == 0 ? f[1] : f[3]) * mh - cy;
                float ux = px * rx + py * ry + uw / 2f, uy = px * dx + py * dy + uh / 2f;
                l = Math.min(l, ux); r = Math.max(r, ux); t = Math.min(t, uy); b = Math.max(b, uy);
            }
            fu[i] = new float[]{l, t, r, b};
        }
        for (int y = 0; y < mh; y++)
            for (int x = 0; x < mw; x++) {
                float px = x + 0.5f - cx, py = y + 0.5f - cy;
                float ux = px * rx + py * ry + uw / 2f, uy = px * dx + py * dy + uh / 2f;
                float m = subject(ux, uy, uw, uh, fu, 1f);
                int i = y * mw + x;
                float e = ema[i] + (m - ema[i]) * alpha;
                ema[i] = e;
                out[i] = (byte) Math.round(clamp(e) * 255);
            }
    }

    // ------------------------------------------------------------------ topeng kasar

    /**
     * Subjek kasar: kepala (elips sedikit ke atas untuk rambut) + leher + bahu/badan yang melebar
     * secara licin ke bawah. Semua peralihan licin (tiada garis mendatar). Tanpa muka: elips tengah.
     */
    static float subject(float x, float y, int w, int h, float[][] fs, float sc) {
        if (fs == null || fs.length == 0) {
            float dx = (x - w / 2f) / (w * 0.36f * sc), dy = (y - h * 0.52f) / (h * 0.42f * sc);
            return edge(1 - (float) Math.sqrt(dx * dx + dy * dy), 0.25f);
        }
        float best = 0;
        for (float[] f : fs) {
            float fw = f[2] - f[0], fh = f[3] - f[1];
            if (fw <= 1 || fh <= 1) continue;
            float cx = (f[0] + f[2]) / 2, cy = (f[1] + f[3]) / 2 - fh * 0.08f;
            // kepala + rambut
            float dx = (x - cx) / (fw * 0.78f * sc), dy = (y - cy) / (fh * 0.92f * sc);
            float head = edge(1 - (float) Math.sqrt(dx * dx + dy * dy), 0.30f);
            // leher -> bahu -> badan: separuh lebar ikut jarak di bawah dagu, mula licin
            float chin = f[3] - fh * 0.15f + fh * (1 - sc) * 0.5f;
            float d = (y - chin) / fh;
            float body = 0;
            if (d > -0.3f) {
                float half = sc * fw * (0.38f + 1.25f * smooth(clamp(d / 0.9f)) + 0.25f * clamp((d - 0.9f) / 2f));
                float across = edge((half - Math.abs(x - cx)) / half, 0.22f);
                body = across * smooth(clamp((d + 0.3f) / 0.45f));
            }
            best = Math.max(best, Math.max(head, body));
        }
        return best;
    }

    // ------------------------------------------------------------------ penapis

    /** Guided filter (He et al.) dengan panduan kelabu I bagi input p. */
    static float[] guided(float[] I, float[] p, int w, int h, int r, float eps) {
        int n = w * h;
        float[] mI = I.clone(), mP = p.clone(), ip = new float[n], ii = new float[n];
        for (int i = 0; i < n; i++) { ip[i] = I[i] * p[i]; ii[i] = I[i] * I[i]; }
        boxF(mI, w, h, r); boxF(mP, w, h, r); boxF(ip, w, h, r); boxF(ii, w, h, r);
        float[] a = new float[n], b = new float[n];
        for (int i = 0; i < n; i++) {
            float cov = ip[i] - mI[i] * mP[i], var = ii[i] - mI[i] * mI[i];
            a[i] = cov / (var + eps);
            b[i] = mP[i] - a[i] * mI[i];
        }
        boxF(a, w, h, r); boxF(b, w, h, r);
        float[] q = new float[n];
        for (int i = 0; i < n; i++) q[i] = clamp(a[i] * I[i] + b[i]);
        return q;
    }

    /** Purata kotak (2r+1)^2 di tempat, tetingkap gelongsor O(n), tepi diapit. */
    static void boxF(float[] v, int w, int h, int r) {
        if (r <= 0) return;
        float[] line = new float[Math.max(w, h)];
        float inv = 1f / (2 * r + 1);
        for (int y = 0; y < h; y++) {
            int o = y * w;
            float s = 0;
            for (int k = -r; k <= r; k++) s += v[o + Math.min(w - 1, Math.max(0, k))];
            for (int x = 0; x < w; x++) {
                line[x] = s * inv;
                s += v[o + Math.min(w - 1, x + r + 1)] - v[o + Math.max(0, x - r)];
            }
            System.arraycopy(line, 0, v, o, w);
        }
        for (int x = 0; x < w; x++) {
            float s = 0;
            for (int k = -r; k <= r; k++) s += v[Math.min(h - 1, Math.max(0, k)) * w + x];
            for (int y = 0; y < h; y++) {
                line[y] = s * inv;
                s += v[Math.min(h - 1, y + r + 1) * w + x] - v[Math.max(0, y - r) * w + x];
            }
            for (int y = 0; y < h; y++) v[y * w + x] = line[y];
        }
    }

    // ------------------------------------------------------------------ kecil

    /** Licinkan histogram 3D (kotak 3x3x3) supaya warna jarang tidak jadi 0/1 mutlak. */
    private static void smoothHist(float[] hh, int q) {
        float[] t = new float[hh.length];
        for (int axis = 0; axis < 3; axis++) {
            int st = axis == 0 ? q * q : axis == 1 ? q : 1;
            for (int i = 0; i < hh.length; i++) {
                int c = (i / st) % q;
                float v = hh[i];
                if (c > 0) v += hh[i - st] * 0.5f;
                if (c < q - 1) v += hh[i + st] * 0.5f;
                t[i] = v;
            }
            System.arraycopy(t, 0, hh, 0, hh.length);
        }
    }

    private static float sum(float[] a) { float s = 0; for (float v : a) s += v; return s; }

    private static float bil(float a, float b, float c, float d, float fx, float fy) {
        float top = a + (b - a) * fx, bot = c + (d - c) * fx;
        return top + (bot - top) * fy;
    }

    private static float ch(int p, int s) { return (p >> s) & 255; }

    private static int c8(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

    static float clamp(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    private static float smooth(float t) { return t * t * (3 - 2 * t); }

    /** v > 0 di dalam; peralihan licin selebar soft (unit nisbah). */
    private static float edge(float v, float soft) {
        if (soft <= 0) return v > 0 ? 1 : 0;
        return smooth(clamp(v / soft));
    }
}
