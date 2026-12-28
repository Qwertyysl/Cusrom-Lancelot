package my.cusrom.assistant.wall;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES30;
import android.opengl.GLUtils;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import java.nio.ByteBuffer;

/** Pelukis satu pemandangan 3D (GLES 3): satu segi empat, satu shader. Guna dari satu thread sahaja. */
final class Scene {
    private static final String VS = "#version 300 es\nout vec2 p;void main(){vec2 q=vec2(gl_VertexID&1,gl_VertexID>>1);p=vec2(q.x,1.0-q.y);gl_Position=vec4(q*2.0-1.0,0.0,1.0);}";
    /*
     * t = anjakan bila kedalaman 0 (paling jauh); kedalaman 1 bergerak sama jauh ke arah bertentangan, 0.5 diam.
     * Latar: jauh di atas, lantai mendekat ke bawah supaya kaki subjek tidak menggelongsor. Subjek: kedalaman dibaca
     * pada tempat selepas anjakan, jadi tiga lelaran.
     */
    private static final String FS = "#version 300 es\nprecision highp float;in vec2 p;out vec4 o;"
            + "uniform sampler2D bg,fg,dm;uniform vec4 box,win;uniform vec2 t;uniform float soft;uniform int sub;"
            + "vec2 off(float d){return t*(1.0-2.0*d);}"
            + "vec3 back(vec2 u){vec2 s=0.75*exp2(soft)/vec2(textureSize(bg,0));"
            + " return .25*(textureLod(bg,u+s*vec2(.5,1.),soft).rgb+textureLod(bg,u+s*vec2(-1.,.5),soft).rgb+textureLod(bg,u+s*vec2(-.5,-1.),soft).rgb+textureLod(bg,u+s*vec2(1.,-.5),soft).rgb);}"
            + "vec2 in1(vec2 u){return (u-box.xy)/box.zw;}"
            + "float inside(vec2 f){vec2 a=step(vec2(0.),f)*step(f,vec2(1.));return a.x*a.y;}"
            + "void main(){vec2 q=win.xy+(p-.5)*win.zw;float fl=smoothstep(.4,1.05,q.y)*.55;"
            + " vec3 c=soft>.05?back(q-off(fl)):texture(bg,q-off(fl)).rgb;"
            + " if(sub==1){float d=.65;vec2 u=q;for(int i=0;i<3;i++){u=q-off(d);d=.6+.4*texture(dm,u).r;}"
            + "  vec2 h=in1(q-off(.3));float sh=textureLod(fg,clamp(h,0.,1.),4.5).a*inside(h);c*=1.-.28*sh;"
            + "  vec2 f=in1(u);vec4 s=texture(fg,clamp(f,0.,1.))*inside(f);c=c*(1.-s.a)+s.rgb;}"
            + " o=vec4(c,1.);}";

    private EGLDisplay d = EGL14.EGL_NO_DISPLAY;
    private EGLContext c = EGL14.EGL_NO_CONTEXT;
    private EGLSurface s = EGL14.EGL_NO_SURFACE;
    private EGLConfig cf;
    private int prog;
    private final int[] tex = new int[3];
    private boolean any, sub;
    private final float[] box = new float[4];
    private int w = 1, h = 1, iw = 1, ih = 1;

