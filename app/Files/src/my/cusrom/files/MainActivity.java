package my.cusrom.files;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Pengurus fail: ringkasan storan, folder, kategori, carian dan Baru dipadam. */
public final class MainActivity extends Activity {
    private static final int HOME = 0, DIR = 1, CAT = 2, CARI = 3, TONG = 4;

    private static final class Tempat {
        final int k, cat;
        final String path;
        int pos;
        Tempat(int k, String path, int cat) { this.k = k; this.path = path; this.cat = cat; }
    }

    private U u;
    private FrameLayout root, badan;
    private LinearLayout tiang, atas, bawah;
    private HorizontalScrollView serpih;
    private GridView grid;
    private Senarai senarai;
    private TextView kosong;
    private Insets bars = Insets.NONE;
    private SharedPreferences sp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService kerja = Executors.newSingleThreadExecutor(), kira = Executors.newFixedThreadPool(2),
            jumlah = Executors.newSingleThreadExecutor();   // kerja panjang: tidak pernah di hadapan membuka folder
    private final List<Tempat> laluan = new ArrayList<>();
    private final LinkedHashMap<String, F> pilih = new LinkedHashMap<>();
    private List<Storan.Buang> tong = new ArrayList<>();
    private volatile List<Storan.Vol> vol = new ArrayList<>();
    private Storan.Ringkas ringkas;
    /** Menunggu folder tujuan. */
    private List<F> bawa;
    private boolean bawaPindah;
    private volatile int muat;
    private long mula;
    private long cari;
    private String soalan = "";
    private boolean back;
    private final OnBackInvokedCallback onBack = this::balik;

