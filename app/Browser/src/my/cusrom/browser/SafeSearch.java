package my.cusrom.browser;

import android.net.Uri;
import android.webkit.CookieManager;

/** Carian selamat bila "Sekat kandungan dewasa" hidup: Google, Bing, DuckDuckGo, Brave, YouTube. */
final class SafeSearch {
    private SafeSearch() { }

    /** Tambah parameter carian selamat jika URL ialah halaman carian enjin yang dikenali. */
    static String apply(String url) {
        Uri u;
        try { u = Uri.parse(url); } catch (Exception e) { return url; }
        String h = u.getHost();
        if (h == null) return url;
        String k = null, v = null;
        if ((h.startsWith("www.google.") || h.startsWith("google.")) && u.getPath() != null
                && u.getPath().startsWith("/search")) { k = "safe"; v = "active"; }
        else if (h.endsWith("bing.com") && "/search".equals(u.getPath())) { k = "adlt"; v = "strict"; }
        else if (h.endsWith("duckduckgo.com")) { k = "kp"; v = "1"; }
        else if (h.equals("search.brave.com")) { k = "safesearch"; v = "strict"; }
        if (k == null || v.equals(u.getQueryParameter(k))) return url;
        Uri.Builder b = u.buildUpon().clearQuery();
        for (String n : u.getQueryParameterNames()) {
            if (n.equals(k)) continue;
            for (String x : u.getQueryParameters(n)) b.appendQueryParameter(n, x);
        }
        b.appendQueryParameter(k, v);
        return b.build().toString();
    }

    /** Mod terhad YouTube melalui kuki PREF (f2=8000000). */
    static void youtube(boolean on) { set(on, CookieManager.getInstance()); }

    /** Sama untuk profil penyamaran (kuki berasingan). */
    static void youtube(boolean on, org.chromium.support_lib_boundary.ProfileBoundaryInterface pr) {
        if (pr == null) return;
        try { set(on, pr.getCookieManager()); } catch (Throwable ignored) { }
    }

    private static void set(boolean on, CookieManager cm) {
        String[] hosts = {"https://www.youtube.com", "https://m.youtube.com"};
        for (String h : hosts) {
            cm.setCookie(h, on ? "PREF=f2=8000000; domain=.youtube.com; path=/; Secure"
                    : "PREF=; domain=.youtube.com; path=/; Max-Age=0; Secure");
        }
    }
}
