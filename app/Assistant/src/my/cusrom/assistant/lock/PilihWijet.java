package my.cusrom.assistant.lock;

import android.app.Activity;
import android.app.Dialog;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RemoteViews;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;
import my.cusrom.kunci.Wijet;

/** Halaman pemilih widget skrin kunci: widget CusRom dan setiap app yang mempunyai widget, dengan carian dan contoh rupa. */
final class PilihWijet extends Dialog {
    interface Tuan {
        boolean ada(String kunci);
        /** Tambah atau buang. `info` null = widget CusRom; `tetap` = perlu ditetapkan dalam appnya dahulu. */
        void ketik(String kunci, AppWidgetProviderInfo info, boolean tetap);
    }

    private static final class Benda { String kunci, nama, saiz; int ikon; AppWidgetProviderInfo info; boolean tetap; }
    private static final class App { boolean kita; String nama; Drawable ikon; final List<Benda> isi = new ArrayList<>(); }

    /** Widget app ini mesti ditetapkan dahulu sebelum ia boleh dipapar. */
    static boolean perluTetap(AppWidgetProviderInfo a) {
        return a.configure != null && (a.widgetFeatures & AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) == 0;
    }

    private final Activity a;
    private final Tuan tuan;
    private final Ui.Pal p;
    private final boolean bulat;
    private final Handler utama = new Handler(Looper.getMainLooper());
    private final ExecutorService kerja = Executors.newSingleThreadExecutor();
    private final HashMap<String, Drawable> gambar = new HashMap<>();
    private final List<App> semua = new ArrayList<>();
    private final List<Object> baris = new ArrayList<>();       // App, atau Benda[] (satu baris contoh)
    private App buka;
    private String cari = "";
    private ListView senarai;
    private EditText medan;
    private TextView kosong;
    private FrameLayout akar;

    PilihWijet(Activity a, boolean bulat, Tuan tuan) {
        super(a, android.R.style.Theme_DeviceDefault_NoActionBar);
        this.a = a;
        this.tuan = tuan;
        this.bulat = bulat;
        p = Ui.pal(a);
        bina();
        kerja.execute(this::muat);
        setOnDismissListener(d -> kerja.shutdownNow());
    }

    private int dp(float v) { return Ui.dp(a, v); }

    private GradientDrawable kotak(int warna, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(warna);
        g.setCornerRadius(dp(r));
        return g;
    }

