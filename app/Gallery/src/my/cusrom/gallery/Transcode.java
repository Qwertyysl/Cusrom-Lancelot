package my.cusrom.gallery;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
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
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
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

/** Potong dan mampat video: salin terus tanpa hilang kualiti, atau nyahkod -> GPU (kecilkan) -> kod semula dengan pengekod cip (HEVC, H.264 sebagai sandaran). */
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
        /** Had bingkai sesaat; 0 = ikut asal. */
        int fps;
        /** H.264 untuk peranti lama, walaupun failnya lebih besar. */
        boolean avc;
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

    private static final String HEVC = MediaFormat.MIMETYPE_VIDEO_HEVC, AVC = MediaFormat.MIMETYPE_VIDEO_AVC;
    /** Pengekod HEVC pada cip; "" = tiada atau pernah gagal. Pengekod HEVC perisian terlalu perlahan untuk dipakai. */
    private static volatile String hevc;

    static boolean hevc() {
        String n = hevc;
        if (n == null) {
            n = "";
            for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                // CI tiada cip MediaTek: `setprop log.tag.GalUjiHevc VERBOSE` membenarkan pengekod perisian supaya laluan ini diuji
                if (!i.isEncoder() || !i.isHardwareAccelerated() && !Log.isLoggable("GalUjiHevc", Log.VERBOSE)) continue;
                for (String t : i.getSupportedTypes()) if (t.equalsIgnoreCase(HEVC) && n.isEmpty()) n = i.getName();
            }
            hevc = n;
        }
        return !n.isEmpty();
    }

    /** Saiz bingkai hasil. Sisi panjang digenapkan kepada 16: blok pengekod MediaTek. */
    private static int[] size(Info i, int side) {
        double k = Math.min(1, (double) side / Math.min(i.w, i.h));
        if (k == 1) return new int[] {i.w & ~1, i.h & ~1};
        int a = Math.max(16, (int) Math.round(Math.max(i.w, i.h) * k / 16) * 16);
        return i.w >= i.h ? new int[] {a, side} : new int[] {side, a};
    }

    static int fps(Info i, int cap) { return cap > 0 ? Math.min(cap, i.fps) : i.fps; }

    /** Kadar bit: 2.2 Mbps HEVC untuk 720p 30 fps, ikut piksel dan kadar bingkai; sentiasa di bawah fail asal. */
    static int rate(Info i, int side, int cap, boolean avc) {
        int[] z = size(i, side);
        double r = 2.2e6 * Math.pow(z[0] * z[1] / 921600.0, 0.75) * Math.pow(Math.max(1, fps(i, cap) / 30.0), 0.5);
        if (avc || !hevc()) r *= 1.6;
        return (int) (i.bits > 0 ? Math.min(r, i.bits * 0.8) : r);
    }

    static void run(Context c, Job j, FileDescriptor out, Progress p) throws Exception {
        if (j.side == 0) { mux(c, j, out, p, null); return; }
        if (!j.avc && hevc()) {
            try { mux(c, j, out, p, hevc); return; }
            catch (Stopped e) { throw e; }
            catch (Exception e) {
                Log.w(Media.TAG, "HEVC gagal, guna H.264", e);
                hevc = "";
                Os.ftruncate(out, 0);
                Os.lseek(out, 0, OsConstants.SEEK_SET);
            }
        }
        mux(c, j, out, p, "");
    }

    /** codec: null = salin terus, "" = H.264, lain = nama pengekod HEVC. */
    private static void mux(Context c, Job j, FileDescriptor out, Progress p, String codec) throws Exception {
        MediaMuxer m = new MediaMuxer(out, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        boolean ok = false;
        try {
            if (codec == null) copy(c, j, m, p); else encode(c, j, m, p, codec);
            ok = true;
        } finally {
            try { m.stop(); } catch (IllegalStateException e) { if (ok) throw e; }
            m.release();
        }
    }

    /** Pengekod yang sudah dikonfigurasi. Tetapan pilihan digugurkan satu demi satu jika pemandu menolaknya. */
    private static MediaCodec encoder(String name, int w, int h, int fps, int rate) throws Exception {
        Exception last = null;
        for (int t = 0; t < 3; t++) {
            MediaFormat o = MediaFormat.createVideoFormat(name.isEmpty() ? AVC : HEVC, w, h);
            o.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            o.setInteger(MediaFormat.KEY_BIT_RATE, rate);
            o.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            o.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 5);
            if (t < 2) {
                o.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
                o.setInteger(MediaFormat.KEY_PRIORITY, 1);   // bukan masa nyata: secepat yang cip mampu
            }
            if (t < 1 && name.isEmpty()) {
                o.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh);
                o.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel42);
            }
            MediaCodec e = name.isEmpty() ? MediaCodec.createEncoderByType(AVC) : MediaCodec.createByCodecName(name);
            try {
                e.configure(o, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                return e;
            } catch (IllegalArgumentException | IllegalStateException x) {
                e.release();
                last = x;
                Log.w(Media.TAG, "tetapan pengekod " + t + " ditolak: " + x);
            }
        }
        throw last;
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

    private static void encode(Context c, Job j, MediaMuxer m, Progress p, String codec) throws Exception {
        MediaExtractor x = new MediaExtractor(), ax = null;
        MediaCodec dec = null, enc = null;
        Gl gl = null;
        try {
            x.setDataSource(c, j.uri, null);
            int v = track(x, "video/");
            MediaFormat f = x.getTrackFormat(v);
            Info in = info(c, j.uri, Store.size(c, j.uri));
            int[] z = size(in, j.side);
            int w = z[0], h = z[1], rate = rate(in, j.side, j.fps, codec.isEmpty());
            enc = encoder(codec, w, h, fps(in, j.fps), rate);
            long t0 = System.nanoTime(), step = j.fps > 0 ? 1_000_000L / j.fps : 0, next = 0;
            int seen = 0, kept = 0;
            gl = new Gl(enc.createInputSurface(), w, h, w * 10 < in.w * 9);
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
                        long t = bi.presentationTimeUs - j.from;
                        boolean end = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0, show = bi.size > 0 && t >= 0 && bi.presentationTimeUs <= j.to;
                        if (show) {
                            seen++;
                            p.at((float) t / Math.max(1, j.to - j.from));
                            // ikut cap masa, bukan kadar yang ditulis dalam fail; kelonggaran suku bingkai untuk video yang tidak sekata
                            if (step > 0) { if (t + step / 4 < next) show = false; else next = Math.max(next + step, t); }
                        }
                        dec.releaseOutputBuffer(i, show);
                        if (show) { kept++; gl.draw(t * 1000); }
                        if (end) { enc.signalEndOfInputStream(); eos = true; }
                    } else if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) moved = true;
                }
                // Kosongkan SEMUA hasil pengekod sebelum bingkai seterusnya: jika penimbal keluarannya penuh, eglSwapBuffers
                // menunggu selama-lamanya kerana thread ini juga yang perlu mengosongkannya.
                while (!done) {
                    int i = enc.dequeueOutputBuffer(bi, moved ? 0 : 2000);
                    if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        Log.i(Media.TAG, "pengekod " + enc.getName() + " " + enc.getOutputFormat());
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
            long ms = Math.max(1, (System.nanoTime() - t0) / 1_000_000);
            Log.i(Media.TAG, "mampat " + in.w + "x" + in.h + " -> " + w + "x" + h + " " + rate / 1000 + " kbps, bingkai " + kept + "/" + seen + ", " + ms + " ms, "
                    + seen * 1000L / ms + " fps, " + (j.to - j.from) / 100 / ms / 10f + "x masa sebenar");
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
        private final int prog, uM, uD;
        private final float dx, dy;
        private final float[] mtx = new float[16];

        Gl(Surface target, int w, int h, boolean shrink) throws IOException {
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
            shader(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external:require\nprecision highp float;varying vec2 t;uniform samplerExternalOES s;uniform vec4 d;void main(){gl_FragColor="
                    // purata empat titik bila mengecil: tepi tidak bergerigi, jadi pengekod tidak membazir bit
                    + (shrink ? "(texture2D(s,t+d.xy+d.zw)+texture2D(s,t+d.xy-d.zw)+texture2D(s,t-d.xy+d.zw)+texture2D(s,t-d.xy-d.zw))*0.25;}" : "texture2D(s,t);}"));
            GLES20.glBindAttribLocation(prog, 0, "p");
            GLES20.glLinkProgram(prog);
            int[] k = new int[1];
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, k, 0);
            if (k[0] == 0) throw new IOException("gl " + GLES20.glGetProgramInfoLog(prog));
            uM = GLES20.glGetUniformLocation(prog, "m");
            uD = GLES20.glGetUniformLocation(prog, "d");
            dx = 0.25f / w;
            dy = 0.25f / h;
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
            GLES20.glUniform4f(uD, mtx[0] * dx, mtx[1] * dx, mtx[4] * dy, mtx[5] * dy);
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
