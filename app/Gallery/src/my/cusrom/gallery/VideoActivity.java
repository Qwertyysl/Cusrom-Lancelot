package my.cusrom.gallery;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.text.format.Formatter;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** Editor video: potong masa, senyap, putar dan kecilkan. */
public class VideoActivity extends Tool {
    private static final int[] SIDES = {0, 1080, 720, 480};
    private Media.Item it;
    private Transcode.Info info;
    private TextureView tv;
    private Surface surface;
    private MediaPlayer mp;
    private boolean ready, mute, smooth, avc;
    private int turn, side;
    private Trim trim;
    private TextView note;
    private ImageView play;
    private volatile boolean stop, running;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Uri d = getIntent().getData();
        if (d == null) { finish(); return; }
        it = Media.foreign(this, d, getIntent().getType());
        List<Media.Item> l = Media.around(this, d);
        if (l != null) for (Media.Item i : l) if (i.uri.equals(d)) it = i;
        tv = new TextureView(this);
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { surface = new Surface(t); player(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { shape(); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { release(); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { }
        });
        stage.addView(tv);
        stage.setOnClickListener(v -> toggle());
        play = u.icon(R.drawable.ic_play, R.string.play, v -> toggle());
        play.setBackground(u.press(u.pane(0x8C1C1C22, u.dp(32)), u.dp(32)));
        stage.addView(play, new FrameLayout.LayoutParams(u.dp(64), u.dp(64), Gravity.CENTER));
        trim = new Trim(this);
        trim.setContentDescription(getString(R.string.trim));
        note = u.label("", 13, u.sub, false);
        note.setGravity(Gravity.CENTER);
        tabs.setVisibility(View.GONE);
        fillTop();
        new Thread(() -> {
            try {
                Transcode.Info i = Transcode.info(this, d, it.size > 0 ? it.size : Store.size(this, d));
                ui.post(() -> {
                    if (isDestroyed()) return;
                    info = i;
                    trim.length(i.dur);
                    if (getIntent().getBooleanExtra("small", false)) {
                        int s = Math.min(i.w, i.h);
                        side = s >= 720 ? 720 : 480;
                    }
                    shape();
                    fillPanel();
                });
                strip(i);
            } catch (Exception e) {
                Log.w(Media.TAG, "editor video", e);
                ui.post(() -> { u.toast(R.string.cannot_open); finish(); });
            }
        }, "gal-video").start();
    }

    private void strip(Transcode.Info i) {
        try (MediaMetadataRetriever r = new MediaMetadataRetriever()) {
            r.setDataSource(this, it.uri);
            for (int k = 0; k < Trim.N && !isDestroyed(); k++) {
                Bitmap b = r.getScaledFrameAtTime(i.dur * k / Trim.N, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160);
                final int at = k;
                if (b != null) ui.post(() -> trim.frame(at, b));
            }
        } catch (Exception e) { Log.w(Media.TAG, "jalur video", e); }
    }

    @Override protected boolean dirty() { return info != null && (trim.cut() || mute || turn != 0); }
    @Override protected void onPause() { super.onPause(); if (mp != null && ready && mp.isPlaying()) toggle(); }
    @Override protected void onDestroy() { stop = true; release(); super.onDestroy(); }

    // ------------------------------------------------------------------ main
    private void release() {
        ui.removeCallbacks(tick);
        if (mp != null) mp.release();
        mp = null;
        ready = false;
        if (surface != null) surface.release();
        surface = null;
    }

    private void player() {
        try {
            mp = new MediaPlayer();
            mp.setDataSource(this, it.uri);
            mp.setSurface(surface);
            mp.setOnPreparedListener(m -> { ready = true; shape(); m.seekTo(trim.from() / 1000, MediaPlayer.SEEK_CLOSEST); sound(); });
            mp.setOnCompletionListener(m -> { m.seekTo(trim.from() / 1000, MediaPlayer.SEEK_CLOSEST); icon(false); });
            mp.setOnErrorListener((m, a, c) -> { ready = false; return true; });
            mp.prepareAsync();
        } catch (Exception e) { Log.w(Media.TAG, "main", e); }
    }

    private void sound() { if (mp != null) mp.setVolume(mute ? 0 : 1, mute ? 0 : 1); }

    private void icon(boolean on) {
        play.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(getString(on ? R.string.pause : R.string.play));
        play.animate().alpha(on ? 0 : 1).setStartDelay(on ? 500 : 0).setDuration(150);
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void toggle() {
        if (mp == null || !ready) return;
        if (mp.isPlaying()) { mp.pause(); icon(false); return; }
        long t = mp.getCurrentPosition() * 1000L;
        if (t < trim.from() || t > trim.to() - 150_000) mp.seekTo(trim.from() / 1000, MediaPlayer.SEEK_CLOSEST);
        mp.start();
        icon(true);
        ui.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (mp == null || !ready || !mp.isPlaying()) return;
            long t = mp.getCurrentPosition() * 1000L;
            trim.head(t);
            if (t >= trim.to()) { mp.pause(); mp.seekTo(trim.from() / 1000, MediaPlayer.SEEK_CLOSEST); icon(false); trim.head(trim.from()); return; }
            ui.postDelayed(this, 40);
        }
    };

    /** Nisbah betul, termasuk putaran tambahan. MediaPlayer sudah memutar mengikut tag fail. */
    private void shape() {
        if (info == null || tv.getWidth() == 0) return;
        float w = info.rot % 180 == 0 ? info.w : info.h, h = info.rot % 180 == 0 ? info.h : info.w, tw = tv.getWidth(), th = tv.getHeight();
        boolean s = turn % 180 != 0;
        float k = Math.min(tw / (s ? h : w), th / (s ? w : h));
        Matrix m = new Matrix();
        m.postScale(w * k / tw, h * k / th, tw / 2, th / 2);
        m.postRotate(turn, tw / 2, th / 2);
        tv.setTransform(m);
    }

    // ------------------------------------------------------------------ UI
    @Override protected void fillTop() {
        top.addView(u.icon(R.drawable.ic_close, R.string.cancel, v -> leave()));
        top.addView(space());
        top.addView(save(v -> store()));
    }

    private void fillPanel() {
        panel.removeAllViews();
        LinearLayout c = column();
        if (trim.getParent() != null) ((LinearLayout) trim.getParent()).removeView(trim);
        if (note.getParent() != null) ((LinearLayout) note.getParent()).removeView(note);
        c.addView(trim, new LinearLayout.LayoutParams(-1, u.dp(64)));
        LinearLayout r = strip(c);
        if (info.audio) r.addView(u.pill(getString(R.string.mute), mute, v -> { mute = !mute; sound(); fillPanel(); }), gap(this));
        r.addView(u.icon(R.drawable.ic_rotate, R.string.rotate, v -> { turn = (turn + 90) % 360; shape(); }));
        int own = Math.min(info.w, info.h);
        for (int s : SIDES) {
            if (s != 0 && s > own) continue;
            r.addView(u.pill(s == 0 ? getString(R.string.original) : s + "p", side == s, v -> { side = s; fillPanel(); }), gap(this));
        }
        if (side != 0 && (info.fps > 33 || Transcode.hevc())) {
            LinearLayout q = strip(c);
            if (info.fps > 33) q.addView(u.pill("30 fps", !smooth, v -> { smooth = !smooth; fillPanel(); }), gap(this));
            if (Transcode.hevc()) q.addView(u.pill(getString(R.string.compat), avc, v -> { avc = !avc; fillPanel(); }), gap(this));
        }
        note.setMinHeight(u.dp(24));
        c.addView(note, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(c);
        estimate();
    }

    private void estimate() {
        if (info == null) return;
        long d = trim.to() - trim.from(), bits = side == 0 ? info.bits : Transcode.rate(info, side, smooth ? 0 : 30, avc) + (mute || !info.audio ? 0 : 160_000);
        note.setText(Media.time(d / 1000) + "  ·  ~" + Formatter.formatShortFileSize(this, bits * d / 8_000_000L)
                + (side == 0 ? "  ·  " + getString(trim.cut() ? R.string.no_loss_cut : R.string.no_loss) : ""));
    }

    @Override protected void cancel() { stop = true; }

    private void store() {
        if (info == null || running) return;
        if (!dirty() && side == 0) { finish(); return; }
        if (mp != null && ready && mp.isPlaying()) toggle();
        stop = false;
        running = true;
        busy(R.string.saving, 0);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Transcode.Job j = new Transcode.Job();
        j.uri = it.uri;
        j.from = trim.from();
        j.to = trim.to();
        j.mute = mute;
        j.turn = turn;
        j.side = side;
        j.fps = smooth ? 0 : 30;
        j.avc = avc;
        new Thread(() -> {
            Uri o = null;
            boolean cut = false;
            long t0 = System.currentTimeMillis();
            try {
                o = Store.begin(this, Store.base(it.name) + (j.side == 0 ? "_edit" : "_" + j.side + "p") + ".mp4", "video/mp4", it);
                try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(o, "rw")) {
                    Transcode.run(this, j, fd.getFileDescriptor(), new Transcode.Progress() {
                        private long last;
                        @Override public void at(float p) {
                            long n = System.currentTimeMillis();
                            if (n - last < 120) return;
                            last = n;
                            ui.post(() -> { if (running) busy(R.string.saving, Math.min(1, p)); });
                        }
                        @Override public boolean stop() { return stop; }
                    });
                }
                Store.done(this, o);
                Log.i(Media.TAG, "video " + j.side + "p siap " + (System.currentTimeMillis() - t0) + " ms, " + Store.size(this, o) + " bait");
            } catch (Throwable e) {
                cut = e instanceof Transcode.Stopped;
                if (!cut) Log.w(Media.TAG, "video", e);
                if (o != null) Store.drop(this, o);
                o = null;
            }
            final Uri r = o;
            final long n = o == null || j.side == 0 || it.size <= 0 ? 0 : Store.size(this, o);
            final boolean c = cut;
            ui.post(() -> {
                running = false;
                if (isDestroyed()) return;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                busy(0, 0);
                if (r == null) { if (!c) u.toast(R.string.not_saved); return; }
                if (n > 0) android.widget.Toast.makeText(this, getString(R.string.compressed, Formatter.formatShortFileSize(this, it.size), Formatter.formatShortFileSize(this, n)), android.widget.Toast.LENGTH_LONG).show();
                else u.toast(R.string.saved);
                setResult(RESULT_OK, new Intent().setData(r));
                finish();
            });
        }, "gal-transcode").start();
    }

    // ------------------------------------------------------------------ jalur masa
    private final class Trim extends View {
        static final int N = 8;
        private final Bitmap[] f = new Bitmap[N];
        private long len = 1, a, b = 1, at;
        private int grab;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Path clip = new Path();

        Trim(Context c) { super(c); }

        void length(long us) { len = Math.max(1, us); a = at = 0; b = len; invalidate(); }
        void frame(int i, Bitmap m) { f[i] = m; invalidate(); }
        void head(long t) { at = t; invalidate(); }
        long from() { return a; }
        long to() { return b; }
        boolean cut() { return a > 0 || b < len; }

        private float x(long t) { float m = u.dp(20); return m + (getWidth() - 2 * m) * t / len; }

        @Override protected void onDraw(Canvas c) {
            float t = u.dp(6), h = getHeight() - u.dp(6), l = x(0), r = x(len), w = (r - l) / N;
            c.save();
            clip.reset();
            clip.addRoundRect(new RectF(l, t, r, h), u.dp(10), u.dp(10), Path.Direction.CW);
            c.clipPath(clip);
            c.drawColor(0xFF2A2A2F);
            for (int i = 0; i < N; i++) {
                if (f[i] == null) continue;
                float k = Math.max(w / f[i].getWidth(), (h - t) / f[i].getHeight());
                c.save();
                c.clipRect(l + i * w, t, l + (i + 1) * w, h);
                c.translate(l + (i + 0.5f) * w - f[i].getWidth() * k / 2, (t + h) / 2 - f[i].getHeight() * k / 2);
                c.scale(k, k);
                c.drawBitmap(f[i], 0, 0, p);
                c.restore();
            }
            p.setColor(0xA8000000);
            p.setStyle(Paint.Style.FILL);
            c.drawRect(l, t, x(a), h, p);
            c.drawRect(x(b), t, r, h, p);
            c.restore();
            float g = u.dp(14);
            p.setColor(u.accent);
            c.drawRoundRect(x(a) - g, t, x(a), h, u.dp(6), u.dp(6), p);
            c.drawRoundRect(x(b), t, x(b) + g, h, u.dp(6), u.dp(6), p);
            c.drawRect(x(a) - 1, t, x(b) + 1, t + u.dp(3), p);
            c.drawRect(x(a) - 1, h - u.dp(3), x(b) + 1, h, p);
            p.setColor(u.ink);
            for (float q : new float[] {x(a) - g / 2, x(b) + g / 2}) c.drawRoundRect(q - u.dp(1), (t + h) / 2 - u.dp(8), q + u.dp(1), (t + h) / 2 + u.dp(8), 2, 2, p);
            p.setColor(0xFFFFFFFF);
            float q = Math.max(x(a), Math.min(x(b), x(at)));
            c.drawRoundRect(q - u.dp(1.5f), u.dp(2), q + u.dp(1.5f), getHeight() - u.dp(2), u.dp(2), u.dp(2), p);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    getParent().requestDisallowInterceptTouchEvent(true);
                    float da = Math.abs(x - x(a) + u.dp(7)), db = Math.abs(x - x(b) - u.dp(7)), t = u.dp(26);
                    grab = da < t && da <= db ? 1 : db < t ? 2 : 3;
                    if (mp != null && ready && mp.isPlaying()) toggle();
                }
                case MotionEvent.ACTION_MOVE -> { }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { move(x); grab = 0; estimate(); return true; }
                default -> { return true; }
            }
            move(x);
            return true;
        }

        private void move(float x) {
            float m = u.dp(20);
            long t = (long) Math.max(0, Math.min(len, (x - m) / (getWidth() - 2 * m) * len)), min = Math.min(len, 500_000);
            if (grab == 1) a = at = Math.max(0, Math.min(t, b - min));
            else if (grab == 2) b = at = Math.min(len, Math.max(t, a + min));
            else if (grab == 3) at = Math.max(a, Math.min(b, t));
            if (grab != 0 && mp != null && ready) mp.seekTo(at / 1000, MediaPlayer.SEEK_CLOSEST);
            estimate();
            invalidate();
        }
    }
}