    private void bina() {
        akar = new FrameLayout(a);
        akar.setBackgroundColor(p.bg);
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        akar.addView(l, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout kepala = new LinearLayout(a);
        kepala.setGravity(Gravity.CENTER_VERTICAL);
        kepala.setPadding(dp(8), dp(6), dp(20), dp(2));
        ImageView x = Ui.icon(a, R.drawable.ic_m_back, p.onSurface, 24);
        x.setScaleType(ImageView.ScaleType.CENTER);
        x.setContentDescription(a.getString(R.string.kunci_tutup));
        x.setBackground(Ui.ripple(a, kotak(0, 24), p.onSurface));
        x.setOnClickListener(v -> dismiss());
        kepala.addView(x, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView t = Ui.text(a, a.getString(R.string.kunci_w_tambah), 22, p.onSurface, true);
        t.setPadding(dp(6), 0, 0, 0);
        kepala.addView(t);
        l.addView(kepala);
        medan = new EditText(a);
        medan.setHint(R.string.kunci_w_cari);
        medan.setTextSize(16);
        medan.setSingleLine(true);
        medan.setTextColor(p.onSurface);
        medan.setHintTextColor(p.onSurfaceVar);
        medan.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        medan.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        medan.setBackground(kotak(p.surfaceHi, 26));
        medan.setPadding(dp(20), 0, dp(20), 0);
        medan.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int q, int w, int e) { }
            @Override public void onTextChanged(CharSequence s, int q, int w, int e) { }
            @Override public void afterTextChanged(Editable s) { cari = s.toString().trim().toLowerCase(Locale.getDefault()); susun(); senarai.setSelection(0); }
        });
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, dp(52));
        mp.setMargins(dp(16), dp(4), dp(16), dp(8));
        l.addView(medan, mp);
        FrameLayout f = new FrameLayout(a);
        senarai = new ListView(a);
        senarai.setDivider(null);
        senarai.setSelector(new android.graphics.drawable.ColorDrawable(0));
        senarai.setClipToPadding(false);
        senarai.setVerticalScrollBarEnabled(false);
        senarai.setAdapter(isi);
        f.addView(senarai, new FrameLayout.LayoutParams(-1, -1));
        kosong = Ui.text(a, a.getString(R.string.kunci_w_muat), 15, p.onSurfaceVar, false);
        kosong.setGravity(Gravity.CENTER_HORIZONTAL);
        kosong.setPadding(dp(32), dp(48), dp(32), 0);
        f.addView(kosong, new FrameLayout.LayoutParams(-1, -2));
        l.addView(f, new LinearLayout.LayoutParams(-1, 0, 1));
        akar.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            l.setPadding(s.left, s.top, s.right, 0);
            senarai.setPadding(0, 0, 0, s.bottom + dp(16));
            return WindowInsets.CONSUMED;
        });
        setContentView(akar);
        android.view.Window w = getWindow();
        w.setLayout(-1, -1);
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(p.bg));
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(0);
        w.setNavigationBarColor(0);
        w.setNavigationBarContrastEnforced(false);
        w.setWindowAnimations(android.R.style.Animation_Translucent);
        w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        int terang = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if (w.getInsetsController() != null) w.getInsetsController().setSystemBarsAppearance(p.dark ? 0 : terang, terang);
    }

    /** Skrin berputar atau app dipasang: bilangan lajur dan senarai dikira semula. */
    void segar() { susun(); }

    // ---------------------------------------------------------------- data (thread kerja)
    private static int sel(int px, float d) { return Math.max(1, (int) Math.ceil((px / d + 30) / 74)); }

    private void muat() {
        PackageManager pm = a.getPackageManager();
        float d = a.getResources().getDisplayMetrics().density;
        App kita = new App();
        kita.kita = true;
        kita.nama = "CusRom";
        try { kita.ikon = pm.getApplicationIcon(a.getPackageName()); } catch (PackageManager.NameNotFoundException ignored) { }
        for (Wijet.Jenis j : Wijet.KATALOG) {
            if (bulat && !j.bulat) continue;
            Benda b = new Benda();
            b.kunci = j.kunci;
            b.nama = a.getString(a.getResources().getIdentifier(j.nama, "string", a.getPackageName()));
            b.saiz = a.getString(bulat ? R.string.kunci_w_bulat : R.string.kunci_w_kad);
            b.ikon = a.getResources().getIdentifier(j.ikon, "drawable", a.getPackageName());
            kita.isi.add(b);
        }
        TreeMap<String, App> m = new TreeMap<>();
        int n = 0;
        for (AppWidgetProviderInfo i : AppWidgetManager.getInstance(a).getInstalledProviders()) {
            if ((i.widgetFeatures & AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER) != 0) continue;
            String pk = i.provider.getPackageName();
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pk, 0);
                String nama = pm.getApplicationLabel(ai).toString(), k = nama.toLowerCase(Locale.getDefault()) + "\n" + pk;
                App g = m.get(k);
                if (g == null) { g = new App(); g.nama = nama; g.ikon = pm.getApplicationIcon(ai); m.put(k, g); }
                Benda b = new Benda();
                b.kunci = Wijet.APP + i.provider.flattenToString();
                b.nama = i.loadLabel(pm);
                b.info = i;
                b.tetap = perluTetap(i);
                b.saiz = (i.targetCellWidth > 0 ? i.targetCellWidth : sel(i.minWidth, d)) + " × " + (i.targetCellHeight > 0 ? i.targetCellHeight : sel(i.minHeight, d));
                g.isi.add(b);
                n++;
            } catch (PackageManager.NameNotFoundException | RuntimeException e) { Log.i("CusRomKunci", "widget app: " + e); }
        }
        final int jumlah = n;
        utama.post(() -> {
            if (!isShowing()) return;
            semua.clear();
            semua.add(kita);
            semua.addAll(m.values());
            buka = kita;
            susun();
            Log.i("CusRomKunci", "pemilih widget: " + m.size() + " app, " + jumlah + " widget");
        });
    }

    private void susun() {
        baris.clear();
        int w = akar.getWidth() > 0 ? akar.getWidth() : a.getResources().getDisplayMetrics().widthPixels, per = Math.max(2, w / dp(190));
        for (App g : semua) {
            List<Benda> kena = g.isi;
            if (!cari.isEmpty() && !g.nama.toLowerCase(Locale.getDefault()).contains(cari)) {
                kena = new ArrayList<>();
                for (Benda b : g.isi) if (b.nama != null && b.nama.toLowerCase(Locale.getDefault()).contains(cari)) kena.add(b);
                if (kena.isEmpty()) continue;
            }
            baris.add(g);
            if (cari.isEmpty() && g != buka) continue;
            for (int i = 0; i < kena.size(); i += per) {
                Benda[] r = new Benda[per];
                for (int k = 0; k < per && i + k < kena.size(); k++) r[k] = kena.get(i + k);
                baris.add(r);
            }
        }
        kosong.setVisibility(baris.isEmpty() ? View.VISIBLE : View.GONE);
        if (!semua.isEmpty()) kosong.setText(R.string.kunci_w_app_tiada);
        isi.notifyDataSetChanged();
    }

    // ---------------------------------------------------------------- paparan
    private final BaseAdapter isi = new BaseAdapter() {
        @Override public int getCount() { return baris.size(); }
        @Override public Object getItem(int i) { return baris.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return false; }
        @Override public View getView(int i, View v, ViewGroup g) { Object o = baris.get(i); return o instanceof App ? barisApp((App) o) : barisContoh((Benda[]) o); }
    };

    private View barisApp(App g) {
        LinearLayout l = new LinearLayout(a);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setMinimumHeight(dp(64));
        l.setPadding(dp(20), dp(8), dp(24), dp(8));
        ImageView i = new ImageView(a);
        i.setImageDrawable(g.ikon);
        if (g.kita) {                                   // glif putih: perlukan latar sendiri
            android.graphics.drawable.GradientDrawable o = new android.graphics.drawable.GradientDrawable();
            o.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            o.setColor(p.primary);
            i.setBackground(o);
            i.setPadding(dp(9), dp(9), dp(9), dp(9));
            i.setColorFilter(p.onPrimary);
        }
        l.addView(i, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView t = Ui.text(a, g.nama, 17, p.onSurface, true);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(16), 0, dp(12), 0);
        l.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        l.addView(Ui.text(a, String.valueOf(g.isi.size()), 14, p.onSurfaceVar, false));
        if (cari.isEmpty()) {
            ImageView d = Ui.icon(a, R.drawable.ic_m_down, p.onSurfaceVar, 24);
            d.setRotation(g == buka ? 180 : 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(24), dp(24));
            lp.setMarginStart(dp(8));
            l.addView(d, lp);
            l.setBackground(Ui.ripple(a, kotak(p.bg, 0), p.onSurface));
            l.setOnClickListener(v -> { buka = g == buka ? null : g; susun(); });
        }
        return l;
    }

    private View barisContoh(Benda[] r) {
        LinearLayout l = new LinearLayout(a);
        l.setPadding(dp(12), 0, dp(12), dp(8));
        for (Benda b : r) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
            lp.setMargins(dp(4), 0, dp(4), 0);
            l.addView(b == null ? new View(a) : contoh(b), lp);
        }
        return l;
    }

    private View contoh(Benda b) {
        boolean on = tuan.ada(b.kunci);
        int latar = on ? p.primary : p.surface, huruf = on ? p.onPrimary : p.onSurface, kedua = on ? p.onPrimary : p.onSurfaceVar;
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(10), dp(10), dp(10), dp(12));
        l.setBackground(Ui.ripple(a, kotak(latar, 24), huruf));
        FrameLayout f = new FrameLayout(a);
        f.setBackground(kotak(p.surfaceHi, 16));
        f.setClipToOutline(true);
        ImageView g = new ImageView(a);
        g.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (b.info == null) {
            g.setImageDrawable(a.getDrawable(b.ikon));
            g.setImageTintList(android.content.res.ColorStateList.valueOf(p.primary));
            f.addView(g, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        } else {
            f.addView(g, new FrameLayout.LayoutParams(-1, -1));
            g.setPadding(dp(8), dp(8), dp(8), dp(8));
            Drawable d = gambar.get(b.kunci);
            if (d != null) g.setImageDrawable(d); else rupa(b, g);
        }
        l.addView(f, new LinearLayout.LayoutParams(-1, dp(b.info == null ? 64 : 100)));
        TextView t = Ui.text(a, b.nama, 14, huruf, true);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(4), dp(8), dp(4), 0);
        l.addView(t);
        String s = on ? a.getString(R.string.kunci_w_sudah) : b.tetap ? b.saiz + " · " + a.getString(R.string.kunci_w_tetap) : b.saiz;
        TextView q = Ui.text(a, s, 13, kedua, false);
        q.setPadding(dp(4), dp(1), dp(4), 0);
        l.addView(q);
        l.setContentDescription(b.nama + ", " + s);
        l.setSelected(on);
        l.setOnClickListener(v -> { tuan.ketik(b.kunci, b.info, b.tetap); isi.notifyDataSetChanged(); });
        return l;
    }

    /** Gambar contoh app itu; jika ia hanya memberi susun atur, susun atur itu dilukis; akhir sekali ikonnya. */
    private void rupa(Benda b, ImageView g) {
        if (kerja.isShutdown()) return;
        kerja.execute(() -> {
            Drawable d = null;
            try { d = b.info.loadPreviewImage(a, 0); } catch (RuntimeException e) { Log.i("CusRomKunci", "contoh: " + e); }
            final Drawable s = d;
            utama.post(() -> {
                if (!isShowing()) return;
                Drawable z = s != null ? s : lukis(b.info);
                if (z == null) try { z = b.info.loadIcon(a, 0); } catch (RuntimeException ignored) { }
                if (z == null) return;
                gambar.put(b.kunci, z);
                g.setImageDrawable(z);
            });
        });
    }

    private Drawable lukis(AppWidgetProviderInfo i) {
        if (i.previewLayout == 0) return null;
        try {
            FrameLayout f = new FrameLayout(a);
            f.addView(new RemoteViews(i.provider.getPackageName(), i.previewLayout).apply(a, f));
            int w = Math.max(dp(110), Math.min(i.minWidth, dp(360))), h = Math.max(dp(56), Math.min(i.minHeight, dp(300)));
            f.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            f.layout(0, 0, w, h);
            Bitmap m = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            f.draw(new Canvas(m));
            return new BitmapDrawable(a.getResources(), m);
        } catch (RuntimeException | LinkageError e) {
            Log.i("CusRomKunci", "contoh susun atur: " + e);
            return null;
        }
    }
}
