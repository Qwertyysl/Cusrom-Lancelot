package my.cusrom.camera;

/**
 * Potret (kabur latar) tanpa model: subjek dikesan dari gambar itu sendiri (ketajaman, warna
 * berbanding tepi, muka / titik tekan; lihat detect()), diperhalus ikut tepi dengan guided filter,
 * dan latar dikaburkan dengan purata berwajaran (warna subjek tidak meleleh ke latar). Semua kerja berat pada resolusi rendah (sisi panjang ~LOW px); gabungan akhir pada
 * resolusi penuh secara baris demi baris dengan sampel bilinear.
 *
 * Java tulen (tiada android.*) supaya boleh diuji di luar peranti.
 */
final class Portrait {
    static final int LOW = 768;
    /** Sisi panjang untuk pengesanan subjek (sama dengan bingkai pratonton GlRender.TAP_LONG). */
    static final int DET = 112;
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
        return build(px, sw, sh, faces, strength, 0.5f, 0.55f);
    }

    /** @param ax,ay titik subjek (0..1) dari pratonton, dipakai bila tiada muka. */
    static Low build(int[] px, int sw, int sh, float[][] faces, float strength, float ax, float ay) {
        int n = sw * sh;
        float[] lum = new float[n];
        for (int i = 0; i < n; i++) {
            int p = px[i];
            lum[i] = (0.299f * ((p >> 16) & 255) + 0.587f * ((p >> 8) & 255) + 0.114f * (p & 255)) / 255f;
        }
        // pengesanan pada resolusi pratonton (sama seperti yang dilihat pengguna), kemudian topeng
        // dibesarkan dan tepinya diperhalus pada resolusi ini dengan guided filter
        boolean hasFace = faces != null && faces.length > 0;
        int dw = sw >= sh ? DET : Math.max(8, Math.round(DET * (float) sw / sh));
        int dh = sw >= sh ? Math.max(8, Math.round(DET * (float) sh / sw)) : DET;
        int[] dp = downscale(px, sw, sh, dw, dh);
        float kx = dw / (float) sw, ky = dh / (float) sh;
        float[][] df = new float[hasFace ? faces.length : 0][];
        for (int i = 0; i < df.length; i++)
            df[i] = new float[]{faces[i][0] * kx, faces[i][1] * ky, faces[i][2] * kx, faces[i][3] * ky};
        float[] prior = new float[dw * dh];
        if (hasFace)
            for (int y = 0; y < dh; y++)
                for (int x = 0; x < dw; x++) prior[y * dw + x] = subject(x, y, dw, dh, df, 1f);
        float[] dm = detect(dp, dw, dh, prior, hasFace, ax, ay);
        float[] m = upscale(dm, dw, dh, sw, sh);
        m = guided(lum, m, sw, sh, Math.max(3, Math.round(Math.max(sw, sh) * 0.008f)), 1e-3f);
        for (int i = 0; i < n; i++) {
            float t = clamp((m[i] - 0.3f) / 0.4f);
            m[i] = t * t * (3 - 2 * t);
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
     * Bentuk badan kasar dari muka (mw x mh, baris 0 = atas, koordinat kandungan ternormal 0..1).
     * deviceOrient (0/90/180/270): badan mengikut arah graviti bila telefon dipegang mendatar.
     */
    static float[] priorMap(int mw, int mh, float[][] faces, int deviceOrient) {
        float[] out = new float[mw * mh];
        if (faces == null || faces.length == 0) return out;
        double a = Math.toRadians(-deviceOrient);
        float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
        // vektor kanan & bawah pengguna dalam koordinat skrin (y ke bawah, putaran ikut jam)
        float rx = cs, ry = sn, dx = -sn, dy = cs;
        boolean side = (deviceOrient % 180) != 0;
        int uw = side ? mh : mw, uh = side ? mw : mh;
        float cx = mw / 2f, cy = mh / 2f;
        float[][] fu = new float[faces.length][];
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
                out[y * mw + x] = subject(ux, uy, uw, uh, fu, 1f);
            }
        return out;
    }

    // ------------------------------------------------------------------ pengesanan subjek

    /**
     * Topeng subjek dari gambar itu sendiri (bukan bentuk tetap). Petunjuk:
     *  - ketajaman setempat: subjek yang difokus lebih tajam dari latar;
     *  - warna jarang di tepi gambar (tepi atas/kiri/kanan dianggap latar);
     *  - lokasi: bentuk badan dari muka, atau sekitar titik tekan / tengah.
     * Kawasan bersambung pada titik subjek sahaja disimpan (lubang di dalamnya diisi), kemudian
     * diperhalus dengan model warna subjek/latar dan guided filter ikut tepi sebenar.
     *
     * @param prior   bentuk badan dari muka (0..1) atau semua 0 bila tiada muka
     * @param ax,ay   titik subjek (0..1) bila tiada muka
     */
    static float[] detect(int[] px, int w, int h, float[] prior, boolean hasFace, float ax, float ay) {
        int n = w * h, mx = Math.max(w, h);
        final int Q = 12, QQ = Q * Q * Q;
        float[] lum = new float[n];
        int[] bin = new int[n];
        for (int i = 0; i < n; i++) {
            int p = px[i], r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
            lum[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f;
            bin[i] = ((r * Q >> 8) * Q + (g * Q >> 8)) * Q + (b * Q >> 8);
        }
        // 1. ketajaman (Laplacian setempat), dinormal pada persentil 90
        float[] shp = new float[n];
        for (int y = 1; y < h - 1; y++)
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                shp[i] = Math.abs(4 * lum[i] - lum[i - 1] - lum[i + 1] - lum[i - w] - lum[i + w]);
            }
        boxF(shp, w, h, Math.max(1, Math.round(mx * 0.015f)));
        float p90 = percentile(shp, 0.9f);
        for (int i = 0; i < n; i++) shp[i] = clamp(shp[i] / (p90 + 1e-4f));
        // 2. warna tepi (latar): atas/kiri/kanan penuh, bawah 1/3 (subjek selalunya sampai ke bawah)
        int bw = Math.max(2, Math.round(Math.min(w, h) * 0.07f));
        float[] hb = new float[QQ];
        float nb = 0;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                boolean top = y < bw, sides = x < bw || x >= w - bw, bot = y >= h - bw;
                if (!top && !sides && !bot) continue;
                int i = y * w + x;
                if (prior[i] > 0.5f) continue;
                float wt = (top || sides) ? 1f : 0.33f;
                hb[bin[i]] += wt; nb += wt;
            }
        smoothHist(hb, Q);
        float hbs = sum(hb), uni = hbs / QQ;
        // 3. lokasi
        float[] loc = new float[n];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (hasFace) loc[i] = 0.25f + 0.75f * prior[i];
                else {
                    float dx = ((x + 0.5f) / w - ax) / 0.30f, dy = ((y + 0.5f) / h - ay) / 0.36f;
                    loc[i] = (float) Math.exp(-0.5 * (dx * dx + dy * dy));
                }
            }
        // ketajaman hanya bermakna bila subjek lebih tajam dari latar (latar kabur / jauh); jika tepi
        // gambar sama tajam (dinding bercorak, semua dalam fokus), beratnya dikurangkan
        double sIn = 0, wIn = 0, sOut = 0, wOut = 0;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (y < bw || x < bw || x >= w - bw) { sOut += shp[i]; wOut++; }
                sIn += shp[i] * loc[i]; wIn += loc[i];
            }
        float mIn = (float) (sIn / Math.max(1e-6, wIn)), mOut = (float) (sOut / Math.max(1e-6, wOut));
        float ws = 0.65f * clamp((mIn - mOut) / (mIn + 1e-3f) * 2.5f);
        // skor gabungan
        float[] sc = new float[n];
        float smax = 1e-6f;
        for (int i = 0; i < n; i++) {
            float d = nb > 20 ? 1f / (1f + 0.6f * hb[bin[i]] / (uni + 1e-6f)) : 0.5f;
            float v = loc[i] * ((1 - ws) * d + ws * shp[i]);
            sc[i] = v;
            smax = Math.max(smax, v);
        }
        for (int i = 0; i < n; i++) sc[i] /= smax;
        // 4. ambang Otsu + kawasan bersambung pada titik subjek
        float t = Math.max(0.15f, Math.min(0.75f, otsu(sc)));
        int seed = 0;
        float best = -1;
        for (int i = 0; i < n; i++) {
            float v = sc[i] * (hasFace ? prior[i] + 0.01f : loc[i]);
            if (v > best) { best = v; seed = i; }
        }
        boolean[] in = new boolean[n];
        for (int i = 0; i < n; i++) in[i] = sc[i] > t;
        boolean[] comp = flood(in, w, h, new int[]{seed}, true);
        int area = 0;
        for (boolean c : comp) if (c) area++;
        if (area < n / 200) comp = in;
        // isi lubang: bukan-komponen yang tidak sampai ke tepi atas/kiri/kanan (subjek selalunya
        // menyentuh tepi bawah, jadi bahagian rata seperti baju tidak "bocor" dari bawah)
        boolean[] outside = new boolean[n];
        for (int i = 0; i < n; i++) outside[i] = !comp[i];
        int[] edges = new int[w + 2 * h];
        int ne = 0;
        for (int x = 0; x < w; x++) edges[ne++] = x;
        for (int y = 0; y < h; y++) { edges[ne++] = y * w; edges[ne++] = y * w + w - 1; }
        boolean[] bgReach = flood(outside, w, h, edges, false);
        float[] m0 = new float[n], cf = new float[n];
        for (int i = 0; i < n; i++) {
            boolean c = comp[i] || !bgReach[i];
            cf[i] = c ? 1 : 0;
            m0[i] = c ? Math.max(smooth(clamp((sc[i] - t + 0.1f) / 0.2f)), comp[i] ? 0.6f : 1f) : 0;
        }
        // 5. penghalusan berulang (gaya GrabCut): model warna subjek/latar dari topeng semasa,
        //    digabung (Bayes) dengan kebarangkalian ruang (topeng dilicinkan), kemudian hanya kawasan
        //    bersambung pada titik subjek disimpan. Topeng boleh membesar / mengecut ikut subjek sebenar.
        float[] m1 = m0;
        int sr = Math.max(2, Math.round(mx * 0.06f));
        for (int it = 0; it < 3; it++) {
            float[] hf = new float[QQ], hg = new float[QQ];
            float nf = 0, ng = 0;
            for (int i = 0; i < n; i++) {
                float v = m1[i];
                if (v > 0.6f) { hf[bin[i]] += v; nf += v; }
                else if (v < 0.25f) { hg[bin[i]] += 1 - v; ng += 1 - v; }
            }
            if (nf < 20 || ng < 20) break;
            smoothHist(hf, Q); smoothHist(hg, Q);
            nf = sum(hf); ng = sum(hg);
            float[] sp = m1.clone();
            boxF(sp, w, h, sr);
            float[] nx = new float[n];
            for (int i = 0; i < n; i++) {
                float fa = hf[bin[i]] / nf, fb = hg[bin[i]] / ng;
                float pc = (fa + 1e-7f) / (fa + fb + 2e-7f);
                float ps = 0.03f + 0.94f * sp[i];
                float pf = pc * ps, pb = (1 - pc) * (1 - ps);
                nx[i] = pf / (pf + pb + 1e-9f);
            }
            // kawasan bersambung pada benih
            boolean[] ok = new boolean[n];
            for (int i = 0; i < n; i++) ok[i] = nx[i] > 0.5f;
            boolean[] cc = flood(ok, w, h, new int[]{seed}, true);
            int ca = 0;
            for (boolean c : cc) if (c) ca++;
            if (ca < n / 300) break;
            for (int i = 0; i < n; i++) if (!cc[i]) nx[i] = Math.min(nx[i], 0.3f) * 0.5f;
            m1 = nx;
        }
        // 6. ikut tepi sebenar
        m1 = guided(lum, m1, w, h, Math.max(2, Math.round(mx * 0.012f)), 1e-3f);
        int on = 0;
        double faceIn = 0, faceN = 0;
        for (int i = 0; i < n; i++) {
            float q = clamp((m1[i] - 0.3f) / 0.4f);
            m1[i] = q * q * (3 - 2 * q);
            if (m1[i] > 0.5f) on++;
            if (hasFace && prior[i] > 0.99f) { faceIn += m1[i]; faceN++; }
        }
        // jaring keselamatan: tiada subjek / hampir seluruh bingkai / muka tidak dalam topeng
        // -> bentuk badan dari muka (atau elips di titik subjek) supaya hasil tidak rosak teruk
        boolean bad = on < n / 100 || on > n * 0.92f || (hasFace && faceN > 0 && faceIn / faceN < 0.6);
        if (bad) {
            for (int i = 0; i < n; i++) {
                float fb;
                if (hasFace) fb = prior[i];
                else {
                    int x = i % w, y = i / w;
                    float dx = ((x + 0.5f) / w - ax) / 0.30f, dy = ((y + 0.5f) / h - ay) / 0.40f;
                    fb = edge(1 - (float) Math.sqrt(dx * dx + dy * dy), 0.25f);
                }
                m1[i] = hasFace ? Math.max(m1[i] * prior[i], fb * 0.999f) : fb;
            }
        }
        return m1;
    }

    /**
     * Pratonton: topeng (ruang kandungan, baris 0 = atas) dari bingkai kecil. Bingkai diputar ke
     * orientasi pengguna dahulu (telefon melintang: "bawah" ialah arah graviti), dikesan, kemudian
     * diputar balik. tx,ty = titik tekan dalam ruang kandungan (-1 = tiada); tekan mengatasi muka.
     */
    static float[] live(int[] px, int w, int h, float[][] faces, int orient, float tx, float ty) {
        int o = ((orient % 360) + 360) % 360;
        boolean side = o == 90 || o == 270;
        int uw = side ? h : w, uh = side ? w : h;
        int[] up = new int[w * h];
        float[] prior = priorMap(w, h, faces, o), upPrior = new float[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int u = upIndex(x, y, w, h, o);
                up[u] = px[y * w + x];
                upPrior[u] = prior[y * w + x];
            }
        boolean tapped = tx >= 0 && ty >= 0;
        float ax = 0.5f, ay = 0.55f;
        if (tapped) {
            int u = upIndex(Math.min(w - 1, (int) (tx * w)), Math.min(h - 1, (int) (ty * h)), w, h, o);
            ax = (u % uw + 0.5f) / uw; ay = (u / uw + 0.5f) / uh;
        }
        boolean hf = faces != null && faces.length > 0 && !tapped;
        float[] um = detect(up, uw, uh, hf ? upPrior : new float[w * h], hf, ax, ay);
        float[] m = new float[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) m[y * w + x] = um[upIndex(x, y, w, h, o)];
        return m;
    }

    /** Indeks piksel kandungan (x, y) dalam bingkai tegak (sama arah dengan priorMap). */
    static int upIndex(int x, int y, int w, int h, int o) {
        switch (o) {
            case 90: return x * h + (h - 1 - y);          // uw = h: ux = h-1-y, uy = x
            case 180: return (h - 1 - y) * w + (w - 1 - x);
            case 270: return (w - 1 - x) * h + y;         // ux = y, uy = w-1-x
            default: return y * w + x;
        }
    }

    /** Kecilkan ARGB dengan purata kotak. */
    static int[] downscale(int[] px, int w, int h, int dw, int dh) {
        int[] out = new int[dw * dh];
        for (int y = 0; y < dh; y++) {
            int y0 = y * h / dh, y1 = Math.max(y0 + 1, (y + 1) * h / dh);
            for (int x = 0; x < dw; x++) {
                int x0 = x * w / dw, x1 = Math.max(x0 + 1, (x + 1) * w / dw);
                long r = 0, g = 0, b = 0, c = 0;
                for (int yy = y0; yy < y1; yy++)
                    for (int xx = x0; xx < x1; xx++) {
                        int p = px[yy * w + xx];
                        r += (p >> 16) & 255; g += (p >> 8) & 255; b += p & 255; c++;
                    }
                out[y * dw + x] = 0xff000000 | (int) (r / c) << 16 | (int) (g / c) << 8 | (int) (b / c);
            }
        }
        return out;
    }

    /** Besarkan topeng secara bilinear. */
    static float[] upscale(float[] m, int w, int h, int ow, int oh) {
        float[] out = new float[ow * oh];
        for (int y = 0; y < oh; y++) {
            float sy = Math.max(0, Math.min(h - 1, (y + 0.5f) * h / oh - 0.5f));
            int y0 = (int) sy, y1 = Math.min(h - 1, y0 + 1);
            float fy = sy - y0;
            for (int x = 0; x < ow; x++) {
                float sx = Math.max(0, Math.min(w - 1, (x + 0.5f) * w / ow - 0.5f));
                int x0 = (int) sx, x1 = Math.min(w - 1, x0 + 1);
                out[y * ow + x] = bil(m[y0 * w + x0], m[y0 * w + x1], m[y1 * w + x0], m[y1 * w + x1], sx - x0, fy);
            }
        }
        return out;
    }

    /** Ambang Otsu bagi nilai 0..1 (64 bekas). */
    static float otsu(float[] v) {
        int[] hh = new int[64];
        for (float x : v) hh[Math.min(63, Math.max(0, (int) (x * 64)))]++;
        long tot = v.length;
        double sumAll = 0;
        for (int i = 0; i < 64; i++) sumAll += i * (double) hh[i];
        double sb = 0, best = -1;
        long wb = 0;
        int bi = 20;
        for (int i = 0; i < 64; i++) {
            wb += hh[i];
            if (wb == 0) continue;
            long wf = tot - wb;
            if (wf == 0) break;
            sb += i * (double) hh[i];
            double mb = sb / wb, mf = (sumAll - sb) / wf;
            double between = (double) wb * wf * (mb - mf) * (mb - mf);
            if (between > best) { best = between; bi = i; }
        }
        return (bi + 1) / 64f;
    }

    /** Isi banjir 4-jiran dari benih atas piksel yang dibenarkan. */
    private static boolean[] flood(boolean[] ok, int w, int h, int[] seeds, boolean needOk) {
        int n = w * h;
        boolean[] seen = new boolean[n];
        int[] st = new int[n];
        int sp = 0;
        for (int s : seeds) if (s >= 0 && s < n && ok[s] && !seen[s]) { seen[s] = true; st[sp++] = s; }
        if (sp == 0 && needOk && seeds.length > 0) return seen;
        while (sp > 0) {
            int i = st[--sp], x = i % w;
            if (x > 0 && ok[i - 1] && !seen[i - 1]) { seen[i - 1] = true; st[sp++] = i - 1; }
            if (x < w - 1 && ok[i + 1] && !seen[i + 1]) { seen[i + 1] = true; st[sp++] = i + 1; }
            if (i >= w && ok[i - w] && !seen[i - w]) { seen[i - w] = true; st[sp++] = i - w; }
            if (i < n - w && ok[i + w] && !seen[i + w]) { seen[i + w] = true; st[sp++] = i + w; }
        }
        return seen;
    }

    private static float percentile(float[] v, float q) {
        int step = Math.max(1, v.length / 4096);
        float[] s = new float[(v.length + step - 1) / step];
        for (int i = 0, k = 0; i < v.length; i += step) s[k++] = v[i];
        java.util.Arrays.sort(s);
        return s[Math.min(s.length - 1, (int) (s.length * q))];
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
