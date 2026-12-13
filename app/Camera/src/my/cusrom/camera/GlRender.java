package my.cusrom.camera;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES30;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Thread GL: bingkai kamera (tekstur OES) -> shader gaya (3D LUT + halasi + butiran) -> permukaan
 * pratonton, dan semasa merakam juga -> permukaan pengekod MediaRecorder. Panorama membaca jalur
 * tengah dari permukaan pratonton selepas dilukis.
 */
final class GlRender implements SurfaceTexture.OnFrameAvailableListener {
    private static final String TAG = "CusRomCam";

    interface Host {
        void onCameraTexture(SurfaceTexture st);
        void onFirstFrame();
    }

    interface StripSink {
        /** Dipanggil pada thread GL: lebar jalur (px) yang patut dibaca untuk bingkai ini, 0 = langkau. */
        int want();
        void strip(ByteBuffer rgba, int w, int h);
    }

    private static final String VS = "#version 300 es\n"
            + "uniform mat4 uTex; uniform vec4 uPos;\n"
            + "in vec2 aPos; out vec2 vTex;\n"
            + "void main(){ vec2 p = aPos * uPos.xy;\n"
            + " p = vec2(p.x*uPos.z - p.y*uPos.w, p.x*uPos.w + p.y*uPos.z);\n"
            + " gl_Position = vec4(p, 0.0, 1.0);\n"
            + " vTex = (uTex * vec4(aPos*0.5+0.5, 0.0, 1.0)).xy; }\n";

    private static final String FS = "#version 300 es\n"
            + "#extension GL_OES_EGL_image_external_essl3 : require\n"
            + "precision highp float;\n"
            + "uniform samplerExternalOES uCam; uniform mediump sampler3D uLut;\n"
            + "uniform float uMix, uGrain, uHal, uSeed; uniform vec2 uTexel;\n"
            + "in vec2 vTex; out vec4 o;\n"
            + "float rnd(vec2 p){ return fract(sin(dot(p, vec2(12.9898,78.233)) + uSeed) * 43758.5453); }\n"
            + "void main(){\n"
            + " vec3 c = texture(uCam, vTex).rgb;\n"
            + " if (uHal > 0.0) {\n"
            + "  float s = 0.0;\n"
            + "  for (int i = 0; i < 8; i++) { float a = float(i) * 0.785398;\n"
            + "   vec3 t = texture(uCam, vTex + vec2(cos(a), sin(a)) * uTexel * 9.0).rgb;\n"
            + "   s += smoothstep(0.78, 1.0, max(t.r, max(t.g, t.b))); }\n"
            + "  c += vec3(1.0, 0.28, 0.12) * (s / 8.0) * uHal * 0.45;\n"
            + " }\n"
            + " vec3 g = texture(uLut, clamp(c, 0.0, 1.0) * (32.0/33.0) + 0.5/33.0).rgb;\n"
            + " c = mix(c, g, uMix);\n"
            + " if (uGrain > 0.0) { float l = dot(c, vec3(0.299, 0.587, 0.114));\n"
            + "  c += (rnd(gl_FragCoord.xy) - 0.5) * uGrain * 0.16 * (1.0 - abs(l - 0.5) * 1.2); }\n"
            + " o = vec4(clamp(c, 0.0, 1.0), 1.0);\n"
            + "}\n";

    // ------------------------------------------------------------------ potret langsung
    // Laluan berasingan: (1) kamera -> FBO kecil, didarab (1 - topeng)^2 (premultiplied, alpha = berat)
    // supaya warna subjek tidak meleleh; (2) kabur gaussian boleh pisah dua kali (H, V, H, V);
    // (3) akhir: tajam vs kabur ikut topeng, kemudian gaya (LUT/halasi/butiran) sama seperti FS.
    // Jika mana-mana program gagal dipaut, potret dimatikan dan laluan biasa digunakan.

    private static final String VSP = "#version 300 es\n"
            + "uniform mat4 uTex; uniform vec4 uPos;\n"
            + "in vec2 aPos; out vec2 vTex; out vec2 vUv;\n"
            + "void main(){ vec2 p = aPos * uPos.xy;\n"
            + " p = vec2(p.x*uPos.z - p.y*uPos.w, p.x*uPos.w + p.y*uPos.z);\n"
            + " gl_Position = vec4(p, 0.0, 1.0);\n"
            + " vUv = aPos*0.5+0.5;\n"
            + " vTex = (uTex * vec4(vUv, 0.0, 1.0)).xy; }\n";

