package my.cusrom.glass.sysui;

import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.AttributeSet;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import com.android.systemui.scrim.ScrimView;
import my.cusrom.glass.LockFace;

/**
 * Jam kaca skrin kunci dalam SystemUI. apkglass.py menukar nama kelas ScrimView dalam super_notification_shade.xml
 * kepada kelas ini (nama mesti 36 aksara); kelakuan scrim tidak berubah. Yang bernama scrim_behind meletakkan LockFace
 * tepat di bawah dirinya: di atas kertas dinding, di bawah notifikasi, dan malap bersama kertas dinding.
 *
 * Kecuali kelas induk, SystemUI disentuh melalui nama sumber dan reflection. Sebarang ralat = jam Android kembali.
 * Jika SystemUI mati tiga kali tidak lama selepas lapisan dipasang, lapisan tidak dipasang lagi sehingga pengguna
 * memilih semula dalam CusRom Assistant.
 */
public final class ScrimGlassView extends ScrimView {
    private static final String TAG = "CusRomLock", KEY = "cusrom_lock", TRY = "cusrom_lock_try", CAPABLE = "cusrom_lock_capable";
    private static final String[] DATE = {"date_smartspace_view", "date_smartspace_view_large", "weather_smartspace_view",
            "weather_smartspace_view_large", "keyguard_slice_view"};
    private static final int MAX_TRY = 3;
    private static final long ALIVE_MS = 20_000, RETRY_MS = 10_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final int[] hidden = new int[DATE.length + 2];
    private boolean host, started, loading, again;
    private long loadAt;
    private LockFace face;
    private ViewGroup keyguard;
    private PowerManager power;
    private Bitmap subject;
    private Rect box;
    private int[] screen;
    private float top, tall;
    private int subjectW = -1;

