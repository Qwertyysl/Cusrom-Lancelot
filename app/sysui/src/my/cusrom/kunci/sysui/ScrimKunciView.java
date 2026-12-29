package my.cusrom.kunci.sysui;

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
import my.cusrom.kunci.Jam;
import my.cusrom.kunci.Muka;
import my.cusrom.kunci.Wijet;

/**
 * Jam skrin kunci CusRom dalam SystemUI. repack/gantikelas.py menukar nama kelas ScrimView dalam super_notification_shade.xml
 * kepada kelas ini (nama mesti 36 aksara); kelakuan scrim tidak berubah. Yang bernama scrim_behind meletakkan Muka
 * tepat di bawah dirinya: di atas kertas dinding, di bawah notifikasi, dan malap bersama kertas dinding.
 *
 * Kecuali kelas induk, SystemUI disentuh melalui nama sumber dan reflection. Sebarang ralat = jam Android kembali.
 * Jika SystemUI mati tiga kali tidak lama selepas lapisan dipasang, lapisan tidak dipasang lagi sehingga pengguna
 * memilih semula dalam CusRom Assistant.
 */
public final class ScrimKunciView extends ScrimView {
    private static final String TAG = "CusRomKunci", KEY = "cusrom_lock", TRY = "cusrom_lock_try", CAPABLE = "cusrom_lock_capable", CFG = "cusrom_lock_cfg";
    private static final String[] DATE = {"date_smartspace_view", "date_smartspace_view_large", "weather_smartspace_view",
            "weather_smartspace_view_large", "keyguard_slice_view"};
    private static final int MAX_TRY = 3;
    private static final long ALIVE_MS = 20_000, RETRY_MS = 10_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final int[] hidden = new int[DATE.length + 2];
    private boolean host, started, loading, again;
    private long loadAt;
    private Muka face;
    private Naik naik;
    private Wijet wijet;
    private AppWijet appWijet;
    private boolean naikGagal, wijetGagal, wijetMuat;
    private long wijetPada;
    private int gembokW = -1, idGembok;
    private float dasarKad;
    private final android.graphics.RectF kotakJam = new android.graphics.RectF();
    private volatile Context pakej;
    private int bawahJam, bawahJamW = -1;
    private ViewGroup keyguard;
    private PowerManager power;
    private Bitmap subject;
    private volatile android.content.res.AssetManager aset;
    private Rect box;
    private int[] screen;
    private int subjectW = -1;

    public ScrimKunciView(Context c, AttributeSet a) { super(c, a); }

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
            idGembok = id("device_entry_icon_view");
            power = getContext().getSystemService(PowerManager.class);

