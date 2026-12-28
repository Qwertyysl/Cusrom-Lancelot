package my.cusrom.assistant.wall;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import my.cusrom.assistant.R;
import my.cusrom.assistant.lock.LockStore;
import my.cusrom.assistant.lock.Subject;
import my.cusrom.assistant.ui.Ui;

/** Editor kertas dinding 3D: pilih foto, bingkai, betulkan subjek, kedalaman dan kabur; pratonton memakai pelukis sebenar. */
public final class Wall3dActivity extends Activity {
    private static final int PICK = 1, MAX = 3200, SMALL = 1200;
    private static final int MOVE = 0, ADD = 1, ERASE = 2;

    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Bitmap photo, small, mask;
    private int[] screen;
    private Stage stage;
    private TextView status, apply;
    private Ui.Chips tool, where;
    private int mode, load, strength, blur;
    private boolean busy, both;
    /** Bingkai pada foto: tengah dan zum (1 = menutup skrin). */
    private float cx = 0.5f, cy = 0.5f, zoom = 1;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        screen = LockStore.screen(this);
        SharedPreferences p = Wall3d.prefs(this);
        strength = p.getInt("strength", 60);
        blur = p.getInt("blur", 0);
        stage = new Stage(this);
        build();
        Uri u = getIntent().getData();
        if (u != null) open(u); else pick();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    private void build() {
        Ui.Pal p = Ui.pal(this);
        getWindow().setDecorFitsSystemWindows(false);
        if (!p.glass) getWindow().getDecorView().setBackgroundColor(p.bg);
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return WindowInsets.CONSUMED;
        });
        int d = Ui.dp(this, 12);
        LinearLayout.LayoutParams sp = land ? new LinearLayout.LayoutParams(0, -1, 0.8f) : new LinearLayout.LayoutParams(-1, 0, 1);
        sp.setMargins(d, d, d, d);
        if (stage.getParent() != null) ((android.view.ViewGroup) stage.getParent()).removeView(stage);
        root.addView(stage, sp);

        ScrollView sv = new ScrollView(this);
        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.VERTICAL);
        ctl.setPadding(d, 0, d, d);
        sv.addView(ctl);
        root.addView(sv, land ? new LinearLayout.LayoutParams(0, -1, 1) : new LinearLayout.LayoutParams(-1, -2));

        CharSequence was = status == null ? "" : status.getText();
        status = Ui.note(ctl, "");
        status.setText(was);
        LinearLayout g = Ui.group(ctl);
        tool = Ui.chips(g, getString(R.string.lockscr_tool), new String[] {getString(R.string.lockscr_move),
                getString(R.string.lockscr_add), getString(R.string.lockscr_erase)}, mode, i -> { mode = i; tool.select(i); stage.brush.invalidate(); });
        Ui.slider(g, getString(R.string.w3_strength), 100, strength, x -> x + "%", (x, end) -> { strength = x; stage.kick(); });
        Ui.slider(g, getString(R.string.w3_blur), 100, blur, x -> x + "%", (x, end) -> { blur = x; stage.kick(); });
        where = Ui.chips(g, getString(R.string.w3_where), new String[] {getString(R.string.w3_home), getString(R.string.w3_both)}, both ? 1 : 0,
                i -> { both = i == 1; where.select(i); });
        LinearLayout row = new LinearLayout(this);
        ctl.addView(row, new LinearLayout.LayoutParams(-1, -2));
        half(row, Ui.button(row, getString(R.string.lockscr_photo), Ui.BTN_TONAL, this::pick), 0);
        apply = Ui.button(row, getString(R.string.lockscr_apply), Ui.BTN_FILLED, this::apply);
        half(row, apply, d);
        enable();
        setTitle(R.string.w3_title);
        setContentView(root);
    }

    private static void half(LinearLayout row, View v, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.topMargin = Ui.dp(row.getContext(), 10);
        lp.setMarginStart(gap);
        v.setLayoutParams(lp);
    }

    private void enable() { apply.setAlpha(busy || photo == null ? 0.5f : 1f); }
    private void say(int res) { status.setText(res == 0 ? "" : getString(res)); }

    private void pick() {
        startActivityForResult(new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*"), PICK);
    }

    @Override protected void onActivityResult(int q, int r, Intent d) {
        super.onActivityResult(q, r, d);
        if (q != PICK) return;
        if (r == RESULT_OK && d != null && d.getData() != null) open(d.getData());
        else if (photo == null && !busy) finish();
    }

    private void open(Uri u) {
        int me = ++load;
        busy = true;
        enable();
        say(R.string.lockscr_finding);
        work.execute(() -> {
            Bitmap b = null, s = null;
            try {
                b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (dec, info, x) -> {
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                    float k = Math.min(1f, MAX / (float) Math.max(w, h));
                    dec.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)));
                    dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
                if (b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
                float k = Math.min(1f, SMALL / (float) Math.max(b.getWidth(), b.getHeight()));
                s = Bitmap.createScaledBitmap(b, Math.max(16, Math.round(b.getWidth() * k)), Math.max(16, Math.round(b.getHeight() * k)), true);
            } catch (Throwable t) { Log.w(Wall3d.TAG, "gambar", t); }
            final Bitmap full = b, sm = s;
            if (sm == null) {
                main.post(() -> { if (me == load && !isDestroyed()) { busy = false; enable(); say(R.string.lockscr_bad); } });
                return;
            }
            stage.show(sm.copy(Bitmap.Config.ARGB_8888, true), null);   // foto dahulu, lapisan kemudian
            byte[] m = Subject.find(this, sm);
            Bitmap k = Bitmap.createBitmap(sm.getWidth(), sm.getHeight(), Bitmap.Config.ARGB_8888);
            if (m != null) {
                int[] px = new int[m.length];
                for (int i = 0; i < px.length; i++) px[i] = (m[i] & 255) << 24;
                k.setPixels(px, 0, k.getWidth(), 0, 0, k.getWidth(), k.getHeight());
                stage.show(sm.copy(Bitmap.Config.ARGB_8888, true), m);
            }
            main.post(() -> {
                if (me != load || isDestroyed()) return;
                photo = full;
                small = sm;
                mask = k;
                float[] spot = Subject.place(m, sm.getWidth(), sm.getHeight());
                cx = spot == null ? 0.5f : spot[0];   // subjek di tengah skrin
                cy = 0.5f;
                zoom = 1;
                busy = false;
                enable();
                say(m == null ? R.string.w3_none : R.string.w3_found);
                stage.kick();
            });
        });
    }

    private void apply() {
        if (busy || photo == null) return;
        busy = true;
        enable();
        say(R.string.lockscr_applying);
        float[] v = stage.window(photo.getWidth() / (float) photo.getHeight());
        float[] win = {v[0] - v[2] / 2, v[1] - v[3] / 2, v[2], v[3]};
        Bitmap ph = photo, mk = mask;
        int st = strength, bl = blur;
        boolean all = both;
        work.execute(() -> {
            boolean ok = false;
            try {
                Wall3d.save(this, ph, mk, win, screen, st, bl);
                ok = Wall3d.set(this, all);
            } catch (Throwable t) { Log.w(Wall3d.TAG, "pasang", t); }
            final boolean done = ok, stored = Wall3d.still(this) != null;
            Log.i(Wall3d.TAG, "dipasang " + done);
            main.post(() -> {
                busy = false;
                if (isDestroyed()) return;
                enable();
                if (done) { Toast.makeText(this, R.string.w3_done, Toast.LENGTH_SHORT).show(); finish(); return; }
                say(R.string.w3_failed);
                // app tanpa keistimewaan (bukan dalam ROM): pemasang kertas dinding Android
                if (stored) try {
                    startActivity(new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                            .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, new ComponentName(this, Wall3dService.class)));
                } catch (android.content.ActivityNotFoundException ignored) { }
            });
        });
    }

    @Override protected void onResume() { super.onResume(); stage.live(true); }
    @Override protected void onPause() { stage.live(false); super.onPause(); }
    @Override protected void onDestroy() { super.onDestroy(); work.shutdown(); stage.end(); }

    /** Skrin potret kecil yang dilukis oleh Scene; condong datang daripada penderia dan ayunan perlahan. */
    @SuppressLint("ViewConstructor")
    private final class Stage extends FrameLayout implements TextureView.SurfaceTextureListener {
        private final HandlerThread th = new HandlerThread("pratonton-3d");
        private final Handler gl;
        private final Scene scene = new Scene();
        private final TextureView tex;
        private final FrameLayout phone;
        final View brush;
        private final Tilt tilt;
        private final ScaleGestureDetector pinch;
        private volatile Wall3d.Layers next;
        private volatile boolean live;
        private volatile float aspect = 1;
        private float x, y, lx, ly;
        private boolean two, dirty;

        Stage(Context c) {
            super(c);
            th.start();
            gl = new Handler(th.getLooper());
            tilt = new Tilt(c, gl, () -> { });
            phone = new FrameLayout(c);
            tex = new TextureView(c);
            tex.setSurfaceTextureListener(this);
            phone.addView(tex);
            brush = new View(c) {
                private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
                @Override protected void onDraw(Canvas k) {
                    if (mode == MOVE || mask == null) return;
                    p.setColorFilter(new PorterDuffColorFilter(Ui.pal(getContext()).primary & 0xFFFFFF | 0x80000000, PorterDuff.Mode.SRC_IN));
                    k.drawBitmap(mask, onPhone(), p);
                }
            };
            phone.addView(brush);
            float r = Ui.dp(c, 28);
            phone.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r); }
            });
            phone.setClipToOutline(true);
            phone.setBackgroundColor(0xFF101114);
            addView(phone, new LayoutParams(-1, -1, Gravity.CENTER));
            pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) { zoom *= d.getScaleFactor(); move(0, 0); return true; }
            });
        }

        // ------------------------------------------------------------- lapisan
        /** Thread kerja: `m` null = foto sahaja. */
        void show(Bitmap b, byte[] m) {
            float a = b.getWidth() / (float) b.getHeight();
            Wall3d.Layers l;
            try { l = Wall3d.make(b, m); } catch (RuntimeException e) { Log.w(Wall3d.TAG, "pratonton", e); return; }
            gl.post(() -> {
                aspect = a;
                next = l;
                if (scene.ready() || tex.isAvailable()) upload();
            });
        }

        private void upload() {
            if (next == null) return;
            scene.load(next);
            // salinan kekal: permukaan boleh dicipta semula bila skrin diputar
        }

        private void retouch() {
            Bitmap s = small.copy(Bitmap.Config.ARGB_8888, true);
            byte[] m = Wall3d.alpha(mask);
            int me = load;
            work.execute(() -> { if (me == load) show(s, m); else s.recycle(); });
        }

        // ------------------------------------------------------------- lukisan
        void kick() { brush.invalidate(); }

        void live(boolean on) {
            live = on;
            gl.post(() -> { if (on) tilt.start(); else tilt.stop(); });
            gl.removeCallbacks(tick);
            if (on) gl.post(tick);
        }

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!live) return;
                gl.postDelayed(this, 16);
                if (!scene.ready()) return;
                double t = android.os.SystemClock.uptimeMillis() / 1000.0;
                // ayunan kecil supaya kedalaman kelihatan walaupun telefon diam
                x += (tilt.x + 0.45f * (float) Math.sin(t * 1.3) - x) * 0.2f;
                y += (tilt.y + 0.25f * (float) Math.cos(t * 0.9) - y) * 0.2f;
                float[] w = window(aspect);
                boolean still = mode != MOVE;   // berus: lapisan tidak bergerak di bawah jari
                scene.draw(w, still ? 0 : clip(x), still ? 0 : clip(y), 1, strength, blur);
            }
        };

        private float clip(float v) { return Math.max(-1, Math.min(1, v)); }

        void end() { live = false; gl.post(() -> { tilt.stop(); scene.close(); if (next != null) next.recycle(); }); th.quitSafely(); }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) {
            gl.post(() -> { if (scene.open(s)) { scene.size(w, h); upload(); } });
        }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { gl.post(() -> scene.size(w, h)); }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture s) { }
        /** false: SurfaceTexture dilepaskan selepas EGL berhenti memakainya. */
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) {
            if (!gl.post(() -> { scene.closeSurface(); s.release(); })) s.release();
            return false;
        }

        // ------------------------------------------------------------- bingkai
        /** Tetingkap foto yang kelihatan (tengah x, tengah y, lebar, tinggi), dengan lebihan untuk anjakan. */
        float[] window(float a) {
            float v = screen[0] / (float) screen[1], m = Wall3d.REACH;
            float ws = Math.min(1 / (1 + 2 * m), 1 / (a / v + 2 * m * a)) / zoom, hs = ws * a / v;
            float mx = ws / 2 + ws * m, my = hs / 2 + ws * m * a;
            return new float[] {Math.max(mx, Math.min(1 - mx, cx)), Math.max(my, Math.min(1 - my, cy)), ws, hs};
        }

        /** Seret (piksel pratonton) dan kemaskan had. */
        private void move(float dx, float dy) {
            if (photo == null) return;
            zoom = Math.max(1, Math.min(5, zoom));
            float[] w = window(aspect);
            cx = w[0] - dx / Math.max(1, phone.getWidth()) * w[2];
            cy = w[1] - dy / Math.max(1, phone.getHeight()) * w[3];
            w = window(aspect);
            cx = w[0];
            cy = w[1];
            brush.invalidate();
        }

        /** Piksel topeng -> piksel pratonton. */
        private Matrix onPhone() {
            float[] w = window(aspect);
            Matrix m = new Matrix();
            m.setScale(1f / mask.getWidth(), 1f / mask.getHeight());
            m.postTranslate(w[2] / 2 - w[0], w[3] / 2 - w[1]);
            m.postScale(phone.getWidth() / w[2], phone.getHeight() / w[3]);
            return m;
        }

        private void paint(float px, float py) {
            Matrix inv = new Matrix();
            if (mask == null || !onPhone().invert(inv)) return;
            float[] p = {px - phone.getLeft(), py - phone.getTop(), lx - phone.getLeft(), ly - phone.getTop()};
            inv.mapPoints(p);
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            q.setColor(0xFF000000);
            q.setStrokeCap(Paint.Cap.ROUND);
            q.setStrokeWidth(inv.mapRadius(Ui.dp(getContext(), 22)));
            if (mode == ERASE) q.setBlendMode(BlendMode.CLEAR);
            new Canvas(mask).drawLine(p[2], p[3], p[0], p[1] + 0.01f, q);
            dirty = true;
            brush.invalidate();
        }

        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs), pw = Math.min(w, h * screen[0] / screen[1]);
            LayoutParams lp = (LayoutParams) phone.getLayoutParams();
            lp.width = pw;
            lp.height = pw * screen[1] / screen[0];
            super.onMeasure(ws, hs);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (photo == null || busy) return true;
            getParent().requestDisallowInterceptTouchEvent(true);
            if (mode == MOVE) pinch.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    two = false;
                    lx = e.getX();
                    ly = e.getY();
                    if (mode != MOVE) paint(lx, ly);
                    break;
                case MotionEvent.ACTION_POINTER_DOWN: two = true; break;
                case MotionEvent.ACTION_MOVE:
                    if (mode != MOVE) paint(e.getX(), e.getY());
                    else if (!two) move(e.getX() - lx, e.getY() - ly);
                    lx = e.getX();
                    ly = e.getY();
                    break;
                case MotionEvent.ACTION_UP:
                    if (dirty) { dirty = false; retouch(); }
                    break;
                default:
            }
            return true;
        }
    }
}
