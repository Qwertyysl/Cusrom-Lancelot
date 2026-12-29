package my.cusrom.assistant.lock;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.WallpaperColors;
import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;
import my.cusrom.kunci.Jam;
import my.cusrom.kunci.Muka;
import my.cusrom.kunci.Wijet;

/**
 * Kertas dinding dan gaya skrin kunci. Halaman pertama: leret antara gaya siap. Sentuh satu gaya untuk menyunting
 * terus di atasnya: tarik jam, tarik bucunya untuk besarkan, cubit gambar. Objek foto dikesan oleh enjin Rust dan
 * diletak di hadapan jam (depth); jam dilukis oleh kelas yang sama dengan SystemUI.
 */
public final class GayaActivity extends Activity {
    private static final int PILIH = 1, KALENDAR = 2, TETAP = 3, MAX = 2600, KECIL = 1000;
    private static final int GERAK = 0, TAMBAH = 1, PADAM = 2;
    private static final int TIADA = 0, S_GAMBAR = 1, S_JAM = 2, S_WARNA = 3, S_DEPTH = 4, S_WIJET = 5;
    private static final int[] NAMA = {R.string.kunci_klasik, R.string.kunci_besar, R.string.kunci_majalah, R.string.kunci_tinggi};
    private static final int[] WARNA = {0xFFFFFFFF, 0xFFF6E7CF, 0xFFF7C28B, 0xFFFF9C86, 0xFFA9C0FF, 0xFF9FE0B5, 0xFFD6B3FF, 0xFF15171C};
    private static final int[] PENAPIS = {R.string.kunci_f0, R.string.kunci_f1, R.string.kunci_f2, R.string.kunci_f3, R.string.kunci_f4};

