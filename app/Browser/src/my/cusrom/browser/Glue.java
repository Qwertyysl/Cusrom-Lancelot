package my.cusrom.browser;

import android.util.Log;
import android.webkit.WebView;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.chromium.support_lib_boundary.ProfileBoundaryInterface;
import org.chromium.support_lib_boundary.ProfileStoreBoundaryInterface;
import org.chromium.support_lib_boundary.ScriptHandlerBoundaryInterface;
import org.chromium.support_lib_boundary.WebSettingsBoundaryInterface;
import org.chromium.support_lib_boundary.WebViewProviderBoundaryInterface;
import org.chromium.support_lib_boundary.WebViewProviderFactoryBoundaryInterface;
import org.chromium.support_lib_boundary.WebkitToCompatConverterBoundaryInterface;

/**
 * Ciri WebView moden tanpa pustaka androidx: bercakap terus dengan lapisan "support library glue"
 * dalam APK WebView (cara sama androidx.webkit). Setiap ciri disemak dengan getSupportedFeatures()
 * dan dibalut try/catch: jika WebView lama tidak menyokong, browser tetap berfungsi seperti biasa.
 */
final class Glue {
    static final String TAG = "CusBrowser";
    private static final String F_DOC_START = "DOCUMENT_START_SCRIPT:1";
    private static final String F_BFCACHE = "BACK_FORWARD_CACHE";
    private static final String F_SPECULATIVE = "SPECULATIVE_LOADING";
    private static final String F_PAYMENT = "PAYMENT_REQUEST";
    private static final String F_PROFILE = "MULTI_PROFILE";
    private static final String F_WARMUP = "WARM_UP_RENDERER_PROCESS";
    private static final String F_PRECONNECT = "PRECONNECT";
    private static final String F_MUTE = "MUTE_AUDIO";
    private static final String F_ASYNC_START = "ASYNC_WEBVIEW_STARTUP_V2";

    private static boolean tried;
    /** Enjin Chromium sudah bermula (panggil profil sebelum ini akan memaksa permulaan segerak). */
    private static volatile boolean started;
    private static WebViewProviderFactoryBoundaryInterface factory;
    private static WebkitToCompatConverterBoundaryInterface converter;
    private static ProfileBoundaryInterface profile;
    private static final Set<String> features = new HashSet<>();