    static final String FS_DOWN = "#version 300 es\n"
            + "#extension GL_OES_EGL_image_external_essl3 : require\n"
            + "precision mediump float;\n"
            + "uniform samplerExternalOES uCam; uniform sampler2D uMask; uniform vec2 uTexel;\n"
            + "in vec2 vTex; in vec2 vUv; out vec4 o;\n"
            + "void main(){\n"
            + " vec3 c = 0.25 * (texture(uCam, vTex + uTexel*vec2(-1.0,-1.0)).rgb + texture(uCam, vTex + uTexel*vec2(1.0,-1.0)).rgb\n"
            + "  + texture(uCam, vTex + uTexel*vec2(-1.0,1.0)).rgb + texture(uCam, vTex + uTexel*vec2(1.0,1.0)).rgb);\n"
            + " float m = texture(uMask, vec2(vUv.x, 1.0 - vUv.y)).r;\n"
            + " float w = (1.0 - m) * (1.0 - m);\n"
            + " o = vec4(c * w, w);\n"
            + "}\n";

    static final String VS_BLUR = "#version 300 es\n"
            + "in vec2 aPos; out vec2 vUv;\n"
            + "void main(){ gl_Position = vec4(aPos, 0.0, 1.0); vUv = aPos*0.5+0.5; }\n";

    /** 9 ketukan gaussian (sigma = 2 ketukan); uStep = jarak ketukan dalam koordinat tekstur. */
    static final String FS_BLUR = "#version 300 es\n"
            + "precision mediump float;\n"
            + "uniform sampler2D uSrc; uniform vec2 uStep;\n"
            + "in vec2 vUv; out vec4 o;\n"
            + "void main(){\n"
            + " vec4 s = texture(uSrc, vUv) * 0.2042;\n"
            + " s += (texture(uSrc, vUv + uStep) + texture(uSrc, vUv - uStep)) * 0.1802;\n"
            + " s += (texture(uSrc, vUv + uStep*2.0) + texture(uSrc, vUv - uStep*2.0)) * 0.1238;\n"
            + " s += (texture(uSrc, vUv + uStep*3.0) + texture(uSrc, vUv - uStep*3.0)) * 0.0663;\n"
            + " s += (texture(uSrc, vUv + uStep*4.0) + texture(uSrc, vUv - uStep*4.0)) * 0.0276;\n"
            + " o = s;\n"
            + "}\n";

    /** Salinan terus kamera (bingkai kecil untuk pengesanan subjek). */
    static final String FS_COPY = "#version 300 es\n"
            + "#extension GL_OES_EGL_image_external_essl3 : require\n"
            + "precision mediump float;\n"
            + "uniform samplerExternalOES uCam;\n"
            + "in vec2 vTex; in vec2 vUv; out vec4 o;\n"
            + "void main(){ o = vec4(texture(uCam, vTex).rgb, 1.0); }\n";

    /** FS dengan campuran potret sebelum gaya. */
    static final String FSP = FS
            .replace("uniform float uMix,", "uniform sampler2D uMask, uBlur; uniform float uMix,")
            .replace("in vec2 vTex; out vec4 o;", "in vec2 vTex; in vec2 vUv; out vec4 o;")
            .replace(" vec3 c = texture(uCam, vTex).rgb;\n",
                    " vec3 c = texture(uCam, vTex).rgb;\n"
                    + " float pm = texture(uMask, vec2(vUv.x, 1.0 - vUv.y)).r;\n"
                    + " vec4 bl = texture(uBlur, vUv);\n"
                    + " vec3 bc = bl.a > 0.02 ? bl.rgb / bl.a : c;\n"
                    + " c = mix(bc, c, pm);\n");

    private int progP, progDown, progBlur, progCopy, maskTex;
    private final int[] tapFbo = new int[1], tapTex = new int[1];
    private int tapW, tapH;
    private ByteBuffer tapBuf;

