package my.cusrom.camera;

/**
 * Gaya warna Kamera CusRom. Setiap gaya ialah fungsi warna (lengkung kontras, tepu, suhu, tona
 * belah bayang/highlight, pudar, hitam putih) yang dibakar ke 3D LUT 33x33x33. LUT yang SAMA
 * digunakan oleh pratonton (shader GL, tekstur 3D) dan foto (CPU, trilinear) supaya hasil sepadan.
 * Butiran (grain) dan halasi ialah lapisan berasingan dengan nilai lalai setiap gaya.
 */
final class Looks {
    static final int N = 33;
    static final int ALL = 0, PHOTO = 1, VIDEO = 2;

    static final class Look {
        final String id; final int name, desc, kind;
        float contrast, sat = 1, warm, tint, hue, fade, roll;
        float[] sh = {0, 0, 0}, hi = {0, 0, 0};
        boolean mono; float[] mix = {0.299f, 0.587f, 0.114f};
        float grain, halation;
        Look(String id, int name, int desc, int kind) { this.id = id; this.name = name; this.desc = desc; this.kind = kind; }
        Look c(float v) { contrast = v; return this; }
        Look s(float v) { sat = v; return this; }
        Look w(float v) { warm = v; return this; }
        Look t(float v) { tint = v; return this; }
        Look h(float v) { hue = v; return this; }
        Look f(float v) { fade = v; return this; }
        Look r(float v) { roll = v; return this; }
        Look sh(float r, float g, float b) { sh = new float[]{r, g, b}; return this; }
        Look hi(float r, float g, float b) { hi = new float[]{r, g, b}; return this; }
        Look mono(float r, float g, float b) { mono = true; mix = new float[]{r, g, b}; return this; }
        Look g(float v) { grain = v; return this; }
        Look hal(float v) { halation = v; return this; }
    }

    static final Look[] ALL_LOOKS = {
        new Look("none", R.string.look_none, R.string.look_none_d, ALL),
        new Look("classic", R.string.look_classic, R.string.look_classic_d, PHOTO)
                .c(.35f).s(.8f).w(.22f).f(.04f).sh(.01f, 0, -.02f).hi(.03f, .012f, -.03f).g(.2f),
        new Look("contemporary", R.string.look_contemporary, R.string.look_contemporary_d, PHOTO)
                .c(-.15f).s(.95f).w(.05f).f(.06f).hi(.03f, -.005f, -.005f).g(.1f),
        new Look("eternal", R.string.look_eternal, R.string.look_eternal_d, PHOTO)
                .c(.5f).s(1.3f).t(-.18f).h(-6).g(.15f),
        new Look("teal", R.string.look_teal, R.string.look_teal_d, VIDEO)
                .c(.25f).s(.9f).sh(-.04f, .03f, .05f).hi(.05f, .02f, -.03f).g(.1f).hal(.2f),
        new Look("chrome", R.string.look_chrome, R.string.look_chrome_d, ALL)
                .c(.3f).s(.62f).f(.02f).sh(-.01f, 0, .02f).hi(.02f, .01f, -.01f).g(.25f),
        new Look("nostalgia", R.string.look_nostalgia, R.string.look_nostalgia_d, PHOTO)
                .c(.15f).s(.9f).w(.15f).f(.03f).sh(-.01f, .015f, 0).hi(.06f, .03f, -.04f).g(.35f),
        new Look("portrait400", R.string.look_portrait400, R.string.look_portrait400_d, PHOTO)
                .c(-.1f).s(.92f).w(.12f).f(.03f).sh(0, .01f, .015f).hi(.03f, .015f, 0).g(.3f),
        new Look("tungsten800", R.string.look_tungsten, R.string.look_tungsten_d, VIDEO)
                .c(.2f).s(1.05f).w(-.35f).h(-12).sh(-.02f, .01f, .04f).g(.4f).hal(.6f),
        new Look("slide64", R.string.look_slide, R.string.look_slide_d, PHOTO)
                .c(.6f).s(1.35f).w(.08f).sh(0, -.01f, 0).g(.1f),
        new Look("cinema", R.string.look_cinema, R.string.look_cinema_d, VIDEO)
                .c(-.2f).s(.75f).f(.05f).sh(-.01f, .015f, .015f).hi(.01f, .005f, -.01f).g(.15f).hal(.1f),
        new Look("selenium", R.string.look_selenium, R.string.look_selenium_d, ALL)
                .mono(.3f, .59f, .11f).c(-.05f).sh(-.02f, 0, .03f).hi(.01f, .01f, 0).g(.3f),
        new Look("mono", R.string.look_mono, R.string.look_mono_d, PHOTO)
                .mono(.4f, .5f, .1f).c(.8f).g(.45f),
    };

    static int index(String id) {
        for (int i = 0; i < ALL_LOOKS.length; i++) if (ALL_LOOKS[i].id.equals(id)) return i;
        return 0;
    }

