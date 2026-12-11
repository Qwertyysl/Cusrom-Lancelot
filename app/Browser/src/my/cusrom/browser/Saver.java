package my.cusrom.browser;

import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Penjimat data tanpa pelayan proksi (privasi kekal): untuk CDN imej yang dikenali, minta versi
 * lebih kecil terus dari CDN itu; video disekat bila "Tiada". Laman lain dibantu skrip (srcset
 * terkecil + lazy load) dalam Scripts.
 */
final class Saver {
    private static final Pattern YT = Pattern.compile(
            "^(https://i\\d?\\.ytimg\\.com/vi(?:_webp)?/[^/]+/)(maxresdefault|hq720|sddefault|hqdefault)(\\.(?:jpg|webp).*)$");
    private static final Pattern GUC = Pattern.compile(
            "^(https://[^/]*(?:googleusercontent\\.com|ggpht\\.com)/.+)=([swh]\\d+[^/?#]*)$");
    private static final Pattern WP = Pattern.compile("^https://i\\d\\.wp\\.com/.+");
    private static final Pattern CLD = Pattern.compile("^(https://res\\.cloudinary\\.com/[^/]+/image/upload/)(?!w_)(.+)$");
    private static final Pattern SHOPEE = Pattern.compile(
            "^(https://down-[a-z0-9-]+\\.img\\.susercontent\\.com/file/[A-Za-z0-9-]+)$");

    private Saver() { }

    /** URL imej lebih kecil untuk kualiti q (1 rendah, 2 sederhana), atau null jika tiada. */
    static String smaller(String url, int q) {
        Matcher m = YT.matcher(url);
        if (m.matches()) {
            String want = q == Store.Q_LOW ? "mqdefault" : "hqdefault";
            return m.group(2).equals(want) ? null : m.group(1) + want + m.group(3);
        }
        m = GUC.matcher(url);
        if (m.matches()) return m.group(1) + (q == Store.Q_LOW ? "=s320" : "=s720");
        if (WP.matcher(url).matches() && !url.contains("w=")) {
            return url + (url.contains("?") ? "&" : "?") + (q == Store.Q_LOW ? "w=360&quality=50" : "w=720&quality=70");
        }
        m = CLD.matcher(url);
        if (m.matches()) return m.group(1) + (q == Store.Q_LOW ? "w_360,q_auto:low/" : "w_720,q_auto/") + m.group(2);
        m = SHOPEE.matcher(url);
        if (m.matches() && q == Store.Q_LOW) return m.group(1) + "_tn";
        return null;
    }

    static boolean isVideo(String url, WebResourceRequest req) {
        String u = url.toLowerCase();
        if (u.contains("googlevideo.com/videoplayback")) return true;
        int q = u.indexOf('?');
        String path = q > 0 ? u.substring(0, q) : u;
        if (path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".m3u8") || path.endsWith(".mpd")
                || path.endsWith(".ts") || path.endsWith(".m4s") || path.endsWith(".mov")) return true;
        Map<String, String> h = req.getRequestHeaders();
        String acc = h == null ? null : h.get("Accept");
        return acc != null && acc.startsWith("video/");
    }

    /** Muat imej kecil sendiri dan pulangkan sebagai respons. null = biar WebView muat asal. */
    static WebResourceResponse fetch(String url, WebResourceRequest req, long[] savedOut) {
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(15000);
            Map<String, String> rh = req.getRequestHeaders();
            if (rh != null) {
                for (String k : new String[]{"User-Agent", "Accept", "Referer"}) {
                    String v = rh.get(k);
                    if (v != null) h.setRequestProperty(k, v);
                }
            }
            if (h.getResponseCode() != 200) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] b = new byte[16384];
                int r;
                while ((r = in.read(b)) > 0) {
                    bo.write(b, 0, r);
                    if (bo.size() > 8 * 1024 * 1024) return null;
                }
            }
            String ct = h.getContentType();
            String mime = ct == null ? "image/jpeg" : ct.split(";")[0].trim();
            savedOut[0] = bo.size();          // anggaran: saiz asal sekurang-kurangnya 2x
            Map<String, String> headers = new HashMap<>();
            headers.put("Access-Control-Allow-Origin", "*");
            headers.put("Cache-Control", "max-age=86400");
            return new WebResourceResponse(mime, null, 200, "OK", headers, new ByteArrayInputStream(bo.toByteArray()));
        } catch (Exception e) {
            return null;
        } finally {
            if (h != null) h.disconnect();
        }
    }

    /**
     * Permintaan disekat penapis: mesti GAGAL seperti ralat rangkaian, bukan "200 OK kosong".
     * Dengan respons kosong yang berjaya, fetch() selesai, <script> mencetuskan onload dan laman
     * (serta ujian penyekat iklan) menganggap iklan berjaya dimuat. Aliran yang membaling IOException
     * semasa dibaca membuat WebView menamatkan permintaan dengan net::ERR_FAILED: <script>/<img>/<iframe>
     * mencetuskan onerror, dan fetch/XHR ditolak jika ralat berlaku sebelum kepala dihantar (lihat
     * available()). Diuji dalam smoke-browser.sh pada emulator.
     */
    static WebResourceResponse blocked() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        return new WebResourceResponse("text/plain", "utf-8", 403, "Blocked", headers, FAIL);
    }

    private static final InputStream FAIL = new InputStream() {
        @Override public int read() throws java.io.IOException { throw new java.io.IOException("blocked"); }
        @Override public int read(byte[] b, int o, int n) throws java.io.IOException { throw new java.io.IOException("blocked"); }
        // WebView memanggil available() untuk saiz SEBELUM menghantar status/kepala ke laman; ralat di
        // sini menamatkan permintaan dengan net::ERR_FAILED tanpa respons, jadi fetch() ditolak.
        @Override public int available() throws java.io.IOException { throw new java.io.IOException("blocked"); }
    };

    static WebResourceResponse empty() {
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
    }
}
