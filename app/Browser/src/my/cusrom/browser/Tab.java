package my.cusrom.browser;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.util.Log;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Satu tab: WebView (dicipta bila perlu, dibuang bila RAM rendah) + penapis permintaan. */
final class Tab {
    private static final long KB_PER_AD = 25 * 1024;        // anggaran data setiap iklan/penjejak disekat
    private static final long KB_PER_VIDEO = 512 * 1024;    // anggaran setiap segmen video disekat

    final BrowserActivity act;
    final Store st;
    WebView wv;
    String url, title;
    Tab parent;
    boolean home = true;
    volatile String pageHost;
    volatile boolean allowImages, allowVideo, desktop;
    /** Tab penyamaran: profil WebView berasingan, tiada sejarah/sesi/favicon. */
    final boolean incog;
    /** Perisai dimatikan untuk tab penyamaran ini sahaja (tidak disimpan). */
    volatile boolean shieldOff;
    Bitmap thumb;
    final AtomicInteger blocked = new AtomicInteger();
    final AtomicInteger trackers = new AtomicInteger();
    final AtomicLong saved = new AtomicLong();
    private int reportedBlocked;
    private long reportedSaved;
    private Object startScript;
    private Bundle frozen;
    long lastUsed = System.currentTimeMillis();

    Tab(BrowserActivity a, String url) { this(a, url, false); }

    Tab(BrowserActivity a, String url, boolean incog) {
        this.incog = incog;
        act = a;
        st = a.store;
        this.url = url;
        home = url == null;
    }

    boolean live() { return wv != null; }

    WebView view() {
        if (wv == null) create();
        return wv;
    }

    private static boolean swClient;
    // Skrip CSS sembunyi untuk hos terakhir (beratus KB): dibina dan dipetik sekali, bukan setiap muatan.
    private static Filters cssFilters;
    private static String cssHost, cssJs;

    private static synchronized String cosmeticJs(String host) {
        Filters f = Shield.ads;
        if (f != cssFilters || !host.equals(cssHost)) {
            String css = f.hideCss(host, true);
            cssJs = css.isEmpty() ? null : Scripts.hideCss(css);
            cssFilters = f;
            cssHost = host;
        }
        return cssJs;
    }

    /**
     * Permintaan dari service worker (YouTube, laman berita, PWA) tidak melalui WebViewClient;
     * tanpa ini iklan yang diambil oleh service worker terlepas dari penapis.
     */
    private static boolean swIncog;

