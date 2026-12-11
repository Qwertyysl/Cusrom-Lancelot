// Salinan minimum antara muka sempadan WebView (Chromium, BSD). Nama pakej, kelas dan tandatangan
// kaedah MESTI sama dengan dalam APK WebView: panggilan dihantar mengikut nama melalui pantulan.
package org.chromium.support_lib_boundary;

import java.lang.reflect.InvocationHandler;

public interface ProfileStoreBoundaryInterface {
    InvocationHandler getOrCreateProfile(String name);
    InvocationHandler getProfile(String name);
    boolean deleteProfile(String name);
}