    /**
     * Bingkai kecil untuk pengesanan subjek potret: piksel ARGB pada ruang topeng (baris 0 = atas,
     * sama seperti setPortraitMask). want() dan frame() dipanggil pada thread GL.
     */
    interface FrameSink { boolean want(); void frame(int[] px, int w, int h); }
    private volatile FrameSink frameSink;
    void frames(FrameSink s) { frameSink = s; }
    static final int TAP_LONG = 112;
    private final int[] fbo = new int[2], fboTex = new int[2];
    private int fboW, fboH;
    private boolean portraitOk;
    /** Kekuatan potret 0..1 (0 = mati). Topeng baharu (mw x mh, baris 0 = atas) dimuat naik pada thread GL. */
    private volatile float portrait;
    private volatile byte[] pendingMask;
    private volatile int maskW, maskH;
    private boolean maskReady;

    void setPortrait(float strength) { portrait = strength; }

    void setPortraitMask(byte[] m, int w, int hh) { maskW = w; maskH = hh; pendingMask = m; }

    private void initPortrait() {
        progP = link(VSP, FSP);
        progDown = link(VSP, FS_DOWN);
        progBlur = link(VS_BLUR, FS_BLUR);
        progCopy = link(VSP, FS_COPY);
        portraitOk = progP != 0 && progDown != 0 && progBlur != 0;
        if (!portraitOk) { Log.w(TAG, "potret langsung dimatikan: shader gagal"); return; }
        int[] t = new int[1];
        GLES30.glGenTextures(1, t, 0);
        maskTex = t[0];
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTex);
        texParams();
        GLES30.glGenFramebuffers(1, tapFbo, 0);
        GLES30.glGenTextures(1, tapTex, 0);
        GLES30.glGenFramebuffers(2, fbo, 0);
        GLES30.glGenTextures(2, fboTex, 0);
    }

    private static void texParams() {
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    }

    /** FBO kabur pada nisbah kandungan, sisi panjang 360 px. */
    private boolean ensureFbo() {
        int cw = Math.max(1, contentW), ch = Math.max(1, contentH);
        int w = cw >= ch ? 360 : Math.max(8, Math.round(360f * cw / ch));
        int hh = cw >= ch ? Math.max(8, Math.round(360f * ch / cw)) : 360;
        if (w == fboW && hh == fboH) return true;
        for (int i = 0; i < 2; i++) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex[i]);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, hh, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
            texParams();
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[i]);
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, fboTex[i], 0);
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
                Log.w(TAG, "potret langsung dimatikan: FBO tidak lengkap");
                portraitOk = false;
                return false;
            }
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        fboW = w; fboH = hh;
        return true;
    }

    /** Baca bingkai kamera kecil (sisi panjang TAP_LONG) ke FrameSink. */
    private void tapFrame(FrameSink fs) {
        if (!portraitOk || progCopy == 0 || !fs.want()) return;
        int cw = Math.max(1, contentW), ch = Math.max(1, contentH);
        int w = cw >= ch ? TAP_LONG : Math.max(8, Math.round(TAP_LONG * (float) cw / ch));
        int hh = cw >= ch ? Math.max(8, Math.round(TAP_LONG * (float) ch / cw)) : TAP_LONG;
        if (w != tapW || hh != tapH) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tapTex[0]);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, hh, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
            texParams();
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, tapFbo[0]);
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tapTex[0], 0);
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
                progCopy = 0;
                Log.w(TAG, "bingkai pengesanan subjek: FBO tidak lengkap");
                return;
            }
            tapW = w; tapH = hh;
            tapBuf = ByteBuffer.allocateDirect(w * hh * 4).order(ByteOrder.nativeOrder());
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, tapFbo[0]);
        GLES30.glViewport(0, 0, tapW, tapH);
        GLES30.glUseProgram(progCopy);
        GLES30.glUniform4f(GLES30.glGetUniformLocation(progCopy, "uPos"), 1, 1, 1, 0);
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(progCopy, "uTex"), 1, false, stm, 0);
        bindOes(progCopy, 0);
        quad(progCopy);
        tapBuf.position(0);
        GLES30.glReadPixels(0, 0, tapW, tapH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, tapBuf);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        // baris GL r <-> vUv.y = (r+0.5)/H; topeng dibaca pada (x, 1 - vUv.y) -> baris topeng k = H-1-r
        int[] px = new int[tapW * tapH];
        for (int r = 0; r < tapH; r++) {
            int o = (tapH - 1 - r) * tapW, b = r * tapW * 4;
            for (int x = 0; x < tapW; x++, b += 4)
                px[o + x] = 0xff000000 | ((tapBuf.get(b) & 255) << 16) | ((tapBuf.get(b + 1) & 255) << 8) | (tapBuf.get(b + 2) & 255);
        }
        fs.frame(px, tapW, tapH);
    }

    private void uploadMask() {
        byte[] m = pendingMask;
        if (m == null) return;
        pendingMask = null;
        ByteBuffer b = ByteBuffer.allocateDirect(m.length).order(ByteOrder.nativeOrder());
        b.put(m).position(0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTex);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, maskW, maskH, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, b);
        maskReady = true;
    }

    /** Lukis bingkai pratonton dengan kabur potret. false = guna laluan biasa. */
    private boolean drawPortrait(int vw, int vh) {
        float str = portrait;
        if (!portraitOk || str <= 0.01f) return false;
        uploadMask();
        if (!maskReady || !ensureFbo()) return false;
        // 1. kamera -> FBO0 (premultiplied berat latar)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0]);
        GLES30.glViewport(0, 0, fboW, fboH);
        GLES30.glUseProgram(progDown);
        GLES30.glUniform4f(GLES30.glGetUniformLocation(progDown, "uPos"), 1, 1, 1, 0);
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(progDown, "uTex"), 1, false, stm, 0);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progDown, "uTexel"), 0.25f / fboW, 0.25f / fboH);
        bindOes(progDown, 0);
        bind2d(progDown, "uMask", maskTex, 1);
        quad(progDown);
        // 2. kabur: sigma ~ 3.2% sisi panjang pada kekuatan 1 (sama skala dengan foto)
        float sigma = 360f * Portrait.BLUR * 1.05f * Math.min(1f, str);
        float step = Math.max(0.6f, sigma / 2.83f);
        GLES30.glUseProgram(progBlur);
        for (int it = 0; it < 2; it++) {
            blurPass(fbo[1], fboTex[0], step / fboW, 0);
            blurPass(fbo[0], fboTex[1], 0, step / fboH);
        }
        // 3. akhir ke tetingkap
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        drawWith(progP, vw, vh, 0);
        return true;
    }

    private void blurPass(int dst, int src, float sx, float sy) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, dst);
        GLES30.glViewport(0, 0, fboW, fboH);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progBlur, "uStep"), sx, sy);
        bind2d(progBlur, "uSrc", src, 0);
        quad(progBlur);
    }

    private void bindOes(int p, int unit) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit);
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "uCam"), unit);
    }

    private static void bind2d(int p, String name, int tex, int unit) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, name), unit);
    }

    private void quad(int p) {
        int ap = GLES30.glGetAttribLocation(p, "aPos");
        GLES30.glEnableVertexAttribArray(ap);
        GLES30.glVertexAttribPointer(ap, 2, GLES30.GL_FLOAT, false, 0, quad);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    private final HandlerThread thread = new HandlerThread("cam-gl");
    private Handler h;
    private final Host host;
    private final Handler main;

    private EGLDisplay dpy = EGL14.EGL_NO_DISPLAY;
    private EGLContext ctx = EGL14.EGL_NO_CONTEXT;
    private EGLConfig cfg;
    private EGLSurface pbuf = EGL14.EGL_NO_SURFACE, win = EGL14.EGL_NO_SURFACE, enc = EGL14.EGL_NO_SURFACE;
    private int winW, winH, encW, encH, encRot;
    private int prog, oes, lutTex, aPos, uTex, uPos, uMix, uGrain, uHal, uSeed, uTexel;
    private SurfaceTexture st;
    private final float[] stm = new float[16];
    private FloatBuffer quad;
    private boolean firstFrame = true;

    /** Saiz kandungan selepas transform (lebar x tinggi dalam orientasi potret). */
    private volatile int contentW = 3, contentH = 4;
    private volatile float mix, grain, hal;
    private volatile byte[] pendingLut;
    private volatile StripSink strips;
    /** Salinan satu bingkai pratonton (untuk entri galeri sementara semasa foto diproses). */
    interface SnapSink { void frame(android.graphics.Bitmap b); }
    private volatile SnapSink snap;
    void snapshot(SnapSink s) { snap = s; }
    private ByteBuffer stripBuf;

    /**
     * Statistik adegan untuk HDR+: setiap bingkai satu baris pratonton (kawasan tengah) dibaca;
     * selepas 12 baris, pecahan piksel terbakar (saluran maks >= 250) dan gelap (luma < 40).
     */
    interface SceneSink { void scene(float clipped, float dark); }
    private volatile SceneSink sceneSink;
    void scene(SceneSink s) { sceneSink = s; }
    private ByteBuffer rowBuf;
    private int sceneRow, sceneFrame;
    private long sClip, sDark, sN;

    private void sampleScene(SceneSink ss) {
        int k = sceneRow % 12;
        int x0 = winW / 10, rw = winW - 2 * x0;
        int y = winH / 5 + (winH * 3 / 5) * k / 11;
        if (rw <= 0 || winH <= 0) return;
        if (rowBuf == null || rowBuf.capacity() < rw * 4) rowBuf = ByteBuffer.allocateDirect(rw * 4).order(ByteOrder.nativeOrder());
        rowBuf.position(0);
        GLES30.glReadPixels(x0, y, rw, 1, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, rowBuf);
        for (int x = 0; x < rw; x += 4) {
            int r = rowBuf.get(x * 4) & 255, g = rowBuf.get(x * 4 + 1) & 255, b = rowBuf.get(x * 4 + 2) & 255;
            if (Math.max(r, Math.max(g, b)) >= 250) sClip++;
            if (r * 77 + g * 150 + b * 29 < 40 * 256) sDark++;
            sN++;
        }
        sceneRow++;
        if (k == 11 && sN > 0) {
            final float c = (float) sClip / sN, d = (float) sDark / sN;
            sClip = sDark = sN = 0;
            main.post(() -> ss.scene(c, d));
        }
    }

    GlRender(Host host, Handler main) { this.host = host; this.main = main; }

    void start() {
        thread.start();
        h = new Handler(thread.getLooper());
        h.post(this::init);
    }

    private void init() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] ver = new int[2];
        EGL14.eglInitialize(dpy, ver, 0, ver, 1);
        int[] attr = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, 0x3142 /* EGL_RECORDABLE_ANDROID */, 1,
                EGL14.EGL_NONE};
        EGLConfig[] cs = new EGLConfig[1];
        int[] n = new int[1];
        EGL14.eglChooseConfig(dpy, attr, 0, cs, 0, 1, n, 0);
        cfg = cs[0];
        ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0);
        pbuf = EGL14.eglCreatePbufferSurface(dpy, cfg, new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        EGL14.eglMakeCurrent(dpy, pbuf, pbuf, ctx);

        prog = link(VS, FS);
        aPos = GLES30.glGetAttribLocation(prog, "aPos");
        uTex = GLES30.glGetUniformLocation(prog, "uTex");
        uPos = GLES30.glGetUniformLocation(prog, "uPos");
        uMix = GLES30.glGetUniformLocation(prog, "uMix");
        uGrain = GLES30.glGetUniformLocation(prog, "uGrain");
        uHal = GLES30.glGetUniformLocation(prog, "uHal");
        uSeed = GLES30.glGetUniformLocation(prog, "uSeed");
        uTexel = GLES30.glGetUniformLocation(prog, "uTexel");
        quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);

        int[] t = new int[2];
        GLES30.glGenTextures(2, t, 0);
        oes = t[0]; lutTex = t[1];
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex);
        for (int p : new int[]{GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER})
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, p, GLES30.GL_LINEAR);
        for (int p : new int[]{GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_TEXTURE_WRAP_R})
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, p, GLES30.GL_CLAMP_TO_EDGE);
        uploadLut(Looks.lut(Looks.ALL_LOOKS[0]));
        try { initPortrait(); } catch (RuntimeException e) { portraitOk = false; Log.w(TAG, "potret langsung", e); }

        st = new SurfaceTexture(oes);
        st.setOnFrameAvailableListener(this, h);
        final SurfaceTexture s = st;
        main.post(() -> host.onCameraTexture(s));
        Log.i(TAG, "GL siap: " + GLES30.glGetString(GLES30.GL_RENDERER) + " / " + GLES30.glGetString(GLES30.GL_VERSION));
    }

    private void uploadLut(byte[] lut) {
        ByteBuffer b = ByteBuffer.allocateDirect(lut.length).order(ByteOrder.nativeOrder());
        b.put(lut).position(0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1);
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGB8, Looks.N, Looks.N, Looks.N, 0,
                GLES30.GL_RGB, GLES30.GL_UNSIGNED_BYTE, b);
    }

    private static int shader(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) Log.e(TAG, "shader: " + GLES30.glGetShaderInfoLog(s));
        return s;
    }

    private static int link(String vs, String fs) {
        int p = GLES30.glCreateProgram();
        GLES30.glAttachShader(p, shader(GLES30.GL_VERTEX_SHADER, vs));
        GLES30.glAttachShader(p, shader(GLES30.GL_FRAGMENT_SHADER, fs));
        GLES30.glLinkProgram(p);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) { Log.e(TAG, "link: " + GLES30.glGetProgramInfoLog(p)); GLES30.glDeleteProgram(p); return 0; }
        return p;
    }

    /** Gaya baharu: LUT (null = kekal), kekuatan, butiran, halasi (0..1). */
    void setLook(byte[] lut, float mix, float grain, float hal) {
        this.mix = mix; this.grain = grain; this.hal = hal;
        if (lut != null) { pendingLut = lut; }
    }

    void setContentSize(int w, int hgt) { contentW = w; contentH = hgt; }

    /** Nisbah kandungan pratonton (tinggi / lebar, tegak). */
    float contentRatio() { return contentH / (float) Math.max(1, contentW); }

    void setStripSink(StripSink s) { strips = s; }

    void setWindow(Surface s, int w, int hh) {
        h.post(() -> {
            releaseWin();
            if (s == null || !s.isValid()) return;
            win = EGL14.eglCreateWindowSurface(dpy, cfg, s, new int[]{EGL14.EGL_NONE}, 0);
            winW = w; winH = hh;
        });
    }

    /** Segerak: dipanggil dari surfaceDestroyed, mesti selesai sebelum permukaan hilang. */
    void clearWindow() { sync(this::releaseWin); }

    private void releaseWin() {
        if (win != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(dpy, pbuf, pbuf, ctx);
            EGL14.eglDestroySurface(dpy, win);
            win = EGL14.EGL_NO_SURFACE;
        }
    }

    /** Permukaan pengekod: rot = putaran kandungan (darjah lawan jam) di dalam bingkai. */
    void setEncoder(Surface s, int w, int hh, int rot) {
        sync(() -> {
            releaseEnc();
            enc = EGL14.eglCreateWindowSurface(dpy, cfg, s, new int[]{EGL14.EGL_NONE}, 0);
            encW = w; encH = hh; encRot = rot;
        });
    }

    void clearEncoder() { sync(this::releaseEnc); }

    private void releaseEnc() {
        if (enc != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(dpy, pbuf, pbuf, ctx);
            EGL14.eglDestroySurface(dpy, enc);
            enc = EGL14.EGL_NO_SURFACE;
        }
    }

    private void sync(Runnable r) {
        if (h == null) return;
        CountDownLatch l = new CountDownLatch(1);
        h.post(() -> { try { r.run(); } finally { l.countDown(); } });
        try { l.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
    }

    void release() {
        if (h == null) return;
        h.post(() -> {
            releaseWin();
            releaseEnc();
            if (st != null) st.release();
            if (dpy != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                EGL14.eglDestroySurface(dpy, pbuf);
                EGL14.eglDestroyContext(dpy, ctx);
                EGL14.eglTerminate(dpy);
            }
            dpy = EGL14.EGL_NO_DISPLAY;
            thread.quitSafely();
        });
    }

    @Override public void onFrameAvailable(SurfaceTexture s) {
        if (dpy == EGL14.EGL_NO_DISPLAY) return;
        EGL14.eglMakeCurrent(dpy, pbuf, pbuf, ctx);
        try { s.updateTexImage(); } catch (RuntimeException e) { return; }
        s.getTransformMatrix(stm);
        byte[] l = pendingLut;
        if (l != null) { pendingLut = null; uploadLut(l); }
        if (win != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(dpy, win, win, ctx);
            boolean pd = false;
            FrameSink fsk = frameSink;
            if (fsk != null && enc == EGL14.EGL_NO_SURFACE) {
                try { tapFrame(fsk); } catch (RuntimeException e) { progCopy = 0; Log.w(TAG, "bingkai subjek", e); }
            }
            try { pd = drawPortrait(winW, winH); }
            catch (RuntimeException e) { portraitOk = false; Log.w(TAG, "potret langsung", e); }
            if (!pd) { GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0); draw(winW, winH, 0); }
            SceneSink ss = sceneSink;
            // tidak semasa merakam video; setiap bingkai kedua sahaja
            if (ss != null && enc == EGL14.EGL_NO_SURFACE && (++sceneFrame & 1) == 0) {
                try { sampleScene(ss); } catch (RuntimeException e) { sceneSink = null; }
            }
            StripSink sink = strips;
            if (sink != null) {
                int w = sink.want();
                if (w > 0) {
                    w = Math.min(w, winW);
                    int need = w * winH * 4;
                    if (stripBuf == null || stripBuf.capacity() < need)
                        stripBuf = ByteBuffer.allocateDirect(need).order(ByteOrder.nativeOrder());
                    stripBuf.position(0);
                    GLES30.glReadPixels((winW - w) / 2, 0, w, winH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, stripBuf);
                    sink.strip(stripBuf, w, winH);
                }
            }
            SnapSink sn = snap;
            if (sn != null) {
                snap = null;
                try {
                    ByteBuffer bb = ByteBuffer.allocateDirect(winW * winH * 4).order(ByteOrder.nativeOrder());
                    GLES30.glReadPixels(0, 0, winW, winH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bb);
                    android.graphics.Bitmap raw = android.graphics.Bitmap.createBitmap(winW, winH, android.graphics.Bitmap.Config.ARGB_8888);
                    bb.position(0);
                    raw.copyPixelsFromBuffer(bb);   // RGBA bait = susunan ARGB_8888 dalam memori
                    android.graphics.Matrix m = new android.graphics.Matrix();
                    m.postScale(1, -1);              // baris GL dari bawah
                    android.graphics.Bitmap up = android.graphics.Bitmap.createBitmap(raw, 0, 0, winW, winH, m, false);
                    if (up != raw) raw.recycle();
                    main.post(() -> sn.frame(up));
                } catch (Throwable t) {
                    main.post(() -> sn.frame(null));
                }
            }
            EGL14.eglSwapBuffers(dpy, win);
            if (firstFrame) { firstFrame = false; main.post(host::onFirstFrame); }
        }
        if (enc != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(dpy, enc, enc, ctx);
            draw(encW, encH, encRot);
            EGLExt.eglPresentationTimeANDROID(dpy, enc, s.getTimestamp());
            EGL14.eglSwapBuffers(dpy, enc);
        }
    }

    private void draw(int vw, int vh, int rot) { drawWith(prog, vw, vh, rot); }

    private void drawWith(int prog, int vw, int vh, int rot) {
        GLES30.glViewport(0, 0, vw, vh);
        GLES30.glUseProgram(prog);
        int uPos = GLES30.glGetUniformLocation(prog, "uPos"), uTex = GLES30.glGetUniformLocation(prog, "uTex"),
                uMix = GLES30.glGetUniformLocation(prog, "uMix"), uGrain = GLES30.glGetUniformLocation(prog, "uGrain"),
                uHal = GLES30.glGetUniformLocation(prog, "uHal"), uSeed = GLES30.glGetUniformLocation(prog, "uSeed"),
                uTexel = GLES30.glGetUniformLocation(prog, "uTexel"), aPos = GLES30.glGetAttribLocation(prog, "aPos");
        // isi (center-crop) kandungan ke sasaran; dengan putaran 90/270 sasaran efektif bertukar
        float tw = (rot % 180 == 0) ? vw : vh, th = (rot % 180 == 0) ? vh : vw;
        float ca = contentW / (float) contentH, ta = tw / th;
        float sx = 1, sy = 1;
        if (ca > ta) sx = ca / ta; else sy = ta / ca;
        double a = Math.toRadians(rot);
        GLES30.glUniform4f(uPos, sx, sy, (float) Math.cos(a), (float) Math.sin(a));
        GLES30.glUniformMatrix4fv(uTex, 1, false, stm, 0);
        GLES30.glUniform1f(uMix, mix);
        GLES30.glUniform1f(uGrain, grain);
        GLES30.glUniform1f(uHal, hal);
        GLES30.glUniform1f(uSeed, (System.nanoTime() % 1000000) / 1000f);
        GLES30.glUniform2f(uTexel, 1f / Math.max(contentW, 1), 1f / Math.max(contentH, 1));
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uCam"), 0);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uLut"), 1);
        if (prog == progP) {
            bind2d(prog, "uMask", maskTex, 2);
            bind2d(prog, "uBlur", fboTex[0], 3);
        }
        GLES30.glEnableVertexAttribArray(aPos);
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 0, quad);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }
}