    private static float clamp(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    private static float curve(float x, float c) {
        if (c >= 0) {
            float s = x * x * (3 - 2 * x);
            return x + (s - x) * Math.min(c, 1f) * 1.2f;
        }
        float flat = .5f + (x - .5f) * .7f;
        return x + (flat - x) * (-c);
    }

    /** Fungsi warna gaya (input/output 0..1, ruang gamma sRGB). */
    static void apply(Look k, float[] c) {
        float r = c[0], g = c[1], b = c[2];
        if (k.mono) { float y = r * k.mix[0] + g * k.mix[1] + b * k.mix[2]; r = g = b = y; }
        r += k.warm * .08f; b -= k.warm * .08f; g += k.tint * .05f;
        if (k.hue != 0) {
            // putaran warna sekitar paksi kelabu (YIQ)
            float y = .299f * r + .587f * g + .114f * b;
            float i = .596f * r - .274f * g - .322f * b;
            float q = .211f * r - .523f * g + .312f * b;
            double a = Math.toRadians(k.hue);
            float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
            float i2 = i * cs - q * sn, q2 = i * sn + q * cs;
            r = y + .956f * i2 + .621f * q2;
            g = y - .272f * i2 - .647f * q2;
            b = y - 1.106f * i2 + 1.703f * q2;
        }
        float l = .2126f * r + .7152f * g + .0722f * b;
        r = l + (r - l) * k.sat; g = l + (g - l) * k.sat; b = l + (b - l) * k.sat;
        r = curve(clamp(r), k.contrast); g = curve(clamp(g), k.contrast); b = curve(clamp(b), k.contrast);
        l = clamp(.2126f * r + .7152f * g + .0722f * b);
        float ws = (1 - l) * (1 - l), wh = l * l;
        r += k.sh[0] * ws * 2 + k.hi[0] * wh * 2;
        g += k.sh[1] * ws * 2 + k.hi[1] * wh * 2;
        b += k.sh[2] * ws * 2 + k.hi[2] * wh * 2;
        float span = 1 - k.fade - k.roll;
        c[0] = clamp(k.fade + clamp(r) * span);
        c[1] = clamp(k.fade + clamp(g) * span);
        c[2] = clamp(k.fade + clamp(b) * span);
    }

    /** LUT RGB8, indeks ((b*N)+g)*N+r, sama susunan dengan tekstur 3D GL. */
    static byte[] lut(Look k) {
        byte[] out = new byte[N * N * N * 3];
        float[] c = new float[3];
        int o = 0;
        for (int bi = 0; bi < N; bi++)
            for (int gi = 0; gi < N; gi++)
                for (int ri = 0; ri < N; ri++) {
                    c[0] = ri / (float) (N - 1); c[1] = gi / (float) (N - 1); c[2] = bi / (float) (N - 1);
                    apply(k, c);
                    out[o++] = (byte) Math.round(c[0] * 255);
                    out[o++] = (byte) Math.round(c[1] * 255);
                    out[o++] = (byte) Math.round(c[2] * 255);
                }
        return out;
    }

    /** Trilinear pada LUT bait (CPU). argb masuk, argb keluar, dicampur dengan kekuatan mix 0..1. */
    static int sample(byte[] lut, int argb, float mix) {
        float fr = ((argb >> 16) & 255) * (N - 1) / 255f;
        float fg = ((argb >> 8) & 255) * (N - 1) / 255f;
        float fb = (argb & 255) * (N - 1) / 255f;
        int r0 = (int) fr, g0 = (int) fg, b0 = (int) fb;
        int r1 = Math.min(r0 + 1, N - 1), g1 = Math.min(g0 + 1, N - 1), b1 = Math.min(b0 + 1, N - 1);
        float dr = fr - r0, dg = fg - g0, db = fb - b0;
        int out = 0xff000000;
        for (int ch = 0; ch < 3; ch++) {
            float c000 = lut[((b0 * N + g0) * N + r0) * 3 + ch] & 255, c100 = lut[((b0 * N + g0) * N + r1) * 3 + ch] & 255;
            float c010 = lut[((b0 * N + g1) * N + r0) * 3 + ch] & 255, c110 = lut[((b0 * N + g1) * N + r1) * 3 + ch] & 255;
            float c001 = lut[((b1 * N + g0) * N + r0) * 3 + ch] & 255, c101 = lut[((b1 * N + g0) * N + r1) * 3 + ch] & 255;
            float c011 = lut[((b1 * N + g1) * N + r0) * 3 + ch] & 255, c111 = lut[((b1 * N + g1) * N + r1) * 3 + ch] & 255;
            float c00 = c000 + (c100 - c000) * dr, c10 = c010 + (c110 - c010) * dr;
            float c01 = c001 + (c101 - c001) * dr, c11 = c011 + (c111 - c011) * dr;
            float c0 = c00 + (c10 - c00) * dg, c1 = c01 + (c11 - c01) * dg;
            float v = c0 + (c1 - c0) * db;
            float src = (argb >> (16 - ch * 8)) & 255;
            int iv = Math.round(src + (v - src) * mix);
            out |= (iv < 0 ? 0 : Math.min(iv, 255)) << (16 - ch * 8);
        }
        return out;
    }
}