    private static void serviceWorkers(Store st, boolean incog) {
        if (incog ? swIncog : swClient) return;
        android.webkit.ServiceWorkerController ctl;
        if (incog) {
            org.chromium.support_lib_boundary.ProfileBoundaryInterface pr = Glue.incognito();
            if (pr == null) return;
            try { ctl = pr.getServiceWorkerController(); } catch (Throwable t) { return; }
            swIncog = true;
        } else {
            ctl = android.webkit.ServiceWorkerController.getInstance();
            swClient = true;
        }
        try {
            ctl.setServiceWorkerClient(
                    new android.webkit.ServiceWorkerClient() {
                        @Override
                        public WebResourceResponse shouldInterceptRequest(WebResourceRequest r) {
                            if (!st.on(Store.SHIELD)) return null;
                            Uri u = r.getUrl();
                            String host = u.getHost();
                            if (host == null || !u.toString().startsWith("http")) return null;
                            host = host.toLowerCase();
                            int v = Shield.ads.decide(u.toString(), host, null);
                            if (v != Filters.ALLOW) return v == Filters.EMPTY ? Saver.empty() : Saver.blocked();
                            return null;
                        }
                    });
        } catch (Throwable t) {
            Log.w(Glue.TAG, "service worker: " + t);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void create() {
        wv = new WebView(act) {
            // Main di latar: Chromium menyorok WebContents (dan menjeda video) bila tetingkap GONE.
            // Semasa tab ini bermain di latar, terus laporkan VISIBLE.
            @Override
            protected void onWindowVisibilityChanged(int v) {
                super.onWindowVisibilityChanged(keepVisible ? VISIBLE : v);
            }
        };
        if (incog && !Glue.useIncognito(wv)) {
            // tanpa profil berasingan, penyamaran tidak dapat dijamin: jangan muat apa-apa
            Log.w(Glue.TAG, "penyamaran tidak disokong WebView ini");
        }
        serviceWorkers(st, incog);
        if (incog) SafeSearch.youtube(st.on(Store.ADULT), Glue.incognito());
        wv.setBackgroundColor(act.pal.bg);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(st.on(Store.JS));
        s.setDomStorageEnabled(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(true);
        s.setSafeBrowsingEnabled(true);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);   // pop timbul tanpa ketikan disekat
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setAlgorithmicDarkeningAllowed(true);              // laman gelap ikut tema sistem
        if (desktop) s.setUserAgentString(desktopUa(s.getUserAgentString()));
        cookies().setAcceptThirdPartyCookies(wv, !st.on(Store.COOKIES3P));
        Glue.tune(wv);
        applySettings();
        wv.setWebViewClient(new Client());
        wv.setWebChromeClient(new Chrome());
        // laporan keadaan media dari skrip permulaan (hanya main/jeda + tajuk; tiada data lain)
        wv.addJavascriptInterface(new BgBridge(), "CusBg");
        wv.setDownloadListener((u, ua, cd, mime, len) -> act.download(this, u, ua, cd, mime, len));
        wv.setOnLongClickListener(v -> act.onLongPress(this, wv.getHitTestResult()));
        if (frozen != null) {
            wv.restoreState(frozen);
            frozen = null;
        } else if (url != null && !home) {
            wv.loadUrl(url);
        }
    }

    /** Guna semula tetapan semasa (skrip, imej) — dipanggil bila tetapan berubah. */
    void applySettings() {
        if (wv == null) return;
        int img = st.quality(Store.IMG);
        wv.getSettings().setBlockNetworkImage(img == Store.Q_NONE && !allowImages);
        wv.getSettings().setJavaScriptEnabled(st.on(Store.JS));
        cookies().setAcceptThirdPartyCookies(wv, !st.on(Store.COOKIES3P));
        if (startScript != null) { Glue.removeStartScript(startScript); startScript = null; }
        startScript = Glue.addStartScript(wv, script());
    }

    private CookieManager cookies() {
        if (incog) {
            org.chromium.support_lib_boundary.ProfileBoundaryInterface pr = Glue.incognito();
            if (pr != null) try { return pr.getCookieManager(); } catch (Throwable ignored) { }
        }
        return CookieManager.getInstance();
    }

    /** Perisai mati untuk laman/tab ini? */
    boolean siteOff() { return incog ? shieldOff : Shield.siteOff(st, pageHost); }

    /** Gambar kecil tab untuk grid tab (RGB_565, 1/4 saiz). */
    void snapshot() {
        if (wv == null || wv.getWidth() == 0 || wv.getHeight() == 0) return;
        try {
            int w = wv.getWidth() / 4, h = wv.getHeight() / 4;
            Bitmap b = thumb != null && thumb.getWidth() == w && thumb.getHeight() == h ? thumb
                    : Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            android.graphics.Canvas c = new android.graphics.Canvas(b);
            c.scale(0.25f, 0.25f);
            c.translate(-wv.getScrollX(), -wv.getScrollY());
            wv.draw(c);
            thumb = b;
        } catch (Throwable t) {
            Log.w(Glue.TAG, "gambar tab: " + t);
        }
    }

    private String script() {
        boolean shieldOn = st.on(Store.SHIELD);
        return Scripts.start(shieldOn && st.on(Store.YT), allowImages ? Store.Q_HIGH : st.quality(Store.IMG),
                allowVideo ? Store.Q_HIGH : st.quality(Store.VID), st.on(Store.GPC), st.on(Store.BG_PLAY), st.on(Store.VID_FS));
    }

    void load(String u) {
        home = false;
        url = u;
        allowImages = false;
        allowVideo = false;
        view();
        applySettings();
        wv.loadUrl(u);
    }

    /** Bekukan: simpan keadaan, musnahkan WebView (jimat RAM untuk tab latar). */
    void freeze() {
        if (wv == null) return;
        Bundle b = new Bundle();
        wv.saveState(b);
        frozen = b;
        destroy();
    }

    void destroy() {
        if (wv == null) return;
        if (startScript != null) { Glue.removeStartScript(startScript); startScript = null; }
        wv.stopLoading();
        if (wv.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) wv.getParent()).removeView(wv);
        wv.destroy();
        wv = null;
    }

    /** Media sedang bermain dalam tab ini (dari skrip CusBg), dan tajuknya. */
    volatile boolean playing;
    volatile String mediaTitle;
    /** Video (bukan audio sahaja) sedang bermain dalam halaman ini. */
    volatile boolean playingVideo;
    /** Tetingkap WebView dianggap kelihatan walaupun aktiviti di latar (main di latar). */
    volatile boolean keepVisible;

    final class BgBridge {
        @android.webkit.JavascriptInterface
        public void media(boolean p, String title, boolean video) {
            act.runOnUiThread(() -> {
                playing = p;
                playingVideo = video;
                mediaTitle = title;
                act.onMediaState(Tab.this);
            });
        }
    }

    /** Main/jeda media halaman ini dari pemberitahuan atau kawalan media sistem. */
    /** Semak sebenar sama ada media sedang bermain (untuk mengesahkan bendera playing). */
    void checkPlaying(android.webkit.ValueCallback<String> cb) {
        if (wv == null) { cb.onReceiveValue("false"); return; }
        wv.evaluateJavascript("[].some.call(document.querySelectorAll('video,audio'),function(m){" +
                "return !m.paused&&!m.ended&&!m.muted&&m.volume>0})", cb);
    }

    void mediaCommand(String c) {
        if (wv == null) return;
        String js = "(function(c){var ms=[].slice.call(document.querySelectorAll('video,audio'));" +
                "var on=ms.filter(function(m){return !m.paused&&!m.ended});" +
                "if(c==='toggle')c=on.length?'pause':'play';" +
                "if(c==='pause'){on.forEach(function(m){m.pause()});return;}" +
                "var t=ms.filter(function(m){return m.currentTime>0&&!m.ended})[0]||ms[0];if(t)t.play();})('" + c + "')";
        wv.evaluateJavascript(js, null);
    }

    void foreground(boolean fg) {
        if (wv == null) return;
        if (fg) {
            wv.onResume();
            wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
            // OffscreenPreRaster tidak dihidupkan: ia merasterkan seluruh halaman di luar skrin
            // (memori GPU tambahan pada Mali-G52, skrol tersekat) dan hanya membantu animasi
            // WebView yang muncul dari luar skrin.
            lastUsed = System.currentTimeMillis();
        } else {
            wv.onPause();
            lastUsed = System.currentTimeMillis();   // masa tab ditinggalkan
            wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true);
            wv.getSettings().setOffscreenPreRaster(false);
        }
    }

