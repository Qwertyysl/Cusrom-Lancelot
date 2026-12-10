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

    private static boolean tried;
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
            if (has(F_PROFILE)) {
                ProfileStoreBoundaryInterface store =
                        cast(ProfileStoreBoundaryInterface.class, factory.getProfileStore());
                profile = cast(ProfileBoundaryInterface.class, store.getOrCreateProfile("Default"));
            }
            Log.i(TAG, "glue: dokumen-awal=" + has(F_DOC_START) + " bfcache=" + has(F_BFCACHE)
                    + " spekulatif=" + has(F_SPECULATIVE) + " panas=" + has(F_WARMUP)
                    + " preconnect=" + has(F_PRECONNECT) + " profil=" + (profile != null));
        } catch (Throwable t) {
            factory = null;
            Log.w(TAG, "glue tiada: " + t);
        }
    }

    static boolean has(String f) { return features.contains(f); }

    static boolean docStartSupported() { init(); return factory != null && has(F_DOC_START); }

    /** Tetapan laju untuk WebView baharu: cache undur-maju, pramuat spekulatif, PaymentRequest mati. */
    static void tune(WebView w) {
        init();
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
        if (profile == null || !has(F_WARMUP)) return;
        try { profile.warmUpRendererProcess(); } catch (Throwable t) { Log.w(TAG, "glue panas: " + t); }
    }

    /** Buka DNS + TCP + TLS ke asal ini lebih awal (cth. semasa menaip). */
    static void preconnect(String url) {
        if (profile == null || !has(F_PRECONNECT) || url == null) return;
        try { profile.preconnect(url); } catch (Throwable ignored) { }
    }
}
