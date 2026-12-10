// Salinan minimum antara muka sempadan WebView (Chromium, BSD). Nama pakej, kelas dan tandatangan
// kaedah MESTI sama dengan dalam APK WebView: panggilan dihantar mengikut nama melalui pantulan.
package org.chromium.support_lib_boundary;

import android.webkit.WebView;
import java.lang.reflect.InvocationHandler;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public interface WebViewProviderFactoryBoundaryInterface {
    InvocationHandler createWebView(WebView webview);
    InvocationHandler getWebkitToCompatConverter();
    String[] getSupportedFeatures();
    InvocationHandler getProfileStore();
    /** ASYNC_WEBVIEW_STARTUP_V2: medan konfigurasi 0 = Executor latar, 1 = Boolean tugas thread UI. */
    void startUpWebView(Consumer<BiConsumer<Integer, Object>> config,
            Consumer<Consumer<BiConsumer<Integer, Object>>> onSuccess,
            Consumer<Consumer<BiConsumer<Integer, Object>>> onFailure);
}
