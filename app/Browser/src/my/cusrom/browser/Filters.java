package my.cusrom.browser;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Enjin penapis gaya Adblock Plus (subset): peraturan hos (||hos^), corak URL dengan * ^ | ||,
 * pilihan $third-party / $domain=, pengecualian @@, dan sembunyi elemen (##). Fail hosts
 * ("0.0.0.0 hos") juga diterima. Tiada kebergantungan Android: diuji di JVM.
 *
 * Laju: hos disimpan sebagai cincang 64-bit tersusun (carian binari, ~8 bait setiap hos); corak
 * diindeks mengikut token, jadi setiap permintaan hanya menyemak beberapa peraturan sahaja.
 */
final class Filters {
    static final int ANY = 0, THIRD = 1, FIRST = 2;

    static final class Rule {
        String[] segs;          // dipecah pada '*'
        boolean hostAnchor, startAnchor, endAnchor, exception;
        int party = ANY;
        String[] incDomains, excDomains;
    }

    long[] hosts = new long[0];          // sekat untuk semua permintaan
    long[] hosts3p = new long[0];        // sekat bila pihak ketiga sahaja
    long[] allowHosts = new long[0];     // @@||hos^ tanpa pilihan
    final Map<String, List<Rule>> index = new HashMap<>();
    final List<Rule> untokened = new ArrayList<>();
    final Map<String, List<Rule>> exIndex = new HashMap<>();
    final List<Rule> exUntokened = new ArrayList<>();
    final Set<String> genericHide = new LinkedHashSet<>();
    final Map<String, List<String>> specificHide = new HashMap<>();
    int ruleCount;

    // ------------------------------------------------------------------ bina
    static final class Builder {
        final Filters f = new Filters();
        final LongList hosts = new LongList(), hosts3p = new LongList(), allow = new LongList();
        final Set<String> genericEx = new HashSet<>();
        /** Selektor yang sama untuk banyak laman disimpan sekali sahaja (jimat memori). */
        private final Map<String, String> pool = new HashMap<>();

        void addAll(BufferedReader r) throws IOException {
            String line;
            while ((line = r.readLine()) != null) add(line);
        }

        void add(String raw) {
            String line = raw.trim();
            if (line.isEmpty() || line.charAt(0) == '!' || line.charAt(0) == '['
                    || (line.charAt(0) == '#' && !line.startsWith("##") && !line.startsWith("#@#"))) {
                return;
            }
            // fail hosts
            if (line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ")) {
                String h = line.substring(line.indexOf(' ') + 1).trim();
                int sp = h.indexOf(' ');
                if (sp > 0) h = h.substring(0, sp);
                int hc = h.indexOf('#');
                if (hc >= 0) h = h.substring(0, hc).trim();
                if (h.indexOf('.') > 0 && !h.equals("0.0.0.0") && !h.equals("localhost")) {
                    hosts.add(hash(h.toLowerCase()));
                    f.ruleCount++;
                }
                return;
            }
            int ci = line.indexOf("##");
            int ex = line.indexOf("#@#");
            if (ex >= 0 && (ci < 0 || ex < ci)) {
                if (ex == 0) genericEx.add(line.substring(3));
                return;
            }
            if (ci >= 0) { cosmetic(line, ci); return; }
            if (line.contains("#?#") || line.contains("#$#") || line.contains("#%#") || line.contains("$$")) return;
            network(line);
        }

        private void cosmetic(String line, int ci) {
            String sel = line.substring(ci + 2);
            if (sel.isEmpty() || sel.startsWith("+js") || sel.startsWith("^") || sel.contains(":-abp-")
                    || sel.contains(":has-text") || sel.contains(":upward") || sel.contains(":xpath")
                    || sel.contains(":matches-") || sel.contains(":remove") || sel.contains(":style(")
                    || sel.contains("{")) {
                return;
            }
            String doms = line.substring(0, ci);
            if (doms.isEmpty()) { f.genericHide.add(sel); return; }
            String shared = pool.putIfAbsent(sel, sel);
            if (shared != null) sel = shared;
            for (String d : doms.split(",")) {
                d = d.trim().toLowerCase();
                if (d.isEmpty() || d.startsWith("~")) continue;
                f.specificHide.computeIfAbsent(d, k -> new ArrayList<>(2)).add(sel);
            }
        }

        private void network(String line) {
            Rule r = new Rule();
            if (line.startsWith("@@")) { r.exception = true; line = line.substring(2); }
            if (line.startsWith("/") && line.endsWith("/") && line.length() > 2) return; // regex
            String opts = null;
            int d = line.lastIndexOf('$');
            if (d > 0 && line.indexOf('/', d) < 0) { opts = line.substring(d + 1); line = line.substring(0, d); }
            if (opts != null && !options(r, opts)) return;
            if (line.startsWith("||")) { r.hostAnchor = true; line = line.substring(2); }
            else if (line.startsWith("|")) { r.startAnchor = true; line = line.substring(1); }
            if (line.endsWith("|")) { r.endAnchor = true; line = line.substring(0, line.length() - 1); }
            line = line.toLowerCase();
            while (line.startsWith("*") && !r.hostAnchor) line = line.substring(1);
            if (line.isEmpty() || line.equals("*")) return;
            // ||hos^ tulen -> set hos (paling laju)
            if (r.hostAnchor && r.incDomains == null && r.excDomains == null && !r.endAnchor) {
                String h = line.endsWith("^") ? line.substring(0, line.length() - 1) : line;
                if (isHost(h)) {
                    if (r.exception) allow.add(hash(h));
                    else if (r.party == THIRD) hosts3p.add(hash(h));
                    else if (r.party == ANY) hosts.add(hash(h));
                    else addPattern(r, line);
                    f.ruleCount++;
                    return;
                }
            }
            addPattern(r, line);
        }

        private void addPattern(Rule r, String pat) {
            r.segs = pat.split("\\*", -1);
            String tok = token(r, pat);
            Map<String, List<Rule>> idx = r.exception ? f.exIndex : f.index;
            List<Rule> un = r.exception ? f.exUntokened : f.untokened;
            if (tok == null) un.add(r);
            else idx.computeIfAbsent(tok, k -> new ArrayList<>(2)).add(r);
            f.ruleCount++;
        }

        /** false = peraturan tidak disokong (langkau supaya tidak tersekat berlebihan). */
        private boolean options(Rule r, String opts) {
            for (String o : opts.split(",")) {
                o = o.trim().toLowerCase();
                if (o.isEmpty()) continue;
                if (o.equals("third-party") || o.equals("3p")) r.party = THIRD;
                else if (o.equals("~third-party") || o.equals("1p") || o.equals("first-party")) r.party = FIRST;
                else if (o.startsWith("domain=")) {
                    List<String> inc = new ArrayList<>(), exc = new ArrayList<>();
                    for (String x : o.substring(7).split("\\|")) {
                        if (x.startsWith("~")) exc.add(x.substring(1)); else if (!x.isEmpty()) inc.add(x);
                    }
                    if (!inc.isEmpty()) r.incDomains = inc.toArray(new String[0]);
                    if (!exc.isEmpty()) r.excDomains = exc.toArray(new String[0]);
                } else if (o.startsWith("~")) {
                    return false;               // jenis dinafikan: tidak dapat dikesan dengan tepat
                } else if (o.equals("script") || o.equals("image") || o.equals("stylesheet")
                        || o.equals("xmlhttprequest") || o.equals("subdocument") || o.equals("media")
                        || o.equals("font") || o.equals("object") || o.equals("other") || o.equals("ping")
                        || o.equals("websocket") || o.equals("match-case") || o.equals("important")
                        || o.equals("all") || o.equals("xhr") || o.equals("frame") || o.equals("css")) {
                    // jenis sumber: dianggap mana-mana
                } else {
                    return false;               // popup, document, csp, redirect, removeparam, dll.
                }
            }
            return true;
        }

        Filters build() {
            f.hosts = hosts.sorted();
            f.hosts3p = hosts3p.sorted();
            f.allowHosts = allow.sorted();
            f.genericHide.removeAll(genericEx);
            return f;
        }
    }

    static boolean isHost(String h) {
        if (h.isEmpty() || h.indexOf('.') < 0) return false;
        for (int i = 0; i < h.length(); i++) {
            char c = h.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '.' || c == '-' || c == '_')) return false;
        }
        return true;
    }

    private static boolean alnum(char c) {
        return c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '%';
    }

    /** Token selamat: jujukan alfanumerik yang dibatasi pemisah dalam corak (bukan *). */
    static String token(Rule r, String pat) {
        String best = null;
        int n = pat.length();
        int i = 0;
        while (i < n) {
            if (!alnum(pat.charAt(i))) { i++; continue; }
            int s = i;
            while (i < n && alnum(pat.charAt(i))) i++;
            boolean leftOk = s > 0 ? pat.charAt(s - 1) != '*' : (r.hostAnchor || r.startAnchor);
            boolean rightOk = i < n ? pat.charAt(i) != '*' : r.endAnchor;
            if (leftOk && rightOk && i - s >= 2) {
                String t = pat.substring(s, i);
                if (best == null || t.length() > best.length()) best = t;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ padan
    /** Keputusan untuk satu permintaan: true = sekat. */
    boolean blocks(String url, String host, String pageHost) {
        if (host == null) return false;
        if (inSet(allowHosts, host)) return false;
        boolean third = pageHost != null && !site(host).equals(site(pageHost));
        boolean hit = inSet(hosts, host) || (third && inSet(hosts3p, host));
        String u = null;
        List<String> toks = null;
        if (!hit) {
            u = url.toLowerCase();
            toks = tokens(u);
            hit = anyMatch(index, untokened, toks, u, host, pageHost, third);
        }
        if (!hit) return false;
        if (exIndex.isEmpty() && exUntokened.isEmpty()) return true;
        if (u == null) { u = url.toLowerCase(); toks = tokens(u); }
        return !anyMatch(exIndex, exUntokened, toks, u, host, pageHost, third);
    }

    /** Hos (atau mana-mana domain induknya) ada dalam senarai. */
    boolean hostListed(String host) {
        return host != null && inSet(hosts, host);
    }

    private boolean anyMatch(Map<String, List<Rule>> idx, List<Rule> un, List<String> toks,
                             String u, String host, String pageHost, boolean third) {
        for (String t : toks) {
            List<Rule> rs = idx.get(t);
            if (rs == null) continue;
            for (Rule r : rs) if (match(r, u, host, pageHost, third)) return true;
        }
        for (Rule r : un) if (match(r, u, host, pageHost, third)) return true;
        return false;
    }

    static List<String> tokens(String u) {
        List<String> out = new ArrayList<>();
        int n = u.length(), i = 0;
        while (i < n) {
            if (!alnum(u.charAt(i))) { i++; continue; }
            int s = i;
            while (i < n && alnum(u.charAt(i))) i++;
            if (i - s >= 2) out.add(u.substring(s, i));
        }
        return out;
    }

    static boolean match(Rule r, String u, String host, String pageHost, boolean third) {
        if (r.party == THIRD && !third) return false;
        if (r.party == FIRST && third) return false;
        if (r.incDomains != null || r.excDomains != null) {
            if (pageHost == null) return false;
            if (r.excDomains != null && domainIn(pageHost, r.excDomains)) return false;
            if (r.incDomains != null && !domainIn(pageHost, r.incDomains)) return false;
        }
        String[] segs = r.segs;
        if (r.hostAnchor) {
            int hs = u.indexOf("://");
            if (hs < 0) return false;
            hs += 3;
            int he = hs;
            while (he < u.length() && u.charAt(he) != '/' && u.charAt(he) != '?' && u.charAt(he) != ':') he++;
            // cuba setiap sempadan label hos
            for (int p = hs; p < he; p++) {
                if (p != hs && u.charAt(p - 1) != '.') continue;
                int e = seg(u, p, segs[0]);
                if (e >= 0 && rest(r, u, e, 1)) return true;
            }
            return false;
        }
        if (r.startAnchor) {
            int e = seg(u, 0, segs[0]);
            return e >= 0 && rest(r, u, e, 1);
        }
        String s0 = segs[0];
        for (int p = 0; p <= u.length(); p++) {
            int e = seg(u, p, s0);
            if (e >= 0 && rest(r, u, e, 1)) return true;
            if (s0.isEmpty()) break;
        }
        return false;
    }

    private static boolean rest(Rule r, String u, int from, int k) {
        String[] segs = r.segs;
        if (k == segs.length) return !r.endAnchor || from == u.length();
        String s = segs[k];
        if (k == segs.length - 1 && r.endAnchor) {
            for (int p = from; p <= u.length(); p++) {
                int e = seg(u, p, s);
                if (e == u.length()) return true;
            }
            return false;
        }
        for (int p = from; p <= u.length(); p++) {
            int e = seg(u, p, s);
            if (e >= 0 && rest(r, u, e, k + 1)) return true;
            if (s.isEmpty()) break;
        }
        return false;
    }

    /** Padan segmen pada kedudukan p tepat; '^' = pemisah atau hujung. Pulang indeks akhir/-1. */
    private static int seg(String u, int p, String s) {
        int i = p, n = u.length();
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (c == '^') {
                if (i == n) { continue; }
                char x = u.charAt(i);
                if (x >= 'a' && x <= 'z' || x >= '0' && x <= '9' || x == '_' || x == '-' || x == '.' || x == '%') return -1;
                i++;
            } else {
                if (i >= n || u.charAt(i) != c) return -1;
                i++;
            }
        }
        return i;
    }

    private static boolean domainIn(String host, String[] doms) {
        for (String d : doms) {
            if (host.equals(d) || host.endsWith("." + d)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ hos
    static long hash(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return h;
    }

    static boolean inSet(long[] set, String host) {
        if (set.length == 0) return false;
        String h = host;
        while (true) {
            if (Arrays.binarySearch(set, hash(h)) >= 0) return true;
            int dot = h.indexOf('.');
            if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false;   // jangan semak TLD sahaja
            h = h.substring(dot + 1);
        }
    }

    private static final Set<String> SLD = new HashSet<>(Arrays.asList(
            "com", "net", "org", "gov", "edu", "co", "ac", "or", "ne", "go", "mil", "nic"));

    /** Anggaran domain berdaftar (eTLD+1) untuk semakan pihak ketiga. */
    static String site(String host) {
        int last = host.lastIndexOf('.');
        if (last <= 0) return host;
        int prev = host.lastIndexOf('.', last - 1);
        if (prev < 0) return host;
        String sld = host.substring(prev + 1, last);
        if (host.length() - last - 1 == 2 && SLD.contains(sld)) {
            int p2 = host.lastIndexOf('.', prev - 1);
            return p2 < 0 ? host : host.substring(p2 + 1);
        }
        return host.substring(prev + 1);
    }

    // ------------------------------------------------------------------ CSS
    private String genericCss;

    /** CSS sembunyi elemen untuk hos ini: umum (dicache) + khusus. */
    String hideCss(String host, boolean generic) {
        StringBuilder sb = new StringBuilder();
        if (generic) {
            if (genericCss == null) genericCss = css(new ArrayList<>(genericHide));
            sb.append(genericCss);
        }
        List<String> sels = new ArrayList<>();
        String h = host;
        while (h != null) {
            List<String> s = specificHide.get(h);
            if (s != null) sels.addAll(s);
            int dot = h.indexOf('.');
            h = dot < 0 ? null : h.substring(dot + 1);
        }
        sb.append(css(sels));
        return sb.toString();
    }

    /** Berkumpulan 40 pemilih supaya satu pemilih rosak tidak membatalkan semua. */
    private static String css(List<String> sels) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sels.size(); i += 40) {
            List<String> part = sels.subList(i, Math.min(sels.size(), i + 40));
            for (int k = 0; k < part.size(); k++) {
                if (k > 0) sb.append(',');
                sb.append(part.get(k));
            }
            sb.append("{display:none!important}\n");
        }
        return sb.toString();
    }

    static final class LongList {
        long[] a = new long[1024];
        int n;
        void add(long v) {
            if (n == a.length) a = Arrays.copyOf(a, n * 2);
            a[n++] = v;
        }
        long[] sorted() {
            long[] r = Arrays.copyOf(a, n);
            Arrays.sort(r);
            return r;
        }
    }
}
