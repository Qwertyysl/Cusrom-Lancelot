package my.cusrom.browser;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;

/**
 * CusRom Browser (gaya 2A): bar alamat di atas dengan cip Perisai, navigasi di bawah (landskap: satu
 * bar atas), menu/Perisai sebagai helaian bawah, grid tab dengan tab penyamaran.
 */
public final class BrowserActivity extends Activity implements HomeView.Host {
    // Semua WebView berkongsi SATU proses renderer, jadi setiap tab hidup menambah memori pada proses
    // yang sama. Had ikut RAM peranti; tab lain dibekukan (saveState) dan dimuat semula bila dibuka.
    private int maxLive = 3;
    private static final long IDLE_FREEZE_MS = 30 * 60 * 1000L;   // tab latar tidak disentuh 30 minit
    private static final int RQ_FILE = 11, RQ_PERM = 12;

    Pal pal;
    private boolean askPending;
    private Tab startTab;
    Store store;
    final List<Tab> tabs = new ArrayList<>();
    Tab cur;
    private final Handler h = new Handler(Looper.getMainLooper());

    private FrameLayout root, content, full;
    static final String ACT_OPEN = "cusrom.OPEN";
    private LinearLayout bar, pill, nav, shieldChip;
    private EditText urlField;
    private ImageView lead, shieldIcon, navBack, navFwd, navHome;
    private TextView badge, tabCount;
    private ProgressBar progress;
    private HomeView homeView;
    private LinearLayout findBar;
    private View fullView;
    private WebChromeClient.CustomViewCallback fullCb;
    private ValueCallback<Uri[]> fileCb;
    private Runnable pendingPerm;
    private boolean badgePosted;
    private String lastPreconnect;

