// Salinan minimum antara muka sempadan WebView (Chromium, BSD). Nama pakej, kelas dan tandatangan
// kaedah MESTI sama dengan dalam APK WebView: panggilan dihantar mengikut nama melalui pantulan.
package org.chromium.support_lib_boundary;

import android.webkit.CookieManager;
import android.webkit.ServiceWorkerController;
import android.webkit.WebStorage;

public interface ProfileBoundaryInterface {
    CookieManager getCookieManager();
    WebStorage getWebStorage();
    ServiceWorkerController getServiceWorkerController();
    void warmUpRendererProcess();
    void preconnect(String url);
}
