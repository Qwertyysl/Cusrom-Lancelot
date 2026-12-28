package my.cusrom.assistant.lock;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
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
import my.cusrom.assistant.cc.GlassProvider;
import my.cusrom.assistant.ui.Ui;
import my.cusrom.glass.LockFace;

/**
 * Editor skrin kunci kaca: pilih gambar, gerak dan zum, subjek dikesan sendiri dan jatuh di hadapan jam; topengnya
 * boleh dibetulkan dengan jari. Pratonton memakai View jam yang sama dengan SystemUI.
 */
public final class LockScreenActivity extends Activity {
    private static final int PICK = 1, MAX = 2600, SMALL = 1000;
    private static final int MOVE = 0, ADD = 1, ERASE = 2;

    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Stage stage;
    private TextView status, apply;
    private Ui.Chips tool;
    private Bitmap photo, small, mask, cut;
    /** piksel gambar -> piksel skrin potret sebenar */
    private final Matrix at = new Matrix();
    private int[] screen;
    private int mode, load;
    private boolean subjectOn = true, busy;
    private float top, tall;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        screen = LockStore.screen(this);
        top = LockStore.prefs(this).getFloat("top", 0.165f);
        tall = LockStore.prefs(this).getFloat("tall", 0.25f);
        build();
        Uri u = getIntent().getData();
        if (u != null) open(u); else current();
    }

    private final android.content.BroadcastReceiver minute = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { stage.face.tick(); }
    };

    @Override protected void onStart() {
        super.onStart();
        android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        registerReceiver(minute, f);
        stage.face.tick();
    }

    @Override protected void onStop() { super.onStop(); unregisterReceiver(minute); }

    /** Putaran skrin: susun semula, gambar dan topeng kekal. */
    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
        refresh();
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
        stage = new Stage(this);
        int d = Ui.dp(this, 12);
        LinearLayout.LayoutParams sp = land ? new LinearLayout.LayoutParams(0, -1, 0.8f) : new LinearLayout.LayoutParams(-1, 0, 1);
        sp.setMargins(d, d, d, d);
        root.addView(stage, sp);

        ScrollView sv = new ScrollView(this);
        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.VERTICAL);
        ctl.setPadding(d, 0, d, d);
        sv.addView(ctl);
        root.addView(sv, land ? new LinearLayout.LayoutParams(0, -1, 1) : new LinearLayout.LayoutParams(-1, -2));

        status = Ui.note(ctl, "");
        LinearLayout g = Ui.group(ctl);
        tool = Ui.chips(g, getString(R.string.lockscr_tool), new String[] {getString(R.string.lockscr_move),
                getString(R.string.lockscr_add), getString(R.string.lockscr_erase)}, mode, i -> { mode = i; tool.select(i); });
        Ui.slider(g, getString(R.string.lockscr_height), 100, Math.round((tall - 0.12f) / 0.32f * 100), x -> x + "%", (x, end) -> {
            tall = 0.12f + 0.32f * x / 100f;
            stage.face.place(top, tall, false);
        });
        Ui.toggle(g, R.drawable.ic_m_person, getString(R.string.lockscr_front), null, subjectOn, on -> { subjectOn = on; stage.show(); });
        LinearLayout row = new LinearLayout(this);
        ctl.addView(row, new LinearLayout.LayoutParams(-1, -2));
        half(row, Ui.button(row, getString(R.string.lockscr_photo), Ui.BTN_TONAL, this::pick), 0);
        apply = Ui.button(row, getString(R.string.lockscr_apply), Ui.BTN_FILLED, this::apply);
        half(row, apply, d);
        if (LockStore.on(this)) Ui.button(ctl, getString(R.string.lockscr_off), Ui.BTN_TEXT, () -> {
            LockStore.setOn(this, false);
            finish();
        });
        setTitle(R.string.lockscr_title);
        setContentView(root);
    }

    private static void half(LinearLayout row, View v, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.topMargin = Ui.dp(row.getContext(), 10);
        lp.setMarginStart(gap);
        v.setLayoutParams(lp);
    }

    private void say(int res) { status.setText(res == 0 ? "" : getString(res)); }

    private void pick() {
        startActivityForResult(new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*"), PICK);
    }

    @Override protected void onActivityResult(int q, int r, Intent d) {
        super.onActivityResult(q, r, d);
        if (q == PICK && r == RESULT_OK && d != null && d.getData() != null) open(d.getData());
    }

    private void open(Uri u) {
        take(() -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (dec, info, s) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            float k = Math.min(1f, MAX / (float) Math.max(w, h));
            dec.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)));
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        }));
    }

    /** Mula dengan kertas dinding semasa. */
    private void current() {
        take(() -> {
            WallpaperManager wm = WallpaperManager.getInstance(this);
            Drawable d = wm.getDrawable(wm.getWallpaperId(WallpaperManager.FLAG_LOCK) > 0 ? WallpaperManager.FLAG_LOCK : WallpaperManager.FLAG_SYSTEM);
            if (d == null) d = wm.getBuiltInDrawable();
            int w = d.getIntrinsicWidth(), h = d.getIntrinsicHeight();
            if (w <= 0 || h <= 0) { w = screen[0]; h = screen[1]; }
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, w, h);
            d.draw(new Canvas(b));
            return b;
        });
    }

    private void take(java.util.concurrent.Callable<Bitmap> src) {
        int me = ++load;
        busy = true;
        say(R.string.lockscr_finding);
        work.execute(() -> {
            Bitmap b = null, s = null;
            try {
                b = src.call();
                if (b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
                float k = Math.min(1f, SMALL / (float) Math.max(b.getWidth(), b.getHeight()));
                s = Bitmap.createScaledBitmap(b, Math.max(16, Math.round(b.getWidth() * k)), Math.max(16, Math.round(b.getHeight() * k)), true);
            } catch (Throwable t) { Log.w("CusRomLock", "gambar", t); }
            final Bitmap full = b, sm = s;
            final Matrix was = new Matrix();
            main.post(() -> {
                if (me != load || isDestroyed()) return;
                if (full == null || sm == null) { busy = false; say(R.string.lockscr_bad); return; }
                photo = full;
                small = sm;
                mask = cut = null;
                fit();
                was.set(at);
                refresh();
            });
            byte[] m = sm == null ? null : Subject.find(this, sm);
            Bitmap k = sm == null ? null : bitmap(m, sm.getWidth(), sm.getHeight());
            float[] spot = sm == null ? null : Subject.place(m, sm.getWidth(), sm.getHeight());
            Bitmap[] more = null;
            try { more = spot == null ? null : taller(full, sm, m, k, spot); } catch (Throwable t) { Log.w("CusRomLock", "sambung", t); }
            final Bitmap[] add = more;
            main.post(() -> {
                if (me != load || isDestroyed() || k == null) return;
                mask = k;
                cut = null;
                boolean still = at.equals(was);
                if (add != null) {
                    int up = add[0].getHeight() - photo.getHeight();
                    at.preTranslate(0, -up);   // foto kekal di tempatnya; hanya ruang di atasnya bertambah
                    spot[1] = (spot[1] * photo.getHeight() + up) / add[0].getHeight();
                    photo = add[0];
                    small = add[1];
                    mask = add[2];
                }
                if (spot != null && still) frame(spot);   // belum digerakkan pengguna
                busy = false;
                boolean hides = m != null && covers() > 0.5f;
                if (hides && subjectOn) { subjectOn = false; build(); }
                say(m == null ? R.string.lockscr_none : hides ? R.string.lockscr_hides : R.string.lockscr_found);
                refresh();
            });
        });
    }

    /** Foto, versi kecil dan topeng dengan latar disambung ke atas, jika kepala terlalu dekat dengan tepi atas untuk jam. */
    private Bitmap[] taller(Bitmap full, Bitmap sm, byte[] m, Bitmap k, float[] spot) {
        if (Subject.cropped(m, sm.getWidth(), sm.getHeight())) return null;
        float[] v = cover();
        float z = Math.max((v[2] - v[0]) / full.getWidth(), (v[3] - v[1]) / full.getHeight());
        float need = (want() - v[1]) / z - spot[1] * full.getHeight(), unit = full.getHeight() / (float) sm.getHeight();
        int pad = (int) Math.ceil(Math.min(need, full.getHeight()) / unit);
        Bitmap s = pad < 2 ? null : Subject.above(sm, m, pad);
        if (s == null) return null;
        return new Bitmap[] {stack(s, full, Math.round(pad * unit)), stack(s, sm, pad), stack(null, k, pad)};
    }

    private static Bitmap stack(Bitmap top, Bitmap b, int pad) {
        Bitmap out = Bitmap.createBitmap(b.getWidth(), b.getHeight() + pad, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        if (top != null) c.drawBitmap(top, null, new android.graphics.Rect(0, 0, b.getWidth(), pad), new Paint(Paint.FILTER_BITMAP_FLAG));
        c.drawBitmap(b, 0, pad, null);
        return out;
    }

    /** Pecahan kawasan angka jam yang ditutup subjek. */
    private float covers() {
        if (mask == null) return 0;
        Matrix inv = new Matrix(), all = new Matrix();
        all.setScale(photo.getWidth() / (float) small.getWidth(), photo.getHeight() / (float) small.getHeight());
        all.postConcat(at);
        if (!all.invert(inv)) return 0;
        int hit = 0, n = 24;
        float[] p = new float[2];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            p[0] = screen[0] * (0.1f + 0.8f * (x + 0.5f) / n);
            p[1] = screen[1] * (top + tall * (y + 0.5f) / n);
            inv.mapPoints(p);
            int px = (int) p[0], py = (int) p[1];
            if (px >= 0 && py >= 0 && px < mask.getWidth() && py < mask.getHeight() && mask.getPixel(px, py) >>> 24 > 127) hit++;
        }
        return hit / (float) (n * n);
    }

    private static Bitmap bitmap(byte[] m, int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        if (m == null) return b;
        int[] px = new int[w * h];
        for (int i = 0; i < px.length; i++) px[i] = (m[i] & 255) << 24;
        b.setPixels(px, 0, w, 0, 0, w, h);
        return b;
    }

    /** Gambar mesti menutup kawasan yang dibesarkan sistem, bukan sekadar skrin. */
    private float[] cover() {
        float z = (LockStore.zoom() - 1) / 2;
        return new float[] {-screen[0] * z, -screen[1] * z, screen[0] * (1 + z), screen[1] * (1 + z)};
    }

    private void fit() {
        float[] v = cover();
        float k = Math.max((v[2] - v[0]) / photo.getWidth(), (v[3] - v[1]) / photo.getHeight());
        at.setScale(k, k);
        at.postTranslate((screen[0] - photo.getWidth() * k) / 2, (screen[1] - photo.getHeight() * k) / 2);
    }

    /** Kepala menutup kira-kira suku bawah jam. */
    private float want() { return (top + tall * 0.72f) * screen[1]; }

    /** Bingkai mula: subjek di tengah, kepalanya pada `want`, setakat yang dibenarkan foto. */
    private void frame(float[] spot) {
        float[] p = {spot[0] * photo.getWidth(), spot[1] * photo.getHeight()};
        at.mapPoints(p);
        at.postTranslate(screen[0] / 2f - p[0], want() - p[1]);
        clamp();
    }

    private void clamp() {
        float[] v = cover(), m = new float[9];
        at.getValues(m);
        float min = Math.max((v[2] - v[0]) / photo.getWidth(), (v[3] - v[1]) / photo.getHeight());
        float k = Math.max(min, Math.min(m[Matrix.MSCALE_X], min * 5));
        float x = Math.min(v[0], Math.max(v[2] - photo.getWidth() * k, m[Matrix.MTRANS_X]));
        float y = Math.min(v[1], Math.max(v[3] - photo.getHeight() * k, m[Matrix.MTRANS_Y]));
        at.setScale(k, k);
        at.postTranslate(x, y);
    }

    private void refresh() {
        stage.show();
        stage.glass();
        if (!busy && photo != null) stage.face.enter();
        apply.setAlpha(busy || photo == null ? 0.5f : 1f);
    }

    private void apply() {
        if (busy || photo == null) return;
        busy = true;
        say(R.string.lockscr_applying);
        Bitmap ph = photo, mk = subjectOn && mask != null ? mask : null;
        Matrix m = new Matrix(at);
        LockStore.place(this, top, tall);
        work.execute(() -> {
            boolean ok = false;
            try { LockStore.apply(getApplicationContext(), ph, mk, m); ok = true; } catch (Throwable t) { Log.w("CusRomLock", "pasang", t); }
            final boolean done = ok;
            main.post(() -> {
                busy = false;
                if (isDestroyed()) return;
                if (done) { Toast.makeText(this, R.string.lockscr_done, Toast.LENGTH_SHORT).show(); finish(); }
                else say(R.string.lockscr_failed);
            });
        });
    }

    @Override protected void onDestroy() { super.onDestroy(); work.shutdown(); }

    /** Skrin potret kecil: gambar, kemudian jam dengan subjek di hadapannya. */
    @SuppressLint("ViewConstructor")
    private final class Stage extends FrameLayout {
        final LockFace face;
        private final View pic;
        private final FrameLayout phone;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final ScaleGestureDetector pinch;
        private float lx, ly;
        private boolean two;

        Stage(Context c) {
            super(c);
            phone = new FrameLayout(c);
            pic = new View(c) {
                @Override protected void onDraw(Canvas k) { if (photo != null) k.drawBitmap(photo, view(false), paint); }
            };
            phone.addView(pic);
            face = new LockFace(c);
            face.place(top, tall, false);
            phone.addView(face);
            float r = Ui.dp(c, 28);
            phone.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r); }
            });
            phone.setClipToOutline(true);
            phone.setBackgroundColor(0xFF101114);
            addView(phone, new LayoutParams(-1, -1, Gravity.CENTER));
            pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    float s = toScreen();
                    at.postScale(d.getScaleFactor(), d.getScaleFactor(), (d.getFocusX() - phone.getLeft()) * s, (d.getFocusY() - phone.getTop()) * s);
                    clamp();
                    show();
                    return true;
                }
            });
        }

        private float toScreen() { return screen[0] / (float) Math.max(1, phone.getWidth()); }

        /** Gambar (atau versi kecilnya) -> piksel pratonton. */
        private Matrix view(boolean sm) {
            Matrix m = new Matrix();
            if (sm) m.setScale(photo.getWidth() / (float) small.getWidth(), photo.getHeight() / (float) small.getHeight());
            m.postConcat(at);
            m.postScale(1 / toScreen(), 1 / toScreen());
            return m;
        }

        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
            int pw = Math.min(w, h * screen[0] / screen[1]);
            LayoutParams lp = (LayoutParams) phone.getLayoutParams();
            lp.width = pw;
            lp.height = pw * screen[1] / screen[0];
            super.onMeasure(ws, hs);
        }

        @Override protected void onSizeChanged(int w, int h, int a, int b) { super.onSizeChanged(w, h, a, b); post(this::show); }

        void show() {
            if (photo == null) return;
            if (cut == null && mask != null) cut = Subject.cut(small, mask, null);
            face.subject(subjectOn ? cut : null, view(true));
            pic.invalidate();
        }

        void glass() {
            if (photo == null) return;
            Bitmap b = Bitmap.createBitmap(screen[0] / 4, screen[1] / 4, Bitmap.Config.ARGB_8888);
            Matrix m = new Matrix(at);
            m.postScale(0.25f, 0.25f);
            new Canvas(b).drawBitmap(photo, m, paint);
            try { face.wall(GlassProvider.glassOf(getContext(), b)); } catch (Throwable t) { Log.w("CusRomLock", "kaca", t); }
        }

        private void brush(float x, float y) {
            if (mask == null) return;
            Matrix inv = new Matrix();
            if (!view(true).invert(inv)) return;
            float[] p = {x - phone.getLeft(), y - phone.getTop(), lx - phone.getLeft(), ly - phone.getTop()};
            inv.mapPoints(p);
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            q.setColor(0xFF000000);
            q.setStrokeCap(Paint.Cap.ROUND);
            q.setStrokeWidth(inv.mapRadius(Ui.dp(getContext(), 22)));
            if (mode == ERASE) q.setBlendMode(android.graphics.BlendMode.CLEAR);
            new Canvas(mask).drawLine(p[2], p[3], p[0], p[1] + 0.01f, q);
            cut = Subject.cut(small, mask, cut);
            show();
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (photo == null) return true;
            getParent().requestDisallowInterceptTouchEvent(true);
            if (mode == MOVE) pinch.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    two = false;
                    lx = e.getX();
                    ly = e.getY();
                    if (mode != MOVE) brush(lx, ly);
                    break;
                case MotionEvent.ACTION_POINTER_DOWN: two = true; break;
                case MotionEvent.ACTION_MOVE:
                    if (mode != MOVE) brush(e.getX(), e.getY());
                    else if (!two) {
                        at.postTranslate((e.getX() - lx) * toScreen(), (e.getY() - ly) * toScreen());
                        clamp();
                        show();
                    }
                    lx = e.getX();
                    ly = e.getY();
                    break;
                case MotionEvent.ACTION_UP: glass(); break;
                default:
            }
            return true;
        }
    }
}
