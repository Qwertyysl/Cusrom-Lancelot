package my.cusrom.gallery;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Potong dan mampat video: salin terus tanpa hilang kualiti, atau nyahkod -> GPU (kecilkan) -> kod semula H.264. */
final class Transcode {
    static final class Stopped extends IOException { Stopped() { super("dibatalkan"); } }

    interface Progress { void at(float p); boolean stop(); }

    /** Masa dalam mikrosaat; turn = putaran tambahan. */
    static final class Job {
        Uri uri;
        long from, to;
        boolean mute;
        int turn;
        /** Sisi pendek baharu; 0 = salin terus. */
        int side;
    }

    static final class Info { int w, h, rot, fps; long dur, bits; boolean audio; }

    private Transcode() { }

    private static int track(MediaExtractor x, String kind) {
        for (int i = 0; i < x.getTrackCount(); i++) {
            String m = x.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (m != null && m.startsWith(kind)) return i;
        }
        return -1;
    }

    private static int get(MediaFormat f, String k, int d) {
        try { return f.containsKey(k) ? f.getInteger(k) : d; } catch (ClassCastException e) { return Math.round(f.getFloat(k)); }
    }

    static Info info(Context c, Uri u, long size) throws IOException {
        MediaExtractor x = new MediaExtractor();
        try {
            x.setDataSource(c, u, null);
            int v = track(x, "video/");
            if (v < 0) throw new IOException("tiada video");
            MediaFormat f = x.getTrackFormat(v);
            Info i = new Info();
            i.w = f.getInteger(MediaFormat.KEY_WIDTH);
            i.h = f.getInteger(MediaFormat.KEY_HEIGHT);
            i.rot = get(f, MediaFormat.KEY_ROTATION, 0);
            i.fps = Math.max(1, Math.min(120, get(f, MediaFormat.KEY_FRAME_RATE, 30)));
            i.dur = f.containsKey(MediaFormat.KEY_DURATION) ? f.getLong(MediaFormat.KEY_DURATION) : 0;
            i.audio = track(x, "audio/") >= 0;
            i.bits = i.dur > 0 ? size * 8_000_000L / i.dur : 0;
            return i;
        } finally { x.release(); }
    }

    /** Bitrate H.264 untuk sisi pendek ini; tidak pernah lebih daripada fail asal. */
    static int rate(Info i, int side) {
        double base = side >= 1080 ? 8e6 : side >= 720 ? 4e6 : 1.8e6;
        double r = base * Math.min(2, Math.max(1, i.fps / 30.0));
        return (int) (i.bits > 0 ? Math.min(r, i.bits * 0.9) : r);
    }