    /** `target`: SurfaceHolder atau SurfaceTexture. */
    boolean open(Object target) {
        try {
            if (c == EGL14.EGL_NO_CONTEXT) {
                d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
                int[] v = new int[2], n = new int[1];
                check(EGL14.eglInitialize(d, v, 0, v, 1), "init");
                EGLConfig[] k = new EGLConfig[1];
                EGL14.eglChooseConfig(d, new int[] {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_NONE}, 0, k, 0, 1, n, 0);
                check(n[0] > 0, "config");
                cf = k[0];
                c = EGL14.eglCreateContext(d, cf, EGL14.EGL_NO_CONTEXT, new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0);
                check(c != EGL14.EGL_NO_CONTEXT, "context");
            }
            closeSurface();
            Object t = target instanceof SurfaceHolder ? ((SurfaceHolder) target).getSurface() : target;
            check(t instanceof Surface || t instanceof SurfaceTexture, "surface");
            s = EGL14.eglCreateWindowSurface(d, cf, t, new int[] {EGL14.EGL_NONE}, 0);
            check(s != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(d, s, s, c), "surface");
            if (prog == 0) program();
            return true;
        } catch (RuntimeException e) {
            Log.w(Wall3d.TAG, "gl", e);
            close();
            return false;
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new IllegalStateException(what + " 0x" + Integer.toHexString(EGL14.eglGetError())); }

    private void program() {
        int p = GLES30.glCreateProgram();
        for (int i = 0; i < 2; i++) {
            int sh = GLES30.glCreateShader(i == 0 ? GLES30.GL_VERTEX_SHADER : GLES30.GL_FRAGMENT_SHADER);
            GLES30.glShaderSource(sh, i == 0 ? VS : FS);
            GLES30.glCompileShader(sh);
            int[] k = new int[1];
            GLES30.glGetShaderiv(sh, GLES30.GL_COMPILE_STATUS, k, 0);
            if (k[0] == 0) throw new IllegalStateException(GLES30.glGetShaderInfoLog(sh));
            GLES30.glAttachShader(p, sh);
            GLES30.glDeleteShader(sh);
        }
        GLES30.glLinkProgram(p);
        int[] k = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, k, 0);
        if (k[0] == 0) throw new IllegalStateException(GLES30.glGetProgramInfoLog(p));
        prog = p;
        GLES30.glUseProgram(p);
        String[] n = {"bg", "fg", "dm"};
        for (int i = 0; i < 3; i++) GLES30.glUniform1i(GLES30.glGetUniformLocation(p, n[i]), i);
        GLES30.glGenTextures(3, tex, 0);
    }

    void size(int w, int h) { this.w = Math.max(1, w); this.h = Math.max(1, h); }

    boolean ready() { return any && s != EGL14.EGL_NO_SURFACE; }

    void load(Wall3d.Layers l) {
        if (prog == 0) return;
        any = l != null;
        if (l == null) return;
        iw = l.w;
        ih = l.h;
        sub = l.front != null;
        System.arraycopy(l.box, 0, box, 0, 4);
        image(0, l.back);
        if (!sub) return;
        image(1, l.front);
        bind(2, GLES30.GL_LINEAR);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, l.dw, l.dh, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(l.depth));
    }

    private void bind(int i, int min) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + i);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[i]);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, min);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    }

    private void image(int i, android.graphics.Bitmap b) {
        bind(i, GLES30.GL_LINEAR_MIPMAP_LINEAR);
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0);
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
    }

    /** Tetingkap yang menutup skrin ini, dengan lebihan untuk anjakan: tengah x, tengah y, lebar, tinggi (0..1). */
    float[] cover() {
        float a = (float) iw / ih, v = (float) w / h, m = Wall3d.REACH;
        // lebar ws: ws*(1+2m) <= 1 dan tinggi ws*a/v + 2*m*ws*a <= 1
        float ws = Math.min(1 / (1 + 2 * m), 1 / (a / v + 2 * m * a));
        return new float[] {0.5f, 0.5f, ws, ws * a / v};
    }

    /** `tx`,`ty`: condong -1..1 (y ke bawah). strength, blur 0..100. */
    void draw(float[] win, float tx, float ty, float zoom, int strength, int blur) {
        if (!ready()) return;
        GLES30.glViewport(0, 0, w, h);
        float k = Wall3d.REACH * strength / 100f * win[2];
        GLES30.glUniform4f(at("win"), win[0], win[1], win[2] / zoom, win[3] / zoom);
        GLES30.glUniform2f(at("t"), tx * k, ty * k * iw / ih);
        GLES30.glUniform4f(at("box"), box[0], box[1], box[2], box[3]);
        GLES30.glUniform1f(at("soft"), blur / 100f * (float) (Math.log(iw * win[2] / 45) / Math.log(2)));
        GLES30.glUniform1i(at("sub"), sub ? 1 : 0);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
        if (!EGL14.eglSwapBuffers(d, s)) Log.w(Wall3d.TAG, "swap 0x" + Integer.toHexString(EGL14.eglGetError()));
    }

    private final java.util.HashMap<String, Integer> locs = new java.util.HashMap<>();
    private int at(String n) { return locs.computeIfAbsent(n, x -> GLES30.glGetUniformLocation(prog, x)); }

    void closeSurface() {
        if (s == EGL14.EGL_NO_SURFACE) return;
        EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        EGL14.eglDestroySurface(d, s);
        s = EGL14.EGL_NO_SURFACE;
    }

    void close() {
        closeSurface();
        if (c != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(d, c);   // tekstur dan program turut dilepaskan
        c = EGL14.EGL_NO_CONTEXT;
        prog = 0;
        any = false;
        locs.clear();
        EGL14.eglReleaseThread();
    }
}
