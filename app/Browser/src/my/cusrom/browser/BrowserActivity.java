package my.cusrom.browser;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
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
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;

/** CusRom Browser: bar alamat atas (gaya B), perisai di hujung bar, tab, laman utama dail laju. */
public final class BrowserActivity extends Activity implements HomeView.Host {
    // Semua WebView berkongsi SATU proses renderer, jadi setiap tab hidup menambah memori pada proses
    // yang sama. Had ikut RAM peranti; tab lain dibekukan (saveState) dan dimuat semula bila dibuka.
    private int maxLive = 3;
    private static final long IDLE_FREEZE_MS = 30 * 60 * 1000L;   // tab latar tidak disentuh 30 minit
    private static final int RQ_FILE = 11, RQ_PERM = 12;

    Pal pal;
    Store store;
    final List<Tab> tabs = new ArrayList<>();
    Tab cur;
    private final Handler h = new Handler(Looper.getMainLooper());

    private FrameLayout root, content, full;
    private LinearLayout bar;
    private EditText urlField;
    private ImageView lead;
    private FrameLayout shieldBtn;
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
        restoreSession();
        if (start != null) newTab(start, null);
        else if (tabs.isEmpty()) newTab(null, null);
        else select(tabs.get(Math.min(tabs.size() - 1, store.p.getInt("session_cur", 0))));
        // Panaskan enjin selepas laman utama dilukis: muat WebView, mulakan renderer, buka sambungan
        // awal ke enjin carian + dail laju teratas. Laman utama tidak menunggu WebView.
        Looper.myQueue().addIdleHandler(() -> { warm(); return false; });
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
    }

    @Override
    protected void onNewIntent(Intent in) {
        super.onNewIntent(in);
        if ("cusrom.SAVER".equals(in.getAction())) { ShieldPopup.saver(this); return; }
        String u = urlFromIntent(in);
        if (u != null) newTab(u, null);
    }

    private String urlFromIntent(Intent in) {
        if (in == null) return null;
        String a = in.getAction();
        if (Intent.ACTION_VIEW.equals(a) && in.getData() != null) {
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
        if (cur != null && cur.live()) {
            cur.foreground(true);
            cur.wv.resumeTimers();
        }
        if (homeView != null && cur != null && cur.home) homeView.build();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (cur != null && cur.live()) {
            cur.flushStats();
            cur.foreground(false);
            cur.wv.pauseTimers();            // hentikan pemasa JS semasa di latar (jimat bateri)
        }
        saveSession();
    }

    @Override
    protected void onDestroy() {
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
        Pal np = Pal.of(this);
        boolean themeChanged = np.dark != pal.dark || np.bg != pal.bg;
        pal = np;
        if (themeChanged) {
            View v = cur != null && cur.live() ? cur.wv : null;
            if (v != null && v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
            buildUi();
            show(cur);
        } else if (homeView != null) {
            homeView.build();
        }
    }

    // ------------------------------------------------------------------ UI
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
        root = new FrameLayout(this);
        root.setBackgroundColor(pal.bg);
        LinearLayout colm = new LinearLayout(this);
        colm.setOrientation(LinearLayout.VERTICAL);
        root.addView(colm, new FrameLayout.LayoutParams(-1, -1));
        // tepi-ke-tepi: pad untuk bar sistem + papan kekunci
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            if (fullView != null) { colm.setPadding(0, 0, 0, 0); return ins; }
            android.graphics.Insets s = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets ime = ins.getInsets(WindowInsets.Type.ime());
            colm.setPadding(s.left, s.top, s.right, Math.max(s.bottom, ime.bottom));
            return WindowInsets.CONSUMED;
        });

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int bp = Pal.dp(this, 10);
        bar.setPadding(bp, Pal.dp(this, 6), Pal.dp(this, 4), Pal.dp(this, 6));
        bar.setBackgroundColor(pal.bg);

        LinearLayout pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(Pal.round(this, pal.sch, 24));
        pill.setPadding(Pal.dp(this, 14), 0, Pal.dp(this, 5), 0);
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
                if (cur != null && !cur.home) urlField.setText(cur.url);
                urlField.selectAll();
                Glue.preconnect(store.searchUrl("a"));
            } else {
                refreshBar();
            }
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

        shieldBtn = new FrameLayout(this);
        ImageView sh = pal.icon(this, R.drawable.ic_shield, pal.onPc, 38);
        sh.setBackground(Pal.round(this, pal.pc, 19));
        sh.setTag("shield");
        shieldBtn.addView(sh, new FrameLayout.LayoutParams(Pal.dp(this, 38), Pal.dp(this, 38), Gravity.CENTER));
        badge = pal.text(this, "", 10.5f, pal.onPri, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(Pal.round(this, pal.pri, 9));
        badge.setPadding(Pal.dp(this, 4), 0, Pal.dp(this, 4), 0);
        badge.setMinWidth(Pal.dp(this, 18));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, Pal.dp(this, 17), Gravity.TOP | Gravity.END);
        badge.setVisibility(View.GONE);
        shieldBtn.addView(badge, blp);
        shieldBtn.setContentDescription(getString(R.string.shield_title));
        shieldBtn.setOnClickListener(v -> ShieldPopup.show(this, shieldBtn, cur));
        pill.addView(shieldBtn, new LinearLayout.LayoutParams(Pal.dp(this, 46), Pal.dp(this, 44)));
        bar.addView(pill, new LinearLayout.LayoutParams(0, Pal.dp(this, 48), 1));

        FrameLayout tb = new FrameLayout(this);
        tabCount = pal.text(this, "1", 12, pal.onv, true);
        tabCount.setGravity(Gravity.CENTER);
        tabCount.setBackground(Pal.stroke(this, 0, pal.onv, 7));
        tb.addView(tabCount, new FrameLayout.LayoutParams(Pal.dp(this, 24), Pal.dp(this, 24), Gravity.CENTER));
        tb.setBackground(pal.press(this, 0, 22));
        tb.setContentDescription(getString(R.string.tabs));
        tb.setOnClickListener(v -> tabSheet());
        bar.addView(tb, new LinearLayout.LayoutParams(Pal.dp(this, 46), Pal.dp(this, 46)));
        ImageView more = pal.icon(this, R.drawable.ic_more, pal.onv, 46);
        more.setBackground(pal.press(this, 0, 22));
        more.setContentDescription(getString(R.string.menu));
        more.setOnClickListener(v -> menu());
        bar.addView(more);
        colm.addView(bar);

        findBar = new LinearLayout(this);
        findBar.setVisibility(View.GONE);
        colm.addView(findBar, new LinearLayout.LayoutParams(-1, -2));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(pal.pri));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(pal.bg));
        progress.setVisibility(View.INVISIBLE);
        colm.addView(progress, new LinearLayout.LayoutParams(-1, Pal.dp(this, 3)));

        content = new FrameLayout(this);
        content.setBackgroundColor(pal.bg);
        colm.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        homeView = new HomeView(this, pal, store, this);

        full = new FrameLayout(this);
        full.setBackgroundColor(Color.BLACK);
        full.setVisibility(View.GONE);
        root.addView(full, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
    }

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
    Tab newTab(String url, Tab parent) {
        Tab t = new Tab(this, url);
        t.parent = parent;
        int at = parent == null ? tabs.size() : tabs.indexOf(parent) + 1;
        tabs.add(Math.max(0, Math.min(tabs.size(), at)), t);
        select(t);
        return t;
    }

    void select(Tab t) {
        if (cur != null && cur != t) {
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
        tabs.remove(i);
        t.destroy();
        if (tabs.isEmpty()) { newTab(null, null); return; }
        if (cur == t) {
            Tab next = t.parent != null && tabs.contains(t.parent) ? t.parent : tabs.get(Math.max(0, i - 1));
            cur = null;
            select(next);
        } else {
            refreshBar();
        }
    }

    private void goHome() {
        if (cur == null) return;
        cur.flushStats();
        cur.destroy();
        cur.home = true;
        cur.url = null;
        cur.title = null;
        show(cur);
    }

    void refreshBar() {
        if (urlField == null) return;
        tabCount.setText(String.valueOf(tabs.size()));
        if (!urlField.hasFocus()) {
            String u = cur == null ? "" : cur.displayUrl();
            urlField.setText(shortUrl(u));
        }
        boolean secure = cur != null && !cur.home && cur.url != null && cur.url.startsWith("https://");
        lead.setImageResource(cur == null || cur.home ? R.drawable.ic_search : secure ? R.drawable.ic_lock : R.drawable.ic_info);
        updateBadge();
        boolean on = store.on(Store.SHIELD) && (cur == null || !Shield.siteOff(store, cur.pageHost));
        View sh = shieldBtn.findViewWithTag("shield");
        sh.setBackground(on ? Pal.round(this, pal.pc, 19) : null);
        ((ImageView) sh).setImageTintList(android.content.res.ColorStateList.valueOf(on ? pal.onPc : pal.onv));
    }

    private static String shortUrl(String u) {
        if (u == null) return "";
        return u.replaceFirst("^https://", "").replaceFirst("^www\\.", "").replaceFirst("/$", "");
    }

    private void updateBadge() {
        int n = cur == null || cur.home ? 0 : cur.blocked.get();
        badge.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        badge.setText(n > 99 ? "99+" : String.valueOf(n));
    }

    // ------------------------------------------------------------------ panggilan dari Tab
    void onBlocked(Tab t, int n) {
        if (t != cur || badgePosted) return;
        badgePosted = true;
        h.postDelayed(() -> { badgePosted = false; updateBadge(); }, 250);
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

    boolean onLongPress(Tab t, WebView.HitTestResult r) {
        if (r == null) return false;
        String extra = r.getExtra();
        int type = r.getType();
        if (extra == null || !(type == WebView.HitTestResult.SRC_ANCHOR_TYPE
                || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE || type == WebView.HitTestResult.IMAGE_TYPE)) {
            return false;
        }
        boolean image = type == WebView.HitTestResult.IMAGE_TYPE;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView head = pal.text(this, extra, 13, pal.onv, false);
        head.setMaxLines(2);
        head.setPadding(0, 0, 0, Pal.dp(this, 8));
        col.addView(head);
        Dialog[] d = new Dialog[1];
        if (!image) {
            col.addView(item(R.drawable.ic_add, getString(R.string.open_new_tab), () -> {
                d[0].dismiss();
                Tab nt = newTab(null, cur);
                nt.load(extra);
                show(nt);
            }));
        }
        col.addView(item(R.drawable.ic_copy, getString(R.string.copy_link), () -> {
            d[0].dismiss();
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("url", extra));
        }));
        if (image || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            col.addView(item(R.drawable.ic_download, getString(R.string.save_image), () -> {
                d[0].dismiss();
                download(t, extra, t.view().getSettings().getUserAgentString(), null, null);
            }));
        }
        d[0] = pal.sheet(this, col);
        d[0].show();
        return true;
    }

    // ------------------------------------------------------------------ menu
    private View item(int icon, String label, Runnable r) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Pal.dp(this, 6), 0, Pal.dp(this, 6), 0);
        row.setBackground(pal.press(this, 0, 16));
        row.addView(pal.icon(this, icon, pal.onv, 40));
        TextView t = pal.text(this, label, 15, pal.on, false);
        t.setPadding(Pal.dp(this, 12), 0, 0, 0);
        row.addView(t);
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, Pal.dp(this, 52)));
        row.setOnClickListener(v -> r.run());
        return row;
    }

    private void menu() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        Dialog[] d = new Dialog[1];
        Runnable dis = () -> d[0].dismiss();
        // baris ikon atas: ke hadapan, muat semula, laman utama
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER);
        top.addView(roundBtn(R.drawable.ic_back, getString(R.string.back), () -> { dis.run(); back(); }));
        top.addView(roundBtn(R.drawable.ic_forward, getString(R.string.forward), () -> {
            dis.run(); if (cur != null && cur.live() && cur.wv.canGoForward()) cur.wv.goForward(); }));
        top.addView(roundBtn(R.drawable.ic_reload, getString(R.string.reload), () -> {
            dis.run(); if (cur != null && cur.live()) cur.wv.reload(); }));
        top.addView(roundBtn(R.drawable.ic_home, getString(R.string.home), () -> { dis.run(); goHome(); }));
        col.addView(top, new LinearLayout.LayoutParams(-1, Pal.dp(this, 64)));
        boolean page = cur != null && !cur.home && cur.live();
        col.addView(item(R.drawable.ic_add, getString(R.string.new_tab), () -> { dis.run(); newTab(null, null); }));
        if (page) {
            col.addView(item(R.drawable.ic_find, getString(R.string.find_in_page), () -> { dis.run(); find(); }));
            col.addView(item(R.drawable.ic_star, getString(R.string.add_to_dial), () -> {
                dis.run();
                if (homeView.dials().size() >= HomeView.MAX) { Toast.makeText(this, R.string.dial_full, Toast.LENGTH_SHORT).show(); return; }
                homeView.editDialog(-1, cur.title, cur.url);
            }));
            col.addView(item(R.drawable.ic_share, getString(R.string.share), () -> { dis.run(); startActivity(cur.shareIntent()); }));
            col.addView(item(R.drawable.ic_desktop, getString(cur.desktop ? R.string.mobile_site : R.string.desktop_site), () -> {
                dis.run();
                cur.desktop = !cur.desktop;
                android.webkit.WebSettings s = cur.wv.getSettings();
                s.setUserAgentString(cur.desktop ? Tab.desktopUa(android.webkit.WebSettings.getDefaultUserAgent(this)) : null);
                cur.wv.reload();
            }));
            if (store.quality(Store.IMG) == Store.Q_NONE && !cur.allowImages) {
                col.addView(item(R.drawable.ic_image, getString(R.string.load_images), () -> {
                    dis.run(); cur.allowImages = true; cur.applySettings(); cur.wv.reload(); }));
            }
            if (store.quality(Store.VID) == Store.Q_NONE && !cur.allowVideo) {
                col.addView(item(R.drawable.ic_video, getString(R.string.load_video), () -> {
                    dis.run(); cur.allowVideo = true; cur.applySettings(); cur.wv.reload(); }));
            }
        }
        col.addView(item(R.drawable.ic_saver, getString(R.string.saver_title), () -> { dis.run(); ShieldPopup.saver(this); }));
        col.addView(item(R.drawable.ic_download, getString(R.string.downloads), () -> {
            dis.run(); startActivity(new Intent(this, DownloadsActivity.class)); }));
        col.addView(item(R.drawable.ic_settings, getString(R.string.settings), () -> {
            dis.run(); fromSettings = true; startActivity(new Intent(this, SettingsActivity.class)); }));
        d[0] = pal.sheet(this, col);
        d[0].show();
    }

    private View roundBtn(int icon, String desc, Runnable r) {
        ImageView v = pal.icon(this, icon, pal.on, 52);
        v.setBackground(pal.press(this, 0, 26));
        v.setContentDescription(desc);
        v.setOnClickListener(x -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Pal.dp(this, 52), 1);
        v.setLayoutParams(lp);
        return v;
    }

    private void tabSheet() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        Dialog[] d = new Dialog[1];
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(pal.text(this, getString(R.string.tabs_count, tabs.size()), 18, pal.on, true),
                new LinearLayout.LayoutParams(0, -2, 1));
        TextView nt = pal.button(this, getString(R.string.new_tab), true);
        nt.setOnClickListener(v -> { d[0].dismiss(); newTab(null, null); });
        head.addView(nt);
        head.setPadding(0, 0, 0, Pal.dp(this, 10));
        col.addView(head);
        for (Tab t : new ArrayList<>(tabs)) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Pal.dp(this, 14), Pal.dp(this, 8), Pal.dp(this, 4), Pal.dp(this, 8));
            row.setBackground(pal.press(this, t == cur ? pal.pc : pal.bg, 18));
            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            String title = t.home ? getString(R.string.home) : (t.title == null || t.title.isEmpty() ? shortUrl(t.url) : t.title);
            TextView a = pal.text(this, title, 14.5f, t == cur ? pal.onPc : pal.on, true);
            a.setSingleLine(true);
            a.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tx.addView(a);
            if (!t.home) {
                TextView b = pal.text(this, shortUrl(t.url), 12, t == cur ? pal.onPc : pal.onv, false);
                b.setSingleLine(true);
                b.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tx.addView(b);
            }
            row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
            ImageView x = pal.icon(this, R.drawable.ic_close, t == cur ? pal.onPc : pal.onv, 40);
            x.setBackground(pal.press(this, 0, 20));
            x.setContentDescription(getString(R.string.close_tab));
            x.setOnClickListener(v -> { d[0].dismiss(); closeTab(t); });
            row.addView(x);
            row.setOnClickListener(v -> { d[0].dismiss(); select(t); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = Pal.dp(this, 8);
            col.addView(row, lp);
        }
        d[0] = pal.sheet(this, col);
        d[0].show();
    }

    private void find() {
        if (cur == null || !cur.live()) return;
        findBar.removeAllViews();
        findBar.setGravity(Gravity.CENTER_VERTICAL);
        findBar.setPadding(Pal.dp(this, 10), 0, Pal.dp(this, 4), Pal.dp(this, 4));
        EditText q = new EditText(this);
        q.setSingleLine(true);
        q.setHint(R.string.find_in_page);
        q.setTextColor(pal.on);
        q.setHintTextColor(pal.onv);
        q.setBackground(Pal.round(this, pal.sch, 20));
        q.setPadding(Pal.dp(this, 16), 0, Pal.dp(this, 16), 0);
        TextView count = pal.text(this, "", 12.5f, pal.onv, false);
        count.setPadding(Pal.dp(this, 8), 0, Pal.dp(this, 4), 0);
        WebView w = cur.wv;
        w.setFindListener((active, total, done) -> count.setText(total == 0 ? "0/0" : (active + 1) + "/" + total));
        q.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { w.findAllAsync(s.toString()); }
            public void afterTextChanged(Editable e) { }
        });
        findBar.addView(q, new LinearLayout.LayoutParams(0, Pal.dp(this, 40), 1));
        findBar.addView(count);
        ImageView up = pal.icon(this, R.drawable.ic_up, pal.onv, 40);
        up.setOnClickListener(v -> w.findNext(false));
        ImageView dn = pal.icon(this, R.drawable.ic_down, pal.onv, 40);
        dn.setOnClickListener(v -> w.findNext(true));
        ImageView x = pal.icon(this, R.drawable.ic_close, pal.onv, 40);
        x.setOnClickListener(v -> { w.clearMatches(); findBar.setVisibility(View.GONE); hideKeyboard(); });
        findBar.addView(up);
        findBar.addView(dn);
        findBar.addView(x);
        findBar.setVisibility(View.VISIBLE);
        q.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(q, 0);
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

    void download(Tab t, String url, String ua, String cd, String mime) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            Toast.makeText(this, R.string.dl_unsupported, Toast.LENGTH_SHORT).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 99);
        }
        String name = t.guessName(url, cd, mime);
        DlService.start(this, url, ua, t.url, cd, mime, name);
        Toast.makeText(this, getString(R.string.dl_started, name), Toast.LENGTH_SHORT).show();
        // tab kosong yang dibuka hanya untuk muat turun: tutup
        if (t.parent != null && (t.url == null || t.url.equals(url)) && t.live() && !t.wv.canGoBack()) closeTab(t);
    }

    // ------------------------------------------------------------------ kebenaran laman
    void askWebPermission(PermissionRequest r) {
        List<String> res = new ArrayList<>(), perms = new ArrayList<>();
        for (String s : r.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(s)) { res.add(s); perms.add(Manifest.permission.CAMERA); }
            else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(s)) { res.add(s); perms.add(Manifest.permission.RECORD_AUDIO); }
        }
        if (res.isEmpty()) { r.deny(); return; }
        String what = perms.contains(Manifest.permission.CAMERA) && perms.contains(Manifest.permission.RECORD_AUDIO)
                ? getString(R.string.perm_cam_mic) : perms.contains(Manifest.permission.CAMERA)
                ? getString(R.string.perm_cam) : getString(R.string.perm_mic);
        new AlertDialog.Builder(this)
                .setTitle(r.getOrigin().getHost())
                .setMessage(getString(R.string.perm_ask, what))
                .setNegativeButton(R.string.deny, (d, w) -> r.deny())
                .setPositiveButton(R.string.allow, (d, w) -> withPerms(perms, () -> r.grant(res.toArray(new String[0])), r::deny))
                .setOnCancelListener(d -> r.deny())
                .show();
    }

    void askGeolocation(String origin, GeolocationPermissions.Callback cb) {
        List<String> perms = new ArrayList<>();
        perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        new AlertDialog.Builder(this)
                .setTitle(Uri.parse(origin).getHost())
                .setMessage(getString(R.string.perm_ask, getString(R.string.perm_loc)))
                .setNegativeButton(R.string.deny, (d, w) -> cb.invoke(origin, false, false))
                .setPositiveButton(R.string.allow, (d, w) -> withPerms(perms,
                        () -> cb.invoke(origin, true, false), () -> cb.invoke(origin, false, false)))
                .setOnCancelListener(d -> cb.invoke(origin, false, false))
                .show();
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
        WindowInsetsController ic = getWindow().getInsetsController();
        if (ic != null) {
            ic.hide(WindowInsets.Type.systemBars());
            ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
    }

    void hideFullscreen() {
        if (fullView == null) return;
        full.removeView(fullView);
        full.setVisibility(View.GONE);
        fullView = null;
        WindowInsetsController ic = getWindow().getInsetsController();
        if (ic != null) ic.show(WindowInsets.Type.systemBars());
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        if (fullCb != null) { fullCb.onCustomViewHidden(); fullCb = null; }
    }

    /** Butang kembali (targetSdk 36: onBackPressed tidak lagi dipanggil, guna OnBackInvokedCallback). */
    void back() {
        if (fullView != null) { hideFullscreen(); return; }
        if (findBar.getVisibility() == View.VISIBLE) {
            if (cur != null && cur.live()) cur.wv.clearMatches();
            findBar.setVisibility(View.GONE);
            return;
        }
        if (urlField.hasFocus()) { urlField.clearFocus(); hideKeyboard(); return; }
        if (cur != null && !cur.home && cur.live() && cur.wv.canGoBack()) { cur.wv.goBack(); return; }
        if (cur != null && cur.parent != null && tabs.contains(cur.parent)) { closeTab(cur); return; }
        if (cur != null && !cur.home) { goHome(); return; }
        moveTaskToBack(true);
    }

    // ------------------------------------------------------------------ sesi
    private void saveSession() {
        JSONArray a = new JSONArray();
        for (Tab t : tabs) a.put(t.home || t.url == null ? "" : t.url);
        store.p.edit().putString("session", a.toString()).putInt("session_cur", Math.max(0, tabs.indexOf(cur))).apply();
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