    static void run(Context c, Job j, FileDescriptor out, Progress p) throws Exception {
        MediaMuxer m = new MediaMuxer(out, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        boolean ok = false;
        try {
            if (j.side == 0) copy(c, j, m, p); else encode(c, j, m, p);
            ok = true;
        } finally {
            try { m.stop(); } catch (IllegalStateException e) { if (ok) throw e; }
            m.release();
        }
    }

    private static final int BUF = 4 << 20;

    private static int flags(MediaExtractor x) { return (x.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0; }

    private static void copy(Context c, Job j, MediaMuxer m, Progress p) throws Exception {
        MediaExtractor x = new MediaExtractor();
        try {
            x.setDataSource(c, j.uri, null);
            int v = track(x, "video/"), a = j.mute ? -1 : track(x, "audio/");
            MediaFormat vf = x.getTrackFormat(v);
            int mv = m.addTrack(vf), ma = a >= 0 ? m.addTrack(x.getTrackFormat(a)) : -1;
            m.setOrientationHint((get(vf, MediaFormat.KEY_ROTATION, 0) + j.turn) % 360);
            x.selectTrack(v);
            x.seekTo(j.from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            long base = Math.max(0, x.getSampleTime());
            if (a >= 0) { x.selectTrack(a); x.seekTo(base, MediaExtractor.SEEK_TO_PREVIOUS_SYNC); }
            m.start();
            ByteBuffer b = ByteBuffer.allocateDirect(Math.max(BUF, get(vf, MediaFormat.KEY_MAX_INPUT_SIZE, 0)));
            MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
            while (true) {
                if (p.stop()) throw new Stopped();
                int n = x.readSampleData(b, 0);
                if (n < 0) break;
                long t = x.getSampleTime();
                if (t > j.to + 1_000_000) break;
                if (t >= base && t <= j.to) {
                    boolean vid = x.getSampleTrackIndex() == v;
                    i.set(0, n, t - base, flags(x));
                    m.writeSampleData(vid ? mv : ma, b, i);
                    if (vid) p.at((float) (t - base) / Math.max(1, j.to - base));
                }
                x.advance();
            }
        } finally { x.release(); }
    }

    private static void encode(Context c, Job j, MediaMuxer m, Progress p) throws Exception {
        MediaExtractor x = new MediaExtractor(), ax = null;
        MediaCodec dec = null, enc = null;
        Gl gl = null;
        try {
            x.setDataSource(c, j.uri, null);
            int v = track(x, "video/");
            MediaFormat f = x.getTrackFormat(v);
            Info in = info(c, j.uri, Store.size(c, j.uri));
            double k = Math.min(1, (double) j.side / Math.min(in.w, in.h));
            int w = (int) Math.round(in.w * k / 2) * 2, h = (int) Math.round(in.h * k / 2) * 2;
            MediaFormat o = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
            o.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            o.setInteger(MediaFormat.KEY_BIT_RATE, rate(in, j.side));
            o.setInteger(MediaFormat.KEY_FRAME_RATE, in.fps);
            o.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            enc.configure(o, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            gl = new Gl(enc.createInputSurface(), w, h);
            enc.start();
            f.setInteger(MediaFormat.KEY_ROTATION, 0);   // putaran kekal sebagai tag pada fail
            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            dec.configure(f, gl.input, null, 0);
            dec.start();
            x.selectTrack(v);
            x.seekTo(j.from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            MediaFormat af = null;
            if (!j.mute) {
                ax = new MediaExtractor();
                ax.setDataSource(c, j.uri, null);
                int a = track(ax, "audio/");
                if (a >= 0) { af = ax.getTrackFormat(a); ax.selectTrack(a); ax.seekTo(j.from, MediaExtractor.SEEK_TO_CLOSEST_SYNC); }
            }
            m.setOrientationHint((in.rot + j.turn) % 360);
            int mv = -1, ma = -1;
            boolean fed = false, eos = false, done = false;
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo(), ai = new MediaCodec.BufferInfo();
            ByteBuffer ab = ByteBuffer.allocateDirect(1 << 20);
            long idle = System.nanoTime();
            while (!done) {
                if (p.stop()) throw new Stopped();
                boolean moved = false;
                if (!fed) {
                    int i = dec.dequeueInputBuffer(0);
                    if (i >= 0) {
                        int n = x.readSampleData(dec.getInputBuffer(i), 0);
                        long t = x.getSampleTime();
                        if (n < 0 || t > j.to + 500_000) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true; }
                        else { dec.queueInputBuffer(i, 0, n, t, 0); x.advance(); }
                        moved = true;
                    }
                }
                if (!eos) {
                    int i = dec.dequeueOutputBuffer(bi, 0);
                    if (i >= 0) {
                        moved = true;
                        boolean end = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0, show = bi.size > 0 && bi.presentationTimeUs >= j.from && bi.presentationTimeUs <= j.to;
                        dec.releaseOutputBuffer(i, show);
                        if (show) { gl.draw((bi.presentationTimeUs - j.from) * 1000); p.at((float) (bi.presentationTimeUs - j.from) / Math.max(1, j.to - j.from)); }
                        if (end) { enc.signalEndOfInputStream(); eos = true; }
                    } else if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) moved = true;
                }
                // Kosongkan SEMUA hasil pengekod sebelum bingkai seterusnya: jika penimbal keluarannya penuh, eglSwapBuffers
                // menunggu selama-lamanya kerana thread ini juga yang perlu mengosongkannya.
                while (!done) {
                    int i = enc.dequeueOutputBuffer(bi, moved ? 0 : 5000);
                    if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        mv = m.addTrack(enc.getOutputFormat());
                        if (af != null) ma = m.addTrack(af);
                        m.start();
                        moved = true;
                        continue;
                    }
                    if (i < 0) break;
                    moved = true;
                    if (bi.size > 0 && (bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (ma >= 0) audio(ax, ab, ai, m, ma, j, bi.presentationTimeUs);
                        m.writeSampleData(mv, enc.getOutputBuffer(i), bi);
                    }
                    done = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    enc.releaseOutputBuffer(i, false);
                }
                if (moved) idle = System.nanoTime(); else if (System.nanoTime() - idle > 10_000_000_000L) throw new IOException("kodek tergantung");
            }
            if (ma >= 0) audio(ax, ab, ai, m, ma, j, Long.MAX_VALUE);
        } finally {
            if (dec != null) try { dec.stop(); } catch (IllegalStateException ignored) { } finally { dec.release(); }
            if (enc != null) try { enc.stop(); } catch (IllegalStateException ignored) { } finally { enc.release(); }
            if (gl != null) gl.close();
            x.release();
            if (ax != null) ax.release();
        }
    }

    /** Salin bunyi asal sehingga masa `until` supaya video dan bunyi berselang-seli dalam fail. */
    private static void audio(MediaExtractor x, ByteBuffer b, MediaCodec.BufferInfo i, MediaMuxer m, int track, Job j, long until) {
        while (true) {
            long t = x.getSampleTime();
            if (t < 0 || t > j.to || t - j.from > until) return;
            int n = x.readSampleData(b, 0);
            if (n < 0) return;
            if (t >= j.from) { i.set(0, n, t - j.from, flags(x)); m.writeSampleData(track, b, i); }
            x.advance();
        }
    }

    /** Lukis bingkai penyahkod (tekstur luaran) ke permukaan pengekod. */
    private static final class Gl implements AutoCloseable {
        private static final int RECORDABLE = 0x3142;
        private EGLDisplay d = EGL14.EGL_NO_DISPLAY;
        private EGLContext c = EGL14.EGL_NO_CONTEXT;
        private EGLSurface s = EGL14.EGL_NO_SURFACE;
        private final Surface target;
        private final SurfaceTexture st;
        final Surface input;
        private final HandlerThread th = new HandlerThread("gal-gl");
        private final Semaphore ready = new Semaphore(0);
        private final int prog, uM;
        private final float[] mtx = new float[16];

        Gl(Surface target, int w, int h) throws IOException {
            this.target = target;
            d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] v = new int[2];
            if (!EGL14.eglInitialize(d, v, 0, v, 1)) throw new IOException("egl");
            EGLConfig[] cf = new EGLConfig[1];
            int[] n = new int[1];
            EGL14.eglChooseConfig(d, new int[] {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, RECORDABLE, 1, EGL14.EGL_NONE}, 0, cf, 0, 1, n, 0);
            if (n[0] == 0) throw new IOException("egl config");
            c = EGL14.eglCreateContext(d, cf[0], EGL14.EGL_NO_CONTEXT, new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            s = EGL14.eglCreateWindowSurface(d, cf[0], target, new int[] {EGL14.EGL_NONE}, 0);
            if (!EGL14.eglMakeCurrent(d, s, s, c)) throw new IOException("egl current");
            prog = GLES20.glCreateProgram();
            shader(GLES20.GL_VERTEX_SHADER, "attribute vec2 p;uniform mat4 m;varying vec2 t;void main(){gl_Position=vec4(p*2.0-1.0,0.0,1.0);t=(m*vec4(p,0.0,1.0)).xy;}");
            shader(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external:require\nprecision mediump float;varying vec2 t;uniform samplerExternalOES s;void main(){gl_FragColor=texture2D(s,t);}");
            GLES20.glBindAttribLocation(prog, 0, "p");
            GLES20.glLinkProgram(prog);
            int[] k = new int[1];
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, k, 0);
            if (k[0] == 0) throw new IOException("gl " + GLES20.glGetProgramInfoLog(prog));
            uM = GLES20.glGetUniformLocation(prog, "m");
            GLES20.glUseProgram(prog);
            GLES20.glViewport(0, 0, w, h);
            GLES20.glGenTextures(1, k, 0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k[0]);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            FloatBuffer q = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
            q.put(new float[] {0, 0, 1, 0, 0, 1, 1, 1}).position(0);
            GLES20.glEnableVertexAttribArray(0);
            GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, q);
            quad = q;
            th.start();
            st = new SurfaceTexture(k[0]);
            st.setOnFrameAvailableListener(x -> ready.release(), new Handler(th.getLooper()));
            input = new Surface(st);
        }

        /** Dirujuk supaya penimbal bucu tidak dikutip semasa GL memakainya. */
        private final FloatBuffer quad;

        private void shader(int type, String src) throws IOException {
            int s = GLES20.glCreateShader(type);
            GLES20.glShaderSource(s, src);
            GLES20.glCompileShader(s);
            int[] k = new int[1];
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, k, 0);
            if (k[0] == 0) throw new IOException("gl " + GLES20.glGetShaderInfoLog(s));
            GLES20.glAttachShader(prog, s);
        }

        void draw(long ns) throws Exception {
            if (!ready.tryAcquire(10, TimeUnit.SECONDS)) throw new IOException("bingkai tidak tiba");
            st.updateTexImage();
            st.getTransformMatrix(mtx);
            GLES20.glUniformMatrix4fv(uM, 1, false, mtx, 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            EGLExt.eglPresentationTimeANDROID(d, s, ns);
            if (!EGL14.eglSwapBuffers(d, s)) throw new IOException("egl swap");
        }

        @Override public void close() {
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(d, s);
            EGL14.eglDestroyContext(d, c);
            EGL14.eglReleaseThread();
            input.release();
            st.release();
            target.release();
            th.quitSafely();
        }
    }
}