    /** Statistik ke storan (berkelompok). */
    void flushStats() {
        int b = blocked.get();
        long s = saved.get();
        int db = Math.max(0, b - reportedBlocked);
        long ds = Math.max(0, s - reportedSaved);
        reportedBlocked = b;
        reportedSaved = s;
        st.addStats(db, ds);
    }

    static String desktopUa(String ua) {
        return ua.replaceFirst("\\(Linux; Android [^)]*\\)", "(X11; Linux x86_64)").replace(" Mobile", "")
                .replaceAll(" wv\\)", ")").replaceAll("Version/[\\d.]+ ", "");
    }

    // ------------------------------------------------------------------ klien
    private final class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            String sch = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
            if (sch.equals("http") || sch.equals("https")) {
                if (st.on(Store.ADULT) && r.isForMainFrame()) {
                    String safe = SafeSearch.apply(u.toString());
                    if (!safe.equals(u.toString())) { v.loadUrl(safe); return true; }
                }
                return false;
            }
            if (sch.equals("about") || sch.equals("data") || sch.equals("blob") || sch.equals("javascript")) return false;
            return act.openExternal(u.toString(), r.hasGesture());
        }

        @Override
        public void onPageStarted(WebView v, String u, Bitmap favicon) {
            home = false;
            url = u;
            Uri uri = Uri.parse(u);
            pageHost = uri.getHost();
            playing = playingVideo = false;                   // dokumen baharu: media lama tidak lagi bermain
            mediaTitle = null;
            if (!Glue.docStartSupported()) v.evaluateJavascript(script(), null);
            act.pageStarted(Tab.this);
            act.onTabChanged(Tab.this);
        }

        @Override
        public void onPageCommitVisible(WebView v, String u) { cosmetic(v); }

        @Override
        public void onPageFinished(WebView v, String u) {
            url = u;
            cosmetic(v);
            flushStats();
            if (!incog) History.add(act, u, title);
            act.onTabChanged(Tab.this);
        }

        private void cosmetic(WebView v) {
            String h = pageHost;
            if (h == null || !st.on(Store.SHIELD) || !st.on(Store.COSMETIC) || siteOff()) return;
            String js = cosmeticJs(h);
            if (js != null) v.evaluateJavascript(js, null);
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            String host = u.getHost();
            String s = u.toString();
            if (host == null || !(s.startsWith("http"))) return null;
            host = host.toLowerCase();
            boolean adultOn = st.on(Store.ADULT);
            if (r.isForMainFrame()) {
                // HTML laman tidak disemak penapis iklan: tunggu hanya jika sekatan dewasa hidup.
                if (adultOn) Shield.awaitReady();
                pageHost = host;
                blocked.set(0);
                trackers.set(0);
                reportedBlocked = 0;
                if (adultOn && Shield.adult.hostListed(host)) return blockPage(host);
                return null;
            }
            Shield.awaitReady();
            if (adultOn && Shield.adult.hostListed(host)) return Saver.blocked();
            String page = pageHost;
            if (st.on(Store.SHIELD) && !(incog ? shieldOff : Shield.siteOff(st, page))) {
                int verdict = Shield.ads.decide(s, host, page);
                if (verdict != Filters.ALLOW) {
                    int n = blocked.incrementAndGet();
                    if (s.contains("track") || s.contains("analytic") || s.contains("pixel") || s.contains("collect")
                            || s.contains("stats") || s.contains("log_event")) trackers.incrementAndGet();
                    saved.addAndGet(KB_PER_AD);
                    act.onBlocked(Tab.this, n);
                    return verdict == Filters.EMPTY ? Saver.empty() : Saver.blocked();
                }
            }
            int vq = allowVideo ? Store.Q_HIGH : st.quality(Store.VID);
            if (vq == Store.Q_NONE && Saver.isVideo(s, r)) {
                saved.addAndGet(KB_PER_VIDEO);
                return Saver.empty();
            }
            int iq = allowImages ? Store.Q_HIGH : st.quality(Store.IMG);
            if (iq == Store.Q_LOW || iq == Store.Q_MID) {
                String small = Saver.smaller(s, iq);
                if (small != null) {
                    long[] got = new long[1];
                    WebResourceResponse resp = Saver.fetch(small, r, got);
                    if (resp != null) {
                        saved.addAndGet(got[0] * (iq == Store.Q_LOW ? 2 : 1));
                        return resp;
                    }
                }
            }
            return null;
        }

        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            // renderer mati (RAM rendah): jangan biar seluruh app tumbang; cipta semula bila dibuka
            Log.w(Glue.TAG, "renderer tamat, ranap=" + d.didCrash());
            playing = playingVideo = false;
            act.onMediaState(Tab.this);
            if (wv == v) {
                if (v.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) v.getParent()).removeView(v);
                v.destroy();
                wv = null;
                frozen = null;
            }
            act.onRendererGone(Tab.this);
            return true;
        }
    }

    private WebResourceResponse blockPage(String host) {
        String html = "<!doctype html><meta name=viewport content='width=device-width'><style>"
                + "body{font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:90vh;"
                + "margin:0;background:#" + String.format("%06x", act.pal.bg & 0xFFFFFF) + ";color:#"
                + String.format("%06x", act.pal.on & 0xFFFFFF) + "}div{text-align:center;padding:24px}"
                + "h1{font-size:20px;font-weight:500}p{opacity:.7;font-size:14px}</style><div><h1>"
                + act.getString(R.string.adult_blocked_title) + "</h1><p>" + android.text.Html.escapeHtml(host)
                + "</p><p>" + act.getString(R.string.adult_blocked_sub) + "</p></div>";
        return new WebResourceResponse("text/html", "utf-8",
                new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
    }

    private final class Chrome extends WebChromeClient {
        @Override public void onProgressChanged(WebView v, int p) { act.onProgress(Tab.this, p); }

        @Override
        public void onReceivedTitle(WebView v, String t) {
            title = t;
            if (!incog && t != null) History.add(act, v.getUrl(), t);
            act.onTabChanged(Tab.this);
        }

        @Override public void onReceivedIcon(WebView v, Bitmap icon) { if (!incog) Icons.save(act, v.getUrl(), icon); }

        @Override public void onShowCustomView(View view, CustomViewCallback cb) { act.showFullscreen(view, cb); }

        @Override public void onHideCustomView() { act.hideFullscreen(); }

        @Override
        public boolean onCreateWindow(WebView v, boolean dialog, boolean gesture, Message msg) {
            if (!gesture) return false;                         // pop timbul automatik disekat
            Tab t = act.newTab(null, Tab.this);
            WebView.WebViewTransport tr = (WebView.WebViewTransport) msg.obj;
            t.home = false;
            tr.setWebView(t.view());
            msg.sendToTarget();
            return true;
        }

        @Override public void onCloseWindow(WebView v) { act.closeTab(Tab.this); }

        @Override public void onPermissionRequest(PermissionRequest r) { act.askWebPermission(r); }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
            act.askGeolocation(origin, cb);
        }

        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            return act.chooseFile(cb, p);
        }

        @Override public boolean onConsoleMessage(ConsoleMessage m) { return true; }   // senyap
    }

    String displayUrl() {
        if (home || url == null) return "";
        return url;
    }

    /**
     * Nama fail muat turun. URLUtil.guessFileName menukar sambungan ikut MIME (fail "x.apk" dengan
     * application/octet-stream menjadi "x.bin"), jadi nama dari Content-Disposition / URL diutamakan
     * dan sambungan asalnya dikekalkan.
     */
    String guessName(String u, String cd, String mime) {
        String n = DlService.nameFromDisposition(cd);
        if (n != null) return n;
        // MIME khusus (cth. application/pdf untuk download.php?id=5): guessFileName memberi sambungan betul
        boolean generic = mime == null || mime.isEmpty() || mime.endsWith("octet-stream") || mime.startsWith("binary/");
        if (generic) {
            String seg = DlService.lastSegment(u);
            if (seg != null && DlService.hasExt(seg)) return seg;
        }
        return URLUtil.guessFileName(u, cd, mime);
    }

    Intent shareIntent() {
        return Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, url).putExtra(Intent.EXTRA_SUBJECT, title), null);
    }
}