    private Glue() { }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Class<T> iface, InvocationHandler h) {
        if (h == null) return null;
        return (T) Proxy.newProxyInstance(Glue.class.getClassLoader(), new Class<?>[]{iface}, h);
    }

    /** Muat glue sekali. Panggil di thread UI selepas WebView pertama atau prapanas. */
    static synchronized void init() {
        if (tried) return;
        tried = true;
        try {
            ClassLoader cl = WebView.getWebViewClassLoader();
            Class<?> c = Class.forName("org.chromium.support_lib_glue.SupportLibReflectionUtil", false, cl);
            Method m = c.getDeclaredMethod("createWebViewProviderFactory");
            factory = cast(WebViewProviderFactoryBoundaryInterface.class, (InvocationHandler) m.invoke(null));
            features.addAll(Arrays.asList(factory.getSupportedFeatures()));
            converter = cast(WebkitToCompatConverterBoundaryInterface.class, factory.getWebkitToCompatConverter());
            Log.i(TAG, "glue: dokumen-awal=" + has(F_DOC_START) + " bfcache=" + has(F_BFCACHE)
                    + " spekulatif=" + has(F_SPECULATIVE) + " panas=" + has(F_WARMUP)
                    + " preconnect=" + has(F_PRECONNECT) + " async=" + has(F_ASYNC_START));
        } catch (Throwable t) {
            factory = null;
            Log.w(TAG, "glue tiada: " + t);
        }
    }

    static boolean has(String f) { return features.contains(f); }

    /**
     * Mulakan Chromium. Dengan ASYNC_WEBVIEW_STARTUP_V2 kebanyakan kerja dibuat di thread latar dan
     * tugas thread UI dipecah kecil, jadi laman utama tidak tersekat. {@code done} dipanggil di
     * thread UI selepas siap (atau serta-merta jika tidak disokong: permulaan biasa berlaku semasa
     * WebView pertama dicipta).
     */
    static void startUp(java.util.concurrent.Executor bg, Runnable done) {
        init();
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        if (factory == null || !has(F_ASYNC_START)) { started = true; main.post(done); return; }
        final long t0 = android.os.SystemClock.uptimeMillis();
        final boolean[] fired = new boolean[1];
        Runnable once = () -> {
            if (fired[0]) return;
            fired[0] = true;
            started = true;
            try { done.run(); } catch (Throwable t) { Log.w(TAG, "selepas permulaan: " + t); }
        };
        try {
            factory.startUpWebView(
                    set -> { set.accept(0, bg); set.accept(1, Boolean.TRUE); },
                    res -> main.post(() -> {
                        long[] ui = new long[2];
                        try {
                            res.accept((k, v) -> {
                                if (Integer.valueOf(0).equals(k) && v instanceof Long) ui[0] = (Long) v;
                                if (Integer.valueOf(1).equals(k) && v instanceof Long) ui[1] = (Long) v;
                            });
                        } catch (Throwable t) {
                            Log.w(TAG, "keputusan async: " + t);
                        }
                        Log.i(TAG, "enjin sedia " + (android.os.SystemClock.uptimeMillis() - t0)
                                + " ms (thread UI " + ui[0] + " ms, tugas terpanjang " + ui[1] + " ms)");
                        once.run();
                    }),
                    err -> main.post(() -> {
                        Object[] msg = new Object[1];
                        try {
                            err.accept((k, v) -> { if (Integer.valueOf(1).equals(k)) msg[0] = v; });
                        } catch (Throwable t) {
                            msg[0] = t;
                        }
                        Log.w(TAG, "permulaan async gagal: " + msg[0]);
                        once.run();
                    }));
        } catch (Throwable t) {
            Log.w(TAG, "permulaan async: " + t);
            main.post(once);
        }
    }

    /** Profil "Default" (untuk panas/preconnect). Hanya selepas enjin bermula. */
    private static ProfileBoundaryInterface profile() {
        if (!started) return null;
        if (profile == null && factory != null && has(F_PROFILE)) {
            try {
                ProfileStoreBoundaryInterface store =
                        cast(ProfileStoreBoundaryInterface.class, factory.getProfileStore());
                profile = cast(ProfileBoundaryInterface.class, store.getOrCreateProfile("Default"));
            } catch (Throwable t) {
                Log.w(TAG, "glue profil: " + t);
            }
        }
        return profile;
    }

    // ------------------------------------------------------------------ penyamaran
    /** Profil berasingan untuk tab penyamaran: kuki, storan laman dan cache tidak dikongsi. */
    static final String INCOGNITO = "CusIncognito";

    static boolean incognitoSupported() { init(); return factory != null && has(F_PROFILE); }

    private static ProfileStoreBoundaryInterface store() {
        return cast(ProfileStoreBoundaryInterface.class, factory.getProfileStore());
    }

    /** Mesti dipanggil serta-merta selepas new WebView(), sebelum kaedah lain. */
    static boolean useIncognito(WebView w) {
        if (!incognitoSupported()) return false;
        try {
            started = true;   // WebView baharu sudah memulakan enjin
            cast(WebViewProviderBoundaryInterface.class, factory.createWebView(w)).setProfile(INCOGNITO);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "profil penyamaran: " + t);
            return false;
        }
    }

    /** Kuki/storan/service worker profil penyamaran (null jika belum wujud). */
    static ProfileBoundaryInterface incognito() {
        if (!incognitoSupported() || !started) return null;
        try {
            return cast(ProfileBoundaryInterface.class, store().getProfile(INCOGNITO));
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Padam semua jejak penyamaran: kosongkan kuki + storan dahulu (berjaya walaupun profil masih
     * dirujuk), kemudian buang profil dari cakera. deleteProfile gagal jika ada WebView masih
     * menggunakannya; ia dicuba lagi semasa app dibuka semula.
     */
    static void wipeIncognito() {
        ProfileBoundaryInterface p = incognito();
        if (p == null) return;
        try {
            p.getCookieManager().removeAllCookies(null);
            p.getWebStorage().deleteAllData();
        } catch (Throwable t) {
            Log.w(TAG, "kosongkan penyamaran: " + t);
        }
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(Glue::deleteIncognito, 1500);
    }

    static void deleteIncognito() {
        if (!incognitoSupported() || !started) return;
        try {
            ProfileStoreBoundaryInterface s = store();
            if (s.getProfile(INCOGNITO) != null) Log.i(TAG, "profil penyamaran dibuang: " + s.deleteProfile(INCOGNITO));
        } catch (Throwable t) {
            Log.i(TAG, "profil penyamaran masih digunakan: " + t.getClass().getSimpleName());
        }
    }

    static boolean docStartSupported() { init(); return factory != null && has(F_DOC_START); }

    /** Tetapan laju untuk WebView baharu: cache undur-maju, pramuat spekulatif, PaymentRequest mati. */
    static void tune(WebView w) {
        init();
        started = true;   // WebView pertama sudah memulakan enjin
        if (converter == null) return;
        try {
            WebSettingsBoundaryInterface s = cast(WebSettingsBoundaryInterface.class,
                    converter.convertSettings(w.getSettings()));
            if (has(F_BFCACHE)) s.setBackForwardCacheEnabled(true);
            if (has(F_SPECULATIVE)) s.setSpeculativeLoadingStatus(1);
            if (has(F_PAYMENT)) s.setPaymentRequestEnabled(false);
        } catch (Throwable t) {
            Log.w(TAG, "glue tetapan: " + t);
        }
    }

    /** Skrip yang berjalan sebelum skrip laman (semua asal). Pulangkan pemegang untuk dibuang. */
    static Object addStartScript(WebView w, String js) {
        if (!docStartSupported()) return null;
        try {
            WebViewProviderBoundaryInterface p =
                    cast(WebViewProviderBoundaryInterface.class, factory.createWebView(w));
            return cast(ScriptHandlerBoundaryInterface.class,
                    p.addDocumentStartJavaScript(js, new String[]{"*"}));
        } catch (Throwable t) {
            Log.w(TAG, "glue skrip: " + t);
            return null;
        }
    }

    static void removeStartScript(Object handle) {
        if (handle instanceof ScriptHandlerBoundaryInterface) {
            try { ((ScriptHandlerBoundaryInterface) handle).remove(); } catch (Throwable ignored) { }
        }
    }

    static void mute(WebView w, boolean m) {
        init();
        if (factory == null || !has(F_MUTE)) return;
        try {
            cast(WebViewProviderBoundaryInterface.class, factory.createWebView(w)).setAudioMuted(m);
        } catch (Throwable ignored) { }
    }

    /** Mulakan proses renderer lebih awal supaya laman pertama tidak menunggu. */
    static void warmUp() {
        init();
        if (!has(F_WARMUP) || profile() == null) return;
        try { profile.warmUpRendererProcess(); } catch (Throwable t) { Log.w(TAG, "glue panas: " + t); }
    }

    /** Buka DNS + TCP + TLS ke asal ini lebih awal (cth. semasa menaip). */
    static void preconnect(String url) {
        if (url == null || !has(F_PRECONNECT) || profile() == null) return;
        try { profile.preconnect(url); } catch (Throwable ignored) { }
    }
}