    private Tempat kini() { return laluan.get(laluan.size() - 1); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        mula = SystemClock.elapsedRealtime();
        u = new U(this, false);
        sp = getSharedPreferences("fail", 0);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(u.bg));
        U.edge(this, !u.dark);
        root = new FrameLayout(this);
        tiang = new LinearLayout(this);
        tiang.setOrientation(LinearLayout.VERTICAL);
        atas = new LinearLayout(this);
        atas.setGravity(Gravity.CENTER_VERTICAL);
        serpih = new HorizontalScrollView(this);
        serpih.setHorizontalScrollBarEnabled(false);
        badan = new FrameLayout(this);
        tiang.addView(atas, new LinearLayout.LayoutParams(-1, u.dp(60)));
        tiang.addView(serpih, new LinearLayout.LayoutParams(-1, -2));
        tiang.addView(badan, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(tiang);
        grid = new GridView(this);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setClipToPadding(false);
        grid.setVerticalScrollBarEnabled(true);
        senarai = new Senarai();
        grid.setAdapter(senarai);
        kosong = u.label("", 16, u.sub, false);
        kosong.setGravity(Gravity.CENTER);
        kosong.setPadding(u.dp(40), 0, u.dp(40), 0);
        bawah = new LinearLayout(this);
        bawah.setOrientation(LinearLayout.VERTICAL);
        root.addView(bawah, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        root.setOnApplyWindowInsetsListener((v, i) -> {
            Insets s = U.bars(i), k = i.getInsets(android.view.WindowInsets.Type.ime());
            bars = Insets.of(s.left, s.top, s.right, Math.max(s.bottom, k.bottom));
            letak();
            return i;
        });
        setContentView(root);
        laluan.add(new Tempat(HOME, null, 0));
        if (b != null && b.getString("path") != null) laluan.add(new Tempat(DIR, b.getString("path"), 0));
        if (boleh()) ringkas = Storan.buka(sp.getString("rumah", ""), vol);   // terus lengkap; disegarkan di latar
        lukis();
        ui.postDelayed(() -> { if (!jumlah.isShutdown()) jumlah.execute(this::bersihTong); }, 8000);
        if (b == null) terus(getIntent());
    }

    /** Extra "folder": buka terus folder itu (pintasan dari app CusRom lain). Paparan sahaja. */
    private void terus(Intent i) {
        String p = i == null ? null : "android.intent.action.VIEW_DOWNLOADS".equals(i.getAction()) ? Storan.muatTurun() : i.getStringExtra("folder");
        if (p != null && p.startsWith("/storage/")) pergi(new Tempat(DIR, p, 0));
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); sorokPapan(); terus(i); }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        if (kini().k == DIR) b.putString("path", kini().path);
    }

    @Override protected void onResume() {
        super.onResume();
        Tugas.pemerhati = tamat -> { if (tamat) isi(); kad(); };
        isi();
        kad();
    }

    @Override protected void onPause() { super.onPause(); Tugas.pemerhati = null; }

    @Override protected void onDestroy() {
        super.onDestroy();
        hentiCari();
        kerja.shutdown();
        kira.shutdownNow();
        jumlah.shutdown();
    }

    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); lukis(); }

    private boolean landskap() { return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE; }

    private boolean boleh() { return Environment.isExternalStorageManager(); }

    /** Tong yang melebihi 30 hari dikosongkan senyap-senyap. */
    private void bersihTong() {
        if (!boleh()) return;
        List<String> l = Storan.tamat(this);
        if (l.isEmpty()) return;
        long id = Rs.mula(Rs.PADAM, Rs.b(l), new byte[0], 0);
        long[] s = new long[9];
        while (Rs.status(id, s) && s[0] < Rs.SIAP) try { Thread.sleep(100); } catch (InterruptedException e) { break; }
        Rs.kawal(id, 3);
    }

    // ------------------------------------------------------------------ navigasi
    private void pergi(Tempat t) {
        kini().pos = grid.getFirstVisiblePosition();
        laluan.add(t);
        pilih.clear();
        senarai.set(new ArrayList<>());
        lukis();
        isi();
    }

    private void balik() {
        if (!pilih.isEmpty()) { pilih.clear(); lukis(); return; }
        if (laluan.size() == 1) { if (bawa != null) { bawa = null; lukis(); } else finish(); return; }
        if (kini().k == CARI) hentiCari();
        laluan.remove(laluan.size() - 1);
        senarai.set(new ArrayList<>());
        lukis();
        isi();
    }

    private void jejak() {
        boolean want = laluan.size() > 1 || !pilih.isEmpty() || bawa != null;
        if (want == back) return;
        back = want;
        OnBackInvokedDispatcher d = getOnBackInvokedDispatcher();
        if (want) d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, onBack);
        else d.unregisterOnBackInvokedCallback(onBack);
    }

    /** Muat isi tempat semasa di latar. */
    private void isi() {
        if (!boleh()) { lukis(); return; }
        Tempat t = kini();
        int n = ++muat;
        if (t.k == CARI) return;
        if (t.k == HOME) { isiRumah(n); return; }
        boolean sorok = sp.getBoolean("sorok", false);
        int susun = sp.getInt("susun", 0);
        kerja.execute(() -> {
            List<F> l = new ArrayList<>();
            List<Storan.Buang> b = null;
            byte[] raw = null;
            if (n != muat) return;
            List<Storan.Vol> v = vol.isEmpty() ? Storan.semua(this) : null;   // dibuka terus ke folder, belum pernah ke laman utama
            if (t.k == CAT) l = Storan.kategori(this, t.cat, () -> n != muat, x -> ui.post(() -> { if (n == muat && !isDestroyed() && senarai.f.isEmpty()) senarai.set(x); }));
            else if (t.k == TONG) { b = Storan.tong(this); for (Storan.Buang x : b) l.add(x.f); }
            else { raw = Rs.isi(Rs.b(t.path), sorok, susun); if (raw != null) l = F.baca(raw, t.path); }
            final List<Storan.Buang> fb = b;
            final List<F> fl = l;
            final boolean gagal = t.k == DIR && raw == null;
            ui.post(() -> {
                if (n != muat || isDestroyed()) return;
                if (v != null) { vol = v; lukis(); }
                if (fb != null) tong = fb;
                boolean baru = senarai.f.isEmpty();
                senarai.set(fl);
                kosong.setText(fl.isEmpty() ? getString(gagal ? R.string.unreadable : R.string.empty) : "");
                if (baru && t.pos > 0) grid.setSelection(t.pos);
                if (!pilih.isEmpty()) lukis();
                Log.i(Tugas.TAG, "senarai " + (t.path == null ? t.k : t.path) + " " + fl.size());
            });
        });
    }

    /** Storan dan fail terkini dahulu, jumlah kategori kemudian. Dilukis semula hanya jika ada yang berubah. */
    private void isiRumah(int n) {
        kerja.execute(() -> {
            if (n != muat) return;
            List<Storan.Vol> v = Storan.semua(this);
            Storan.Ringkas r = new Storan.Ringkas();
            r.terkini.addAll(Storan.terkini(this));
            ui.post(() -> {
                if (n != muat || isDestroyed()) return;
                Storan.Ringkas x = new Storan.Ringkas();
                x.terkini.addAll(r.terkini);
                if (ringkas != null) { System.arraycopy(ringkas.saiz, 0, x.saiz, 0, x.saiz.length); x.muat = ringkas.muat; x.siap = ringkas.siap; }
                tunjuk(v, x, "terkini");
                jumlah.execute(() -> {
                    if (!Storan.jumlah(this, r, () -> n != muat)) return;
                    r.siap = true;
                    String j = Storan.simpan(v, r);
                    if (!j.equals(sp.getString("rumah", ""))) sp.edit().putString("rumah", j).apply();
                    ui.post(() -> { if (n == muat && !isDestroyed()) tunjuk(v, r, "jumlah"); });
                });
            });
        });
    }

    private void tunjuk(List<Storan.Vol> v, Storan.Ringkas r, String apa) {
        boolean sama = ringkas != null && ringkas.siap == r.siap && Storan.simpan(vol, ringkas).equals(Storan.simpan(v, r));
        vol = v;
        ringkas = r;
        if (!sama) lukis();
        Log.i(Tugas.TAG, "rumah " + apa + (sama ? " sama " : " baru ") + (SystemClock.elapsedRealtime() - mula) + " ms");
    }

    // ------------------------------------------------------------------ susun atur
    private void letak() {
        tiang.setPadding(bars.left, bars.top, bars.right, 0);
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) bawah.getLayoutParams();
        p.width = landskap() ? u.dp(520) : -1;
        p.bottomMargin = bars.bottom + u.dp(10);
        p.leftMargin = p.rightMargin = u.dp(14);
        bawah.setLayoutParams(p);
        int ruang = bars.bottom + u.dp(16) + (bawah.getChildCount() > 0 ? u.dp(104) : 0);
        int sisi = u.dp(18);
        grid.setPadding(sisi, u.dp(4), sisi - u.dp(8), ruang);
        for (int i = 0; i < badan.getChildCount(); i++) if (badan.getChildAt(i).getTag() == "rumah") ruangRumah(badan.getChildAt(i), ruang);
    }

    private void ruangRumah(View v, int ruang) {
        if (v instanceof ScrollView s) { s.getChildAt(0).setPadding(u.dp(18), u.dp(2), u.dp(18), ruang); return; }
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) ruangRumah(g.getChildAt(i), ruang);
    }

    private void lukis() {
        jejak();
        Tempat t = kini();
        int skrol = 0;
        for (int i = 0; i < badan.getChildCount(); i++) if (badan.getChildAt(i) instanceof ScrollView s) skrol = s.getScrollY();
        atas.removeAllViews();
        serpih.removeAllViews();
        badan.removeAllViews();
        atas.setPadding(u.dp(t.k == HOME && pilih.isEmpty() ? 20 : 6), u.dp(4), u.dp(6), 0);
        if (!boleh()) { minta(); return; }
        if (!pilih.isEmpty()) barPilih();
        else if (t.k == CARI) barCari();
        else {
            if (t.k != HOME) atas.addView(u.icon(R.drawable.ic_back, R.string.back, v -> balik()));
            TextView n = u.label(tajuk(t), t.k == HOME ? 28 : 21, u.text, true);
            n.setMaxLines(1);
            atas.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
            if (t.k != TONG) atas.addView(u.icon(R.drawable.ic_search, R.string.search, v -> mulaCari()));
            atas.addView(u.icon(R.drawable.ic_more, R.string.more, v -> menu()));
        }
        serpih.setVisibility(t.k == DIR ? View.VISIBLE : View.GONE);
        if (t.k == DIR) serpihan(t.path);
        if (t.k == HOME) { View r = rumah(); r.setTag("rumah"); badan.addView(r); if (r instanceof ScrollView s && skrol > 0) { int y = skrol; s.post(() -> s.scrollTo(0, y)); } }
        else {
            grid.setNumColumns(landskap() ? 2 : 1);
            grid.setHorizontalSpacing(u.dp(14));
            badan.addView(grid);
            badan.addView(kosong, new FrameLayout.LayoutParams(-1, -1));
            senarai.notifyDataSetChanged();
        }
        kad();
    }

    private void minta() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setPadding(u.dp(40), 0, u.dp(40), 0);
        TextView t = u.label(getString(R.string.need), 16, u.sub, false);
        t.setMaxLines(5);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, u.dp(18));
        l.addView(t);
        l.addView(u.pill(getString(R.string.allow), true, v -> buka(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())))), new LinearLayout.LayoutParams(-2, u.dp(48)));
        badan.addView(l, new FrameLayout.LayoutParams(-1, -1));
    }

    private String tajuk(Tempat t) {
        switch (t.k) {
            case HOME: return getString(R.string.app_name);
            case CAT: return getString(new int[]{0, R.string.images, R.string.video, R.string.audio, R.string.docs, R.string.apk, 0, 0}[t.cat]);
            case TONG: return getString(R.string.recent_del);
            default: return namaFolder(t.path);
        }
    }

    private Storan.Vol volUntuk(String p) {
        for (Storan.Vol v : vol) if (p.equals(v.root) || p.startsWith(v.root + "/")) return v;
        return null;
    }

    private String namaFolder(String p) {
        Storan.Vol v = volUntuk(p);
        return v != null && p.equals(v.root) ? v.name : p.substring(p.lastIndexOf('/') + 1);
    }

    /** Serpihan laluan: tekan untuk naik ke mana-mana aras. */
    private void serpihan(String path) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(u.dp(18), 0, u.dp(18), u.dp(8));
        Storan.Vol v = volUntuk(path);
        String r = v == null ? path : v.root;
        List<String> p = new ArrayList<>();
        p.add(r);
        if (path.length() > r.length()) for (String s : path.substring(r.length() + 1).split("/")) p.add(p.get(p.size() - 1) + "/" + s);
        for (int i = 0; i < p.size(); i++) {
            if (i > 0) {
                ImageView a = new ImageView(this);
                a.setImageResource(R.drawable.ic_right);
                a.setImageTintList(ColorStateList.valueOf(u.sub));
                l.addView(a, new LinearLayout.LayoutParams(u.dp(18), u.dp(18)));
            }
            String x = p.get(i);
            boolean on = i == p.size() - 1;
            TextView c = u.pill(namaFolder(x), on, w -> { if (!on) naik(x); });
            c.setMinHeight(u.dp(34));
            c.setMaxWidth(u.dp(200));
            c.setMaxLines(1);
            c.setPadding(u.dp(14), 0, u.dp(14), 0);
            l.addView(c, new LinearLayout.LayoutParams(-2, u.dp(34)));
        }
        serpih.addView(l);
        serpih.post(() -> serpih.fullScroll(View.FOCUS_RIGHT));
    }

    private void naik(String x) {
        for (int i = laluan.size() - 1; i > 0; i--) {
            Tempat t = laluan.get(i);
            if (t.k == DIR && t.path.equals(x)) {
                while (laluan.size() > i + 1) laluan.remove(laluan.size() - 1);
                pilih.clear();
                senarai.set(new ArrayList<>());
                lukis();
                isi();
                return;
            }
        }
        pergi(new Tempat(DIR, x, 0));
    }

    // ------------------------------------------------------------------ laman utama
    private View rumah() {
        LinearLayout a = lajur(), b = landskap() ? lajur() : a;
        for (Storan.Vol v : vol) kadStoran(a, v);
        LinearLayout baris = null;
        int[] n = {R.string.images, R.string.video, R.string.audio, R.string.docs, R.string.apk, R.string.downloads};
        int[] j = {F.IMG, F.VID, F.AUD, F.DOC, F.APK, -1};
        for (int i = 0; i < 6; i++) {
            if (i % 3 == 0) { baris = new LinearLayout(this); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = u.dp(10); a.addView(baris, p); }
            final int k = j[i];
            LinearLayout c = new LinearLayout(this);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setPadding(u.dp(13), u.dp(13), u.dp(8), u.dp(13));
            c.setBackground(u.press(u.pane(u.card, u.dp(22)), u.dp(22)));
            c.setOnClickListener(v -> pergi(k < 0 ? new Tempat(DIR, Storan.muatTurun(), 0) : new Tempat(CAT, null, k)));
            c.addView(kotak(k < 0 ? F.FOLDER : k, k < 0 ? R.drawable.ic_download : F.ICON[k], 38));
            TextView t = u.label(getString(n[i]), 14, u.text, true);
            t.setMaxLines(1);
            t.setPadding(0, u.dp(9), 0, 0);
            c.addView(t);
            TextView s = u.label(ringkas == null || !ringkas.siap ? " " : saiz(k < 0 ? ringkas.muat : ringkas.saiz[k]), 13, u.sub, false);
            c.addView(s);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            if (i % 3 > 0) p.setMarginStart(u.dp(10));
            baris.addView(c, p);
        }
        TextView h = u.label(getString(R.string.recent), 18, u.text, true);
        h.setPadding(0, landskap() ? u.dp(4) : u.dp(20), 0, u.dp(4));
        b.addView(h);
        if (ringkas != null) for (F f : ringkas.terkini) {
            View v = senarai.baris(null, f, namaFolder(new File(f.path).getParent()) + "  ·  " + saiz(f.size));
            b.addView(v);
        }
        if (!landskap()) return skrol(a);
        LinearLayout d = new LinearLayout(this);
        d.addView(skrol(a), new LinearLayout.LayoutParams(0, -1, 1));
        d.addView(skrol(b), new LinearLayout.LayoutParams(0, -1, 1));
        return d;
    }

    private LinearLayout lajur() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }

    private ScrollView skrol(View v) {
        ScrollView s = new ScrollView(this);
        s.setVerticalScrollBarEnabled(false);
        s.addView(v);
        return s;
    }

    private void kadStoran(LinearLayout a, Storan.Vol v) {
        LinearLayout k = lajur();
        k.setPadding(u.dp(16), u.dp(16), u.dp(16), u.dp(14));
        k.setBackground(u.press(u.pane(u.card, u.dp(24)), u.dp(24)));
        k.setOnClickListener(x -> pergi(new Tempat(DIR, v.root, 0)));
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView n = u.label(v.name, 17, u.text, true);
        n.setMaxLines(1);
        r.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(u.label(getString(R.string.used_of, saiz(v.total - v.free), saiz(v.total)), 13, u.sub, false));
        k.addView(r);
        LinearLayout bar = new LinearLayout(this);
        bar.setBackground(u.pane(u.dark ? 0xFF3A3B44 : 0xFFDCDEE8, u.dp(5)));
        bar.setClipToOutline(true);
        float guna = Math.max(0, v.total - v.free), sudah = 0;
        int[] w = {u.dark ? 0xFFFF9A90 : 0xFFE0695F, u.dark ? 0xFFB3A3FF : 0xFF7A63E0, u.dark ? 0xFFFFCB73 : 0xFFE5A02E, u.accent};
        int[] nama = {R.string.images, R.string.video, R.string.audio, R.string.other};
        LinearLayout kunci = new LinearLayout(this);
        for (int i = 0; i < 4; i++) {
            if (!v.dalaman && i < 3) continue;   // pecahan kategori merangkumi semua storan: kad SD hanya jumlah
            float s = i == 3 ? guna - sudah : ringkas == null ? 0 : Math.min(ringkas.saiz[i + 1], guna - sudah);
            sudah += s;
            View x = new View(this);
            x.setBackgroundColor(w[i]);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, s / Math.max(1f, v.total));
            if (s / v.total > 0.01f) p.setMarginEnd(u.dp(1.5f));
            bar.addView(x, p);
            LinearLayout l = new LinearLayout(this);
            l.setGravity(Gravity.CENTER_VERTICAL);
            View titik = new View(this);
            titik.setBackground(u.pane(w[i], u.dp(4)));
            LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(u.dp(8), u.dp(8));
            q.setMarginEnd(u.dp(5));
            l.addView(titik, q);
            TextView nm = u.label(getString(v.dalaman ? nama[i] : R.string.free_space, saiz(v.free)), 12, u.sub, false);
            nm.setMaxLines(1);
            l.addView(nm);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginEnd(u.dp(12));
            kunci.addView(l, lp);
        }
        bar.setWeightSum(1f);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, u.dp(10));
        p.topMargin = u.dp(14);
        p.bottomMargin = u.dp(11);
        k.addView(bar, p);
        k.addView(kunci);
        LinearLayout.LayoutParams o = new LinearLayout.LayoutParams(-1, -2);
        if (a.getChildCount() > 0) o.topMargin = u.dp(10);
        a.addView(k, o);
    }

    private String saiz(long b) { return Formatter.formatShortFileSize(this, Math.max(0, b)); }

    private FrameLayout kotak(int type, int icon, int dp) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(u.pane(F.bg(type, u.dark), u.dp(dp * 0.31f)));
        ImageView i = new ImageView(this);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(F.fg(type, u.dark)));
        f.addView(i, new FrameLayout.LayoutParams(u.dp(dp * 0.52f), u.dp(dp * 0.52f), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(u.dp(dp), u.dp(dp)));
        return f;
    }

    // ------------------------------------------------------------------ senarai
    private final Map<String, String> ukuran = new HashMap<>();

    private final class Senarai extends BaseAdapter {
        List<F> f = new ArrayList<>();

        void set(List<F> l) { f = l; notifyDataSetChanged(); }

        @Override public int getCount() { return f.size(); }
        @Override public Object getItem(int i) { return f.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View v, ViewGroup g) {
            F x = f.get(i);
            String s;
            if (kini().k == TONG && i < tong.size()) {
                Storan.Buang b = tong.get(i);
                s = getString(R.string.days_left, Math.max(0, 30 - (System.currentTimeMillis() - b.bila) / Storan.HARI)) + "  ·  " + new File(b.asal).getParentFile().getName();
            } else if (x.dir) s = null;
            else s = saiz(x.size) + "  ·  " + (kini().k == CARI || kini().k == CAT ? namaFolder(new File(x.path).getParent())
                    : DateUtils.getRelativeTimeSpanString(x.time, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS, DateUtils.FORMAT_ABBREV_ALL));
            return baris(v, x, s);
        }

        /** Satu baris; sub null = kiraan folder dimuat di latar. */
        View baris(View v, F x, String sub) {
            Baris r = v != null ? (Baris) v.getTag() : new Baris();
            r.isi(x, sub);
            return r.v;
        }
    }

    private final class Baris {
        final LinearLayout v = new LinearLayout(MainActivity.this);
        final FrameLayout kotak = new FrameLayout(MainActivity.this);
        final ImageView ikon = new ImageView(MainActivity.this), imej = new ImageView(MainActivity.this), lagi;
        final TextView nama = u.label("", 15.5f, u.text, false), sub = u.label("", 13, u.sub, false);
        F f;

        Baris() {
            v.setTag(this);
            v.setGravity(Gravity.CENTER_VERTICAL);
            v.setMinimumHeight(u.dp(62));
            kotak.setClipToOutline(true);
            imej.setScaleType(ImageView.ScaleType.CENTER_CROP);
            kotak.addView(ikon, new FrameLayout.LayoutParams(u.dp(23), u.dp(23), Gravity.CENTER));
            kotak.addView(imej, new FrameLayout.LayoutParams(-1, -1));
            v.addView(kotak, new LinearLayout.LayoutParams(u.dp(44), u.dp(44)));
            LinearLayout c = lajur();
            nama.setSingleLine(true);
            nama.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            sub.setMaxLines(1);
            sub.setPadding(0, u.dp(1), 0, 0);
            c.addView(nama);
            c.addView(sub);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMarginStart(u.dp(14));
            v.addView(c, p);
            lagi = u.icon(R.drawable.ic_more, R.string.more, w -> menuFail(f));
            lagi.setImageTintList(ColorStateList.valueOf(u.sub));
            lagi.setScaleX(0.85f);
            lagi.setScaleY(0.85f);
            v.addView(lagi);
            v.setBackground(u.press(null, u.dp(16)));
            v.setOnClickListener(w -> { if (pilih.isEmpty()) tekan(f); else togol(f); });
            v.setOnLongClickListener(w -> { if (kini().k != HOME && bawa == null) togol(f); else menuFail(f); return true; });
        }

        void isi(F x, String s) {
            f = x;
            boolean on = pilih.containsKey(x.path);
            kotak.setBackground(u.pane(on ? u.accent : F.bg(x.type, u.dark), u.dp(13)));
            ikon.setImageResource(on ? R.drawable.ic_check : F.ICON[x.type]);
            ikon.setImageTintList(ColorStateList.valueOf(on ? u.ink : F.fg(x.type, u.dark)));
            nama.setText(x.name);
            v.setContentDescription(x.name);
            v.setSelected(on);
            lagi.setVisibility(pilih.isEmpty() ? View.VISIBLE : View.INVISIBLE);
            imej.setTag(null);
            imej.setImageDrawable(null);
            if (!on && Kecil.boleh(x)) {
                if (Kecil.ada(x) != null) imej.setImageBitmap(Kecil.ada(x));
                else Kecil.minta(imej, x, () -> imej.setImageBitmap(Kecil.ada(x)));
            }
            if (s != null) { sub.setText(s); return; }
            String k = Kecil.kunci(x);
            sub.setText(ukuran.getOrDefault(k, " "));
            if (!ukuran.containsKey(k) && !kira.isShutdown()) kira.execute(() -> {
                // bilangan item dahulu (satu senarai folder), saiz seluruh isi kemudian
                long[] o = new long[3];
                if (f != x || !Rs.ukur(Rs.b(x.path), 0, o)) return;
                String t = o[0] == 1 ? getString(R.string.item1) : getString(R.string.items, o[0]);
                ui.post(() -> {
                    if (f == x) sub.setText(t);
                    if (!jumlah.isShutdown()) jumlah.execute(() -> {
                        if (f != x || !Rs.ukur(Rs.b(x.path), 20000, o)) return;
                        String z = t + (o[2] > 0 ? "  ·  " + saiz(o[2]) : "");
                        ui.post(() -> { ukuran.put(k, z); if (f == x) sub.setText(z); });
                    });
                });
            });
        }
    }

    private void togol(F f) {
        if (pilih.remove(f.path) == null) pilih.put(f.path, f);
        lukis();
    }

    private void tekan(F f) {
        Tempat t = kini();
        if (t.k == TONG) { menuFail(f); return; }
        if (f.dir) { sorokPapan(); pergi(new Tempat(DIR, f.path, 0)); return; }
        if ("zip".equals(F.ext(f.name))) { menuFail(f); return; }
        lihat(f, false);
    }

    private void lihat(F f, boolean tanya) {
        kerja.execute(() -> {
            Uri m = null;   // URI MediaStore: Galeri boleh meleret ke foto seterusnya
            if (f.type == F.IMG || f.type == F.VID) {
                Uri b = f.type == F.IMG ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                try (android.database.Cursor c = getContentResolver().query(b, new String[]{"_id"}, "_data=?", new String[]{f.path}, null)) {
                    if (c != null && c.moveToFirst()) m = android.content.ContentUris.withAppendedId(b, c.getLong(0));
                } catch (RuntimeException ignored) { }
            }
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(m != null ? m : Kongsi.uri(f), F.mime(f.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ui.post(() -> buka(tanya ? Intent.createChooser(i, null) : i));
        });
    }

    private void buka(Intent i) {
        try { startActivity(i); } catch (ActivityNotFoundException | SecurityException e) { u.toast(R.string.e_open); }
    }

    // ------------------------------------------------------------------ pilihan dan tindakan
    private void barPilih() {
        atas.addView(u.icon(R.drawable.ic_close, R.string.cancel, v -> balik()));
        atas.addView(u.label(getString(R.string.selected, pilih.size()), 20, u.text, true), new LinearLayout.LayoutParams(0, -2, 1));
        atas.addView(u.icon(R.drawable.ic_check, R.string.select_all, v -> {
            boolean semua = pilih.size() == senarai.f.size();
            pilih.clear();
            if (!semua) for (F f : senarai.f) pilih.put(f.path, f);
            lukis();
        }));
        atas.addView(u.icon(R.drawable.ic_more, R.string.more, v -> menuFail(null)));
    }

    private List<F> dipilih() { return new ArrayList<>(pilih.values()); }

    /** Kad terapung di bawah: tindakan pilihan, tujuan pindah/salin, dan kemajuan kerja. */
    private void kad() {
        int n = bawah.getChildCount();
        Tugas.Kerja k = Tugas.kini;
        View lama = n > 0 ? bawah.getChildAt(0) : null;
        if (k != null && lama != null && lama.getTag() == k && pilih.isEmpty() && n == (bawa != null ? 2 : 1)) { majukan(lama, k); return; }
        bawah.removeAllViews();
        if (k != null) { View v = kadKerja(k); v.setTag(k); bawah.addView(v); majukan(v, k); }
        if (bawa != null) barBawa();
        if (!pilih.isEmpty()) barTindakan();
        letak();
    }

    private void majukan(View v, Tugas.Kerja k) {
        ProgressBar p = v.findViewById(1);
        float f = k.bahagian();
        p.setIndeterminate(f < 0);
        if (f >= 0) p.setProgress(Math.round(f * 1000));
        ((TextView) v.findViewById(2)).setText(k.baris(this));
        ImageView j = v.findViewById(3);
        j.setImageResource(k.jeda ? R.drawable.ic_play : R.drawable.ic_pause);
        j.setContentDescription(getString(k.jeda ? R.string.resume : R.string.pause));
    }

    private View kadKerja(Tugas.Kerja k) {
        LinearLayout l = lajur();
        l.setPadding(u.dp(18), u.dp(4), u.dp(6), u.dp(14));
        l.setBackground(u.pane(u.dark ? 0xFF2A3150 : 0xFF1D2338, u.dp(26)));
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = u.label(k.tajuk, 15, 0xFFFFFFFF, true);
        t.setMaxLines(1);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView j = u.icon(R.drawable.ic_pause, R.string.pause, v -> Tugas.kawal(k.jeda ? 0 : 1)), x = u.icon(R.drawable.ic_close, R.string.cancel, v -> Tugas.kawal(2));
        j.setId(3);
        for (ImageView i : new ImageView[]{j, x}) { i.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF)); r.addView(i); }
        l.addView(r);
        ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        p.setId(1);
        p.setMax(1000);
        p.setProgressTintList(ColorStateList.valueOf(0xFF9DB8FF));
        p.setIndeterminateTintList(ColorStateList.valueOf(0xFF9DB8FF));
        p.setProgressBackgroundTintList(ColorStateList.valueOf(0x66FFFFFF));
        LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(-1, u.dp(12));
        q.setMarginEnd(u.dp(12));
        l.addView(p, q);
        TextView s = u.label("", 13, 0xFFC3CAE2, false);
        s.setId(2);
        s.setMaxLines(1);
        s.setPadding(0, u.dp(5), 0, 0);
        l.addView(s);
        return l;
    }

    private void tambahKad(LinearLayout l) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        if (bawah.getChildCount() > 0) p.topMargin = u.dp(8);
        l.setBackground(u.bar(u.dp(26)));
        l.setElevation(u.dp(4));
        bawah.addView(l, p);
    }

    private void barTindakan() {
        LinearLayout l = new LinearLayout(this);
        l.setPadding(u.dp(6), u.dp(5), u.dp(6), u.dp(5));
        List<F> f = dipilih();
        if (kini().k == TONG) {
            alat(l, R.drawable.ic_restore, R.string.restore, v -> pulih(f));
            alat(l, R.drawable.ic_trash, R.string.delete, v -> padamTerus(f));
        } else {
            boolean folder = false;
            for (F x : f) folder |= x.dir;
            alat(l, R.drawable.ic_move, R.string.move, v -> angkat(f, true));
            alat(l, R.drawable.ic_copy, R.string.copy, v -> angkat(f, false));
            if (f.size() == 1) alat(l, R.drawable.ic_edit, R.string.rename, v -> tukarNama(f.get(0)));
            if (!folder) alat(l, R.drawable.ic_share, R.string.share, v -> kongsi(f));
            alat(l, R.drawable.ic_trash, R.string.delete, v -> buang(f));
        }
        tambahKad(l);
    }

    private void alat(LinearLayout l, int ic, int n, View.OnClickListener c) { l.addView(u.tool(ic, n, c), new LinearLayout.LayoutParams(0, -2, 1)); }

    private void angkat(List<F> f, boolean pindah) {
        bawa = f;
        bawaPindah = pindah;
        pilih.clear();
        lukis();
        if (kini().k != DIR) while (laluan.size() > 1) balik();
    }

    private void barBawa() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(u.dp(18), u.dp(8), u.dp(6), u.dp(8));
        boolean di = kini().k == DIR;
        TextView t = u.label(di ? getString(R.string.items, bawa.size()) : getString(R.string.pick_dest), 14, u.text, di);
        t.setMaxLines(2);
        l.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (di) {
            l.addView(u.icon(R.drawable.ic_add, R.string.new_folder, v -> folderBaru()));
            l.addView(u.pill(getString(bawaPindah ? R.string.move_here : R.string.copy_here), true, v -> letakDiSini()), new LinearLayout.LayoutParams(-2, u.dp(44)));
        }
        l.addView(u.icon(R.drawable.ic_close, R.string.cancel, v -> { bawa = null; lukis(); }));
        tambahKad(l);
    }

    private void letakDiSini() {
        String ke = kini().path;
        List<F> f = bawa;
        boolean pindah = bawaPindah;
        kerja.execute(() -> {
            boolean ada = false;
            for (F x : f) ada |= new File(ke, x.name).exists() && !ke.equals(new File(x.path).getParent());
            final boolean tembung = ada;
            ui.post(() -> {
                if (!tembung) { hantar(f, ke, pindah, 0); return; }
                u.sheet(getString(R.string.exists_t))
                        .row(R.drawable.ic_copy, getString(R.string.keep_both), null, () -> hantar(f, ke, pindah, 0))
                        .row(R.drawable.ic_check, getString(R.string.replace), null, () -> hantar(f, ke, pindah, 1))
                        .row(R.drawable.ic_right, getString(R.string.skip), null, () -> hantar(f, ke, pindah, 2)).show();
            });
        });
    }

    private void hantar(List<F> f, String ke, boolean pindah, int cara) {
        bawa = null;
        mula(pindah ? Rs.PINDAH : Rs.SALIN, Tugas.laluan(f), ke, cara, getString(pindah ? R.string.j_move : R.string.j_copy, f.size()));
    }

    private void mula(int op, List<String> dari, String ke, int cara, String tajuk) {
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED && !sp.getBoolean("tanya", false)) {
            sp.edit().putBoolean("tanya", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        pilih.clear();
        Tugas.tambah(this, new Tugas.Kerja(op, dari, ke, cara, tajuk));
        lukis();
    }

    private void imbas(String... p) { MediaScannerConnection.scanFile(this, p, null, null); }

    private void buang(List<F> f) {
        u.ask(getString(R.string.del_t, f.size()), getString(R.string.del_b), R.string.delete, () -> {
            pilih.clear();
            kerja.execute(() -> {
                List<F> gagal = Storan.buang(this, f);
                imbas(Tugas.laluan(f).toArray(new String[0]));
                ui.post(() -> { lukis(); isi(); if (!gagal.isEmpty()) padamTerus(gagal); });
            });
        });
    }

    private void padamTerus(List<F> f) {
        u.ask(getString(R.string.del_t, f.size()), getString(R.string.del_now_b), R.string.del_now, () -> {
            List<String> p = Tugas.laluan(f);
            if (kini().k == TONG) { p = new ArrayList<>(); for (Storan.Buang b : tong) if (f.contains(b.f)) p.add(b.folder.getPath()); }
            if (!p.isEmpty()) mula(Rs.PADAM, p, null, 0, getString(R.string.j_del, f.size()));
        });
    }

    private void pulih(List<F> f) {
        List<Storan.Buang> l = new ArrayList<>();
        for (Storan.Buang b : tong) if (f.contains(b.f)) l.add(b);
        pilih.clear();
        kerja.execute(() -> {
            boolean ok = true;
            for (Storan.Buang b : l) { ok &= Storan.pulih(b); imbas(b.asal); }
            final boolean o = ok;
            ui.post(() -> { lukis(); isi(); if (!o) u.toast(R.string.e_name); });
        });
    }

    private void kongsi(List<F> f) {
        ArrayList<Uri> l = new ArrayList<>();
        String m = null;
        for (F x : f) {
            l.add(Kongsi.uri(x));
            String t = F.mime(x.name);
            m = m == null || m.equals(t) ? t : m.split("/")[0].equals(t.split("/")[0]) ? m.split("/")[0] + "/*" : "*/*";
        }
        Intent i = new Intent(l.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE).setType(m);
        if (l.size() == 1) i.putExtra(Intent.EXTRA_STREAM, l.get(0)); else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, l);
        ClipData c = ClipData.newRawUri(null, l.get(0));
        for (int k = 1; k < l.size(); k++) c.addItem(new ClipData.Item(l.get(k)));
        i.setClipData(c);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        buka(Intent.createChooser(i, null));
    }

    /** f null = item yang dipilih. */
    private void menuFail(F f) {
        List<F> l = f == null ? dipilih() : List.of(f);
        if (l.isEmpty()) return;
        F x = l.get(0);
        U.Sheet s = u.sheet(l.size() == 1 ? x.name : getString(R.string.selected, l.size()));
        if (kini().k == TONG) {
            s.row(R.drawable.ic_restore, getString(R.string.restore), null, () -> pulih(l)).row(R.drawable.ic_trash, getString(R.string.del_now), null, () -> padamTerus(l)).show();
            return;
        }
        if (l.size() == 1 && !x.dir) {
            if ("zip".equals(F.ext(x.name))) s.row(R.drawable.ic_open, getString(R.string.extract), null, () ->
                    mula(Rs.UNZIP, List.of(x.path), x.path.substring(0, x.path.length() - 4), 0, getString(R.string.j_unzip, x.name)));
            s.row(R.drawable.ic_open, getString(R.string.open_with), null, () -> lihat(x, true));
        }
        s.row(R.drawable.ic_move, getString(R.string.move), null, () -> angkat(l, true));
        s.row(R.drawable.ic_copy, getString(R.string.copy), null, () -> angkat(l, false));
        if (l.size() == 1) s.row(R.drawable.ic_edit, getString(R.string.rename), null, () -> tukarNama(x));
        boolean folder = false;
        for (F y : l) folder |= y.dir;
        if (!folder) s.row(R.drawable.ic_share, getString(R.string.share), null, () -> kongsi(l));
        String ibu = new File(x.path).getParent();
        s.row(R.drawable.ic_compress, getString(R.string.compress), null, () ->
                mula(Rs.ZIP, Tugas.laluan(l), ibu + "/" + (l.size() == 1 ? x.name : namaFolder(ibu)) + ".zip", 0, getString(R.string.j_zip, l.size())));
        if (l.size() == 1) s.row(R.drawable.ic_info, getString(R.string.info), null, () -> butiran(x));
        s.row(R.drawable.ic_trash, getString(R.string.delete), null, () -> buang(l)).show();
    }

    private void butiran(F f) {
        U.Sheet s = u.sheet(f.name);
        s.row(0, getString(R.string.where), new File(f.path).getParent(), null);
        s.row(0, getString(R.string.modified), DateUtils.formatDateTime(this, f.time, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_SHOW_YEAR), null);
        if (!f.dir) { s.row(0, getString(R.string.size), Formatter.formatFileSize(this, f.size), null).show(); return; }
        kerja.execute(() -> {
            long[] o = new long[3];
            Rs.ukur(Rs.b(f.path), 500000, o);
            ui.post(() -> { if (!isDestroyed()) s.row(0, getString(R.string.contains), getString(R.string.contains_v, o[1], o[2] < 0 ? getString(R.string.many) : saiz(o[2])), null).show(); });
        });
    }

    private void menu() {
        Tempat t = kini();
        U.Sheet s = u.sheet(null);
        if (t.k == TONG) {
            s.row(R.drawable.ic_trash, getString(R.string.empty_bin), getString(R.string.bin_note), () -> { if (!senarai.f.isEmpty()) padamTerus(senarai.f); }).show();
            return;
        }
        if (t.k == DIR) s.row(R.drawable.ic_add, getString(R.string.new_folder), null, this::folderBaru);
        boolean h = sp.getBoolean("sorok", false);
        if (t.k == DIR) {
            int[] n = {R.string.s_name, R.string.s_date, R.string.s_size, R.string.s_type};
            s.row(R.drawable.ic_right, getString(R.string.sort), getString(n[sp.getInt("susun", 0)]), () -> {
                U.Sheet q = u.sheet(getString(R.string.sort));
                for (int i = 0; i < 4; i++) { final int k = i; q.row(sp.getInt("susun", 0) == i ? R.drawable.ic_check : R.drawable.ic_right, getString(n[i]), null, () -> { sp.edit().putInt("susun", k).apply(); isi(); }); }
                q.show();
            });
        }
        s.row(R.drawable.ic_file, getString(h ? R.string.hide_hidden : R.string.show_hidden), null, () -> { sp.edit().putBoolean("sorok", !h).apply(); isi(); });
        s.row(R.drawable.ic_trash, getString(R.string.recent_del), null, () -> pergi(new Tempat(TONG, null, 0))).show();
    }

    private void folderBaru() {
        String d = kini().path;
        tanyaNama(R.string.new_folder, R.string.create, "", 0, n -> new File(d, n).mkdir());
    }

    private void tukarNama(F f) {
        int dot = f.dir ? -1 : f.name.lastIndexOf('.');
        tanyaNama(R.string.rename, R.string.ok, f.name, dot > 0 ? dot : f.name.length(), n -> {
            File a = new File(f.path), b = new File(a.getParent(), n);
            // hanya huruf besar/kecil berubah: fail "sudah wujud" ialah dirinya sendiri
            if (b.exists() && !f.name.equalsIgnoreCase(n)) return false;
            boolean ok = a.renameTo(b);
            if (ok) imbas(a.getPath(), b.getPath());
            return ok;
        });
    }

    private void tanyaNama(int tajuk, int ya, String asal, int sel, java.util.function.Predicate<String> buat) {
        U.Sheet s = u.sheet(getString(tajuk));
        EditText e = medan(asal, R.string.folder_name);
        if (sel > 0) e.setSelection(0, sel);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, u.dp(52));
        p.bottomMargin = u.dp(12);
        e.setLayoutParams(p);
        s.view(e);
        Runnable go = () -> {
            String n = e.getText().toString().trim();
            if (n.isEmpty() || n.contains("/") || n.equals(".") || n.equals("..") || Rs.b(n).length > 255) { u.toast(R.string.e_name); return; }
            s.d.dismiss();
            pilih.clear();
            kerja.execute(() -> { boolean ok = n.equals(asal) || buat.test(n); ui.post(() -> { if (!ok) u.toast(R.string.e_name); lukis(); isi(); }); });
        };
        TextView b = u.pill(getString(ya), true, v -> go.run());
        LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(-1, u.dp(48));
        q.bottomMargin = u.dp(8);
        b.setLayoutParams(q);
        s.view(b);
        e.setOnEditorActionListener((v, a, k) -> { go.run(); return true; });
        s.show();
        e.requestFocus();
        e.postDelayed(() -> getSystemService(InputMethodManager.class).showSoftInput(e, 0), 150);
    }

    private EditText medan(String s, int hint) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setText(s);
        e.setHint(hint);
        e.setTextSize(16);
        e.setTextColor(u.text);
        e.setHintTextColor(u.sub);
        e.setBackground(u.pane(u.card, u.dp(18)));
        e.setPadding(u.dp(16), 0, u.dp(16), 0);
        return e;
    }

    // ------------------------------------------------------------------ carian
    private void mulaCari() {
        Tempat t = kini();
        soalan = "";
        kosong.setText("");
        pergi(new Tempat(CARI, t.k == DIR ? t.path : null, 0));
    }

    private void barCari() {
        atas.addView(u.icon(R.drawable.ic_back, R.string.back, v -> { sorokPapan(); balik(); }));
        EditText e = medan(soalan, kini().path == null ? R.string.search_hint : R.string.search_here);
        e.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        e.setSelection(soalan.length());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, u.dp(46), 1);
        p.setMarginEnd(u.dp(12));
        atas.addView(e, p);
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                soalan = s.toString();
                ui.removeCallbacks(tanya);
                ui.postDelayed(tanya, 220);
            }
        });
        e.setOnEditorActionListener((v, a, k) -> { sorokPapan(); return true; });
        if (soalan.isEmpty()) {
            e.requestFocus();
            e.postDelayed(() -> getSystemService(InputMethodManager.class).showSoftInput(e, 0), 120);
        }
    }

    private void sorokPapan() { getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0); }

    private final Runnable tanya = this::cariSekarang;
    private int temui;

    private void hentiCari() {
        ui.removeCallbacks(tanya);
        if (cari != 0) { Rs.kawal(cari, 2); Rs.kawal(cari, 3); cari = 0; }
    }

    private void cariSekarang() {
        hentiCari();
        if (kini().k != CARI) return;
        temui = 0;
        senarai.set(new ArrayList<>());
        kosong.setText("");
        if (soalan.trim().isEmpty()) return;
        List<String> r = new ArrayList<>();
        if (kini().path != null) r.add(kini().path); else for (Storan.Vol v : vol) r.add(v.root);
        if (r.isEmpty()) return;
        cari = Rs.mula(Rs.CARI, Rs.b(r), Rs.b(soalan), sp.getBoolean("sorok", false) ? 1 : 0);
        tinjau(cari);
    }

    private void tinjau(long id) {
        long[] s = new long[9];
        if (id != cari || id == 0 || !Rs.status(id, s)) return;
        if (s[7] != temui) { temui = (int) s[7]; senarai.set(F.baca(Rs.teks(id, 2), null)); }
        if (s[0] < Rs.SIAP) { ui.postDelayed(() -> tinjau(id), 90); return; }
        if (temui == 0) kosong.setText(R.string.nothing);
        Log.i(Tugas.TAG, "carian tamat " + temui);
        Rs.kawal(id, 3);
        cari = 0;
    }

    @Override public boolean onKeyUp(int k, KeyEvent e) {
        if (k == KeyEvent.KEYCODE_SEARCH && kini().k != CARI) { mulaCari(); return true; }
        return super.onKeyUp(k, e);
    }
}