            cr().registerContentObserver(Settings.Global.getUriFor(KEY), false, new ContentObserver(main) {
                @Override public void onChange(boolean self) { reload(); }
            });
            cr().registerContentObserver(Settings.Global.getUriFor(CFG), false, new ContentObserver(main) {
                @Override public void onChange(boolean self) { tetapan(); }
            });
            IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
            f.addAction(Intent.ACTION_TIME_CHANGED);
            f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            f.addAction(Intent.ACTION_USER_UNLOCKED);
            f.addAction(Intent.ACTION_BATTERY_CHANGED);
            f.addAction(android.app.AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED);
            getContext().registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    String a = String.valueOf(i.getAction());
                    if (a.equals(Intent.ACTION_USER_UNLOCKED)) { reload(); return; }
                    // tiada kerja jika skrin kunci tidak dilihat: data dibaca semula setiap kali skrin hidup
                    if (wijet != null && face != null && face.getVisibility() == VISIBLE) isiWijet(20_000);
                    if (face != null && !a.equals(Intent.ACTION_BATTERY_CHANGED)) face.detik();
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
            Bitmap s = null, kl = null, ko = null;
            try {
                d = cr().call("my.cusrom.assistant.kunci", "lock", null, null);
                if (d != null) {
                    pakej = getContext().createPackageContext("my.cusrom.assistant", 0);
                    aset = pakej.getAssets();
                    d.setClassLoader(Bitmap.class.getClassLoader());
                    s = gambar(d, "subject");
                    kl = gambar(d, "kabur_latar");
                    ko = gambar(d, "kabur_objek");
                }
            } catch (Throwable t) { Log.w(TAG, "belum sedia: " + t); d = null; }
            final Bundle data = d;
            final Bitmap cut = s, kabur = kl, kaburObjek = ko;
            main.post(() -> {
                loading = false;
                if (again) { again = false; reload(); return; }
                if (data != null) try { show(data, cut); if (face != null) face.salinanKabur(kabur, kaburObjek); } catch (Throwable t) { fail("pasang", t); }
            });
        }, "cusrom-lock").start();
    }

    private static Bitmap gambar(Bundle d, String kunci) throws java.io.IOException {
        ParcelFileDescriptor p = d.getParcelable(kunci, ParcelFileDescriptor.class);
        if (p == null) return null;
        try (ParcelFileDescriptor q = p) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.HARDWARE;
            return BitmapFactory.decodeFileDescriptor(q.getFileDescriptor(), null, o);
        }
    }

    private void show(Bundle d, Bitmap cut) {
        if (Settings.Global.getInt(cr(), KEY, 0) == 0) { remove(); return; }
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
            Muka f = new Muka(getContext(), aset);
            f.setVisibility(INVISIBLE);
            FrameLayout p = (FrameLayout) getParent();
            p.addView(f, p.indexOfChild(this), new FrameLayout.LayoutParams(-1, -1));
            face = f;
        }
        if (naik == null && !naikGagal) try {
            View t = getRootView().findViewById(id("notification_stack_scroller"));
            Naik n = new Naik(getContext(), (ViewGroup) t, getRootView().findViewById(id("keyguard_indication_area")));
            FrameLayout p = (FrameLayout) getParent();
            p.addView(n, new FrameLayout.LayoutParams(-1, -1));
            naik = n;
        } catch (Throwable t) { gagalNaik(t); }
        face.jam(Jam.dari(d.getBundle("jam")));
        if (naik != null && !wijetGagal) try {
            if (wijet == null) {
                Wijet v = new Wijet(getContext(), pakej);
                v.setVisibility(INVISIBLE);
                FrameLayout p = (FrameLayout) getParent();
                p.addView(v, p.indexOfChild(face) + 1, new FrameLayout.LayoutParams(-1, -1));
                wijet = v;
            }
            Wijet.Pilihan q = Wijet.Pilihan.dari(d.getBundle("wijet"));
            susunApp(q);
            wijet.pilihan(q);
            isiWijet(0);
        } catch (Throwable t) { gagalWijet(t); }
        bawahJamW = -1;
        Log.i(TAG, "jam dipasang, objek " + (subject != null));
        invalidate();
    }

    /** Notifikasi kembali ke tempat Android; jam kekal. */
    private void gagalNaik(Throwable t) {
        Log.w(TAG, "notifikasi", t);
        naikGagal = true;
        buangNaik();
        buangWijet();
        if (face != null) { face.kabur(0); face.tepi(false); }
    }

    private void buangNaik() {
        Naik n = naik;
        naik = null;
        if (n == null) return;
        n.lepas();
        if (n.getParent() instanceof ViewGroup) ((ViewGroup) n.getParent()).removeView(n);
    }

    /** Widget sahaja yang hilang; jam dan notifikasi kekal. */
    private void gagalWijet(Throwable t) {
        Log.w(TAG, "widget", t);
        wijetGagal = true;
        buangWijet();
    }

    /** Editor meminta halaman tetapan bagi satu widget app ("minta"), atau memulangkannya ("lupa"). */
    private void tetapan() {
        String s = Settings.Global.getString(cr(), CFG);
        String[] q = s == null ? new String[0] : s.split("\n");
        if (q.length < 2 || !q[1].startsWith(Wijet.APP)) return;
        Bundle b = new Bundle();
        try {
            if (q[0].equals("lupa")) { AppWijet.lupa(getContext(), q[1]); return; }
            b = AppWijet.minta(getContext(), q[1]);
        } catch (Throwable t) { Log.w(TAG, "tetapan widget", t); }
        final Bundle hasil = b;
        new Thread(() -> {
            try { cr().call("my.cusrom.assistant.kunci", "tetap", q[1], hasil); } catch (RuntimeException e) { Log.w(TAG, "tetapan widget", e); }
        }, "cusrom-tetap").start();
    }

    /** Widget app lain; kegagalannya tidak menyentuh widget kita. */
    private void susunApp(Wijet.Pilihan q) {
        boolean ada = false;
        for (String s : q.kad) ada |= s.startsWith(Wijet.APP);
        try {
            if (appWijet == null && ada) {
                appWijet = new AppWijet(getContext());
                FrameLayout p = (FrameLayout) getParent();
                p.addView(appWijet, p.indexOfChild(wijet) + 1, new FrameLayout.LayoutParams(-1, -1));
            }
            if (appWijet != null) wijet.app(appWijet.susun(q.kad));
        } catch (Throwable t) { gagalApp(t); }
    }

    private void gagalApp(Throwable t) {
        Log.w(TAG, "app widget", t);
        buangApp();
        if (wijet != null) wijet.app(java.util.Collections.emptySet());
    }

    private void buangApp() {
        AppWijet v = appWijet;
        appWijet = null;
        if (v == null) return;
        try { v.sorok(); } catch (Throwable t) { Log.w(TAG, "app widget", t); }
        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
    }

    private void buangWijet() {
        buangApp();
        Wijet v = wijet;
        wijet = null;
        if (v != null && v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
    }

    /** Baca data widget di belakang, paling kerap sekali setiap `jarak` ms. */
    private void isiWijet(long jarak) {
        long t = SystemClock.elapsedRealtime();
        if (wijet == null || wijetMuat || wijetPada != 0 && t - wijetPada < jarak) return;
        wijetMuat = true;
        wijetPada = t;
        Context c = getContext();
        new Thread(() -> {
            Bundle b = null;
            try {
                b = cr().call("my.cusrom.assistant.kunci", "wijet", null, null);
                if (b == null) b = new Bundle();
                Wijet.tempatan(c, b);
                // ikut tetapan Android untuk kandungan sulit di skrin kunci
                if (c.getSystemService(android.app.KeyguardManager.class).isDeviceSecure()
                        && Settings.Secure.getInt(cr(), "lock_screen_allow_private_notifications", 1) == 0) b.remove("acara");
            } catch (Throwable e) { Log.w(TAG, "data widget: " + e); }
            final Bundle data = b;
            main.post(() -> {
                wijetMuat = false;
                if (data != null && wijet != null) try { wijet.data(data); } catch (Throwable e) { gagalWijet(e); }
            });
        }, "cusrom-widget").start();
    }

    private final Rect gembok = new Rect();

    /** Hanya kedudukan susun atur: gembok beranimasi dan pudar semasa dibuka. */
    private Rect gembok() {
        View g = idGembok == 0 ? null : keyguard.findViewById(idGembok);
        if (naik != null) naik.mangga = g;
        if (g == null || g.getVisibility() == GONE || g.getHeight() == 0) gembok.setEmpty();
        else gembok.set(keyguard.getLeft() + g.getLeft(), keyguard.getTop() + g.getTop(), keyguard.getLeft() + g.getRight(), keyguard.getTop() + g.getBottom());
        return gembok;
    }

    /** Kedudukan ikut jam, ikon notifikasi dan gembok Android; p: kad notifikasi naik. */
    private void ikutWijet(int w, int h, float a, float p) {
        Wijet v = wijet;
        if (v.rosak()) throw new IllegalStateException("lukisan widget");
        if (v.getVisibility() != VISIBLE) { v.setVisibility(VISIBLE); v.masuk(); }
        if (v.getAlpha() != a) v.setAlpha(a);
        float dasar = naik.atasIkon();
        v.letak(kotakJam, dasar, naik.tengah(), naik.lebar());
        v.naik(p);
        if (appWijet != null) try { appWijet.ikut(v, a, p); } catch (Throwable t) { gagalApp(t); }
        if (gembokW != w || dasarKad != dasar && naik.tenang()) { gembokW = w; dasarKad = dasar; Log.i(TAG, "widget " + w + "x" + h + ", dasar " + Math.round(dasar)); }
    }

    private void remove() {
        buangNaik();
        buangWijet();
        Muka f = face;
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
        Muka f = face;
        if (f == null) return;
        try {
            if (f.rosak()) throw new IllegalStateException("lukisan");
            float a = keyguard.getAlpha();
            // paparan ambien: LightRevealScrim hitam di atas lapisan ini, jadi jam Android (di atasnya) yang dipakai
            boolean awake = power.isInteractive();
            boolean on = awake && keyguard.getVisibility() == VISIBLE && a > 0.01f;
            if (f.getVisibility() != (on ? VISIBLE : INVISIBLE)) f.setVisibility(on ? VISIBLE : INVISIBLE);
            if (!on) {
                if (naik != null) { naik.lepas(); f.kabur(0); }
                if (wijet != null && wijet.getVisibility() != INVISIBLE) wijet.setVisibility(INVISIBLE);
                if (appWijet != null) try { appWijet.sorok(); } catch (Throwable t) { gagalApp(t); }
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
                f.objek(fit ? subject : null, m);
            }
            if (naik != null) {
                f.ringkas(false, 0, 0);
                f.tepi(w > h);
                if (bawahJamW != w) { bawahJamW = w; kotakJam.set(f.kotak()); bawahJam = Math.round(kotakJam.bottom); }
                float p = -1;
                int bawah = wijet == null ? bawahJam : Math.max(bawahJam, Math.round(wijet.bawahBulat()));
                try { p = naik.ikut(a, bawah, gembok()); } catch (Throwable t) { gagalNaik(t); }
                if (p >= 0) f.kabur(p);
                if (p >= 0 && wijet != null) try { ikutWijet(w, h, a, p); } catch (Throwable t) { gagalWijet(t); }
                return;
            }
            View small = keyguard.findViewById(hidden[1]), large = keyguard.findViewById(hidden[0]);
            boolean compact = small != null && small.getVisibility() == VISIBLE && small.getHeight() > 0
                    && (large == null || large.getVisibility() != VISIBLE);
            if (compact) {
                // ada notifikasi: satu baris kecil dalam ruang jam kecil Android, tarikh di atasnya
                float day = Math.min(w, h) * 0.08f;
                f.ringkas(true, keyguard.getTop() + small.getTop(), Math.max(1f, small.getHeight() - day));
            } else f.ringkas(false, 0, 0);
        } catch (Throwable t) { fail("ikut", t); }
    }

    @Override public void onScreenStateChanged(int state) {
        super.onScreenStateChanged(state);
        if (!host || state != SCREEN_STATE_ON) return;
        if (naik != null) naik.tutup();
        if (wijet != null) { wijet.masuk(); isiWijet(3000); }
        if (face != null) { face.detik(); face.masuk(); }
        else if (SystemClock.elapsedRealtime() - loadAt > RETRY_MS) reload();
    }
}