    // ------------------------------------------------------------------ kitar hayat
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        pal = Pal.of(this);
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        getSystemService(android.app.ActivityManager.class).getMemoryInfo(mi);
        long gb = mi.totalMem >> 30;               // 4 GB fizikal dilapor ~3.6 GB
        maxLive = gb < 3 ? 2 : gb < 5 ? 3 : 4;
        buildUi();
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        Intent in = getIntent();
        String start = urlFromIntent(in);
        // b != null: sistem mencipta semula tugas yang pengguna tidak tutup (proses dibunuh di latar),
        // jadi sentiasa sambung senyap. b == null: pelancaran baharu, ikut tetapan.
        int mode = b != null ? Store.START_CONTINUE : store.num(Store.ON_START, Store.START_CONTINUE);
        if (mode == Store.START_CONTINUE || (mode == Store.START_ASK && start != null)) restoreSession();
        else if (mode == Store.START_ASK && savedTabs() > 0) askPending = true;
        if (start != null) newTab(start, null);
        else if (tabs.isEmpty()) startTab = blankTab(null, false);
        else select(tabs.get(Math.min(tabs.size() - 1, store.p.getInt("session_cur", 0))));
        // Panaskan enjin selepas laman utama dilukis: muat WebView, mulakan renderer, buka sambungan
        // awal ke enjin carian + dail laju teratas. Laman utama tidak menunggu WebView.
        Looper.myQueue().addIdleHandler(() -> { warm(); return false; });
        if (askPending) content.post(this::askRestore);
    }

    private static final java.util.concurrent.Executor STARTUP =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private void warm() {
        long t0 = System.currentTimeMillis();
        try {
            Glue.startUp(STARTUP, this::warmed);
        } catch (Throwable t) {
            Log.w(Glue.TAG, "panas: " + t);
        }
        Log.i(Glue.TAG, "muat pembekal WebView " + (System.currentTimeMillis() - t0) + " ms");
    }

    /** Enjin sedia: renderer, kuki SafeSearch, sambungan awal. */
    private void warmed() {
        if (isDestroyed()) return;
        long t0 = System.currentTimeMillis();
        try {
            SafeSearch.youtube(store.on(Store.ADULT));
            Glue.warmUp();
            Glue.preconnect(store.searchUrl("a"));
            List<Store.Dial> d = store.dials();
            for (int i = 0; i < Math.min(3, d.size()); i++) Glue.preconnect(d.get(i).url);
        } catch (Throwable t) {
            Log.w(Glue.TAG, "panas: " + t);
        }
        Log.i(Glue.TAG, "panas enjin " + (System.currentTimeMillis() - t0) + " ms");
        // jejak penyamaran yang tertinggal (app dibunuh semasa tab penyamaran terbuka)
        boolean anyIncog = false;
        for (Tab t : tabs) if (t.incog) anyIncog = true;
        if (!anyIncog) Glue.deleteIncognito();
    }

    @Override
    protected void onNewIntent(Intent in) {
        super.onNewIntent(in);
        if ("cusrom.SAVER".equals(in.getAction())) { ShieldPopup.saver(this); return; }
        if (ACT_OPEN.equals(in.getAction()) && in.getData() != null) {
            // dari Sejarah: buka dalam tab semasa (tab biasa), bukan tab baharu
            hideTabs();
            String u = in.getDataString();
            if (cur != null && !cur.incog) { cur.load(u); show(cur); } else newTab(u, null);
            return;
        }
        String u = urlFromIntent(in);
        if (u != null) newTab(u, null);
    }

    private String urlFromIntent(Intent in) {
        if (in == null) return null;
        String a = in.getAction();
        if ((Intent.ACTION_VIEW.equals(a) || ACT_OPEN.equals(a)) && in.getData() != null) {
            String s = in.getData().getScheme();
            if ("http".equalsIgnoreCase(s) || "https".equalsIgnoreCase(s)) return in.getDataString();
        }
        if (Intent.ACTION_WEB_SEARCH.equals(a) || Intent.ACTION_SEARCH.equals(a)) {
            String q = in.getStringExtra(SearchManager.QUERY);
            if (q != null && !q.trim().isEmpty()) return resolve(q);
        }
        return null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        Shield.checkOnOpen(this);          // senarai iklan: semak kemas kini (paling kerap sejam sekali)
        if (fromSettings) { fromSettings = false; settingsChanged(false); }
        resumed = true;
        DlService.listeners.add(dlTick);
        dlTick.run();
        endBackground(false);
        if (cur != null && cur.live()) {
            cur.foreground(true);
            cur.wv.resumeTimers();
        }
        if (homeView != null && cur != null && cur.home) homeView.build();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        DlService.listeners.remove(dlTick);
        if (cur != null && cur.live()) {
            cur.flushStats();
            if (cur.playing && !cur.incog && store.on(Store.BG_PLAY) && !isChangingConfigurations()) {
                // main di latar: WebView dibiarkan hidup, servis media memastikan proses kekal.
                // Penyamaran tidak disertakan: tajuk/hos akan muncul di skrin kunci.
                bgTab = cur;
                cur.keepVisible = true;
                Tab t = cur;
                t.checkPlaying(v -> { if (t == bgTab && !resumed && !"true".equals(v)) endBackground(true); });
                MediaBg.host = new java.lang.ref.WeakReference<>(this);
                MediaBg.update(this, bgTitle(cur), cur.pageHost, true);
            } else {
                cur.foreground(false);
                cur.wv.pauseTimers();        // hentikan pemasa JS semasa di latar (jimat bateri)
            }
        }
        saveSession();
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacks(bgIdle);
        bgTab = null;
        MediaBg.stop(this);
        for (Tab t : tabs) t.destroy();
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // Android 14+ hanya menghantar UI_HIDDEN dan BACKGROUND. BACKGROUND = app dalam senarai cache:
        // bekukan tab latar supaya proses kecil dan kurang berkemungkinan dibunuh.
        if (level >= TRIM_MEMORY_BACKGROUND) {
            for (Tab t : tabs) if (t != cur) t.freeze();
        }
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        Pal.reflow(this);
        if (pseudoFull && !Pal.land(this)) exitPseudo();   // kembali potret: keluar skrin penuh landskap
        Pal np = Pal.of(this);
        boolean themeChanged = np.dark != pal.dark || np.bg != pal.bg || (np.wall == null) != (pal.wall == null);
        pal = np;
        if (fullView != null && (themeChanged || Pal.land(this) != builtLand)) {
            // skrin penuh video: jangan bina semula (paparan video akan tertinggal dalam bekas lama
            // dan bar sistem kekal tersorok). Bina semula selepas keluar skrin penuh.
            rebuildPending = true;
            Log.i(Glue.TAG, "putaran semasa skrin penuh: bina semula ditangguh");
            return;
        }
        if (themeChanged || Pal.land(this) != builtLand) {
            // susun atur berbeza untuk landskap (navigasi dalam bar atas): bina semula
            boolean tabsWasShown = tabsShown();
            boolean finding = findBar.getVisibility() == View.VISIBLE;
            if (finding && cur != null && cur.live()) cur.wv.clearMatches();
            View v = cur != null && cur.live() ? cur.wv : null;
            if (v != null && v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
            buildUi();
            show(cur);
            if (tabsWasShown) showTabs(tabsIncog);
        } else if (homeView != null) {
            homeView.build();
        }
        if (Pal.land(this)) h.postDelayed(this::autoFull, 250);   // selepas susun atur landskap siap
    }

    // ------------------------------------------------------------------ skrin penuh video automatik
    /** Skrin penuh "landskap": bar browser dan bar sistem disorok, pemain memenuhi WebView. */
    private boolean pseudoFull;

    /** Putar ke landskap semasa video bermain: terus skrin penuh. */
    private void autoFull() {
        Tab t = cur;
        if (t == null || !t.live() || t.home || !t.playingVideo || fullView != null || pseudoFull
                || !Pal.land(this) || !store.on(Store.VID_FS)) return;
        // cuba skrin penuh sebenar dahulu; tanpa ketikan pengguna ia biasanya ditolak
        t.wv.evaluateJavascript("window.__cusFs&&__cusFs()", null);
        h.postDelayed(() -> {
            if (t != cur || !t.live() || fullView != null || pseudoFull || !Pal.land(this)) return;
            t.wv.evaluateJavascript("!!document.fullscreenElement||!(window.__cusPseudo&&__cusPseudo(true))", v -> {
                if ("true".equals(v) || t != cur || fullView != null) return;
                enterPseudo();
            });
        }, 450);
    }

    private void enterPseudo() {
        pseudoFull = true;
        Log.i(Glue.TAG, "skrin penuh landskap (pemain dibesarkan)");
        bar.setVisibility(View.GONE);
        if (nav != null) nav.setVisibility(View.GONE);
        progress.setVisibility(View.INVISIBLE);
        applyBars();
        root.requestApplyInsets();
    }

    private void exitPseudo() {
        if (!pseudoFull) return;
        pseudoFull = false;
        Log.i(Glue.TAG, "skrin penuh landskap: keluar");
        if (cur != null && cur.live()) cur.wv.evaluateJavascript("window.__cusPseudo&&__cusPseudo(false)", null);
        bar.setVisibility(View.VISIBLE);
        if (nav != null) nav.setVisibility(View.VISIBLE);
        applyBars();
        root.requestApplyInsets();
    }

    /** Halaman baharu dalam tab: skrin penuh landskap tamat. */
    void pageStarted(Tab t) {
        if (t == cur) exitPseudo();
    }

    /** Skrin penuh sebenar: kunci orientasi ikut bentuk video (lebar = landskap, tegak = potret). */
    private void fullOrientation() {
        Tab t = cur;
        if (t == null || !t.live() || !store.on(Store.VID_FS)) return;
        t.wv.evaluateJavascript("(function(){var f=document.fullscreenElement;if(!f)return 'w';"
                + "var v=f.tagName==='VIDEO'?f:f.querySelector('video');if(!v||!v.videoWidth)return 'w';"
                + "return v.videoWidth>=v.videoHeight?'w':'t';})()", v -> {
            if (fullView == null) return;
            boolean tall = "\"t\"".equals(v);
            setRequestedOrientation(tall ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            Log.i(Glue.TAG, "skrin penuh: orientasi " + (tall ? "potret" : "landskap"));
        });
    }

    /** Penggalak video: bekukan tab lain supaya CPU, RAM dan rangkaian tertumpu pada video. */
    private void boostVideo() {
        int n = 0;
        for (Tab k : tabs) if (k != cur && k != bgTab && k.live()) { k.freeze(); n++; }
        if (n > 0) Log.i(Glue.TAG, "penggalak video: " + n + " tab lain dibekukan");
    }

    // ------------------------------------------------------------------ UI
    private boolean builtLand;
    private android.graphics.Insets sysIns = android.graphics.Insets.NONE;
    private boolean imeUp;

    private void buildUi() {
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        // getDecorView() mencipta dekor jika belum ada; getWindow().getInsetsController() sebelum
        // setContentView() memulangkan NPE dalaman (dekor masih null) dan app ranap setiap kali dibuka.
        WindowInsetsController ic = getWindow().getDecorView().getWindowInsetsController();
        if (ic != null) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            ic.setSystemBarsAppearance(pal.dark ? 0 : light, light);
        }
        boolean land = Pal.land(this);
        builtLand = land;
        root = new FrameLayout(this);
        pal.fill(root);
        LinearLayout colm = new LinearLayout(this);
        colm.setOrientation(LinearLayout.VERTICAL);
        root.addView(colm, new FrameLayout.LayoutParams(-1, -1));
        // tepi-ke-tepi: pad untuk bar sistem + papan kekunci
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            if (fullView != null || pseudoFull) { colm.setPadding(0, 0, 0, 0); return ins; }
            android.graphics.Insets s = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets ime = ins.getInsets(WindowInsets.Type.ime());
            sysIns = s;
            colm.setPadding(s.left, s.top, s.right, Math.max(s.bottom, ime.bottom));
            if (tabsView != null) tabsView.setPadding(s.left, s.top, s.right, s.bottom);
            boolean up = ime.bottom > s.bottom;
            if (up != imeUp) { imeUp = up; h.post(this::refreshBar); }
            return WindowInsets.CONSUMED;
        });

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Pal.dp(this, land ? 6 : 12), Pal.dp(this, 6), Pal.dp(this, land ? 6 : 12), Pal.dp(this, 6));
        if (pal.wall == null) bar.setBackgroundColor(pal.bg);
        if (land) {
            navBack = navBtn(R.drawable.ic_back, R.string.back, this::back);
            navFwd = navBtn(R.drawable.ic_forward, R.string.forward, this::forward);
            bar.addView(navBack, new LinearLayout.LayoutParams(Pal.dp(this, 48), Pal.dp(this, 48)));
            bar.addView(navFwd, new LinearLayout.LayoutParams(Pal.dp(this, 48), Pal.dp(this, 48)));
        }

        pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(Pal.dp(this, 16), 0, Pal.dp(this, 5), 0);
        lead = pal.icon(this, R.drawable.ic_search, pal.onv, 20);
        pill.addView(lead);
        urlField = new EditText(this);
        urlField.setBackground(null);
        urlField.setSingleLine(true);
        urlField.setTextSize(15);
        urlField.setTextColor(pal.on);
        urlField.setHintTextColor(pal.onv);
        urlField.setHint(R.string.url_hint);
        urlField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlField.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        urlField.setSelectAllOnFocus(true);
        urlField.setPadding(Pal.dp(this, 10), 0, Pal.dp(this, 4), 0);
        urlField.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_GO || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                go(urlField.getText().toString());
                return true;
            }
            return false;
        });
        urlField.setOnFocusChangeListener((v, f) -> {
            if (f) {
                urlField.setText(cur != null && !cur.home && cur.url != null ? cur.url : "");
                urlField.selectAll();
                Glue.preconnect(store.searchUrl("a"));
            }
            refreshBar();
        });
        urlField.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable e) {
                if (!urlField.hasFocus()) return;
                h.removeCallbacks(preconnectTyped);
                h.postDelayed(preconnectTyped, 180);
            }
        });
        pill.addView(urlField, new LinearLayout.LayoutParams(0, Pal.dp(this, 48), 1));

        // cip Perisai: ikon + kiraan, hijau bila aktif
        shieldChip = new LinearLayout(this);
        shieldChip.setGravity(Gravity.CENTER);
        shieldChip.setPadding(Pal.dp(this, 10), 0, Pal.dp(this, 10), 0);
        shieldIcon = pal.icon(this, R.drawable.ic_shield, pal.onGreenC, 18);
        shieldIcon.setLayoutParams(new LinearLayout.LayoutParams(Pal.dp(this, 18), Pal.dp(this, 18)));
        shieldChip.addView(shieldIcon);
        badge = pal.text(this, "", 13, pal.onGreenC, true);
        badge.setPadding(Pal.dp(this, 6), 0, 0, 0);
        shieldChip.addView(badge);
        shieldChip.setContentDescription(getString(R.string.shield_title));
        shieldChip.setOnClickListener(v -> ShieldPopup.show(this, cur));
        pill.addView(shieldChip, new LinearLayout.LayoutParams(-2, Pal.dp(this, 36)));
        bar.addView(pill, new LinearLayout.LayoutParams(0, Pal.dp(this, 48), 1));

        if (land) {
            navHome = navBtn(R.drawable.ic_home, R.string.home, this::goHome);
            bar.addView(navHome, new LinearLayout.LayoutParams(Pal.dp(this, 48), Pal.dp(this, 48)));
            bar.addView(tabsBtn(), new LinearLayout.LayoutParams(Pal.dp(this, 48), Pal.dp(this, 48)));
            bar.addView(menuButton(), new LinearLayout.LayoutParams(Pal.dp(this, 48), Pal.dp(this, 48)));
        }
        colm.addView(bar);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(pal.pri));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(pal.wall != null ? 0 : pal.bg));
        progress.setVisibility(View.INVISIBLE);
        colm.addView(progress, new LinearLayout.LayoutParams(-1, Pal.dp(this, 3)));

        content = new FrameLayout(this);
        if (pal.wall == null) content.setBackgroundColor(pal.bg);
        colm.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        homeView = new HomeView(this, pal, store, this);

        findBar = new LinearLayout(this);
        findBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, Pal.dp(this, 56));
        fl.setMargins(Pal.dp(this, 12), Pal.dp(this, 6), Pal.dp(this, 12), Pal.dp(this, 8));
        colm.addView(findBar, fl);

        // bar navigasi bawah (potret sahaja; landskap: butang dalam bar atas)
        nav = new LinearLayout(this);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setPadding(Pal.dp(this, 8), Pal.dp(this, 6), Pal.dp(this, 8), Pal.dp(this, 6));
        nav.setBackgroundColor(pal.sc);
        if (!land) {
            navBack = navBtn(R.drawable.ic_back, R.string.back, this::back);
            navFwd = navBtn(R.drawable.ic_forward, R.string.forward, this::forward);
            navHome = navBtn(R.drawable.ic_home, R.string.home, this::goHome);
            nav.addView(navBack, navLp());
            nav.addView(navFwd, navLp());
            nav.addView(navHome, navLp());
            nav.addView(tabsBtn(), navLp());
            nav.addView(menuButton(), navLp());
            colm.addView(nav, new LinearLayout.LayoutParams(-1, Pal.dp(this, 64)));
        }

        full = new FrameLayout(this);
        full.setBackgroundColor(Color.BLACK);
        full.setVisibility(View.GONE);
        root.addView(full, new FrameLayout.LayoutParams(-1, -1));
        tabsView = null;
        setContentView(root);
        applyBars();
    }

    private boolean rebuildPending;

    /** Bar sistem ikut satu sumber: tersorok hanya semasa skrin penuh video. */
    private void applyBars() {
        WindowInsetsController ic = getWindow().getDecorView().getWindowInsetsController();
        if (ic == null) return;
        if (fullView != null || pseudoFull) {
            ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            ic.hide(WindowInsets.Type.systemBars());
        } else {
            ic.show(WindowInsets.Type.systemBars());
        }
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) applyBars();   // pulihkan selepas dialog/sistem mengubah keadaan bar
    }

    private LinearLayout.LayoutParams navLp() { return new LinearLayout.LayoutParams(0, Pal.dp(this, 48), 1); }

    // ------------------------------------------------------------------ butang Menu + cincin muat turun
    private FrameLayout menuWrap;
    private DlRing dlRing;
    private final Runnable dlTick = () -> { if (dlRing != null) dlRing.update(); };

    /** Butang Menu dengan cincin kemajuan muat turun di sekelilingnya. */
    private View menuButton() {
        FrameLayout f = new FrameLayout(this);
        f.addView(navBtn(R.drawable.ic_menu, R.string.menu, this::menu), new FrameLayout.LayoutParams(-1, -1));
        dlRing = new DlRing(this, pal.pri, pal.onv);
        f.addView(dlRing, new FrameLayout.LayoutParams(-1, -1));
        dlRing.update();
        menuWrap = f;
        return f;
    }

    /**
     * Muat turun bermula: cip fail (petak jenis + nama) muncul di bawah, kemudian terbang melengkung
     * masuk ke butang Menu (tempat Muat turun) dan butang berdenyut. Butang tiada: cip naik dan pudar.
     */
    private void flyToBar(String name) {
        if (root == null) return;
        LinearLayout chip = new LinearLayout(this);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(Pal.dp(this, 8), Pal.dp(this, 8), Pal.dp(this, 16), Pal.dp(this, 8));
        chip.setBackground(Pal.round(this, pal.schh, 26));
        chip.setElevation(Pal.dp(this, 8));
        chip.addView(pal.fileTile(this, name, 36));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(Pal.dp(this, 10), 0, 0, 0);
        tx.addView(pal.text(this, getString(R.string.dl_running_one), 12, pal.pri, true));
        TextView nt = pal.text(this, name, 14, pal.on, false);
        nt.setSingleLine(true);
        nt.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        nt.setMaxWidth(Pal.dp(this, 220));
        tx.addView(nt);
        chip.addView(tx);
        chip.setContentDescription(getString(R.string.dl_started, name));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Pal.dp(this, Pal.land(this) ? 40 : 120);
        root.addView(chip, lp);
        chip.announceForAccessibility(getString(R.string.dl_started, name));

        // masuk: naik sedikit + membesar
        chip.setAlpha(0f);
        chip.setScaleX(0.7f);
        chip.setScaleY(0.7f);
        chip.setTranslationY(Pal.dp(this, 24));
        android.view.animation.Interpolator em = new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
        chip.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0).setDuration(320)
                .setInterpolator(em).withEndAction(() -> h.postDelayed(() -> flyChip(chip), 380)).start();
    }

    private void flyChip(View chip) {
        if (chip.getParent() == null) return;
        View target = menuWrap != null && menuWrap.isShown() ? menuWrap : null;
        if (target == null) {
            chip.animate().alpha(0f).translationY(-Pal.dp(this, 40)).setDuration(260)
                    .withEndAction(() -> root.removeView(chip)).start();
            return;
        }
        int[] a = new int[2], b = new int[2];
        chip.getLocationInWindow(a);
        target.getLocationInWindow(b);
        // titik akhir: pusat cip ke pusat butang
        float dx = b[0] + target.getWidth() / 2f - (a[0] + chip.getWidth() / 2f);
        float dy = b[1] + target.getHeight() / 2f - (a[1] + chip.getHeight() / 2f);
        // lengkung Bezier kuadratik: titik kawalan di atas garis lurus supaya cip melambung
        float cx = dx * 0.35f, cy = Math.min(0, dy) - Pal.dp(this, 90);
        android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(560);
        va.setInterpolator(new android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f));
        va.addUpdateListener(an -> {
            float t = (float) an.getAnimatedValue(), u = 1 - t;
            chip.setTranslationX(2 * u * t * cx + t * t * dx);
            chip.setTranslationY(2 * u * t * cy + t * t * dy);
            float sc = 1f - 0.82f * t;
            chip.setScaleX(sc);
            chip.setScaleY(sc);
            chip.setAlpha(t < 0.75f ? 1f : (1 - t) * 4);
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator x) {
                root.removeView(chip);
                if (dlRing != null) dlRing.update();
                // denyut butang: sasaran "menyambut" fail
                target.animate().scaleX(1.22f).scaleY(1.22f).setDuration(120).withEndAction(() ->
                        target.animate().scaleX(1f).scaleY(1f).setDuration(360)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start()).start();
            }
        });
        va.start();
    }

    private ImageView navBtn(int icon, int desc, Runnable r) {
        ImageView v = pal.icon(this, icon, pal.onv, 48);
        v.setBackground(pal.press(this, 0, 24));
        v.setContentDescription(getString(desc));
        v.setOnClickListener(x -> r.run());
        return v;
    }

    private View tabsBtn() {
        FrameLayout tb = new FrameLayout(this);
        tabCount = pal.text(this, "1", 12, pal.onv, true);
        tabCount.setGravity(Gravity.CENTER);
        tabCount.setBackground(Pal.stroke(this, 0, pal.onv, 6));
        tb.addView(tabCount, new FrameLayout.LayoutParams(Pal.dp(this, 24), Pal.dp(this, 24), Gravity.CENTER));
        tb.setBackground(pal.press(this, 0, 24));
        tb.setContentDescription(getString(R.string.tabs));
        tb.setOnClickListener(v -> showTabs(cur != null && cur.incog));
        return tb;
    }

    private void forward() {
        if (cur != null && cur.live() && cur.wv.canGoForward()) cur.wv.goForward();
    }

    /** Pil carian laman utama: tunjuk bar alamat dan buka papan kekunci. */
    @Override
    public void search() {
        bar.setVisibility(View.VISIBLE);
        urlField.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(urlField, 0);
    }

    @Override public boolean incognito() { return cur != null && cur.incog; }

    private final Runnable preconnectTyped = () -> {
        String s = urlField.getText().toString().trim();
        if (s.isEmpty()) return;
        String u = looksLikeUrl(s) ? (s.contains("://") ? s : "https://" + s) : null;
        if (u != null && !u.equals(lastPreconnect)) {
            lastPreconnect = u;
            Glue.preconnect(u);
        }
    };

    static boolean looksLikeUrl(String s) {
        if (s.contains(" ")) return false;
        if (s.matches("(?i)^(https?|about|data)://.*")) return true;
        return s.matches("(?i)^[a-z0-9.-]+\\.[a-z]{2,}(:\\d+)?(/.*)?$") || s.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+(:\\d+)?(/.*)?$");
    }

    String resolve(String in) {
        String s = in.trim();
        if (looksLikeUrl(s)) {
            if (!s.contains("://")) s = "https://" + s;
            return s;
        }
        return store.searchUrl(s);
    }

    private void go(String in) {
        if (in.trim().isEmpty()) return;
        hideKeyboard();
        urlField.clearFocus();
        String u = resolve(in);
        if (store.on(Store.ADULT)) u = SafeSearch.apply(u);
        if (cur == null) newTab(u, null); else { cur.load(u); show(cur); }
    }

    private void hideKeyboard() {
        InputMethodManager im = getSystemService(InputMethodManager.class);
        if (im != null) im.hideSoftInputFromWindow(urlField.getWindowToken(), 0);
    }

    // ------------------------------------------------------------------ tab
    /** Butang perisai dalam bar alamat: sauh popup Perisai (null jika tersorok). */
    View shieldAnchor() {
        return shieldChip != null && shieldChip.isShown() ? shieldChip : null;
    }

    Tab newTab(String url, Tab parent) { return newTab(url, parent, parent != null && parent.incog); }

    /** Tab baharu yang dibuka pengguna: laman utama tetapan (jika ada) atau laman utama CusRom. */
    Tab blankTab(Tab parent, boolean incog) {
        return newTab(incog ? null : store.homepage(), parent, incog);
    }

    /** Tab baharu dibuka pengguna: laman utama CusRom terus fokus pada bar alamat (papan kekunci). */
    private void userNewTab(boolean incog) {
        Tab t = blankTab(null, incog);
        if (t.home) h.post(this::search);
    }

    Tab newTab(String url, Tab parent, boolean incog) {
        return addTab(new Tab(this, url, incog && Glue.incognitoSupported()), parent);
    }

    /** Tab untuk tetingkap baharu dari halaman (target=_blank): terus halaman, tidak memaparkan laman utama dahulu. */
    Tab pageTab(Tab parent) {
        Tab t = new Tab(this, null, parent != null && parent.incog && Glue.incognitoSupported());
        t.home = false;
        return addTab(t, parent);
    }

    private Tab addTab(Tab t, Tab parent) {
        t.parent = parent;
        int at = parent == null ? tabs.size() : tabs.indexOf(parent) + 1;
        tabs.add(Math.max(0, Math.min(tabs.size(), at)), t);
        select(t);
        return t;
    }

    /** Tab yang teksnya kini dipaparkan dalam bar alamat. */
    private Tab barTab;

    void select(Tab t) {
        if (cur != t) { hideFullscreen(); exitPseudo(); }
        if (cur != null && cur != t) {
            if (cur.live() && !cur.home) cur.snapshot();
            cur.flushStats();
            cur.foreground(false);
        }
        cur = t;
        trimLive();
        show(t);
    }

    /** Hadkan WebView hidup: tab paling lama tidak digunakan dibekukan (keadaan disimpan). */
    private void trimLive() {
        int live = 0;
        for (Tab t : tabs) if (t.live()) live++;
        long now = System.currentTimeMillis();
        for (Tab t : tabs) {
            if (t != cur && t.live() && now - t.lastUsed > IDLE_FREEZE_MS) { t.freeze(); live--; }
        }
        while (live > maxLive) {
            Tab old = null;
            for (Tab t : tabs) if (t != cur && t.live() && (old == null || t.lastUsed < old.lastUsed)) old = t;
            if (old == null) break;
            old.freeze();
            live--;
        }
    }

    private void show(Tab t) {
        content.removeAllViews();
        if (urlField != null && t != barTab) {
            // tukar tab: teks bar alamat mesti ikut tab baharu walaupun medan sedang difokus
            barTab = t;
            if (urlField.hasFocus()) { urlField.clearFocus(); hideKeyboard(); }
            urlField.setText(t == null ? "" : shortUrl(t.displayUrl()));
        }
        if (t == null) return;
        if (t.home) {
            if (homeView.getParent() != null) ((ViewGroup) homeView.getParent()).removeView(homeView);
            homeView.build();
            content.addView(homeView, new FrameLayout.LayoutParams(-1, -1));
            progress.setVisibility(View.INVISIBLE);
        } else {
            WebView w = t.view();
            if (w.getParent() != null) ((ViewGroup) w.getParent()).removeView(w);
            content.addView(w, new FrameLayout.LayoutParams(-1, -1));
            t.foreground(true);
            w.requestFocus();
        }
        refreshBar();
    }

    void closeTab(Tab t) {
        int i = tabs.indexOf(t);
        if (i < 0) return;
        t.flushStats();
        if (t == cur) { hideFullscreen(); exitPseudo(); }
        if (t == bgTab) endBackground(false);
        tabs.remove(i);
        t.destroy();
        if (t.incog) {
            boolean more = false;
            for (Tab k : tabs) if (k.incog) more = true;
            if (!more) Glue.wipeIncognito();     // tab penyamaran terakhir: buang semua jejak
        }
        if (tabs.isEmpty()) { blankTab(null, false); return; }
        if (cur == t) {
            Tab next = t.parent != null && tabs.contains(t.parent) ? t.parent : tabs.get(Math.max(0, i - 1));
            cur = null;
            select(next);
        } else {
            refreshBar();
        }
    }

    private void goHome() {
        if (cur == null || cur.home) return;
        cur.flushStats();
        // tanda laman utama dahulu: membuang WebView memindahkan fokus ke bar alamat, yang mengisi URL tab semasa
        cur.home = true;
        cur.url = null;
        cur.title = null;
        cur.destroy();
        if (urlField.hasFocus()) { urlField.clearFocus(); hideKeyboard(); }
        urlField.setText("");
        show(cur);
    }

    void refreshBar() {
        if (urlField == null) return;
        boolean land = builtLand;
        boolean incog = cur != null && cur.incog;
        int n = 0;
        for (Tab t : tabs) if (t.incog == incog) n++;
        tabCount.setText(String.valueOf(n));
        if (!urlField.hasFocus() || cur != barTab) {
            barTab = cur;
            String u = cur == null ? "" : cur.displayUrl();
            urlField.setText(shortUrl(u));
        }
        boolean home = cur == null || cur.home;
        // potret: laman utama ada pil cariannya sendiri, bar alamat hanya bila sedang menaip
        bar.setVisibility(land || !home || urlField.hasFocus() ? View.VISIBLE : View.GONE);
        boolean finding = findBar.getVisibility() == View.VISIBLE;
        if (!land) nav.setVisibility(imeUp || finding ? View.GONE : View.VISIBLE);
        pill.setBackground(Pal.round(this, incog ? pal.schh : pal.sch, 24));
        boolean secure = !home && cur.url != null && cur.url.startsWith("https://");
        lead.setImageResource(incog ? R.drawable.ic_incognito : home ? R.drawable.ic_search
                : secure ? R.drawable.ic_lock : R.drawable.ic_info);
        boolean page = cur != null && !home && cur.live();
        navBack.setAlpha(page || (cur != null && !home) ? 1f : 0.38f);
        navFwd.setAlpha(page && cur.wv.canGoForward() ? 1f : 0.38f);
        navHome.setBackground(home ? Pal.round(this, pal.pc, 24) : pal.press(this, 0, 24));
        navHome.setImageTintList(android.content.res.ColorStateList.valueOf(home ? pal.onPc : pal.onv));
        updateBadge();
    }

    private static String shortUrl(String u) {
        if (u == null) return "";
        return u.replaceFirst("^https://", "").replaceFirst("^www\\.", "").replaceFirst("/$", "");
    }

    private void updateBadge() {
        boolean on = store.on(Store.SHIELD) && (cur == null || cur.home || !cur.siteOff());
        int n = cur == null || cur.home ? 0 : cur.blocked.get();
        badge.setVisibility(on && n > 0 ? View.VISIBLE : View.GONE);
        badge.setText(n > 999 ? "999+" : String.valueOf(n));
        shieldChip.setBackground(on ? pal.press(this, pal.greenC, 18) : pal.press(this, 0, 18));
        shieldIcon.setImageTintList(android.content.res.ColorStateList.valueOf(on ? pal.onGreenC : pal.onv));
    }

    // ------------------------------------------------------------------ panggilan dari Tab
    void onBlocked(Tab t, int n) {
        if (t != cur || badgePosted) return;
        badgePosted = true;
        h.postDelayed(() -> { badgePosted = false; updateBadge(); }, 250);
    }

    // ---------------------------------------------------------------- main di latar
    private boolean resumed;
    /** Tab yang terus bermain selepas pengguna keluar dari browser (null = tiada). */
    private Tab bgTab;
    /** Dijeda lama di latar: lepaskan WebView seperti biasa supaya bateri tidak terbuang. */
    private final Runnable bgIdle = () -> endBackground(true);
    private static final long BG_IDLE_MS = 10 * 60_000L;

    private String bgTitle(Tab t) {
        String m = t.mediaTitle;
        if (m != null && !m.trim().isEmpty()) return m.trim();
        return t.title;
    }

    /** Keadaan media tab berubah (dari skrip halaman). */
    void onMediaState(Tab t) {
        if (t == cur && resumed && t.playingVideo && store.on(Store.VID_BOOST)) boostVideo();
        if (t != bgTab || resumed) return;
        MediaBg.update(this, bgTitle(t), t.pageHost, t.playing);
        h.removeCallbacks(bgIdle);
        if (!t.playing) h.postDelayed(bgIdle, BG_IDLE_MS);
    }

    /** Arahan dari pemberitahuan / kawalan media sistem: play, pause, toggle, stop. */
    void mediaCommand(String c) {
        Tab t = bgTab != null ? bgTab : cur;
        if (t == null || !t.live()) return;
        if ("stop".equals(c)) {
            t.mediaCommand("pause");
            if (!resumed) endBackground(true);
            return;
        }
        t.mediaCommand(c);
    }

    /** Tamatkan main di latar. pause = aktiviti masih di latar: gunakan jeda yang ditangguhkan. */
    private void endBackground(boolean pause) {
        h.removeCallbacks(bgIdle);
        Tab t = bgTab;
        bgTab = null;
        if (t != null) t.keepVisible = false;
        MediaBg.stop(this);
        if (pause && t != null && t.live()) {
            t.foreground(false);
            t.wv.pauseTimers();
        }
    }

    void onTabChanged(Tab t) {
        if (t == cur) h.post(this::refreshBar);
    }

    void onProgress(Tab t, int p) {
        if (t != cur) return;
        progress.setProgress(p);
        progress.setVisibility(p >= 100 ? View.INVISIBLE : View.VISIBLE);
    }

    void onRendererGone(Tab t) {
        if (t == cur) show(t);         // WebView baharu dicipta dan URL dimuat semula
    }

    @Override public void open(String url) { if (cur != null) { cur.load(url); show(cur); } }

    // ------------------------------------------------------------------ tekan lama
    boolean onLongPress(Tab t, WebView.HitTestResult r) {
        if (r == null) return false;
        String extra = r.getExtra();
        int type = r.getType();
        if (extra == null || !(type == WebView.HitTestResult.SRC_ANCHOR_TYPE
                || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE || type == WebView.HitTestResult.IMAGE_TYPE)) {
            return false;
        }
        boolean image = type == WebView.HitTestResult.IMAGE_TYPE;
        boolean hasImage = image || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Pal.dp(this, 4), 0, 0, Pal.dp(this, 14));
        ImageView hi = pal.icon(this, hasImage ? R.drawable.ic_image : R.drawable.ic_link, pal.onPc, 48);
        hi.setBackground(Pal.round(this, pal.pc, 14));
        head.addView(hi);
        TextView ht = pal.text(this, extra, 13.5f, pal.onv, false);
        ht.setMaxLines(2);
        ht.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ht.setPadding(Pal.dp(this, 14), 0, 0, 0);
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(head);
        LinearLayout card = pal.card(this, true);
        Dialog[] d = new Dialog[1];
        if (!image) {
            card.addView(item(R.drawable.ic_open_new, getString(R.string.open_new_tab), () -> {
                d[0].dismiss();
                newTab(extra, cur, t.incog);   // terus muat halaman (tiada kelipan laman utama)
            }));
            if (Glue.incognitoSupported() && !t.incog) {
                card.addView(item(R.drawable.ic_incognito, getString(R.string.open_incognito), () -> {
                    d[0].dismiss();
                    newTab(extra, null, true);
                }));
            }
        }
        card.addView(item(R.drawable.ic_copy, getString(R.string.copy_link), () -> {
            d[0].dismiss();
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("url", extra));
        }));
        if (hasImage) {
            card.addView(item(R.drawable.ic_download, getString(R.string.save_image), () -> {
                d[0].dismiss();
                download(t, extra, t.view().getSettings().getUserAgentString(), null, null, -1);
            }));
        }
        card.addView(item(R.drawable.ic_share, getString(R.string.share), () -> {
            d[0].dismiss();
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, extra), null));
        }));
        col.addView(card);
        d[0] = pal.sheet(this, col);
        d[0].show();
        return true;
    }

    private View item(int icon, String label, Runnable r) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Pal.dp(this, 2), 0, Pal.dp(this, 4), 0);
        row.setBackground(pal.press(this, 0, 14));
        row.addView(pal.icon(this, icon, pal.onv, 40));
        TextView t = pal.text(this, label, 15, pal.on, false);
        t.setPadding(Pal.dp(this, 14), 0, 0, 0);
        row.addView(t);
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, Pal.dp(this, 54)));
        row.setOnClickListener(v -> r.run());
        return row;
    }

    // ------------------------------------------------------------------ menu
    private void menu() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        Dialog[] d = new Dialog[1];
        Runnable dis = () -> d[0].dismiss();
        boolean land = Pal.land(this);
        boolean page = cur != null && !cur.home && cur.live();
        if (page) {
            LinearLayout head = new LinearLayout(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(Pal.dp(this, 2), 0, 0, Pal.dp(this, 16));
            head.addView(siteTile(cur, 44));
            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            tx.setPadding(Pal.dp(this, 14), 0, Pal.dp(this, 8), 0);
            TextView a = pal.text(this, cur.title == null || cur.title.isEmpty() ? shortUrl(cur.url) : cur.title, 16, pal.on, false);
            a.setSingleLine(true);
            a.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tx.addView(a);
            String host = cur.pageHost == null ? "" : cur.pageHost.replaceFirst("^www\\.", "");
            TextView b = pal.text(this, host, 13, pal.onv, false);
            b.setSingleLine(true);
            tx.addView(b);
            head.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
            ImageView rl = pal.iconBtn(this, R.drawable.ic_reload, getString(R.string.reload), pal.sch, pal.on, 44);
            rl.setOnClickListener(v -> { dis.run(); if (cur != null && cur.live()) cur.wv.reload(); });
            head.addView(rl);
            ImageView sh = pal.iconBtn(this, R.drawable.ic_share, getString(R.string.share), pal.sch, pal.on, 44);
            sh.setOnClickListener(v -> { dis.run(); startActivity(cur.shareIntent()); });
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(Pal.dp(this, 44), Pal.dp(this, 44));
            sl.leftMargin = Pal.dp(this, 8);
            head.addView(sh, sl);
            col.addView(head);
        }

        // grid ikon
        int cols = land ? 8 : 4;
        List<View> cells = new ArrayList<>();
        cells.add(gridItem(R.drawable.ic_add, getString(cur != null && cur.incog ? R.string.new_incognito_tab : R.string.new_tab),
                true, true, 0, () -> { dis.run(); userNewTab(cur != null && cur.incog); }));
        cells.add(gridItem(R.drawable.ic_dial_add, getString(R.string.add_to_dial), false, page, 0, () -> {
            dis.run();
            if (homeView.dials().size() >= HomeView.MAX) { Toast.makeText(this, R.string.dial_full, Toast.LENGTH_SHORT).show(); return; }
            homeView.editDialog(-1, cur.title, cur.url);
        }));
        cells.add(gridItem(R.drawable.ic_find, getString(R.string.find), false, page, 0, () -> { dis.run(); find(); }));
        boolean translated = page && Translate.isTranslated(cur.url);
        cells.add(gridItem(R.drawable.ic_translate, getString(translated ? R.string.original : R.string.translate), false,
                page && (translated || Translate.canTranslate(cur.url)), 0, () -> { dis.run(); translate(); }));
        int running = 0;
        for (DlService.Item it : DlService.snapshot()) if (it.state == DlService.RUN) running++;
        cells.add(gridItem(R.drawable.ic_download, getString(R.string.downloads), false, true, running, () -> {
            dis.run(); startActivity(new Intent(this, DownloadsActivity.class)); }));
        cells.add(gridItem(R.drawable.ic_history, getString(R.string.history), false, true, 0, () -> {
            dis.run(); startActivity(new Intent(this, HistoryActivity.class)); }));
        cells.add(gridItem(R.drawable.ic_saver, getString(R.string.saver_short), false, true, 0, () -> {
            dis.run(); ShieldPopup.saver(this); }));
        cells.add(gridItem(R.drawable.ic_settings, getString(R.string.settings), false, true, 0, () -> {
            dis.run(); openSettings(); }));
        for (int i = 0; i < cells.size(); i += cols) {
            LinearLayout row = new LinearLayout(this);
            for (int k = i; k < i + cols; k++) {
                if (k < cells.size()) row.addView(cells.get(k), new LinearLayout.LayoutParams(0, -2, 1));
                else row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            }
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
            rl.bottomMargin = Pal.dp(this, 10);
            col.addView(row, rl);
        }

        // cip pantas
        LinearLayout chips = new LinearLayout(this);
        chips.setPadding(0, Pal.dp(this, 4), 0, 0);
        if (page) {
            chips.addView(chip(R.drawable.ic_desktop, getString(R.string.desktop_site), cur.desktop, () -> {
                dis.run();
                cur.desktop = !cur.desktop;
                android.webkit.WebSettings s = cur.wv.getSettings();
                s.setUserAgentString(cur.desktop ? Tab.desktopUa(android.webkit.WebSettings.getDefaultUserAgent(this)) : null);
                cur.wv.reload();
            }));
            if (store.quality(Store.IMG) == Store.Q_NONE && !cur.allowImages) {
                chips.addView(chip(R.drawable.ic_image, getString(R.string.load_images), false, () -> {
                    dis.run(); cur.allowImages = true; cur.applySettings(); cur.wv.reload(); }));
            }
            if (store.quality(Store.VID) == Store.Q_NONE && !cur.allowVideo) {
                chips.addView(chip(R.drawable.ic_video, getString(R.string.load_video), false, () -> {
                    dis.run(); cur.allowVideo = true; cur.applySettings(); cur.wv.reload(); }));
            }
        }
        if (Glue.incognitoSupported() && (cur == null || !cur.incog)) {
            chips.addView(chip(R.drawable.ic_incognito, getString(R.string.new_incognito_tab), false, () -> {
                dis.run(); userNewTab(true); }));
        }
        if (chips.getChildCount() > 0) {
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.addView(chips);
            col.addView(hs);
        }
        d[0] = pal.sheet(this, col);
        d[0].show();
    }

    /** Petak grid menu: ikon dalam segi empat tonal + label. Badge (n > 0) di penjuru. */
    private View gridItem(int icon, String label, boolean primary, boolean enabled, int badgeN, Runnable r) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        // kotak 64dp: ikon 56dp di tengah, lencana di penjuru DALAM kotak (tidak dipotong induk)
        FrameLayout f = new FrameLayout(this);
        ImageView iv = pal.icon(this, icon, primary ? pal.onPc : pal.on, 56);
        iv.setBackground(pal.press(this, primary ? pal.pc : pal.sch, 18));
        f.addView(iv, new FrameLayout.LayoutParams(Pal.dp(this, 56), Pal.dp(this, 56), Gravity.CENTER));
        if (badgeN > 0) {
            TextView b = pal.text(this, badgeN > 99 ? "99+" : String.valueOf(badgeN), 10.5f, pal.onPri, true);
            b.setGravity(Gravity.CENTER);
            b.setIncludeFontPadding(false);
            b.setSingleLine(true);
            b.setMinWidth(Pal.dp(this, 20));
            b.setMinHeight(Pal.dp(this, 20));
            b.setPadding(Pal.dp(this, 5), Pal.dp(this, 1), Pal.dp(this, 5), Pal.dp(this, 1));
            b.setBackground(Pal.round(this, pal.pri, 10));
            f.addView(b, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        }
        box.addView(f, new LinearLayout.LayoutParams(Pal.dp(this, 64), Pal.dp(this, 64)));
        TextView t = pal.text(this, label, 12.5f, pal.on, false);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(2);
        t.setPadding(Pal.dp(this, 2), Pal.dp(this, 6), Pal.dp(this, 2), 0);
        box.addView(t, new LinearLayout.LayoutParams(-1, -2));
        if (enabled) { iv.setOnClickListener(v -> r.run()); box.setOnClickListener(v -> r.run()); }
        else box.setAlpha(0.38f);
        iv.setContentDescription(label);
        return box;
    }

    /** Cip penapis M3: terpilih = tonal + tanda; tidak = garis luar. */
    private View chip(int icon, String label, boolean selected, Runnable r) {
        LinearLayout c = new LinearLayout(this);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(Pal.dp(this, 10), 0, Pal.dp(this, 14), 0);
        c.setBackground(selected ? pal.press(this, pal.pc, 10) : pal.press(this, 0, 10));
        if (!selected) c.setForeground(Pal.stroke(this, 0, pal.outline, 10));
        ImageView i = pal.icon(this, selected ? R.drawable.ic_check : icon, selected ? pal.onPc : pal.onv, 18);
        i.setLayoutParams(new LinearLayout.LayoutParams(Pal.dp(this, 18), Pal.dp(this, 18)));
        c.addView(i);
        TextView t = pal.text(this, label, 13.5f, selected ? pal.onPc : pal.on, true);
        t.setPadding(Pal.dp(this, 8), 0, 0, 0);
        t.setSingleLine(true);
        c.addView(t);
        c.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Pal.dp(this, 36));
        lp.rightMargin = Pal.dp(this, 8);
        c.setLayoutParams(lp);
        return c;
    }

    /** Ikon laman: favicon tersimpan atau huruf pertama. */
    private View siteTile(Tab t, int size) {
        android.graphics.Bitmap b = t.incog ? null : Icons.load(this, t.url);
        if (b != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(b);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int pd = Pal.dp(this, size / 5f);
            iv.setPadding(pd, pd, pd, pd);
            iv.setBackground(Pal.round(this, pal.sch, size * 0.3f));
            iv.setLayoutParams(new LinearLayout.LayoutParams(Pal.dp(this, size), Pal.dp(this, size)));
            return iv;
        }
        if (t.incog) {
            ImageView iv = pal.icon(this, R.drawable.ic_incognito, pal.on, size);
            iv.setBackground(Pal.round(this, pal.schh, size * 0.3f));
            return iv;
        }
        String h = t.pageHost == null ? "?" : t.pageHost.replaceFirst("^www\\.", "");
        TextView tv = pal.text(this, h.isEmpty() ? "?" : h.substring(0, 1).toUpperCase(), size * 0.42f, pal.onPc, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Pal.round(this, pal.pc, size * 0.3f));
        tv.setLayoutParams(new LinearLayout.LayoutParams(Pal.dp(this, size), Pal.dp(this, size)));
        return tv;
    }

    void openSettings() {
        fromSettings = true;
        startActivity(new Intent(this, SettingsActivity.class));
    }

    private void translate() {
        if (cur == null || !cur.live() || cur.url == null) return;
        String u = Translate.isTranslated(cur.url) ? Translate.original(cur.url) : Translate.url(cur.url, Translate.lang(this));
        if (u == null) { Toast.makeText(this, R.string.translate_fail, Toast.LENGTH_SHORT).show(); return; }
        if (!Translate.isTranslated(cur.url)) Toast.makeText(this, R.string.translate_via, Toast.LENGTH_SHORT).show();
        cur.load(u);
        show(cur);
    }

    // ------------------------------------------------------------------ grid tab
    private FrameLayout tabsView;
    private boolean tabsIncog;

    private void showTabs(boolean incog) {
        if (cur != null && cur.live() && !cur.home) cur.snapshot();
        tabsIncog = incog && Glue.incognitoSupported();
        if (tabsView == null) {
            tabsView = new FrameLayout(this);
            pal.fill(tabsView);
            tabsView.setClickable(true);
            root.addView(tabsView, root.indexOfChild(full), new FrameLayout.LayoutParams(-1, -1));
        }
        tabsView.setPadding(sysIns.left, sysIns.top, sysIns.right, sysIns.bottom);
        tabsView.removeAllViews();
        tabsView.setVisibility(View.VISIBLE);
        boolean land = Pal.land(this);
        int pad = Pal.dp(this, 12);
        LinearLayout colm = new LinearLayout(this);
        colm.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(pad, Pal.dp(this, 8), Pal.dp(this, 4), Pal.dp(this, 8));
        int nNormal = 0, nIncog = 0;
        for (Tab t : tabs) if (t.incog) nIncog++; else nNormal++;
        head.addView(chip(R.drawable.ic_tab_count, getString(R.string.tabs_count, nNormal), !tabsIncog, () -> showTabs(false)));
        if (Glue.incognitoSupported()) {
            head.addView(chip(R.drawable.ic_incognito, nIncog > 0 ? getString(R.string.incognito_n, nIncog)
                    : getString(R.string.incognito), tabsIncog, () -> showTabs(true)));
        }
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        ImageView closeAll = pal.iconBtn(this, R.drawable.ic_delete_sweep, getString(R.string.close_all), 0, pal.onv, 44);
        closeAll.setOnClickListener(v -> pal.dialog(this, R.drawable.ic_delete_sweep, getString(R.string.close_all), null,
                getString(R.string.cancel), getString(R.string.close_all), null, () -> closeGroup(tabsIncog)).show());
        head.addView(closeAll);
        colm.addView(head);

        ScrollView sv = new ScrollView(this);
        sv.setClipToPadding(false);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(pad, Pal.dp(this, 4), pad, Pal.dp(this, 96));
        int cols = land ? 4 : 2;
        List<Tab> list = new ArrayList<>();
        for (Tab t : tabs) if (t.incog == tabsIncog) list.add(t);
        if (list.isEmpty()) {
            TextView e = pal.text(this, getString(tabsIncog ? R.string.incognito_none : R.string.tabs_none), 14, pal.onv, false);
            e.setGravity(Gravity.CENTER);
            e.setPadding(0, Pal.dp(this, 48), 0, 0);
            grid.addView(e, new LinearLayout.LayoutParams(-1, -2));
        }
        int gap = Pal.dp(this, 10);
        int thumbH = Pal.dp(this, land ? 120 : 190);
        LinearLayout row = null;
        for (int i = 0; i < list.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
                rl.bottomMargin = gap;
                grid.addView(row, rl);
            }
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1);
            if (i % cols != 0) cl.leftMargin = gap;
            row.addView(tabCard(list.get(i), thumbH, sv), cl);
        }
        if (row != null) for (int k = list.size() % cols; k != 0 && k < cols; k++) {
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, 1, 1);
            cl.leftMargin = gap;
            row.addView(new View(this), cl);
        }
        sv.addView(grid);
        colm.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        tabsView.addView(colm, new FrameLayout.LayoutParams(-1, -1));

        // FAB lanjutan
        LinearLayout fab = new LinearLayout(this);
        fab.setGravity(Gravity.CENTER_VERTICAL);
        fab.setPadding(Pal.dp(this, 16), 0, Pal.dp(this, 20), 0);
        fab.setBackground(pal.press(this, pal.pc, 16));
        fab.setElevation(Pal.dp(this, 3));
        fab.addView(pal.icon(this, R.drawable.ic_add, pal.onPc, 24));
        TextView ft = pal.text(this, getString(tabsIncog ? R.string.new_incognito_tab : R.string.new_tab), 15, pal.onPc, true);
        ft.setPadding(Pal.dp(this, 10), 0, 0, 0);
        fab.addView(ft);
        fab.setOnClickListener(v -> { hideTabs(); userNewTab(tabsIncog); });
        FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(-2, Pal.dp(this, 56), Gravity.BOTTOM | Gravity.END);
        fl.setMargins(0, 0, Pal.dp(this, 16), Pal.dp(this, 16));
        tabsView.addView(fab, fl);
    }

    private void hideTabs() {
        if (tabsView != null) { tabsView.setVisibility(View.GONE); tabsView.removeAllViews(); }
    }

    private boolean tabsShown() { return tabsView != null && tabsView.getVisibility() == View.VISIBLE; }

    private View tabCard(Tab t, int thumbH, ScrollView sv) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        boolean sel = t == cur;
        card.setBackground(sel ? Pal.stroke(this, pal.sc, pal.pri, 18) : Pal.round(this, pal.sc, 18));
        if (sel) ((android.graphics.drawable.GradientDrawable) card.getBackground()).setStroke(Pal.dp(this, 3), pal.pri);
        card.setClipToOutline(true);
        int inset = sel ? Pal.dp(this, 3) : 0;
        card.setPadding(inset, inset, inset, inset);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Pal.dp(this, 12), 0, 0, 0);
        String title = t.home ? getString(t.incog ? R.string.incognito : R.string.home)
                : (t.title == null || t.title.isEmpty() ? shortUrl(t.url) : t.title);
        TextView a = pal.text(this, title, 13.5f, pal.on, false);
        a.setSingleLine(true);
        a.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(a, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView x = pal.iconBtn(this, R.drawable.ic_close, getString(R.string.close_tab), 0, pal.onv, 40);
        head.addView(x);
        card.addView(head, new LinearLayout.LayoutParams(-1, Pal.dp(this, 40)));
        View thumb;
        if (t.thumb != null && !t.home) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(t.thumb);
            iv.setScaleType(ImageView.ScaleType.MATRIX);
            iv.addOnLayoutChangeListener((v, l, tp, r, b, ol, ot, or, ob) -> {
                if (r - l <= 0) return;
                android.graphics.Matrix m = new android.graphics.Matrix();
                float s = (r - l) / (float) t.thumb.getWidth();
                m.setScale(s, s);
                iv.setImageMatrix(m);
            });
            iv.setBackgroundColor(pal.bg);
            thumb = iv;
        } else {
            FrameLayout ph = new FrameLayout(this);
            ph.setBackgroundColor(pal.sch);
            View tile = t.home && !t.incog ? brandTile() : siteTile(t, 56);
            ph.addView(tile, new FrameLayout.LayoutParams(Pal.dp(this, 56), Pal.dp(this, 56), Gravity.CENTER));
            thumb = ph;
        }
        card.addView(thumb, new LinearLayout.LayoutParams(-1, thumbH));
        card.setOnClickListener(v -> { hideTabs(); select(t); });
        x.setOnClickListener(v -> closeFromGrid(t));
        card.setOnTouchListener(new Swipe(card, () -> closeFromGrid(t)));
        return card;
    }

    private View brandTile() {
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.ic_brand);
        return iv;
    }

    private void closeFromGrid(Tab t) {
        boolean wasCur = t == cur;
        boolean last = tabs.size() == 1 && tabs.get(0) == t;
        closeTab(t);
        // tab terakhir ditutup: terus ke laman utama (bukan senarai tab dengan satu tab kosong)
        if (last) { hideTabs(); return; }
        if (tabsShown()) {
            boolean any = false;
            for (Tab k : tabs) if (k.incog == tabsIncog) any = true;
            if (!any && !tabsIncog) { hideTabs(); return; }
            if (wasCur && cur != null && cur.incog != tabsIncog) { /* kekal dalam kumpulan yang dilihat */ }
            showTabs(tabsIncog);
        }
    }

    private void closeGroup(boolean incog) {
        for (Tab t : new ArrayList<>(tabs)) if (t.incog == incog) closeTab(t);
        hideTabs();
        if (cur == null && !tabs.isEmpty()) select(tabs.get(tabs.size() - 1));
    }

    /** Leret kad tab ke tepi untuk tutup. */
    private final class Swipe implements View.OnTouchListener {
        final View v;
        final Runnable done;
        float x0, y0;
        boolean drag;

        Swipe(View v, Runnable done) { this.v = v; this.done = done; }

        @Override
        public boolean onTouch(View view, android.view.MotionEvent e) {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    drag = false;
                    return false;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                    if (!drag && Math.abs(dx) > Pal.dp(BrowserActivity.this, 12) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        drag = true;
                        view.getParent().requestDisallowInterceptTouchEvent(true);
                        view.setPressed(false);
                    }
                    if (drag) {
                        v.setTranslationX(dx);
                        v.setAlpha(Math.max(0.2f, 1 - Math.abs(dx) / v.getWidth()));
                        return true;
                    }
                    return false;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (!drag) return false;
                    float dx = e.getRawX() - x0;
                    if (Math.abs(dx) > v.getWidth() * 0.4f) {
                        v.animate().translationX(Math.signum(dx) * v.getWidth() * 1.2f).alpha(0f).setDuration(150)
                                .withEndAction(done).start();
                    } else {
                        v.animate().translationX(0).alpha(1f).setDuration(150).start();
                    }
                    drag = false;
                    return true;
                default:
                    return false;
            }
        }
    }

    // ------------------------------------------------------------------ cari dalam halaman
    private void find() {
        if (cur == null || !cur.live()) return;
        findBar.removeAllViews();
        findBar.setGravity(Gravity.CENTER_VERTICAL);
        findBar.setPadding(Pal.dp(this, 18), 0, Pal.dp(this, 6), 0);
        findBar.setBackground(Pal.round(this, pal.schh, 28));
        EditText q = new EditText(this);
        q.setSingleLine(true);
        q.setHint(R.string.find_in_page);
        q.setTextSize(15);
        q.setTextColor(pal.on);
        q.setHintTextColor(pal.onv);
        q.setBackground(null);
        q.setPadding(0, 0, 0, 0);
        TextView count = pal.text(this, "", 13, pal.onv, false);
        count.setPadding(Pal.dp(this, 8), 0, Pal.dp(this, 4), 0);
        WebView w = cur.wv;
        w.setFindListener((active, total, done) -> count.setText(total == 0 ? "0/0" : (active + 1) + "/" + total));
        q.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { w.findAllAsync(s.toString()); }
            public void afterTextChanged(Editable e) { }
        });
        findBar.addView(q, new LinearLayout.LayoutParams(0, -1, 1));
        findBar.addView(count);
        ImageView up = pal.iconBtn(this, R.drawable.ic_up, getString(R.string.previous), 0, pal.on, 44);
        up.setOnClickListener(v -> w.findNext(false));
        ImageView dn = pal.iconBtn(this, R.drawable.ic_down, getString(R.string.next), 0, pal.on, 44);
        dn.setOnClickListener(v -> w.findNext(true));
        ImageView x = pal.iconBtn(this, R.drawable.ic_close, getString(R.string.close), 0, pal.on, 44);
        x.setOnClickListener(v -> closeFind());
        findBar.addView(up);
        findBar.addView(dn);
        findBar.addView(x);
        findBar.setVisibility(View.VISIBLE);
        refreshBar();
        q.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(q, 0);
    }

    private void closeFind() {
        if (cur != null && cur.live()) cur.wv.clearMatches();
        findBar.setVisibility(View.GONE);
        hideKeyboard();
        refreshBar();
    }

    // ------------------------------------------------------------------ tetapan
    /** Tetapan berubah: guna semula skrip/imej untuk semua tab, muat semula tab semasa jika perlu. */
    private boolean fromSettings;

    void settingsChanged(boolean reload) {
        for (Tab t : tabs) t.applySettings();
        refreshBar();
        if (reload && cur != null && cur.live() && !cur.home) cur.wv.reload();
    }

    void setAdult(boolean on) {
        store.set(Store.ADULT, on);
        SafeSearch.youtube(on);
        if (on && !Shield.adultLoaded) Shield.IO.execute(() -> Shield.loadAdult(getApplicationContext(), true));
        settingsChanged(true);
    }

    // ------------------------------------------------------------------ luar / muat turun
    boolean openExternal(String url, boolean gesture) {
        try {
            Intent i;
            if (url.startsWith("intent:")) {
                i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                i.setComponent(null);                    // jangan benarkan laman memilih komponen
                i.setSelector(null);
                String fb = i.getStringExtra("browser_fallback_url");
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                try {
                    if (gesture) { startActivity(i); return true; }
                } catch (ActivityNotFoundException e) {
                    // jatuh ke fallback
                }
                if (fb != null && (fb.startsWith("https://") || fb.startsWith("http://")) && cur != null) {
                    cur.load(fb);
                }
                return true;
            }
            i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
            if (gesture) startActivity(i);
        } catch (Exception e) {
            Log.i(Glue.TAG, "pautan luar tidak dibuka: " + e.getClass().getSimpleName());
        }
        return true;
    }

    void download(Tab t, String url, String ua, String cd, String mime, long len) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            Toast.makeText(this, R.string.dl_unsupported, Toast.LENGTH_SHORT).show();
            return;
        }
        String name = t.guessName(url, cd, mime);
        String host = Uri.parse(url).getHost();
        // helaian pengesahan: petak jenis fail, nama, saiz/hos, folder simpanan, booster
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(pal.text(this, getString(R.string.dl_confirm), 20, pal.on, false));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, Pal.dp(this, 16), 0, 0);
        head.addView(pal.fileTile(this, name, 56));
        LinearLayout nm = new LinearLayout(this);
        nm.setOrientation(LinearLayout.VERTICAL);
        nm.setPadding(Pal.dp(this, 14), 0, 0, 0);
        TextView nt = pal.text(this, name, 16, pal.on, true);
        nt.setMaxLines(2);
        nt.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        nm.addView(nt);
        nm.addView(pal.text(this, (len > 0 ? DlService.fmtSize(len) : getString(R.string.dl_size_unknown))
                + (host == null ? "" : " · " + host), 13, pal.onv, false));
        head.addView(nm, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(head);
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setBackground(Pal.round(this, pal.sch, 20));
        info.setPadding(Pal.dp(this, 16), Pal.dp(this, 6), Pal.dp(this, 16), Pal.dp(this, 6));
        info.addView(infoRow(R.drawable.ic_folder, getString(R.string.dl_save_to), store.dlDir()));
        info.addView(infoRow(R.drawable.ic_bolt, getString(R.string.booster), store.on(Store.BOOST)
                ? getString(R.string.dl_conns, store.num(Store.BOOST_CONN, 8)) : getString(R.string.off)));
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(-1, -2);
        il.topMargin = Pal.dp(this, 16);
        col.addView(info, il);
        if (DlService.APK.equals(mime) || name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
            TextView w = pal.text(this, getString(R.string.dl_apk_warn), 13, pal.orange, false);
            w.setPadding(Pal.dp(this, 4), Pal.dp(this, 12), Pal.dp(this, 4), 0);
            col.addView(w);
        }
        android.app.Dialog[] d = new android.app.Dialog[1];
        boolean[] go = new boolean[1];
        col.addView(pal.sheetButtons(this, getString(R.string.cancel), getString(R.string.dl_confirm_ok), 0,
                R.drawable.ic_download, () -> d[0].dismiss(), () -> { go[0] = true; d[0].dismiss(); }));
        d[0] = pal.sheet(this, col);
        d[0].setOnDismissListener(x -> {
            if (go[0]) startDownload(t, url, ua, cd, mime, name);
            else closeIfDlOnly(t, url);
        });
        d[0].show();
    }

    private View infoRow(int icon, String label, String value) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Pal.dp(this, 10), 0, Pal.dp(this, 10));
        r.addView(pal.icon(this, icon, pal.onv, 20));
        TextView l = pal.text(this, label, 14, pal.on, false);
        l.setPadding(Pal.dp(this, 12), 0, Pal.dp(this, 8), 0);
        r.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = pal.text(this, value, 14, pal.onv, true);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.START);
        v.setMaxWidth(Pal.dp(this, 200));
        r.addView(v);
        return r;
    }

    /** Tab kosong yang dibuka hanya untuk muat turun: tutup. */
    private void closeIfDlOnly(Tab t, String url) {
        if (!tabs.contains(t)) return;
        if (t.parent != null && (t.url == null || t.url.equals(url)) && t.live() && !t.wv.canGoBack()) closeTab(t);
    }

    private void startDownload(Tab t, String url, String ua, String cd, String mime, String name) {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 99);
        }
        DlService.start(this, url, ua, t.url, cd, mime, name);
        flyToBar(name);
        closeIfDlOnly(t, url);
    }

    // ------------------------------------------------------------------ kebenaran laman
    void askWebPermission(PermissionRequest r) {
        List<String> res = new ArrayList<>(), perms = new ArrayList<>();
        for (String s : r.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(s)) { res.add(s); perms.add(Manifest.permission.CAMERA); }
            else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(s)) { res.add(s); perms.add(Manifest.permission.RECORD_AUDIO); }
        }
        if (res.isEmpty()) { r.deny(); return; }
        boolean cam = perms.contains(Manifest.permission.CAMERA);
        String what = cam && perms.contains(Manifest.permission.RECORD_AUDIO)
                ? getString(R.string.perm_cam_mic) : cam ? getString(R.string.perm_cam) : getString(R.string.perm_mic);
        pal.dialog(this, cam ? R.drawable.ic_camera : R.drawable.ic_mic, getString(R.string.perm_ask, what),
                r.getOrigin().getHost(), getString(R.string.deny), getString(R.string.allow),
                r::deny, () -> withPerms(perms, () -> r.grant(res.toArray(new String[0])), r::deny)).show();
    }

    void askGeolocation(String origin, GeolocationPermissions.Callback cb) {
        List<String> perms = new ArrayList<>();
        perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        pal.dialog(this, R.drawable.ic_location, getString(R.string.perm_ask, getString(R.string.perm_loc)),
                Uri.parse(origin).getHost(), getString(R.string.deny), getString(R.string.allow),
                () -> cb.invoke(origin, false, false),
                () -> withPerms(perms, () -> cb.invoke(origin, true, false), () -> cb.invoke(origin, false, false))).show();
    }

    private void withPerms(List<String> perms, Runnable ok, Runnable no) {
        List<String> need = new ArrayList<>();
        for (String p : perms) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        if (need.isEmpty()) { ok.run(); return; }
        pendingPerm = () -> {
            for (String p : perms) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) { no.run(); return; }
            ok.run();
        };
        requestPermissions(need.toArray(new String[0]), RQ_PERM);
    }

    @Override
    public void onRequestPermissionsResult(int rq, String[] p, int[] g) {
        super.onRequestPermissionsResult(rq, p, g);
        if (rq == RQ_PERM && pendingPerm != null) { Runnable r = pendingPerm; pendingPerm = null; r.run(); }
    }

    boolean chooseFile(ValueCallback<Uri[]> cb, WebChromeClient.FileChooserParams params) {
        if (fileCb != null) fileCb.onReceiveValue(null);
        fileCb = cb;
        try {
            startActivityForResult(params.createIntent(), RQ_FILE);
            return true;
        } catch (ActivityNotFoundException e) {
            fileCb = null;
            return false;
        }
    }

    @Override
    protected void onActivityResult(int rq, int res, Intent data) {
        super.onActivityResult(rq, res, data);
        if (rq == RQ_FILE && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            fileCb = null;
        }
    }

    // ------------------------------------------------------------------ skrin penuh video
    void showFullscreen(View v, WebChromeClient.CustomViewCallback cb) {
        if (fullView != null) { cb.onCustomViewHidden(); return; }
        fullView = v;
        fullCb = cb;
        full.addView(v, new FrameLayout.LayoutParams(-1, -1));
        full.setVisibility(View.VISIBLE);
        Log.i(Glue.TAG, "skrin penuh: masuk");
        applyBars();
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
        fullOrientation();
    }

    void hideFullscreen() {
        if (fullView == null) return;
        if (fullView.getParent() instanceof ViewGroup) ((ViewGroup) fullView.getParent()).removeView(fullView);
        full.setVisibility(View.GONE);
        fullView = null;
        Log.i(Glue.TAG, "skrin penuh: keluar");
        applyBars();
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        if (fullCb != null) { fullCb.onCustomViewHidden(); fullCb = null; }
        if (rebuildPending || Pal.land(this) != builtLand) {
            rebuildPending = false;
            onConfigurationChanged(getResources().getConfiguration());
        }
    }

    /** Butang kembali (targetSdk 36: onBackPressed tidak lagi dipanggil, guna OnBackInvokedCallback). */
    void back() {
        if (fullView != null) { hideFullscreen(); return; }
        if (pseudoFull) { exitPseudo(); return; }
        if (tabsShown()) { hideTabs(); return; }
        if (findBar.getVisibility() == View.VISIBLE) { closeFind(); return; }
        if (urlField.hasFocus()) { urlField.clearFocus(); hideKeyboard(); return; }
        if (cur != null && !cur.home && cur.live() && cur.wv.canGoBack()) { cur.wv.goBack(); return; }
        if (cur != null && cur.parent != null && tabs.contains(cur.parent)) { closeTab(cur); return; }
        if (cur != null && !cur.home) { goHome(); return; }
        moveTaskToBack(true);
    }

    // ------------------------------------------------------------------ sesi
    private void saveSession() {
        if (askPending) return;                        // sesi lama masih menunggu jawapan pengguna
        JSONArray a = new JSONArray();
        int at = 0, i = 0;
        for (Tab t : tabs) {
            if (t.incog) continue;                     // tab penyamaran tidak pernah disimpan
            if (t == cur) at = i;
            a.put(t.home || t.url == null ? "" : t.url);
            i++;
        }
        store.p.edit().putString("session", a.toString()).putInt("session_cur", at).apply();
    }

    /** Bilangan tab bukan kosong dalam sesi tersimpan. */
    private int savedTabs() {
        int n = 0;
        try {
            JSONArray a = new JSONArray(store.p.getString("session", "[]"));
            for (int i = 0; i < a.length() && i < 20; i++) if (!a.getString(i).isEmpty()) n++;
        } catch (Exception ignored) { }
        return n;
    }

    /** Tanya sama ada sambung sesi lalu. Tutup helaian tanpa jawapan = mula baharu. */
    private void askRestore() {
        if (!askPending || isFinishing()) return;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(pal.text(this, getString(R.string.restore_title), 18, pal.on, true));
        int n = savedTabs();
        TextView sub = pal.text(this, getResources().getQuantityString(R.plurals.restore_sub, n, n), 14, pal.onv, false);
        sub.setPadding(0, Pal.dp(this, 6), 0, 0);
        col.addView(sub);
        LinearLayout btns = new LinearLayout(this);
        btns.setGravity(Gravity.END);
        btns.setPadding(0, Pal.dp(this, 16), 0, 0);
        Dialog[] d = new Dialog[1];
        TextView fresh = pal.button(this, getString(R.string.restore_new), false);
        fresh.setOnClickListener(v -> d[0].dismiss());
        TextView go = pal.button(this, getString(R.string.restore_continue), true);
        go.setOnClickListener(v -> {
            askPending = false;
            d[0].dismiss();
            Tab blank = startTab;
            String hp = store.homepage();
            boolean untouched = blank != null && tabs.size() == 1 && tabs.get(0) == blank
                    && (blank.home || (hp != null && blank.url != null && java.util.Objects.equals(Uri.parse(hp).getHost(), Uri.parse(blank.url).getHost())));
            if (untouched) {
                if (blank.live()) blank.destroy();
                tabs.remove(blank);
                cur = null;
                content.removeAllViews();
            }
            int base = tabs.size();
            restoreSession();
            if (tabs.size() > base) select(tabs.get(Math.min(tabs.size() - 1, base + store.p.getInt("session_cur", 0))));
            else if (tabs.isEmpty()) blankTab(null, false);
        });
        btns.addView(fresh);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-2, -2);
        gl.leftMargin = Pal.dp(this, 8);
        btns.addView(go, gl);
        col.addView(btns);
        d[0] = pal.sheet(this, col);
        d[0].setOnDismissListener(x -> askPending = false);
        d[0].show();
    }

    private void restoreSession() {
        try {
            JSONArray a = new JSONArray(store.p.getString("session", "[]"));
            for (int i = 0; i < a.length() && i < 20; i++) {
                String u = a.getString(i);
                tabs.add(new Tab(this, u.isEmpty() ? null : u));
            }
        } catch (Exception ignored) { }
    }
}
