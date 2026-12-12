package my.cusrom.browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Tetapan, dail laju dan statistik (SharedPreferences, setempat sahaja). */
final class Store {
    static final String SHIELD = "shield", YT = "yt_ads", ADULT = "adult", COOKIES3P = "block_3p_cookies",
            ENGINE = "engine", IMG = "img_q", VID = "vid_q", SAVER_MOBILE = "saver_mobile_only",
            BOOST = "boost", BOOST_CONN = "boost_conn", BOOST_CELL = "boost_cell", GPC = "gpc",
            JS = "javascript", COSMETIC = "cosmetic", DL_DIR = "dl_dir",
            HOMEPAGE = "homepage", ON_START = "on_start", BG_PLAY = "bg_play",
            VID_FS = "vid_fs", VID_BOOST = "vid_boost";

    /** Bila apl dibuka semula: 0 sambung sesi lalu, 1 mula baharu, 2 tanya. */
    static final int START_CONTINUE = 0, START_NEW = 1, START_ASK = 2;

    /** Kualiti: 0 tiada, 1 rendah, 2 sederhana, 3 tinggi. */
    static final int Q_NONE = 0, Q_LOW = 1, Q_MID = 2, Q_HIGH = 3;

    static final String[][] ENGINES = {
        {"DuckDuckGo", "https://duckduckgo.com/?q=%s"},
        {"Google", "https://www.google.com/search?q=%s"},
        {"Brave Search", "https://search.brave.com/search?q=%s"},
        {"Bing", "https://www.bing.com/search?q=%s"},
        {"Startpage", "https://www.startpage.com/do/search?q=%s"},
    };

    final SharedPreferences p;
    private final Context c;

    Store(Context c) {
        this.c = c.getApplicationContext();
        p = this.c.getSharedPreferences("browser", Context.MODE_PRIVATE);
    }

    /** Alamat laman utama tab baharu, atau null untuk laman utama CusRom. */
    String homepage() {
        String u = p.getString(HOMEPAGE, "");
        return u == null || u.isEmpty() ? null : u;
    }

    /** Normalkan input pengguna jadi URL http(s); null jika tidak sah. */
    static String toHomeUrl(String in) {
        String u = in == null ? "" : in.trim();
        if (u.isEmpty() || u.contains(" ")) return null;
        if (!u.contains("://")) u = "https://" + u;
        android.net.Uri x = android.net.Uri.parse(u);
        String sc = x.getScheme(), h = x.getHost();
        if (sc == null || !(sc.equalsIgnoreCase("http") || sc.equalsIgnoreCase("https"))) return null;
        if (h == null || h.isEmpty()) return null;
        return u;
    }

    boolean on(String k) {
        boolean def = !(ADULT.equals(k) || BOOST_CELL.equals(k));
        return p.getBoolean(k, def);
    }

    void set(String k, boolean v) { p.edit().putBoolean(k, v).apply(); }
    int num(String k, int def) { return p.getInt(k, def); }
    void set(String k, int v) { p.edit().putInt(k, v).apply(); }
    String str(String k, String def) { return p.getString(k, def); }
    void set(String k, String v) { p.edit().putString(k, v).apply(); }

    /** Folder simpanan muat turun (laluan relatif MediaStore), cth. "Download" atau "Download/CusRom Browser". */
    String dlDir() {
        String d = cleanDir(str(DL_DIR, ""));
        return d.isEmpty() ? "Download" : "Download/" + d;
    }

    /** Bersihkan nama subfolder: tiada "..", aksara terlarang atau garis miring berganda. */
    static String cleanDir(String d) {
        if (d == null) return "";
        StringBuilder out = new StringBuilder();
        for (String part : d.replace('\\', '/').split("/")) {
            part = part.replaceAll("[:*?\"<>|\\x00-\\x1f]", "_").trim();
            while (part.startsWith(".")) part = part.substring(1);
            if (part.isEmpty()) continue;
            if (out.length() == 0 && part.equalsIgnoreCase("download")) continue;   // "Download/x" -> "x"
            if (out.length() > 0) out.append('/');
            out.append(part.length() > 60 ? part.substring(0, 60) : part);
        }
        return out.toString();
    }

    String searchUrl(String q) {
        int e = Math.max(0, Math.min(ENGINES.length - 1, num(ENGINE, 0)));
        String u = ENGINES[e][1].replace("%s", android.net.Uri.encode(q));
        if (on(ADULT)) u = SafeSearch.apply(u);
        return u;
    }

    /** Kualiti imej/video yang berkuat kuasa sekarang (Tinggi pada Wi-Fi jika "data mudah alih sahaja"). */
    int quality(String k) {
        int q = num(k, k.equals(IMG) ? Q_HIGH : Q_HIGH);
        if (q != Q_HIGH && on(SAVER_MOBILE)) {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            if (cm != null && !cm.isActiveNetworkMetered()) return Q_HIGH;
        }
        return q;
    }

    // ------------------------------------------------------------------ dail laju
    static final class Dial {
        String name, url;
        Dial(String n, String u) { name = n; url = u; }
    }

    List<Dial> dials() {
        List<Dial> out = new ArrayList<>();
        String s = p.getString("dials", null);
        if (s == null) {
            out.add(new Dial("YouTube", "https://m.youtube.com"));
            out.add(new Dial("Google", "https://www.google.com"));
            out.add(new Dial("Shopee", "https://shopee.com.my"));
            out.add(new Dial("Wikipedia", "https://ms.wikipedia.org"));
            out.add(new Dial("Reddit", "https://www.reddit.com"));
            return out;
        }
        try {
            JSONArray a = new JSONArray(s);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Dial(o.getString("n"), o.getString("u")));
            }
        } catch (Exception ignored) { }
        return out;
    }

    void saveDials(List<Dial> d) {
        JSONArray a = new JSONArray();
        try {
            for (Dial x : d) a.put(new JSONObject().put("n", x.name).put("u", x.url));
        } catch (Exception ignored) { }
        p.edit().putString("dials", a.toString()).apply();
    }

    // ------------------------------------------------------------------ statistik
    private static String week() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.YEAR) + "w" + c.get(Calendar.WEEK_OF_YEAR);
    }

    private static String month() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.YEAR) + "m" + c.get(Calendar.MONTH);
    }

    /** Tambah kiraan sekatan + anggaran data dijimat (bait). Dipanggil berkelompok dari UI. */
    void addStats(int blocked, long savedBytes) {
        if (blocked == 0 && savedBytes == 0) return;
        String w = "blk_" + week(), m = "sav_" + month();
        p.edit().putInt(w, p.getInt(w, 0) + blocked).putLong(m, p.getLong(m, 0) + savedBytes).apply();
    }

    int blockedWeek() { return p.getInt("blk_" + week(), 0); }
    long savedMonth() { return p.getLong("sav_" + month(), 0); }
}