    public ScrimGlassView(Context c, AttributeSet a) { super(c, a); }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!started) main.post(this::start);
    }

    private ContentResolver cr() { return getContext().getContentResolver(); }

    private void start() {
        if (started) return;
        started = true;
        try {
            host = getId() != NO_ID && "scrim_behind".equals(getResources().getResourceEntryName(getId()));
            if (!host) return;
            Class<?> ids = Class.forName("com.android.systemui.plugins.keyguard.ui.clocks.ClockViewIds");
            hidden[0] = clock(ids, "LOCKSCREEN_CLOCK_VIEW_LARGE");
            hidden[1] = clock(ids, "LOCKSCREEN_CLOCK_VIEW_SMALL");
            for (int i = 0; i < DATE.length; i++) hidden[i + 2] = id(DATE[i]);
            View k = getRootView().findViewById(id("keyguard_root_view"));
            if (!(k instanceof ViewGroup) || !(getParent() instanceof FrameLayout)) throw new IllegalStateException("susun atur lain");
            keyguard = (ViewGroup) k;
            power = getContext().getSystemService(PowerManager.class);

            cr().registerContentObserver(Settings.Global.getUriFor(KEY), false, new ContentObserver(main) {
                @Override public void onChange(boolean self) { reload(); }
            });
            IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
            f.addAction(Intent.ACTION_TIME_CHANGED);
            f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            f.addAction(Intent.ACTION_USER_UNLOCKED);
            getContext().registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    if (Intent.ACTION_USER_UNLOCKED.equals(i.getAction())) reload();
                    else if (face != null) face.tick();
                }
            }, f, Context.RECEIVER_NOT_EXPORTED);
            WallpaperManager.getInstance(getContext()).addOnColorsChangedListener((c, which) -> reload(), main);
            getViewTreeObserver().addOnPreDrawListener(() -> { follow(); return true; });
            if (Settings.Global.getInt(cr(), CAPABLE, 0) != 1) Settings.Global.putInt(cr(), CAPABLE, 1);
            reload();
        } catch (Throwable t) { fail("mula", t); }
    }

    private static int clock(Class<?> ids, String name) throws ReflectiveOperationException {
        java.lang.reflect.Field f = ids.getDeclaredField(name);
        f.setAccessible(true);
        return f.getInt(null);
    }

    private int id(String name) { return getResources().getIdentifier(name, "id", "com.android.systemui"); }

    // ---------------------------------------------------------------- data
    private void reload() {
        if (!host) return;
        if (loading) { again = true; return; }   // tetapan bertukar semasa memuat: muat sekali lagi selepas ini
        try {
            if (Settings.Global.getInt(cr(), KEY, 0) == 0) { remove(); return; }
            if (Settings.Global.getInt(cr(), TRY, 0) >= MAX_TRY) { Log.w(TAG, "dimatikan selepas ralat berulang"); return; }
        } catch (Throwable t) { fail("tetapan", t); return; }
        loading = true;
        loadAt = SystemClock.elapsedRealtime();
        new Thread(() -> {
            Bundle d = null;
            Bitmap s = null;
            try {
                d = cr().call("my.cusrom.assistant.glass", "lock", null, null);
                if (d != null) {
                    d.setClassLoader(Bitmap.class.getClassLoader());
                    ParcelFileDescriptor p = d.getParcelable("subject", ParcelFileDescriptor.class);
                    if (p != null) try (ParcelFileDescriptor q = p) {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inPreferredConfig = Bitmap.Config.HARDWARE;
                        s = BitmapFactory.decodeFileDescriptor(q.getFileDescriptor(), null, o);
                    }
                }
            } catch (Throwable t) { Log.w(TAG, "belum sedia: " + t); d = null; }
            final Bundle data = d;
            final Bitmap cut = s;
            main.post(() -> {
                loading = false;
                if (again) { again = false; reload(); return; }
                if (data != null) try { show(data, cut); } catch (Throwable t) { fail("pasang", t); }
            });
        }, "cusrom-lock").start();
    }

    private void show(Bundle d, Bitmap cut) {
        if (Settings.Global.getInt(cr(), KEY, 0) == 0) { remove(); return; }
        top = d.getFloat("top", 0.165f);
        tall = d.getFloat("tall", 0.25f);
        box = d.getParcelable("box", Rect.class);
        screen = d.getIntArray("screen");
        subject = box == null || screen == null ? null : cut;
        subjectW = -1;
        if (face == null) {
            int tries = Settings.Global.getInt(cr(), TRY, 0);
            Settings.Global.putInt(cr(), TRY, tries + 1);
            main.postDelayed(() -> {
                try { Settings.Global.putInt(cr(), TRY, 0); } catch (Throwable t) { Log.w(TAG, "tetapan", t); }
            }, ALIVE_MS);
            LockFace f = new LockFace(getContext());
            f.setVisibility(INVISIBLE);
            FrameLayout p = (FrameLayout) getParent();
            p.addView(f, p.indexOfChild(this), new FrameLayout.LayoutParams(-1, -1));
            face = f;
        }
        face.wall(d.getParcelable("wall", Bitmap.class));
        Log.i(TAG, "jam kaca dipasang, subjek " + (subject != null));
        invalidate();
    }

    private void remove() {
        LockFace f = face;
        face = null;
        subject = null;
        if (f != null) {
            if (f.getParent() instanceof ViewGroup) ((ViewGroup) f.getParent()).removeView(f);
            stock(1f);
        }
    }

    private void fail(String where, Throwable t) {
        Log.w(TAG, where, t);
        try { remove(); } catch (Throwable u) { Log.w(TAG, "buang", u); }
        host = false;
    }

    // ---------------------------------------------------------------- setiap bingkai tetingkap
    /** Jam dan tarikh Android tetap mengira susun atur notifikasi; hanya lukisannya disorok. */
    private void stock(float a) {
        for (int i : hidden) {
            View v = i == 0 ? null : keyguard.findViewById(i);
            if (v != null && v.getTransitionAlpha() != a) v.setTransitionAlpha(a);
        }
    }

    private void follow() {
        LockFace f = face;
        if (f == null) return;
        try {
            if (f.broken()) throw new IllegalStateException("lukisan");
            float a = keyguard.getAlpha();
            // paparan ambien: LightRevealScrim hitam di atas lapisan ini, jadi jam Android (di atasnya) yang dipakai
            boolean awake = power.isInteractive();
            boolean on = awake && keyguard.getVisibility() == VISIBLE && a > 0.01f;
            if (f.getVisibility() != (on ? VISIBLE : INVISIBLE)) f.setVisibility(on ? VISIBLE : INVISIBLE);
            if (!on) {
                if (!awake) stock(1f);
                return;
            }
            if (f.getAlpha() != a) f.setAlpha(a);
            stock(0f);
            int w = f.getWidth(), h = f.getHeight();
            if (w == 0 || h == 0) return;
            if (subjectW != w) {
                subjectW = w;
                // kertas dinding landskap dipotong berlainan, jadi subjek hanya untuk potret
                boolean fit = subject != null && w < h && Math.abs(h * screen[0] - w * screen[1]) < 4 * screen[1];
                Matrix m = new Matrix();
                if (fit) {
                    m.setTranslate(box.left, box.top);
                    m.postScale(w / (float) screen[0], w / (float) screen[0]);
                }
                f.subject(fit ? subject : null, m);
            }
            View small = keyguard.findViewById(hidden[1]), large = keyguard.findViewById(hidden[0]);
            boolean compact = small != null && small.getVisibility() == VISIBLE && small.getHeight() > 0
                    && (large == null || large.getVisibility() != VISIBLE);
            if (compact) {
                // ada notifikasi: angka muat dalam ruang jam kecil Android, tarikh di atasnya
                float day = Math.min(w, h) * 0.1f, y = keyguard.getTop() + small.getTop() + day;
                f.place(y / h, (small.getHeight() - day) / h, true);
            } else f.place(top, tall, true);
        } catch (Throwable t) { fail("ikut", t); }
    }

    @Override public void onScreenStateChanged(int state) {
        super.onScreenStateChanged(state);
        if (!host || state != SCREEN_STATE_ON) return;
        if (face != null) { face.tick(); face.enter(); }
        else if (SystemClock.elapsedRealtime() - loadAt > RETRY_MS) reload();
    }
}
