// Salinan minimum antara muka sempadan WebView (Chromium, BSD). Nama pakej, kelas dan tandatangan
// kaedah MESTI sama dengan dalam APK WebView: panggilan dihantar mengikut nama melalui pantulan.
package org.chromium.support_lib_boundary;

public interface WebSettingsBoundaryInterface {
    void setBackForwardCacheEnabled(boolean backForwardCacheEnabled);
    void setSpeculativeLoadingStatus(int speculativeLoadingStatus);
    void setPaymentRequestEnabled(boolean enabled);
}
