package my.cusrom.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.ApplicationExitInfo;
import android.app.SearchManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.AlarmClock;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.Toast;
import java.io.File;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Skrin utama CusRom. Enjin di Rust (Rs); di sini hanya data sistem, lukisan dan pelancaran app. */
public final class Utama extends Activity {
    static final String TAG = "CusRomLauncher";
    private static boolean sudahMula;           // susunan kekal dalam enjin selagi proses hidup

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService latar = Executors.newSingleThreadExecutor();
    /** Ikon dibaca berasingan, supaya senarai app dan simpanan tidak menunggunya. */
    private final ExecutorService lukisan = Executors.newSingleThreadExecutor(r -> new Thread(() -> { android.os.Process.setThreadPriority(5); r.run(); }, "ikon"));
    private Papan papan;
    private LauncherApps la;
    private Senarai senarai;
    private Bitmap[] ikon = {};
    private Pek pek;                            // thread ikon sahaja
    private volatile boolean pekLama = true;
    private String namaPek = "";
    private boolean[] diminta = {};
    private volatile int giliran;               // ikon daripada kumpulan lama dibuang
    private String jam = "", tarikh = "", penggera = "", bateri = "", lagu = "", artis = "";
    private boolean mengecas, media, main, tampak;
    private float paras;
    private MediaController mc;
    private File fail;
    private boolean mahuPek;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarContrastEnforced(false);
        w.setNavigationBarContrastEnforced(false);
        fail = new File(getFilesDir(), "susun.txt");
        boolean selamat = jaga();
        mahuPek = getIntent().getBooleanExtra("pek", false);
        la = getSystemService(LauncherApps.class);
        papan = new Papan(this);
        setContentView(papan);
        papan.medan.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(android.text.Editable s) { Rs.cari(Rs.b(s.toString())); papan.invalidate(); }
        });
        papan.medan.setOnEditorActionListener((v, a, e) -> {
            if (e != null && e.getAction() != KeyEvent.ACTION_DOWN) return true;
            Rs.tanda(2);
            acara();
            return true;
        });
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> { Rs.kembali(false); acara(); papan.invalidate(); });
        la.registerCallback(pakej, h);
        muat("");
        // ditanya semula setiap kali bermula sehingga pengguna memilih
        if (selamat || new File(getFilesDir(), "susun.lama").exists()) tanyaPulih();
    }

    /**
     * Skrin utama yang ranap berulang kali menjadikan telefon tidak boleh digunakan. Tiga kali dalam dua minit (Java, Rust atau
     * tidak bertindak balas, mengikut rekod Android): bermula semula dengan susunan lalai dan ikon app. Susunan lama disimpan.
     */
    private boolean jaga() {
        SharedPreferences p = getSharedPreferences("jaga", 0);
        long dahulu = p.getLong("hingga", 0), baharu = 0, ketiga = 0;
        int n = 0;
        for (ApplicationExitInfo x : getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 8)) {
            int r = x.getReason();
            if (x.getTimestamp() <= dahulu || r != ApplicationExitInfo.REASON_CRASH && r != ApplicationExitInfo.REASON_CRASH_NATIVE && r != ApplicationExitInfo.REASON_ANR) continue;
            if (n++ == 0) baharu = x.getTimestamp();
            if (n == 3) { ketiga = x.getTimestamp(); break; }
        }
        if (n < 3 || baharu - ketiga > 120_000 || System.currentTimeMillis() - baharu > 120_000) return false;
        Log.i(TAG, "ranap tiga kali: susunan lalai");
        SharedPreferences pek = getSharedPreferences("pek", 0);
        p.edit().putLong("hingga", baharu).putString("pek", pek.getString("id", null)).commit();
        pek.edit().putString("id", "").commit();
        File lama = new File(getFilesDir(), "susun.lama");
        if (fail.exists() && !fail.renameTo(lama) && !fail.delete()) Log.w(TAG, "susunan lama tidak dapat dialih");
        return true;
    }

    private void tanyaPulih() {
        File lama = new File(getFilesDir(), "susun.lama");
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(R.string.selamat).setMessage(R.string.selamat_isi).setCancelable(false)
                .setPositiveButton(R.string.selamat_kekal, (d, w) -> latar.execute(lama::delete));
        if (lama.exists()) b.setNegativeButton(R.string.selamat_pulih, (d, w) -> {
            // thread simpanan yang sama, supaya susunan lalai tidak ditulis selepas ini
            latar.execute(() -> {
                String id = getSharedPreferences("jaga", 0).getString("pek", null);
                SharedPreferences.Editor e = getSharedPreferences("pek", 0).edit();
                (id == null ? e.remove("id") : e.putString("id", id)).commit();
                if (!lama.renameTo(fail)) Log.w(TAG, "susunan lama tidak dapat dipulihkan");
                android.os.Process.killProcess(android.os.Process.myPid());
            });
        });
        AlertDialog g = b.show();
        for (int k : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) if (g.getButton(k) != null) g.getButton(k).setAllCaps(false);
    }

    @Override protected void onDestroy() {
        la.unregisterCallback(pakej);
        giliran++;
        lukisan.shutdown();
        latar.shutdown();
        super.onDestroy();
    }

    @Override protected void onStart() {
        super.onStart();
        tampak = true;
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        for (String a : new String[]{Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_BATTERY_CHANGED, AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED}) f.addAction(a);
        registerReceiver(siaran, f, RECEIVER_NOT_EXPORTED);
        masa();
        try {
            MediaSessionManager m = getSystemService(MediaSessionManager.class);
            m.addOnActiveSessionsChangedListener(sesi, null, h);
            sesi.onActiveSessionsChanged(m.getActiveSessions(null));
        } catch (SecurityException e) { Log.w(TAG, "tiada akses media: " + e.getMessage()); }
        Rs.tanda(0);
        bar();
        papan.invalidate();
    }

    @Override protected void onStop() {
        tampak = false;
        unregisterReceiver(siaran);
        try { getSystemService(MediaSessionManager.class).removeOnActiveSessionsChangedListener(sesi); } catch (SecurityException ignored) { }
        pemain(null);
        Rs.tanda(1);
        acara();
        simpan();
        super.onStop();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.getBooleanExtra("pek", false)) { if (senarai == null) mahuPek = true; else pilihPek(); return; }
        if (Intent.ACTION_MAIN.equals(i.getAction()) && tampak) { Rs.kembali(true); acara(); papan.invalidate(); }
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        papan.tema();
        bar();
        masa();
        if ((Rs.tetapan() >> 4 & 15) != 0 || !pilihanPek().isEmpty()) ikonSemula();
    }

    // ---------------------------------------------------------------- app
    private final LauncherApps.Callback pakej = new LauncherApps.Callback() {
        @Override public void onPackageRemoved(String p, UserHandle u) { muat(p); }
        @Override public void onPackageAdded(String p, UserHandle u) { muat(""); }
        @Override public void onPackageChanged(String p, UserHandle u) { muat(""); }
        @Override public void onPackagesAvailable(String[] p, UserHandle u, boolean r) { muat(""); }
        @Override public void onPackagesUnavailable(String[] p, UserHandle u, boolean r) { muat(""); }
    };

    private void muat(String dibuang) {
        if (latar.isShutdown()) return;
        latar.execute(() -> {
            long t = android.os.SystemClock.uptimeMillis();
            Senarai s;
            try { s = new Senarai(this); } catch (RuntimeException e) { Log.w(TAG, "senarai app", e); return; }
            h.post(() -> {
                if (isDestroyed()) return;
                if (!sudahMula) { Rs.mula(Rs.b(fail.getPath()), Rs.b(s.rekod), Rs.b(getString(R.string.folder_harian) + "\n" + getString(R.string.folder_kerja))); sudahMula = true; }
                else Rs.apps(Rs.b(s.rekod), Rs.b(dibuang));
                senarai = s;
                namaPek = "";
                pekLama = true;      // pek itu sendiri mungkin baru dipasang, dikemas kini atau dibuang
                ikonSemula();
                if (mahuPek) { mahuPek = false; pilihPek(); }
                Log.i(TAG, "senarai " + s.apps.size() + " app dalam " + (android.os.SystemClock.uptimeMillis() - t) + " ms");
            });
        });
    }

    // ---------------------------------------------------------------- pek ikon
    /** Belum memilih: Lawnicons jika ada dalam ROM. "" = pengguna memilih ikon asal app. */
    private String pilihanPek() {
        String id = getSharedPreferences("pek", 0).getString("id", null);
        return id != null ? id : Pek.lalai(this);
    }

    /** Pada thread ikon. */
    private Pek pek() {
        if (pekLama) {
            pekLama = false;
            pek = Pek.buka(this, pilihanPek());
        }
        return pek;
    }

    private void namaPek() {
        String id = pilihanPek();
        namaPek = getString(R.string.t_pek_asal);
        for (String[] p : Pek.semua(this)) if (p[0].equals(id)) namaPek = p[1];
        papan.invalidate();
    }

    /** Senarai pek dengan contoh sebenar ikonnya. */
    private void pilihPek() {
        if (senarai == null) return;
        java.util.List<String[]> l = Pek.semua(this);
        String kini = pilihanPek();
        int t = Rs.tetapan(), n = Math.round(38 * papan.d), jarak = Math.round(6 * papan.d), latarIkon = papan.latarIkon, isi = papan.isiIkon;
        android.widget.LinearLayout isian = new android.widget.LinearLayout(this);
        isian.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setPadding(0, 2 * jarak, 0, 0);
        sv.addView(isian);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(R.string.t_pek).setView(sv).setNegativeButton(R.string.t_tutup, null);
        Intent kedai = new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=icon%20pack&c=apps"));
        if (kedai.resolveActivity(getPackageManager()) != null) b.setNeutralButton(R.string.t_pek_lagi, (d, i) -> startActivity(kedai));
        AlertDialog dialog = b.create();
        Senarai s = senarai;
        for (String[] p : l) {
            android.widget.LinearLayout baris = new android.widget.LinearLayout(this);
            baris.setGravity(android.view.Gravity.CENTER_VERTICAL);
            baris.setMinimumHeight(Math.round(64 * papan.d));
            baris.setPadding(4 * jarak, jarak, 3 * jarak, jarak);
            android.util.TypedValue v = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, v, true);
            baris.setBackgroundResource(v.resourceId);
            android.widget.RadioButton radio = new android.widget.RadioButton(this);
            radio.setChecked(p[0].equals(kini));
            radio.setClickable(false);
            radio.setText(p[1]);
            radio.setTextSize(16);
            radio.setSingleLine(true);
            radio.setEllipsize(android.text.TextUtils.TruncateAt.END);
            baris.addView(radio, new android.widget.LinearLayout.LayoutParams(0, -2, 1));
            android.widget.ImageView[] g = new android.widget.ImageView[4];
            for (int i = 0; i < 4; i++) {
                g[i] = new android.widget.ImageView(this);
                android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(n, n);
                lp.leftMargin = jarak;
                if (i < 3 || papan.getWidth() > papan.d * 380) baris.addView(g[i], lp);
            }
            baris.setOnClickListener(w -> {
                getSharedPreferences("pek", 0).edit().putString("id", p[0]).apply();
                pekLama = true;
                namaPek();
                ikonSemula();
                dialog.dismiss();
            });
            isian.addView(baris);
            lukisan.execute(() -> {
                Pek x = Pek.buka(this, p[0]);
                for (int i = 0; i < 4; i++) {
                    if (s.contoh[i] < 0) continue;
                    Bitmap m;
                    try { m = Senarai.ikon(s.apps.get(s.contoh[i]), n, t & 15, (t >> 4 & 15) != 0, latarIkon, isi, x); } catch (RuntimeException | OutOfMemoryError e) { Log.w(TAG, "contoh pek", e); return; }
                    android.widget.ImageView w = g[i];
                    h.post(() -> w.setImageBitmap(m));
                }
            });
        }
        dialog.show();
    }

    private void ikonSemula() {
        giliran++;
        int n = senarai == null ? 0 : senarai.apps.size();
        Bitmap[] lama = ikon;
        ikon = new Bitmap[n];
        diminta = new boolean[n];
        if (lama.length == n) System.arraycopy(lama, 0, ikon, 0, n);   // yang lama kekal kelihatan sehingga yang baharu siap
        papan.invalidate();
    }

    /** Ikon app ke-i, atau null jika belum siap (ia akan dilukis semula sendiri). */
    Bitmap ikon(int i) {
        if (i < 0 || i >= ikon.length) return null;
        if (!diminta[i]) {
            diminta[i] = true;
            LauncherActivityInfo a = senarai.apps.get(i);
            int g = giliran, t = Rs.tetapan(), n = Math.round(60 * papan.d), latarIkon = papan.latarIkon, isi = papan.isiIkon;
            lukisan.execute(() -> {
                if (g != giliran) return;
                Bitmap b;
                try { b = Senarai.ikon(a, n, t & 15, (t >> 4 & 15) != 0, latarIkon, isi, pek()); } catch (RuntimeException | OutOfMemoryError e) { Log.w(TAG, "ikon " + a.getComponentName(), e); return; }
                h.post(() -> { if (g == giliran && b != null) { ikon[i] = b; papan.invalidate(); } });
            });
        }
        return ikon[i];
    }

    // ---------------------------------------------------------------- teks: nombor sama dengan mod `t` dalam enjin.rs
    String teks(int id) {
        if (id >= 1_000_000) return new String(Character.toChars(id - 1_000_000));
        if (id >= 100_000) { String s = Rs.s(Rs.folder(id - 100_000, null)); return s.isEmpty() ? getString(R.string.t_folder) : s; }
        if (id >= 1000) return senarai != null && id - 1000 < senarai.nama.size() ? senarai.nama.get(id - 1000) : "";
        switch (id) {
            case 1: return jam;
            case 2: return tarikh;
            case 3: return penggera;
            case 4: return Math.round(paras * 100) + "%";
            case 5: return bateri;
            case 6: return lagu;
            case 7: return artis;
            case 11: return papan.medan.getText().toString();
            case 68: if (namaPek.isEmpty()) namaPek(); return namaPek;
            default:
                int r = id < TEKS.length ? TEKS[id] : 0;
                return r == 0 ? "" : getString(r);
        }
    }
    private static final int[] TEKS = new int[68];
    static {
        int[] m = {10, R.string.t_cari, 20, R.string.t_kerap, 21, R.string.t_sosial, 22, R.string.t_kerja, 23, R.string.t_media, 24, R.string.t_main, 25, R.string.t_alat, 30, R.string.t_laras, 31, R.string.t_siap,
                32, R.string.t_susunan, 33, R.string.t_ikon, 34, R.string.t_grid, 35, R.string.t_laci, 36, R.string.t_gaya_a, 37, R.string.t_gaya_b, 38, R.string.t_gaya_c, 39, R.string.t_saiz, 40, R.string.t_nama,
                41, R.string.t_tema, 42, R.string.t_sebaris, 43, R.string.t_latar, 44, R.string.t_laci1, 45, R.string.t_laci2, 46, R.string.n4, 47, R.string.n5, 48, R.string.n6, 49, R.string.t_bentuk, 50, R.string.t_info,
                51, R.string.t_alih, 52, R.string.t_nyah, 53, R.string.t_semua, 54, R.string.t_tiada, 56, R.string.t_kertas, 57, R.string.t_tukar_nama, 58, R.string.t_cadang, 60, R.string.t_web, 61, R.string.t_tutup,
                62, R.string.t_sebelum, 63, R.string.t_mainkan, 64, R.string.t_jeda, 65, R.string.t_seterus, 66, R.string.t_buka_laci, 67, R.string.t_pek};
        for (int i = 0; i < m.length; i += 2) TEKS[m[i]] = m[i + 1];
    }

    // ---------------------------------------------------------------- peristiwa daripada enjin
    private boolean dijadual;
    /** Dari dalam onDraw: peristiwa (tekan lama, tarikan di tepi) dijalankan selepas bingkai siap. */
    void acaraNanti() { if (!dijadual) { dijadual = true; h.post(() -> { dijadual = false; acara(); }); } }

    private static boolean laciBuka;           // enjin hidup lebih lama daripada aktiviti

    private void bar() {
        boolean cerah = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES;
        android.view.WindowInsetsController k = getWindow().getInsetsController();
        int b = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
        if (k != null) k.setSystemBarsAppearance(laciBuka && cerah ? b : 0, b);
    }

    void acara() {
        byte[] b = Rs.peristiwa();
        if (b == null) return;
        for (String e : Rs.s(b).split("\u001e")) {
            int i = e.indexOf('\u001f');
            if (i < 0) continue;
            String a = e.substring(i + 1);
            Log.d(TAG, "acara " + e.substring(0, i) + " " + a.replace('\t', ' '));
            try { satu(Integer.parseInt(e.substring(0, i)), a); } catch (RuntimeException x) { Log.w(TAG, "acara " + e, x); }
        }
    }

    private void satu(int kod, String a) {
        switch (kod) {
            case 1: {
                String[] v = a.split("\t");
                float d = papan.d;
                buka(v[0], new Rect(Math.round(Float.parseFloat(v[1]) * d), Math.round(Float.parseFloat(v[2]) * d),
                        Math.round((Float.parseFloat(v[1]) + Float.parseFloat(v[3])) * d), Math.round((Float.parseFloat(v[2]) + Float.parseFloat(v[4])) * d)));
                break;
            }
            case 2: { LauncherActivityInfo i = app(a); if (i != null) la.startAppDetailsActivity(i.getComponentName(), i.getUser(), null, null); break; }
            case 3: { LauncherActivityInfo i = app(a); if (i != null) startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + i.getComponentName().getPackageName())).putExtra(Intent.EXTRA_USER, i.getUser())); break; }
            case 4: notifikasi(); break;
            case 7: papan.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); break;
            case 8:
                if (mc == null) { muzik(); break; }
                MediaController.TransportControls t = mc.getTransportControls();
                if (a.equals("0")) t.skipToPrevious(); else if (a.equals("2")) t.skipToNext(); else if (main) t.pause(); else t.play();
                break;
            case 9: kekunci(a); break;
            case 10: startActivity(new Intent(AlarmClock.ACTION_SHOW_ALARMS)); break;
            case 11: namaFolder(Integer.parseInt(a)); break;
            case 12: startActivity(new Intent(Intent.ACTION_SET_WALLPAPER)); break;
            case 13:
                Intent w = new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, a);
                if (w.resolveActivity(getPackageManager()) == null) w = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a)));
                startActivity(w);
                break;
            case 14: startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.calendar/time/" + System.currentTimeMillis()))); break;
            case 15: ikonSemula(); break;
            case 16: muzik(); break;
            case 18: pilihPek(); break;
            case 17: laciBuka = a.equals("1"); bar(); break;
            default:
        }
    }

    private LauncherActivityInfo app(String k) { Integer i = senarai == null ? null : senarai.ke.get(k); return i == null ? null : senarai.apps.get(i); }

    private void buka(String k, Rect r) {
        LauncherActivityInfo i = app(k);
        if (i == null) return;
        try {
            la.startMainActivity(i.getComponentName(), i.getUser(), r, ActivityOptions.makeClipRevealAnimation(papan, r.left, r.top, r.width(), r.height()).toBundle());
        } catch (RuntimeException e) { Log.w(TAG, "buka " + k, e); Toast.makeText(this, R.string.tak_buka, Toast.LENGTH_SHORT).show(); }
    }

    private void muzik() {
        String p = mc == null ? null : mc.getPackageName();
        Intent i = p == null ? null : getPackageManager().getLaunchIntentForPackage(p);
        startActivity(i != null ? i : new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void notifikasi() {
        try {
            Object s = getSystemService("statusbar");
            s.getClass().getMethod("expandNotificationsPanel").invoke(s);
        } catch (ReflectiveOperationException e) { Log.w(TAG, "panel notifikasi", e); }
    }

    private void kekunci(String a) {
        InputMethodManager m = getSystemService(InputMethodManager.class);
        EditText t = papan.medan;
        if (a.equals("1")) { t.requestFocus(); m.showSoftInput(t, 0); return; }
        if (a.equals("kosong")) { if (t.length() > 0) t.setText(""); return; }
        m.hideSoftInputFromWindow(t.getWindowToken(), 0);
        t.clearFocus();
    }

    private void namaFolder(int id) {
        EditText t = new EditText(this);
        t.setSingleLine(true);
        t.setText(Rs.s(Rs.folder(id, null)));
        t.setSelection(t.length());
        t.setHint(R.string.t_folder);
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        int m = Math.round(22 * papan.d);
        f.setPadding(m, m / 3, m, 0);
        f.addView(t);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(R.string.t_tukar_nama).setView(f)
                .setPositiveButton(R.string.simpan, (x, y) -> { Rs.folder(id, Rs.b(t.getText().toString())); papan.invalidate(); })
                .setNegativeButton(R.string.batal, null).create();
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        t.requestFocus();
    }

    /** Bingkai terakhir sudah dilukis dan tiada yang bergerak. */
    void diam() { if ((Rs.tetapan() & 256) != 0) simpan(); }
    private void simpan() {
        if (!sudahMula || (Rs.tetapan() & 256) == 0 || latar.isShutdown()) return;
        latar.execute(() -> { if (!Rs.simpan(Rs.b(fail.getPath()))) Log.w(TAG, "susunan tidak dapat disimpan"); });
    }

    // ---------------------------------------------------------------- jam, bateri, penggera
    private final BroadcastReceiver siaran = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_BATTERY_CHANGED.equals(i.getAction())) {
                paras = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) / (float) Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
                mengecas = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
                bateri = getString(mengecas ? R.string.cas : R.string.bateri);
                keadaan();
            } else masa();
        }
    };

    private void masa() {
        Date k = new Date();
        Locale l = getResources().getConfiguration().getLocales().get(0);
        jam = new java.text.SimpleDateFormat(DateFormat.is24HourFormat(this) ? "HH:mm" : "h:mm", l).format(k);
        tarikh = new java.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(l, "EEEEdMMMM"), l).format(k);
        AlarmManager.AlarmClockInfo a = getSystemService(AlarmManager.class).getNextAlarmClock();
        penggera = a == null || a.getTriggerTime() - k.getTime() > 86_400_000L ? "" : DateFormat.getTimeFormat(this).format(new Date(a.getTriggerTime()));
        keadaan();
    }
    private void keadaan() {
        if (lagu.isEmpty() || !media) { lagu = getString(R.string.muzik); artis = getString(R.string.muzik_tiada); }
        Rs.keadaan(media, main, paras, !penggera.isEmpty());
        papan.invalidate();
    }

    // ---------------------------------------------------------------- media
    private final MediaSessionManager.OnActiveSessionsChangedListener sesi = l -> {
        MediaController x = null;
        if (l != null) for (MediaController m : l) {
            PlaybackState s = m.getPlaybackState();
            boolean jalan = s != null && s.getState() == PlaybackState.STATE_PLAYING;
            if (jalan || x == null) { x = m; if (jalan) break; }
        }
        pemain(x);
    };
    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState s) { segar(); }
        @Override public void onMetadataChanged(MediaMetadata m) { segar(); }
        @Override public void onSessionDestroyed() { pemain(null); }
    };
    private void pemain(MediaController x) {
        if (mc != null) mc.unregisterCallback(cb);
        mc = x;
        if (mc != null) mc.registerCallback(cb, h);
        segar();
    }
    private void segar() {
        MediaMetadata m = mc == null ? null : mc.getMetadata();
        String t = m == null ? null : m.getString(MediaMetadata.METADATA_KEY_TITLE);
        media = t != null && !t.isEmpty();
        PlaybackState s = mc == null ? null : mc.getPlaybackState();
        main = s != null && s.getState() == PlaybackState.STATE_PLAYING;
        if (media) {
            lagu = t;
            String a = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
            artis = a == null ? "" : a;
        }
        Bitmap b = m == null ? null : m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null && m != null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        papan.seni(b);
        keadaan();
    }
}
