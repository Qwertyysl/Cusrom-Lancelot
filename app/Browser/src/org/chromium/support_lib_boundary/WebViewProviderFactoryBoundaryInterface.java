// Salinan minimum antara muka sempadan WebView (Chromium, BSD). Nama pakej, kelas dan tandatangan
// kaedah MESTI sama dengan dalam APK WebView: panggilan dihantar mengikut nama melalui pantulan.
package org.chromium.support_lib_boundary;

import android.webkit.WebView;
import java.lang.reflect.InvocationHandler;

public interface WebViewProviderFactoryBoundaryInterface {
    InvocationHandler createWebView(WebView webview);
    InvocationHandler getWebkitToCompatConverter();
    String[] getSupportedFeatures();
    InvocationHandler getProfileStore();
}