    // sedikit di bawah UI, seperti pembantu Rust (app/rust/core/src/par.rs): skrin kekal licin semasa objek dicari
    private final ExecutorService kerja = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        android.os.Process.setThreadPriority(5);
        r.run();
    }, "kunci-kerja"));
    private final Handler utama = new Handler(Looper.getMainLooper());
    private final Jam[] siap = new Jam[4];
    /** piksel gambar -> piksel skrin potret sebenar */
    private final Matrix di = new Matrix();
    private int[] skrin;
    private Bitmap foto, kecil, topeng, objek;
    private float[] titik;
    private int pilih, helaian, mod, penapis, warnaFoto;
    private volatile int muat;
    private boolean depth = true, sibuk, sunting, disentuh;
    private String kata = "";
    /** Aktiviti yang sedang dipapar; dikongsi dengan penggantinya apabila tema bertukar semasa memasang. */
    private GayaActivity[] tuan = {this};
    private boolean memasang;
    // simpanan untuk Batal
    private Jam lamaJam;
    private final Matrix lamaDi = new Matrix();
    private boolean lamaDepth;
    private int lamaPenapis;
    private Wijet.Pilihan wijet, lamaWijet;
    private Bundle isiWijet = new Bundle();
    private boolean wBulat = true;
    private final java.util.HashMap<String, Object[]> contoh = new java.util.HashMap<>();

    private Ui.Pal p;
    private boolean landskap;
    private FrameLayout akar;
    private Deret deret;
    private Kad kad;
    private Pemegang pemegang;
    private LinearLayout lembar;
    private TextView status, pasang;
    private TextView[] cip;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        skrin = KunciStore.screen(this);
        for (int i = 0; i < 4; i++) siap[i] = Jam.siap(i);
        Jam ada = KunciStore.jam(this);
        if (ada != null) { pilih = ada.susun; siap[pilih] = ada; }
        wijet = KunciStore.wijet(this);
        getWindow().setDecorFitsSystemWindows(false);
        // memasang kertas dinding menukar warna tema, dan Android membina semula skrin ini: sambung, jangan mula semula
        GayaActivity l = (GayaActivity) getLastNonConfigurationInstance();
        if (l != null) sambung(l);
        bina();
        dataWijet();
        contohApp();
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::undur);
        if (foto != null) {
            Bitmap f = foto;
            if (sibuk && !memasang) ambil(() -> f);
            else Log.i("CusRomKunci", "sambung tanpa mengesan semula");
            return;
        }
        // pintu awam (Tetapan, launcher) hanya membuka halaman ini; gambar diterima daripada app CusRom sahaja
        Uri u = getIntent().getComponent() != null && getIntent().getComponent().getClassName().endsWith(".KertasDinding") ? null : getIntent().getData();
        if (u != null && ("content".equals(u.getScheme()) || "file".equals(u.getScheme()))) buka(u); else semasa();
    }

    /** Dibaca sekali oleh pengganti dalam onCreate, kemudian dilepaskan. */
    @Override public Object onRetainNonConfigurationInstance() { return this; }

    private void sambung(GayaActivity l) {
        if (aktif.get() == l) aktif = new java.lang.ref.WeakReference<>(this);
        System.arraycopy(l.siap, 0, siap, 0, siap.length);
        pilih = l.pilih;
        foto = l.foto;
        kecil = l.kecil;
        topeng = l.topeng;
        objek = l.objek;
        titik = l.titik;
        di.set(l.di);
        penapis = l.penapis;
        warnaFoto = l.warnaFoto;
        depth = l.depth;
        disentuh = l.disentuh;
        sunting = l.sunting;
        lamaJam = l.lamaJam;
        lamaDi.set(l.lamaDi);
        lamaDepth = l.lamaDepth;
        lamaPenapis = l.lamaPenapis;
        wijet = l.wijet;
        lamaWijet = l.lamaWijet;
        isiWijet = l.isiWijet;
        wBulat = l.wBulat;
        sibuk = l.sibuk;
        memasang = l.memasang;
        kata = l.kata;
        tuan = l.tuan;
        tuan[0] = this;
    }

    private void undur() {
        if (sunting && helaian != TIADA) helaian(TIADA);
        else if (sunting) habis(false);
        else finish();
    }

    private final BroadcastReceiver minit = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { detik(); }
    };

    private void detik() {
        if (deret != null) for (Kad k : deret.kad) k.muka.detik();
        if (kad != null) kad.muka.detik();
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        registerReceiver(minit, f);
        detik();
    }

    @Override protected void onStop() { super.onStop(); unregisterReceiver(minit); }
    @Override protected void onDestroy() { if (pemilih != null) pemilih.dismiss(); utama.removeCallbacks(tiadaTetap); super.onDestroy(); Subjek.batal(muat); kerja.shutdown(); }

    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); bina(); if (pemilih != null) utama.post(() -> { if (pemilih != null) pemilih.segar(); }); }

    private int dp(float v) { return Ui.dp(this, v); }
    private Jam jam() { return siap[pilih]; }

    // ---------------------------------------------------------------- susun atur
    private void bina() {
        p = Ui.pal(this);
        landskap = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        deret = null;
        kad = null;
        pemegang = null;
        lembar = null;
        status = pasang = null;
        cip = null;
        akar = new FrameLayout(this);
        akar.setBackgroundColor(p.bg);
        akar.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            // sunting potret: gambar memenuhi skrin, hanya kawalan yang mengelak bar sistem
            View isi = akar.findViewWithTag("isi");
            if (isi != null) isi.setPadding(s.left, s.top, s.right, s.bottom);
            return WindowInsets.CONSUMED;
        });
        if (sunting) binaSunting(); else binaPilih();
        setContentView(akar);
        akar.requestApplyInsets();
        warnaBar();
        segar();
    }

    /** Ikon bar sistem: putih di atas foto penuh, ikut tema apabila pratonton mengecil. */
    private void warnaBar() {
        android.view.WindowInsetsController w = getWindow().getInsetsController();
        int terang = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if (w != null) w.setSystemBarsAppearance(p.dark || sunting && !landskap && helaian != S_WIJET ? 0 : terang, terang);
    }

    private LinearLayout lajur(boolean menegak) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(menegak ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        return l;
    }

    private GradientDrawable bulat(int warna, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(warna);
        g.setCornerRadius(dp(r));
        return g;
    }

    private TextView pil(String s, int latar, int huruf, Runnable r) {
        TextView t = Ui.text(this, s, 14, huruf, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(44));
        t.setPadding(dp(20), 0, dp(20), 0);
        t.setBackground(Ui.ripple(this, bulat(latar, 22), huruf));
        t.setOnClickListener(v -> r.run());
        return t;
    }

    private void binaPilih() {
        LinearLayout isi = lajur(!landskap), kanan = landskap ? lajur(true) : isi;
        isi.setTag("isi");
        akar.addView(isi, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bar = lajur(false);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(6), dp(16), dp(6));
        ImageView x = Ui.icon(this, R.drawable.ic_m_close, p.onSurface, 24);
        x.setScaleType(ImageView.ScaleType.CENTER);
        x.setContentDescription(getString(android.R.string.cancel));
        x.setBackground(Ui.ripple(this, bulat(0, 24), p.onSurface));
        x.setOnClickListener(v -> finish());
        bar.addView(x, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView t = Ui.text(this, getString(R.string.kunci_title), 20, p.onSurface, true);
        t.setPadding(dp(6), 0, dp(8), 0);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        pasang = pil(getString(R.string.kunci_pasang), p.primary, p.onPrimary, this::tanya);
        bar.addView(pasang);

        deret = new Deret(this);
        if (landskap) {
            isi.addView(deret, new LinearLayout.LayoutParams(0, -1, 1.1f));
            ScrollView sv = new ScrollView(this);
            sv.setFillViewport(true);
            kanan.setGravity(Gravity.CENTER_VERTICAL);
            sv.addView(kanan);
            isi.addView(sv, new LinearLayout.LayoutParams(0, -1, 1));
        }
        kanan.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        if (!landskap) isi.addView(deret, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout nama = lajur(false);
        nama.setGravity(Gravity.CENTER);
        cip = new TextView[4];
        for (int i = 0; i < 4; i++) {
            final int k = i;
            cip[i] = pil(getString(NAMA[i]), 0, p.onSurface, () -> deret.ke(k));
            cip[i].setPadding(dp(14), 0, dp(14), 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(40));
            lp.setMargins(dp(3), 0, dp(3), 0);
            nama.addView(cip[i], lp);
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setFillViewport(true);
        hs.setPadding(dp(12), dp(10), dp(12), dp(8));
        hs.setClipToPadding(false);
        hs.addView(nama, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL));
        kanan.addView(hs, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout alat = lajur(false);
        alat.setPadding(dp(12), dp(4), dp(12), dp(4));
        int[] ik = {R.drawable.ic_m_photo, R.drawable.ic_m_alarm, R.drawable.ic_m_palette, R.drawable.ic_m_person, R.drawable.ic_m_widget, R.drawable.ic_m_settings};
        int[] nm = {R.string.kunci_gambar, R.string.kunci_jam, R.string.kunci_warna, R.string.kunci_depth, R.string.kunci_widget, R.string.kunci_lagi};
        for (int i = 0; i < 6; i++) {
            final int k = i + 1;
            LinearLayout l = lajur(true);
            l.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView v = Ui.icon(this, ik[i], p.onSecondaryC, 24);
            v.setScaleType(ImageView.ScaleType.CENTER);
            v.setBackground(Ui.ripple(this, bulat(p.secondaryC, 20), p.onSecondaryC));
            v.setContentDescription(getString(i == 5 ? R.string.kunci_lagi_sub : nm[i]));
            v.setOnClickListener(w -> { if (k == 6) lagi(); else { mula(); helaian(k); } });
            l.addView(v, new LinearLayout.LayoutParams(dp(50), dp(50)));
            TextView n = Ui.text(this, getString(nm[i]), 12, p.onSurfaceVar, false);
            n.setPadding(0, dp(6), 0, 0);
            n.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            n.setGravity(Gravity.CENTER);
            l.addView(n, new LinearLayout.LayoutParams(-1, -2));
            alat.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        }
        kanan.addView(alat, new LinearLayout.LayoutParams(-1, -2));
        status = Ui.text(this, kata, 13, p.onSurfaceVar, false);
        status.setGravity(Gravity.CENTER);
        status.setMinLines(2);
        status.setPadding(dp(24), dp(8), dp(24), dp(10));
        kanan.addView(status, new LinearLayout.LayoutParams(-1, -2));
    }

    private void binaSunting() {
        kad = new Kad(this, true);
        pemegang = new Pemegang(this);
        LinearLayout luar = null;
        FrameLayout pentas = new FrameLayout(this);
        pentas.addView(kad, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        kad.addView(pemegang, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bar = lajur(false);
        int gelap = 0xE61B1E29, putih = 0xFFFFFFFF;
        TextView batal = pil(getString(android.R.string.cancel), landskap ? p.surfaceHi : gelap, landskap ? p.onSurface : putih, () -> habis(false));
        TextView siapBtn = pil(getString(R.string.kunci_siap), p.primary, p.onPrimary, () -> habis(true));
        bar.addView(batal);
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        bar.addView(siapBtn);
        bar.setPadding(dp(16), dp(8), dp(16), dp(8));

        lembar = lajur(true);
        lembar.setClickable(true);
        lembar.addOnLayoutChangeListener((v, a, b, c, d, e, f, g, h) -> { if (b != f || d != h) v.post(this::kecilkan); });
        if (landskap) {
            luar = lajur(false);
            luar.setTag("isi");
            akar.addView(luar, new FrameLayout.LayoutParams(-1, -1));
            luar.addView(pentas, new LinearLayout.LayoutParams(0, -1, 0.8f));
            LinearLayout kanan = lajur(true);
            kanan.addView(bar, new LinearLayout.LayoutParams(-1, -2));
            kanan.addView(lembar, new LinearLayout.LayoutParams(-1, 0, 1));
            luar.addView(kanan, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            akar.addView(pentas, new FrameLayout.LayoutParams(-1, -1));
            FrameLayout isi = new FrameLayout(this);
            isi.setTag("isi");
            akar.addView(isi, new FrameLayout.LayoutParams(-1, -1));
            isi.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
            akar.addView(lembar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        }
        isiLembar();
    }

    private void mula() {
        if (!sunting) {
            lamaJam = jam().salin();
            lamaDi.set(di);
            lamaDepth = depth;
            lamaPenapis = penapis;
            lamaWijet = wijet.salin();
            mod = GERAK;
            helaian = TIADA;
            sunting = true;
            bina();
        }
    }

    private void habis(boolean simpan) {
        if (!simpan) {
            siap[pilih] = lamaJam;
            di.set(lamaDi);
            depth = lamaDepth;
            penapis = lamaPenapis;
            wijet = lamaWijet;
        } else if (!wijet.sama(KunciStore.wijet(this))) KunciStore.simpan(this, wijet);
        kemasTetap();
        sunting = false;
        helaian = TIADA;
        mod = GERAK;
        bina();
    }

    /** Menyusun widget: seluruh skrin mesti kelihatan di atas helaian, jadi pratonton mengecil. */
    private void kecilkan() {
        if (kad == null || lembar == null || landskap || kad.getHeight() == 0) return;
        boolean k = helaian == S_WIJET;
        android.view.WindowInsets in = akar.getRootWindowInsets();
        float atas = (in == null ? 0 : in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()).top) + dp(64);
        float s = k ? Math.max(0.3f, (lembar.getTop() - atas - dp(10)) / kad.getHeight()) : 1f;
        kad.setPivotX(kad.getWidth() / 2f);
        kad.setPivotY(0);
        kad.setClipToOutline(k);
        warnaBar();
        kad.animate().scaleX(s).scaleY(s).translationY(k ? atas : 0).setDuration(320).setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.25f, 1f)).start();
    }

    private void helaian(int h) {
        helaian = h;
        kecilkan();
        if (h != S_DEPTH) mod = GERAK;
        isiLembar();
        pemegang.invalidate();
    }

    // ---------------------------------------------------------------- helaian pelaras
    private void isiLembar() {
        lembar.removeAllViews();
        int bawah = landskap || akar.getRootWindowInsets() == null ? 0 : akar.getRootWindowInsets().getInsets(WindowInsets.Type.systemBars()).bottom;
        if (helaian == TIADA) {
            lembar.setBackground(null);
            LinearLayout l = lajur(false);
            l.setGravity(Gravity.CENTER);
            int[] nm = {R.string.kunci_gambar, R.string.kunci_jam, R.string.kunci_warna, R.string.kunci_depth, R.string.kunci_widget};
            for (int i = 0; i < 5; i++) {
                final int k = i + 1;
                boolean on = k == S_DEPTH && depth && topeng != null || k == S_WIJET && !(wijet.bulat.isEmpty() && wijet.kad.isEmpty());
                TextView t = pil(getString(nm[i]), on ? p.primary : landskap ? p.surfaceHi : 0xE61B1E29, on ? p.onPrimary : landskap ? p.onSurface : 0xFFFFFFFF, () -> helaian(k));
                t.setPadding(dp(12), 0, dp(12), 0);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.setMargins(dp(3), 0, dp(3), 0);
                l.addView(t, lp);
            }
            TextView petua = Ui.text(this, getString(R.string.kunci_petua), 13, landskap ? p.onSurfaceVar : 0xFFFFFFFF, false);
            petua.setGravity(Gravity.CENTER);
            if (!landskap) petua.setShadowLayer(dp(4), 0, dp(1), 0xA0000000);
            petua.setPadding(dp(24), 0, dp(24), dp(12));
            lembar.addView(petua, new LinearLayout.LayoutParams(-1, -2));
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setFillViewport(true);
            hs.setPadding(dp(8), 0, dp(8), 0);
            hs.setClipToPadding(false);
            hs.addView(l, new FrameLayout.LayoutParams(-2, -2));
            lembar.addView(hs, new LinearLayout.LayoutParams(-1, -2));
            lembar.setPadding(0, dp(12), 0, bawah + dp(14));
            return;
        }
        GradientDrawable g = new GradientDrawable();
        float r = dp(28);
        g.setColor(p.surface);
        g.setCornerRadii(landskap ? new float[] {r, r, r, r, r, r, r, r} : new float[] {r, r, r, r, 0, 0, 0, 0});
        lembar.setBackground(g);
        lembar.setPadding(0, dp(8), 0, bawah + dp(8));
        LinearLayout kepala = lajur(false);
        kepala.setGravity(Gravity.CENTER_VERTICAL);
        kepala.setPadding(dp(20), 0, dp(8), 0);
        int[] nm = {0, R.string.kunci_gambar, R.string.kunci_jam, R.string.kunci_warna, R.string.kunci_depth, R.string.kunci_widget};
        kepala.addView(Ui.text(this, getString(nm[helaian]), 18, p.onSurface, true), new LinearLayout.LayoutParams(0, -2, 1));
        ImageView x = Ui.icon(this, R.drawable.ic_m_down, p.onSurface, 24);
        x.setScaleType(ImageView.ScaleType.CENTER);
        x.setContentDescription(getString(R.string.kunci_tutup));
        x.setBackground(Ui.ripple(this, bulat(0, 24), p.onSurface));
        x.setOnClickListener(v -> helaian(TIADA));
        kepala.addView(x, new LinearLayout.LayoutParams(dp(48), dp(48)));
        lembar.addView(kepala, new LinearLayout.LayoutParams(-1, -2));
        ScrollView sv = new ScrollView(this) {
            @Override protected void onMeasure(int w, int h) {
                // foto mesti kekal kelihatan di atas helaian
                int had = Math.round(akar.getHeight() * 0.36f);
                super.onMeasure(w, landskap || had == 0 ? h : MeasureSpec.makeMeasureSpec(had, MeasureSpec.AT_MOST));
            }
        };
        LinearLayout l = lajur(true);
        sv.addView(l);
        lembar.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        Jam j = jam();
        switch (helaian) {
            case S_GAMBAR: {
                LinearLayout b = lajur(true);
                b.setPadding(dp(20), 0, dp(20), 0);
                Ui.button(b, getString(R.string.kunci_pilih_foto), Ui.BTN_FILLED, () ->
                        startActivityForResult(new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*"), PILIH));
                l.addView(b);
                String[] n = new String[PENAPIS.length];
                for (int i = 0; i < n.length; i++) n[i] = getString(PENAPIS[i]);
                Ui.chips(l, getString(R.string.kunci_penapis), n, penapis, i -> { penapis = i; tunjuk(); });
                break;
            }
            case S_JAM: {
                LinearLayout f = lajur(false);
                f.setPadding(dp(16), dp(4), dp(16), dp(4));
                for (int i = 0; i < Jam.FONS; i++) {
                    final int k = i;
                    TextView t = Ui.text(this, "12", 26, j.fon == i ? p.onPrimary : p.onSurface, false);
                    t.setTypeface(Muka.huruf(getAssets(), i, 600));
                    t.setGravity(Gravity.CENTER);
                    t.setContentDescription(getString(R.string.kunci_fon, i + 1));
                    t.setBackground(Ui.ripple(this, bulat(j.fon == i ? p.primary : p.surfaceHi, 18), p.onSurface));
                    t.setOnClickListener(v -> { j.fon = k; tunjuk(); isiLembar(); });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(60), 1);
                    lp.setMargins(dp(4), 0, dp(4), 0);
                    f.addView(t, lp);
                }
                l.addView(f, new LinearLayout.LayoutParams(-1, -2));
                Ui.slider(l, getString(R.string.kunci_saiz), 125, Math.round((j.saiz - 0.45f) * 100), v -> v + 45 + "%", (v, z) -> { j.saiz = (v + 45) / 100f; tunjuk(); });
                Ui.slider(l, getString(R.string.kunci_tebal), 16, Math.round((j.tebal - 100) / 50f), v -> String.valueOf(100 + v * 50), (v, z) -> { j.tebal = 100 + v * 50; tunjuk(); });
                Ui.toggle(l, 0, getString(R.string.kunci_tarikh), null, j.tarikh, on -> { j.tarikh = on; tunjuk(); });
                break;
            }
            case S_WARNA: {
                LinearLayout f = lajur(false);
                f.setPadding(dp(16), dp(6), dp(16), dp(14));
                int n = WARNA.length + (warnaFoto != 0 ? 1 : 0);
                for (int i = 0; i < n; i++) {
                    final int w = warnaFoto != 0 ? i == 0 ? warnaFoto : WARNA[i - 1] : WARNA[i];
                    View v = new View(this) {
                        @Override protected void onMeasure(int a, int b) { int s = Math.min(MeasureSpec.getSize(a), dp(48)); setMeasuredDimension(s, s); }
                    };
                    GradientDrawable o = bulat(w, 99);
                    o.setStroke(dp(j.warna == w ? 3 : 1), j.warna == w ? p.primary : p.outline);
                    v.setBackground(o);
                    v.setContentDescription(getString(R.string.kunci_warna) + " " + (i + 1));
                    v.setOnClickListener(q -> { j.warna = w; tunjuk(); isiLembar(); });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                    lp.setMargins(dp(3), 0, dp(3), 0);
                    f.addView(v, lp);
                }
                l.addView(f, new LinearLayout.LayoutParams(-1, -2));
                break;
            }
            case S_WIJET: {
                TextView t = Ui.text(this, getString(R.string.kunci_w_petua), 13, p.onSurfaceVar, false);
                t.setPadding(dp(20), 0, dp(20), 0);
                l.addView(t);
                LinearLayout tab = lajur(false);
                tab.setPadding(dp(16), dp(12), dp(16), dp(14));
                for (int i = 0; i < 2; i++) {
                    boolean b = i == 0, on = b == wBulat;
                    TextView q = pil(getString(b ? R.string.kunci_w_bulat : R.string.kunci_w_kad), on ? p.primary : p.surfaceHi, on ? p.onPrimary : p.onSurface, () -> { wBulat = b; isiLembar(); });
                    q.setPadding(dp(8), 0, dp(8), 0);
                    q.setSelected(on);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                    lp.setMargins(dp(4), 0, dp(4), 0);
                    tab.addView(q, lp);
                }
                l.addView(tab, new LinearLayout.LayoutParams(-1, -2));
                LinearLayout semua = lajur(true);
                semua.setPadding(dp(20), 0, dp(20), dp(10));
                Ui.button(semua, getString(R.string.kunci_w_tambah), Ui.BTN_FILLED, this::pilihApp);
                l.addView(semua);
                galeriWijet(l);
                if (wijet.cari(wBulat, "acara") >= 0 && checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    LinearLayout b = lajur(true);
                    b.setPadding(dp(20), 0, dp(20), dp(8));
                    Ui.button(b, getString(R.string.kunci_w_kalendar), Ui.BTN_TONAL, () -> requestPermissions(new String[] {android.Manifest.permission.READ_CALENDAR}, KALENDAR));
                    l.addView(b);
                }
                break;
            }
            default: {
                Ui.toggle(l, 0, getString(R.string.kunci_depth_on), getString(R.string.kunci_depth_sub), depth, on -> { depth = on; tunjuk(); });
                Ui.Chips[] c = new Ui.Chips[1];
                c[0] = Ui.chips(l, getString(R.string.kunci_jari), new String[] {getString(R.string.kunci_gerak), getString(R.string.kunci_tambah),
                        getString(R.string.kunci_padam)}, mod, i -> { mod = i; if (i != GERAK) depth = true; tunjuk(); pemegang.invalidate(); });
                TextView t = Ui.text(this, kata, 13, p.onSurfaceVar, false);
                t.setPadding(dp(20), 0, dp(20), dp(12));
                l.addView(t);
                status = t;
            }
        }
    }

    // ---------------------------------------------------------------- widget
    /** Semua widget sedia ada: ketik untuk tambah, ketik lagi untuk buang. */
    private void galeriWijet(LinearLayout l) {
        java.util.ArrayList<Wijet.Jenis> n = new java.util.ArrayList<>();
        for (Wijet.Jenis j : Wijet.KATALOG) if (j.bulat || !wBulat) n.add(j);
        String[] nm = new String[n.size()];
        boolean[] on = new boolean[nm.length];
        for (int i = 0; i < nm.length; i++) {
            nm[i] = getString(getResources().getIdentifier(n.get(i).nama, "string", getPackageName()));
            on[i] = wijet.cari(wBulat, n.get(i).kunci) >= 0;
        }
        boolean b = wBulat;
        Ui.cipBanyak(l, nm, on, i -> {
            String k = n.get(i).kunci;
            if (wijet.cari(b, k) >= 0) { buangWijet(b, k); return false; }
            boolean ok = tambahWijet(b, k);
            if (ok && k.equals("acara")) isiLembar();   // butang kebenaran kalendar
            if (ok && k.equals("nota")) tulisNota();
            return ok;
        });
    }

    private boolean tambahWijet(boolean b, String k) {
        boolean ruang = !b || wijet.bulat.size() < Wijet.MAKS_BULAT;
        if (ruang) {
            wijet.senarai(b).add(k);
            tunjuk();
            ruang = kad.widget.muat(b, k);
            // baris terakhir mengalah dahulu: yang baharu tidak boleh menyorokkan yang lama
            for (String s : wijet.senarai(b)) ruang &= kad.widget.muat(b, Wijet.Pilihan.kunci(s));
            if (!ruang) buangWijet(b, k);
        }
        if (!ruang) Toast.makeText(this, R.string.kunci_w_penuh, Toast.LENGTH_SHORT).show();
        return ruang;
    }

    private void buangWijet(boolean b, String k) {
        int i = wijet.cari(b, k);
        if (i >= 0) wijet.senarai(b).remove(i);
        tunjuk();
    }

    /** Widget dalam pratonton diketik. */
    private void ketikWijet(boolean b, String k) {
        java.util.ArrayList<String> nm = new java.util.ArrayList<>();
        java.util.ArrayList<Runnable> r = new java.util.ArrayList<>();
        int i = wijet.cari(b, k);
        if (i < 0) return;
        if (!b) {
            boolean penuh = Wijet.Pilihan.penuh(wijet.kad.get(i));
            nm.add(getString(penuh ? R.string.kunci_w_kecil : R.string.kunci_w_lebar));
            r.add(() -> {
                String lama = wijet.kad.get(i);
                wijet.kad.set(i, penuh ? k : k + "|2");
                tunjuk();
                for (String s : wijet.kad) if (!kad.widget.muat(false, Wijet.Pilihan.kunci(s))) {
                    wijet.kad.set(i, lama);
                    tunjuk();
                    Toast.makeText(this, R.string.kunci_w_penuh, Toast.LENGTH_SHORT).show();
                    break;
                }
            });
        }
        if (k.equals("nota")) { nm.add(getString(R.string.kunci_w_tulis)); r.add(this::tulisNota); }
        nm.add(getString(R.string.kunci_w_buang));
        r.add(() -> { buangWijet(b, k); isiLembar(); });
        new AlertDialog.Builder(this).setItems(nm.toArray(new String[0]), (d, n) -> r.get(n).run()).show();
    }

    private void tulisNota() {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setText(wijet.nota);
        e.setMaxLines(3);
        e.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(120)});
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        f.addView(e);
        new AlertDialog.Builder(this).setTitle(R.string.kw_nota).setView(f).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, n) -> { wijet.nota = e.getText().toString().trim(); tunjuk(); }).show();
    }

    private static String kunciApp(android.appwidget.AppWidgetProviderInfo a) { return Wijet.APP + a.provider.flattenToString(); }

    private PilihWijet pemilih;
    /** Widget yang sedang ditetapkan dalam appnya, dan yang sudah siap tetapi susunannya belum disimpan. */
    private static String menetap;
    private static final java.util.HashSet<String> baharuTetap = new java.util.HashSet<>();
    private static java.lang.ref.WeakReference<GayaActivity> aktif = new java.lang.ref.WeakReference<>(null);

    private void pilihApp() {
        boolean b = wBulat;
        pemilih = new PilihWijet(this, b, new PilihWijet.Tuan() {
            @Override public boolean ada(String k) { return wijet.cari(b && !k.startsWith(Wijet.APP), k) >= 0; }
            @Override public void ketik(String k, android.appwidget.AppWidgetProviderInfo info, boolean tetap) {
                boolean bul = b && info == null;
                if (wijet.cari(bul, k) >= 0) { buangWijet(bul, k); return; }
                if (tetap) { tetapkan(k); return; }
                if (!tambahWijet(bul, k)) return;
                if (info != null) contohApp();
                if (k.equals("nota")) tulisNota();
            }
        });
        pemilih.setOnCancelListener(d -> pemilih = null);
        pemilih.show();
        pemilih.getWindow().getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) { if (sunting && helaian == S_WIJET && !isFinishing() && !isDestroyed()) isiLembar(); }
        });
    }

    /** Nombor widget milik SystemUI (tuan widget), jadi SystemUI yang menyediakan halaman tetapan app itu; kita membukanya. */
    private void tetapkan(String k) {
        menetap = k;
        aktif = new java.lang.ref.WeakReference<>(this);
        KunciStore.mintaTetap(this, "minta", k);
        utama.removeCallbacks(tiadaTetap);
        utama.postDelayed(tiadaTetap, 6000);
    }

    private final Runnable tiadaTetap = () -> {
        menetap = null;
        Toast.makeText(this, R.string.kunci_w_tetap_gagal, Toast.LENGTH_LONG).show();
    };

    /** Dipanggil oleh KunciProvider. `s` null = sudah ditetapkan sebelum ini, atau gagal. */
    static void terimaTetap(String k, android.content.IntentSender s, boolean sedia) {
        new Handler(Looper.getMainLooper()).post(() -> {
            GayaActivity g = aktif.get();
            if (g == null || g.isDestroyed() || !k.equals(menetap)) return;
            g.utama.removeCallbacks(g.tiadaTetap);
            if (s == null) {
                menetap = null;
                if (sedia) g.siapTetap(k, true); else g.tiadaTetap.run();
                return;
            }
            try { g.startIntentSenderForResult(s, TETAP, null, 0, 0, 0); }
            catch (android.content.IntentSender.SendIntentException | RuntimeException e) {
                Log.w("CusRomKunci", "halaman tetapan", e);
                g.siapTetap(k, false);
                g.tiadaTetap.run();
            }
        });
    }

    private void siapTetap(String k, boolean ok) {
        menetap = null;
        if (ok && wijet.cari(false, k) < 0) ok = tambahWijet(false, k);
        Log.i("CusRomKunci", "tetapan widget " + ok);
        if (ok) { baharuTetap.add(k); contohApp(); }
        else KunciStore.mintaTetap(this, "lupa", k);
        if (pemilih != null) pemilih.segar();
    }

    /** Selepas Siap atau Batal: nombor yang tidak jadi dipakai dipulangkan. */
    private void kemasTetap() {
        for (String k : baharuTetap) if (wijet.cari(false, k) < 0) KunciStore.mintaTetap(this, "lupa", k);
        baharuTetap.clear();
    }

    /** Gambar contoh bagi widget app dalam susunan. */
    private void contohApp() {
        Wijet.Pilihan w = wijet.salin();
        kerja.execute(() -> {
            for (android.appwidget.AppWidgetProviderInfo a : android.appwidget.AppWidgetManager.getInstance(this).getInstalledProviders()) {
                String k = kunciApp(a);
                if (w.cari(false, k) < 0 || contoh.containsKey(k)) continue;
                Drawable d = a.loadPreviewImage(this, 0);
                Drawable g = d != null ? d : a.loadIcon(this, 0);
                String s = a.loadLabel(getPackageManager());
                utama.post(() -> { contoh.put(k, new Object[] {s, g}); tunjuk(); });
            }
        });
    }

    private void dataWijet() {
        kerja.execute(() -> {
            Bundle b = KunciStore.dataWijet(this);
            try { Wijet.tempatan(this, b); } catch (RuntimeException e) { Log.w("CusRomKunci", "data widget", e); }
            utama.post(() -> { isiWijet = b; tunjuk(); });
        });
    }

    @Override public void onRequestPermissionsResult(int q, String[] n, int[] r) {
        if (q != KALENDAR) return;
        dataWijet();
        if (sunting && helaian == S_WIJET) isiLembar();
    }

    // ---------------------------------------------------------------- gambar
    private void kata(int res) {
        kata = res == 0 ? "" : getString(res);
        if (!KunciStore.boleh(this)) kata = kata.isEmpty() ? getString(R.string.kunci_belum) : kata + "\n" + getString(R.string.kunci_belum);
        if (status != null) status.setText(kata);
    }

    @Override protected void onActivityResult(int q, int r, Intent d) {
        super.onActivityResult(q, r, d);
        if (q == PILIH && r == RESULT_OK && d != null && d.getData() != null) buka(d.getData());
        if (q == TETAP && menetap != null) siapTetap(menetap, r == RESULT_OK);
    }

    private void buka(Uri u) {
        ambil(() -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (dec, info, s) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            float k = Math.min(1f, MAX / (float) Math.max(w, h));
            dec.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)));
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        }));
    }

    /** Mula dengan kertas dinding semasa. */
    private void semasa() {
        ambil(() -> {
            WallpaperManager wm = WallpaperManager.getInstance(this);
            Drawable d = null;
            try {
                d = wm.getDrawable(wm.getWallpaperId(WallpaperManager.FLAG_LOCK) > 0 ? WallpaperManager.FLAG_LOCK : WallpaperManager.FLAG_SYSTEM);
            } catch (SecurityException e) { Log.w("CusRomKunci", "kertas dinding semasa: " + e.getMessage()); }
            if (d == null) d = wm.getBuiltInDrawable();
            int w = d.getIntrinsicWidth(), h = d.getIntrinsicHeight();
            if (w <= 0 || h <= 0) { w = skrin[0]; h = skrin[1]; }
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, w, h);
            d.draw(new Canvas(b));
            return b;
        });
    }

    private void ambil(java.util.concurrent.Callable<Bitmap> dari) {
        int ini = muat = Subjek.giliran();
        sibuk = true;
        kata(R.string.kunci_mencari);
        kerja.execute(() -> {
            Bitmap b = null, s = null;
            int w = 0;
            try {
                b = dari.call();
                if (b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
                float k = Math.min(1f, KECIL / (float) Math.max(b.getWidth(), b.getHeight()));
                s = Bitmap.createScaledBitmap(b, Math.max(16, Math.round(b.getWidth() * k)), Math.max(16, Math.round(b.getHeight() * k)), true);
                w = cerah(WallpaperColors.fromBitmap(s).getPrimaryColor().toArgb());
            } catch (Throwable t) { Log.w("CusRomKunci", "gambar", t); }
            final Bitmap penuh = b, sm = s;
            final int warna = w;
            utama.post(() -> {
                if (ini != muat || isDestroyed()) return;
                if (penuh == null || sm == null) { sibuk = false; kata(R.string.kunci_rosak); segar(); return; }
                foto = penuh;
                kecil = sm;
                topeng = objek = null;
                titik = null;
                penapis = 0;
                warnaFoto = warna;
                disentuh = false;
                muatkan();
                segar();
            });
            if (sm == null) return;
            byte[] m = Subjek.find(this, sm, ini);
            Bitmap tp = bitmap(m, sm.getWidth(), sm.getHeight());
            float[] ttk = Subjek.place(m, sm.getWidth(), sm.getHeight());
            if (ini != muat || isDestroyed()) return;
            Bitmap[] lagi = null;
            try { lagi = ttk == null ? null : tinggikan(penuh, sm, m, tp, ttk); } catch (Throwable t) { Log.w("CusRomKunci", "sambung", t); }
            final Bitmap[] add = lagi;
            utama.post(() -> {
                if (ini != muat || isDestroyed()) return;
                topeng = tp;
                objek = null;
                if (add != null) {
                    int naik = add[0].getHeight() - foto.getHeight();
                    di.preTranslate(0, -naik);   // foto kekal di tempatnya; hanya ruang di atasnya bertambah
                    ttk[1] = (ttk[1] * foto.getHeight() + naik) / add[0].getHeight();
                    foto = add[0];
                    kecil = add[1];
                    topeng = add[2];
                }
                titik = ttk;
                bingkai();
                sibuk = false;
                kata(m == null ? R.string.kunci_tiada : litupan() > 0.5f ? R.string.kunci_litup : 0);
                Log.i("CusRomKunci", "sedia, objek " + (m != null));
                segar();
                masuk();
            });
        });
    }

    /** Warna foto yang cukup terang untuk angka. */
    private static int cerah(int c) {
        float[] v = new float[3];
        Color.colorToHSV(c, v);
        v[1] = Math.min(v[1], 0.45f);
        v[2] = 1f;
        return Color.HSVToColor(v);
    }

    /** Foto, versi kecil dan topeng dengan latar disambung ke atas, jika kepala terlalu dekat dengan tepi atas untuk jam. */
    private Bitmap[] tinggikan(Bitmap penuh, Bitmap sm, byte[] m, Bitmap tp, float[] ttk) {
        if (Subjek.cropped(m, sm.getWidth(), sm.getHeight())) return null;
        float[] v = liputi();
        float z = Math.max((v[2] - v[0]) / penuh.getWidth(), (v[3] - v[1]) / penuh.getHeight());
        // ruang untuk susunan paling tinggi (dua baris), supaya semua gaya muat
        float perlu = (skrin[1] * 0.4f - v[1]) / z - ttk[1] * penuh.getHeight(), unit = penuh.getHeight() / (float) sm.getHeight();
        int pad = (int) Math.ceil(Math.min(perlu, penuh.getHeight()) / unit);
        Bitmap s = pad < 2 ? null : Subjek.above(sm, m, pad);
        if (s == null) return null;
        return new Bitmap[] {tindan(s, penuh, Math.round(pad * unit)), tindan(s, sm, pad), tindan(null, tp, pad)};
    }

    private static Bitmap tindan(Bitmap atas, Bitmap b, int pad) {
        Bitmap out = Bitmap.createBitmap(b.getWidth(), b.getHeight() + pad, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        if (atas != null) c.drawBitmap(atas, null, new Rect(0, 0, b.getWidth(), pad), new Paint(Paint.FILTER_BITMAP_FLAG));
        c.drawBitmap(b, 0, pad, null);
        return out;
    }

    private static Bitmap bitmap(byte[] m, int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        if (m == null) return b;
        int[] px = new int[w * h];
        for (int i = 0; i < px.length; i++) px[i] = (m[i] & 255) << 24;
        b.setPixels(px, 0, w, 0, 0, w, h);
        return b;
    }

    /** Kotak jam `jam()` pada piksel skrin sebenar. */
    private RectF kotakJam() {
        Muka m = new Muka(this, getAssets());
        m.jam(jam());
        m.layout(0, 0, skrin[0], skrin[1]);
        return new RectF(m.kotak());
    }

    /** Pecahan kotak jam yang ditutup objek. */
    private float litupan() {
        if (topeng == null || foto == null) return 0;
        Matrix inv = new Matrix(), semua = new Matrix();
        semua.setScale(foto.getWidth() / (float) kecil.getWidth(), foto.getHeight() / (float) kecil.getHeight());
        semua.postConcat(di);
        if (!semua.invert(inv)) return 0;
        RectF r = kotakJam();
        int kena = 0, n = 24;
        float[] q = new float[2];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            q[0] = r.left + r.width() * (x + 0.5f) / n;
            q[1] = r.top + r.height() * (y + 0.5f) / n;
            inv.mapPoints(q);
            int px = (int) q[0], py = (int) q[1];
            if (q[0] >= 0 && q[1] >= 0 && px < topeng.getWidth() && py < topeng.getHeight() && topeng.getPixel(px, py) >>> 24 > 127) kena++;
        }
        return kena / (float) (n * n);
    }

    /** Gambar mesti menutup kawasan yang dibesarkan sistem, bukan sekadar skrin. */
    private float[] liputi() {
        float z = (KunciStore.zoom() - 1) / 2;
        return new float[] {-skrin[0] * z, -skrin[1] * z, skrin[0] * (1 + z), skrin[1] * (1 + z)};
    }

    private void muatkan() {
        float[] v = liputi();
        float k = Math.max((v[2] - v[0]) / foto.getWidth(), (v[3] - v[1]) / foto.getHeight());
        di.setScale(k, k);
        di.postTranslate((skrin[0] - foto.getWidth() * k) / 2, (skrin[1] - foto.getHeight() * k) / 2);
    }

    /** Selagi pengguna belum menggerakkan gambar: kepala objek menutup kira-kira suku bawah jam. */
    private void bingkai() {
        if (disentuh || titik == null || foto == null) return;
        RectF r = kotakJam();
        float[] q = {titik[0] * foto.getWidth(), titik[1] * foto.getHeight()};
        di.mapPoints(q);
        di.postTranslate(skrin[0] / 2f - q[0], r.top + r.height() * 0.78f - q[1]);
        hadkan();
    }

    private void hadkan() {
        float[] v = liputi(), m = new float[9];
        di.getValues(m);
        float min = Math.max((v[2] - v[0]) / foto.getWidth(), (v[3] - v[1]) / foto.getHeight());
        float k = Math.max(min, Math.min(m[Matrix.MSCALE_X], min * 5));
        float x = Math.min(v[0], Math.max(v[2] - foto.getWidth() * k, m[Matrix.MTRANS_X]));
        float y = Math.min(v[1], Math.max(v[3] - foto.getHeight() * k, m[Matrix.MTRANS_Y]));
        di.setScale(k, k);
        di.postTranslate(x, y);
    }

    private ColorFilter penapis() {
        ColorMatrix m = new ColorMatrix();
        switch (penapis) {
            case 1: m.setSaturation(0); break;
            case 2: m.setScale(1.06f, 1f, 0.86f, 1); break;
            case 3: m.setScale(0.88f, 0.98f, 1.08f, 1); break;
            case 4: m.setScale(0.66f, 0.66f, 0.7f, 1); break;
            default: return null;
        }
        return new ColorMatrixColorFilter(m);
    }

    // ---------------------------------------------------------------- papar
    /** Semua yang dilihat ikut keadaan semasa. */
    private void segar() {
        if (cip != null) for (int i = 0; i < 4; i++) {
            boolean on = i == pilih;
            cip[i].setBackground(Ui.ripple(this, bulat(on ? p.primary : p.surfaceHi, 20), p.onSurface));
            cip[i].setTextColor(on ? p.onPrimary : p.onSurface);
            cip[i].setSelected(on);
        }
        if (pasang != null) pasang.setAlpha(sibuk || foto == null ? 0.5f : 1f);
        if (status != null) status.setText(kata);
        tunjuk();
    }

    private void tunjuk() {
        if (objek == null && topeng != null) objek = Subjek.cut(kecil, topeng, null);
        if (deret != null) for (Kad k : deret.kad) k.tunjuk();
        if (kad != null) kad.tunjuk();
        if (pemegang != null) pemegang.invalidate();
    }

    private void masuk() {
        if (deret != null) deret.kad[pilih].muka.masuk();
        if (kad != null) kad.muka.masuk();
    }

    private void tanya() {
        if (sibuk || foto == null) return;
        boolean on = KunciStore.on(this);
        String[] s = {getString(R.string.kunci_ke_kunci), getString(R.string.kunci_ke_dua), getString(R.string.kunci_ke_utama), getString(R.string.kunci_asal)};
        if (!on) s = java.util.Arrays.copyOf(s, 3);
        new AlertDialog.Builder(this).setTitle(R.string.kunci_pasang).setItems(s, (d, i) -> {
            if (i == 3) { KunciStore.setOn(this, false); Toast.makeText(this, R.string.kunci_selesai, Toast.LENGTH_SHORT).show(); finish(); }
            else pasang(i);
        }).show();
    }

    /** Pemilih Android: kertas dinding hidup, palet warna, ikon dan fon. */
    private void lagi() {
        try {
            startActivity(new Intent().setClassName("com.android.wallpaper", "com.android.customization.picker.CustomizationPickerActivity"));
        } catch (Exception e) {
            Log.w("CusRomKunci", "pemilih Android", e);
            Toast.makeText(this, R.string.cc_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void pasang(int ke) {
        sibuk = memasang = true;
        kata(R.string.kunci_memasang);
        segar();
        Bitmap ph = foto, mk = depth && topeng != null ? topeng : null;
        Matrix m = new Matrix(di);
        Jam j = jam().salin();
        ColorFilter f = penapis();
        kerja.execute(() -> {
            boolean ok = false;
            try { KunciStore.apply(getApplicationContext(), ph, mk, m, j, f, ke); ok = true; } catch (Throwable t) { Log.w("CusRomKunci", "pasang", t); }
            final boolean jadi = ok;
            utama.post(() -> {
                GayaActivity a = tuan[0];
                a.sibuk = a.memasang = false;
                Log.i("CusRomKunci", "pasang " + jadi);
                if (a.isDestroyed()) return;
                if (jadi) { Toast.makeText(a, R.string.kunci_selesai, Toast.LENGTH_SHORT).show(); a.finish(); }
                else { a.kata(R.string.kunci_gagal); a.segar(); }
            });
        });
    }

    /** Skrin potret kecil atau penuh: gambar, kemudian jam dengan objek di hadapannya. */
    private final class Kad extends FrameLayout {
        final Muka muka;
        final Wijet widget;
        private final View gbr;
        private final Paint cat = new Paint(Paint.FILTER_BITMAP_FLAG);
        final boolean penuh;
        int gaya = -1;

        Kad(Context c, boolean penuh) {
            super(c);
            this.penuh = penuh;
            gbr = new View(c) {
                @Override protected void onDraw(Canvas k) { if (foto != null) k.drawBitmap(penuh ? foto : kecil, lihat(!penuh), cat); }
            };
            addView(gbr);
            muka = new Muka(c, c.getAssets());
            addView(muka);
            widget = new Wijet(c, c);
            widget.contoh();
            addView(widget);
            setBackgroundColor(0xFF101114);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(28)); }
            });
            setClipToOutline(!penuh || landskap);
        }

        float keSkrin() { return skrin[0] / (float) Math.max(1, getWidth()); }

        /** Gambar (atau versi kecilnya) -> piksel paparan ini. */
        Matrix lihat(boolean sm) {
            Matrix m = new Matrix();
            if (sm) m.setScale(foto.getWidth() / (float) kecil.getWidth(), foto.getHeight() / (float) kecil.getHeight());
            m.postConcat(di);
            m.postScale(1 / keSkrin(), 1 / keSkrin());
            return m;
        }

        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
            if (penuh && landskap) { h -= dp(16); w -= dp(16); }
            int pw = Math.min(w, Math.round(h * (float) skrin[0] / skrin[1]));
            if (penuh && !landskap) pw = w;
            int ph = Math.round(pw * (float) skrin[1] / skrin[0]);
            super.onMeasure(MeasureSpec.makeMeasureSpec(pw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ph, MeasureSpec.EXACTLY));
        }

        @Override protected void onSizeChanged(int w, int h, int a, int b) { super.onSizeChanged(w, h, a, b); post(this::tunjuk); }

        void tunjuk() {
            muka.jam(gaya < 0 ? jam() : siap[gaya]);
            contoh.forEach((k, v) -> widget.app(k, (String) v[0], (Drawable) v[1]));
            widget.pilihan(wijet);
            widget.data(isiWijet);
            widget.letak(muka.kotak(), getHeight() * 0.82f, getWidth() / 2f, getWidth());
            if (foto == null) return;
            ColorFilter f = penapis();
            cat.setColorFilter(f);
            muka.penapis(f);
            muka.objek(depth ? objek : null, lihat(true));
            gbr.invalidate();
        }
    }

    /** Empat gaya siap, dileret ke sisi; jiran mengecil dan malap. */
    @SuppressLint("ViewConstructor")
    private final class Deret extends FrameLayout {
        final Kad[] kad = new Kad[4];
        private float pos = pilih, mula, x0;
        private boolean leret;
        private ValueAnimator anim;
        private android.view.VelocityTracker laju;

        Deret(Context c) {
            super(c);
            for (int i = 0; i < 4; i++) {
                kad[i] = new Kad(c, false);
                kad[i].gaya = i;
                LayoutParams lp = new LayoutParams(-1, -1, Gravity.CENTER);
                lp.setMargins(dp(20), dp(8), dp(20), dp(8));
                addView(kad[i], lp);
            }
            setContentDescription(getString(R.string.kunci_sunting));
        }

        @Override protected void onLayout(boolean c, int l, int t, int r, int b) { super.onLayout(c, l, t, r, b); letak(); }

        private float langkah() { return kad[0].getWidth() * 0.94f + dp(14); }

        private void letak() {
            for (int i = 0; i < 4; i++) {
                float d = i - pos, a = Math.min(1f, Math.abs(d));
                kad[i].setTranslationX(d * langkah());
                kad[i].setScaleX(1 - 0.12f * a);
                kad[i].setScaleY(1 - 0.12f * a);
                kad[i].setAlpha(1 - 0.45f * a);
                kad[i].setTranslationZ((1 - a) * dp(4));
            }
        }

        void ke(int i) {
            i = Math.max(0, Math.min(3, i));
            boolean tukar = i != pilih;
            pilih = i;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(pos, i);
            anim.setDuration(420);
            anim.setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.25f, 1f));
            anim.addUpdateListener(v -> { pos = (float) v.getAnimatedValue(); letak(); });
            anim.start();
            if (tukar) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); bingkai(); segar(); masuk(); }
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) { return true; }
        @Override public boolean performClick() { super.performClick(); GayaActivity.this.mula(); return true; }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) laju = android.view.VelocityTracker.obtain();
            if (laju != null) laju.addMovement(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (anim != null) anim.cancel();
                    x0 = e.getX();
                    mula = pos;
                    leret = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!leret && Math.abs(e.getX() - x0) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) { leret = true; x0 = e.getX(); }
                    if (leret) {
                        float v = mula - (e.getX() - x0) / Math.max(1f, langkah());
                        pos = v < 0 ? v * 0.3f : v > 3 ? 3 + (v - 3) * 0.3f : v;
                        letak();
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    float vx = 0;
                    if (laju != null) { laju.computeCurrentVelocity(1000); vx = laju.getXVelocity(); laju.recycle(); laju = null; }
                    if (leret) ke(Math.abs(vx) > dp(500) ? Math.round(mula) + (vx < 0 ? 1 : -1) : Math.round(pos));
                    else if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) ke(pilih);
                    else if (Math.abs(x0 - getWidth() / 2f) < kad[0].getWidth() / 2f) performClick();
                    else ke(pilih + (x0 > getWidth() / 2f ? 1 : -1));
                    break;
                default:
            }
            return true;
        }
    }

    /** Lapisan sentuh editor: garis dan pemegang jam, gerak dan cubit gambar, berus objek. */
    @SuppressLint("ViewConstructor")
    private final class Pemegang extends View {
        private static final int GBR = 0, JAM = 1, SAIZ = 2;
        private final Paint garis = new Paint(Paint.ANTI_ALIAS_FLAG), bulatan = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ScaleGestureDetector cubit;
        private final int slop;
        private float lx, ly, x0, y0, saiz0, jarak0;
        private int sasaran;
        private boolean dua, bergerak, tengah;
        private Wijet.Petak angkat;
        private String tukar;

        Pemegang(Context c) {
            super(c);
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            garis.setStyle(Paint.Style.STROKE);
            garis.setStrokeWidth(dp(1.5f));
            garis.setColor(0xCCFFFFFF);
            garis.setShadowLayer(dp(3), 0, 0, 0x66000000);
            bulatan.setColor(0xFFFFFFFF);
            bulatan.setShadowLayer(dp(4), 0, dp(1), 0x66000000);
            setContentDescription(getString(R.string.kunci_petua));
            cubit = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    if (sasaran != GBR) { jam().saiz = had(jam().saiz * d.getScaleFactor(), 0.45f, 1.7f); tunjuk(); return true; }
                    if (foto == null) return true;
                    float s = kad.keSkrin();
                    di.postScale(d.getScaleFactor(), d.getScaleFactor(), d.getFocusX() * s, d.getFocusY() * s);
                    disentuh = true;
                    hadkan();
                    tunjuk();
                    return true;
                }
            });
        }

        private float had(float v, float a, float b) { return Math.max(a, Math.min(b, v)); }

        private RectF kotak() {
            RectF r = new RectF(kad.muka.kotak());
            r.inset(-dp(12), -dp(8));
            return r;
        }

        @Override protected void onDraw(Canvas c) {
            if (mod != GERAK) return;
            if (helaian == S_WIJET) {
                for (Wijet.Petak q : kad.widget.petak()) if (angkat == null || !q.kunci.equals(angkat.kunci) || q.bulat != angkat.bulat) {
                    float j = q.bulat ? q.r.width() / 2 : 22 * kad.widget.unit();
                    c.drawRoundRect(q.r, j, j, garis);
                }
                return;
            }
            RectF r = kotak();
            c.drawRoundRect(r, dp(22), dp(22), garis);
            c.drawCircle(r.right - dp(6), r.bottom - dp(6), dp(9), bulatan);
        }

        private void berus(float x, float y) {
            if (topeng == null) return;
            Matrix inv = new Matrix();
            if (!kad.lihat(true).invert(inv)) return;
            float[] q = {x, y, lx, ly};
            inv.mapPoints(q);
            Paint a = new Paint(Paint.ANTI_ALIAS_FLAG);
            a.setColor(0xFF000000);
            a.setStrokeCap(Paint.Cap.ROUND);
            a.setStrokeWidth(inv.mapRadius(dp(22)));
            if (mod == PADAM) a.setBlendMode(BlendMode.CLEAR);
            new Canvas(topeng).drawLine(q[2], q[3], q[0], q[1] + 0.01f, a);
            objek = Subjek.cut(kecil, topeng, objek);
            tunjuk();
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            if (helaian == S_WIJET) return susun(e, x, y);
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                RectF r = kotak();
                sasaran = mod != GERAK ? GBR : Math.hypot(x - r.right + dp(6), y - r.bottom + dp(6)) < dp(30) ? SAIZ : r.contains(x, y) ? JAM : GBR;
                dua = bergerak = tengah = false;
                x0 = lx = x;
                y0 = ly = y;
                saiz0 = jam().saiz;
                jarak0 = (float) Math.max(dp(40), Math.hypot(x - r.centerX(), y - r.top));
                if (mod != GERAK) berus(x, y);
            }
            if (mod == GERAK) cubit.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_POINTER_DOWN: dua = true; break;
                case MotionEvent.ACTION_MOVE:
                    if (mod != GERAK) berus(x, y);
                    else if (!dua && (bergerak || Math.hypot(x - x0, y - y0) > slop)) {
                        if (!bergerak) { bergerak = true; lx = x; ly = y; }
                        gerak(x, y);
                    }
                    lx = x;
                    ly = y;
                    break;
                case MotionEvent.ACTION_UP:
                    if (mod == GERAK && !bergerak && !dua && kad.widget.di(x, y) != null) { wBulat = kad.widget.di(x, y).bulat; helaian(S_WIJET); }
                    else if (mod == GERAK && !bergerak && !dua) { if (sasaran != GBR) helaian(S_JAM); else if (helaian != TIADA) helaian(TIADA); }
                    else if (depth && topeng != null) kata(litupan() > 0.5f ? R.string.kunci_litup : 0);
                    break;
                default:
            }
            return true;
        }

        /** Seret untuk menukar tempat, ketik untuk saiz dan buang. */
        private boolean susun(MotionEvent e, float x, float y) {
            Wijet w = kad.widget;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    angkat = w.di(x, y);
                    bergerak = false;
                    tukar = null;
                    x0 = x;
                    y0 = y;
                    break;
                case MotionEvent.ACTION_MOVE: {
                    if (angkat == null) break;
                    if (!bergerak && Math.hypot(x - x0, y - y0) * kad.getScaleX() > slop) { bergerak = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); }
                    if (!bergerak) break;
                    w.seret(angkat, x, y);
                    Wijet.Petak q = w.di(x, y);
                    String k = q == null || q.bulat != angkat.bulat ? null : q.kunci;
                    if (k != null && !k.equals(angkat.kunci) && !k.equals(tukar)) {
                        java.util.ArrayList<String> l = wijet.senarai(angkat.bulat);
                        int a = wijet.cari(angkat.bulat, angkat.kunci), b = wijet.cari(angkat.bulat, k);
                        if (a >= 0 && b >= 0) {
                            l.add(b, l.remove(a));
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                            GayaActivity.this.tunjuk();
                        }
                    }
                    tukar = k;
                    invalidate();
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    Wijet.Petak q = angkat;
                    angkat = null;
                    w.seret(null, 0, 0);
                    if (q != null && !bergerak && e.getActionMasked() == MotionEvent.ACTION_UP) ketikWijet(q.bulat, q.kunci);
                    if (bergerak) Log.i("CusRomKunci", "susunan " + wijet.bulat + " " + wijet.kad);
                    invalidate();
                    break;
                }
                default:
            }
            return true;
        }

        private void gerak(float x, float y) {
            Jam j = jam();
            if (sasaran == JAM) {
                RectF r = new RectF(kad.muka.kotak());
                float cx = had(r.centerX() / getWidth() + (x - lx) / getWidth(), 0, 1);
                boolean t = Math.abs(cx - 0.5f) < 0.012f && Math.abs(x - lx) < dp(6);
                if (t && !tengah) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                tengah = t;
                j.x = t && Math.abs(x - lx) < dp(1.5f) ? 0.5f : cx;
                j.atas = had(r.top / getHeight() + (y - ly) / getHeight(), 0.03f, 0.75f);
            } else if (sasaran == SAIZ) {
                RectF r = kad.muka.kotak();
                j.saiz = had(saiz0 * (float) Math.hypot(x - r.centerX(), y - r.top) / jarak0, 0.45f, 1.7f);
            } else if (foto != null) {
                di.postTranslate((x - lx) * kad.keSkrin(), (y - ly) * kad.keSkrin());
                disentuh = true;
                hadkan();
            }
            tunjuk();
        }
    }
}
