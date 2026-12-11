package my.cusrom.browser;

import android.content.Context;
import android.net.Uri;
import java.util.Locale;

/**
 * Terjemah halaman melalui proksi Google Translate (hos.translate.goog). Tiada pustaka atau kunci
 * API: halaman dimuat semula melalui proksi dan alamatnya dihantar kepada Google.
 */
final class Translate {
    private static final String SUFFIX = ".translate.goog";

    private Translate() { }

    static boolean canTranslate(String url) {
        if (url == null) return false;
        Uri u = Uri.parse(url);
        String s = u.getScheme(), h = u.getHost();
        return ("https".equals(s) || "http".equals(s)) && h != null && h.contains(".") && u.getPort() == -1
                && !h.matches("[0-9.]+") && !isTranslated(url);
    }

    static boolean isTranslated(String url) {
        if (url == null) return false;
        String h = Uri.parse(url).getHost();
        return h != null && h.endsWith(SUFFIX);
    }

    /** Bahasa sasaran = bahasa telefon (kod yang Google terima). */
    static String lang(Context c) {
        Locale l = c.getResources().getConfiguration().getLocales().get(0);
        String g = l.getLanguage();
        if (g.equals("in")) return "id";
        if (g.equals("iw")) return "iw";
        if (g.equals("zh")) {
            String r = l.getCountry();
            return r.equals("TW") || r.equals("HK") || "Hant".equals(l.getScript()) ? "zh-TW" : "zh-CN";
        }
        return g.isEmpty() ? "en" : g;
    }

    /** www.contoh-laman.com -> www-contoh--laman-com.translate.goog */
    static String url(String url, String lang) {
        if (!canTranslate(url)) return null;
        Uri u = Uri.parse(url);
        String host = u.getHost().toLowerCase(Locale.ROOT).replace("-", "--").replace(".", "-") + SUFFIX;
        Uri.Builder b = u.buildUpon().scheme("https").encodedAuthority(host);
        if ("http".equals(u.getScheme())) b.appendQueryParameter("_x_tr_sch", "http");
        b.appendQueryParameter("_x_tr_sl", "auto").appendQueryParameter("_x_tr_tl", lang)
                .appendQueryParameter("_x_tr_hl", lang).appendQueryParameter("_x_tr_pto", "wapp");
        return b.build().toString();
    }

    /** Kembali ke alamat asal dari alamat proksi. */
    static String original(String url) {
        if (!isTranslated(url)) return url;
        Uri u = Uri.parse(url);
        String h = u.getHost();
        h = h.substring(0, h.length() - SUFFIX.length()).replace("--", "\u0000").replace("-", ".").replace("\u0000", "-");
        String scheme = "http".equals(u.getQueryParameter("_x_tr_sch")) ? "http" : "https";
        Uri.Builder b = u.buildUpon().scheme(scheme).encodedAuthority(h).clearQuery();
        for (String n : u.getQueryParameterNames()) {
            if (n.startsWith("_x_tr_")) continue;
            for (String v : u.getQueryParameters(n)) b.appendQueryParameter(n, v);
        }
        return b.build().toString();
    }
}
