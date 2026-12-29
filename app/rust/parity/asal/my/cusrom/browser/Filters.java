/* Kod Java asal, tidak lagi dalam ROM: rujukan bagi app/rust/parity sahaja. */
package my.cusrom.browser;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.lang.ref.Reference;
import java.nio.charset.StandardCharsets;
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
 *
 * Enjin sebenar ialah Rust (Rs, app/rust/core/src/filters.rs). Kod Java di sini ialah sandaran bila
 * pustaka asli gagal dimuat; app/rust/parity menguji keputusan kedua-duanya sama.
 */
final class Filters {
    static final int ANY = 0, THIRD = 1, FIRST = 2;

    static final class Rule {
        String[] segs;          // dipecah pada '*'
        boolean hostAnchor, startAnchor, endAnchor, exception;
        /** $redirect=noop...: sekat tetapi jawab dengan sumber kosong yang BERJAYA (bukan ralat). */
        boolean redirect;
        int party = ANY;
        String[] incDomains, excDomains;
    }

    /** Pemegang enjin Rust; 0 = guna enjin Java. */
    private long nat;

    long[] hosts = new long[0];          // sekat untuk semua permintaan
    long[] hosts3p = new long[0];        // sekat bila pihak ketiga sahaja
    long[] allowHosts = new long[0];     // @@||hos^ tanpa pilihan
    final Map<String, List<Rule>> index = new HashMap<>();
    final List<Rule> untokened = new ArrayList<>();
    final Map<String, List<Rule>> exIndex = new HashMap<>();
    final List<Rule> exUntokened = new ArrayList<>();
    final Map<String, List<Rule>> rdIndex = new HashMap<>();
    final List<Rule> rdUntokened = new ArrayList<>();
    final Set<String> genericHide = new LinkedHashSet<>();
    final Map<String, List<String>> specificHide = new HashMap<>();
    /** @@||hos^$generichide / $elemhide: tiada CSS umum / tiada CSS langsung untuk laman itu. */
    final Set<String> noGeneric = new HashSet<>(), noCosmetic = new HashSet<>();
    int ruleCount, droppedGeneric;

    private static final Set<String> NOOP = new HashSet<>(java.util.Arrays.asList(
            "noopjs", "noop.js", "nooptext", "noop.txt", "noop.html", "noopframe", "noop.css", "empty",
            "1x1.gif", "1x1-transparent.gif", "2x2.png", "2x2-transparent.png", "3x2.png", "3x2-transparent.png",
            "32x32.png", "32x32-transparent.png", "noopmp3-0.1s", "noop-0.1s.mp3", "noopmp4-1s", "noop-1s.mp4",
            "noopvast-2.0", "noop-vast2.xml", "noopvast-3.0", "noop-vast3.xml", "noopvast-4.0", "noop-vast4.xml",
            "noopvmap-1.0", "noop-vmap1.0.xml", "click2load.html"));

    private void own(final long h) {
        nat = h;
        ruleCount = Rs.count(h, 0);
        droppedGeneric = Rs.count(h, 3);
        Rs.CLEANER.register(this, () -> Rs.free(h));
    }

    /** Enjin yang sudah dihurai pada pembukaan lalu; null = hurai semula. */
    static Filters restore(File f, long key) {
        long h = Rs.OK && f.isFile() ? Rs.restore(f.getPath(), key) : 0;
        if (h == 0) return null;
        Filters r = new Filters();
        r.own(h);
        return r;
    }

    void save(File f, long key) {
        if (nat == 0) return;
        try { Rs.save(nat, f.getPath(), key); } finally { Reference.reachabilityFence(this); }
    }

    // ------------------------------------------------------------------ bina
    static final class Builder {
        private long nb = Rs.OK ? Rs.builderNew() : 0;
        final Filters f = new Filters();
        final LongList hosts = new LongList(), hosts3p = new LongList(), allow = new LongList();
        final Set<String> genericEx = new HashSet<>();
        /** Selektor yang sama untuk banyak laman disimpan sekali sahaja (jimat memori). */
        private final Map<String, String> pool = new HashMap<>();

        void addText(String s) {
            if (nb != 0) { Rs.builderText(nb, s); return; }
            try { addAll(new BufferedReader(new StringReader(s))); } catch (IOException ignored) { }
        }

        void addFile(File file) throws IOException {
            if (nb != 0) {
                if (!Rs.builderFile(nb, file.getPath())) throw new IOException("baca " + file.getName());
                return;
            }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                addAll(r);
            }
        }

        private void addAll(BufferedReader r) throws IOException {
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
            if (line.startsWith("@@")) {
                r.exception = true; line = line.substring(2);
                if (cosmeticException(line)) return;
            }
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
            if (r.hostAnchor && r.incDomains == null && r.excDomains == null && !r.endAnchor && !r.redirect) {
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
            Map<String, List<Rule>> idx = r.exception ? f.exIndex : r.redirect ? f.rdIndex : f.index;
            List<Rule> un = r.exception ? f.exUntokened : r.redirect ? f.rdUntokened : f.untokened;
            if (tok == null) un.add(r);
            else idx.computeIfAbsent(tok, k -> new ArrayList<>(2)).add(r);
            f.ruleCount++;
        }

        /** @@||hos^$generichide|ghide|elemhide|ehide: matikan CSS sembunyi untuk hos itu (elak laman rosak). */
        private boolean cosmeticException(String line) {
            int d = line.lastIndexOf('$');
            if (d < 0 || !line.startsWith("||")) return false;
            String opts = "," + line.substring(d + 1).toLowerCase() + ",";
            boolean all = opts.contains(",elemhide,") || opts.contains(",ehide,") || opts.contains(",document,") || opts.contains(",doc,");
            boolean gen = opts.contains(",generichide,") || opts.contains(",ghide,");
            if (!all && !gen) return false;
            String h = line.substring(2, d);
            if (h.endsWith("^")) h = h.substring(0, h.length() - 1);
            if (!isHost(h)) return true;
            (all ? f.noCosmetic : f.noGeneric).add(h.toLowerCase());
            return true;
        }

        /** false = peraturan tidak disokong (langkau supaya tidak tersekat berlebihan). */
        private boolean options(Rule r, String opts) {
            for (String o : opts.split(",")) {
                o = o.trim().toLowerCase();
                if (o.isEmpty()) continue;
                if (o.equals("third-party") || o.equals("3p")) r.party = THIRD;
                else if (o.equals("~third-party") || o.equals("1p") || o.equals("first-party")) r.party = FIRST;
                else if (o.startsWith("domain=") || o.startsWith("from=")) {
                    List<String> inc = new ArrayList<>(), exc = new ArrayList<>();
                    for (String x : o.substring(o.indexOf('=') + 1).split("\\|")) {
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
                        || o.equals("all") || o.equals("xhr") || o.equals("frame") || o.equals("css")
                        || o.equals("subdoc") || o.equals("image") || o.equals("beacon")) {
                    // jenis sumber: dianggap mana-mana
                } else if (o.startsWith("redirect=")) {
                    // uBO: sekat + ganti dengan sumber kosong; di sini disekat (respons kosong sama kesannya).
                    // redirect-rule= pula hanya berkuat kuasa bila peraturan lain menyekat -> dilangkau.
                    if (r.exception) return false;
                    // hanya pengganti "kosong"; stub berfungsi (google-ima, gtm, adsbygoogle...) perlu
                    // kod sebenar, tanpanya pemain video/laman boleh tergantung
                    String to = o.substring(9);
                    int colon = to.indexOf(':');
                    if (colon > 0) to = to.substring(0, colon);           // keutamaan "nama:10"
                    if (!NOOP.contains(to)) return false;
                    r.redirect = true;
                } else {
                    return false;               // popup, document, csp, redirect, removeparam, dll.
                }
            }
            return true;
        }

        Filters build() {
            if (nb != 0) {
                final long h = Rs.build(nb);
                nb = 0;
                if (h == 0) return f;
                f.own(h);
                return f;
            }
            f.hosts = hosts.sorted();
            f.hosts3p = hosts3p.sorted();
            f.allowHosts = allow.sorted();
            f.genericHide.removeAll(genericEx);
            // Pemilih umum yang tiada id/kelas/tag pada bahagian paling kanan (cth. [id^="ad-"], *[href*=x])
            // disemak Chromium pada SETIAP elemen setiap kali gaya dikira semula -> skrol tersekat pada
            // laman panjang. Yang khusus laman (specificHide) dikekalkan semuanya.
            // Iklan pautan/judi (biasa di laman MY/ID) ditulis sebagai [href^=..], [src*=..], [title=..]:
            // diberi tag (a/img/iframe) supaya Chromium hanya menyemaknya pada elemen itu.
            Set<String> out = new LinkedHashSet<>();
            for (String sel : f.genericHide) {
                if (cheap(sel)) { out.add(sel); continue; }
                String t = tagged(sel);
                if (t != null) out.add(t); else f.droppedGeneric++;
            }
            f.genericHide.clear();
            f.genericHide.addAll(out);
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

    /** Setiap pemilih dalam senarai (dipisah koma) berakhir dengan bahagian yang ada #id, .kelas atau tag. */
    static boolean cheap(String sel) {
        int depth = 0, start = 0;
        for (int i = 0; i <= sel.length(); i++) {
            char ch = i < sel.length() ? sel.charAt(i) : ',';
            if (ch == '[' || ch == '(') depth++;
            else if (ch == ']' || ch == ')') depth--;
            else if (ch == ',' && depth == 0) {
                if (!cheapOne(sel.substring(start, i).trim())) return false;
                start = i + 1;
            }
        }
        return true;
    }

    /** "[href^=x]" -> "a[href^=x]" dsb. untuk pemilih atribut tunggal; null jika tidak sesuai. */
    static String tagged(String sel) {
        if (!sel.startsWith("[") || sel.indexOf(',') >= 0) return null;
        int depth = 0;
        for (int i = 0; i < sel.length(); i++) {          // mesti satu bahagian tanpa penggabung
            char ch = sel.charAt(i);
            if (ch == '[' || ch == '(') depth++;
            else if (ch == ']' || ch == ')') depth--;
            else if (depth == 0 && (ch == ' ' || ch == '>' || ch == '+' || ch == '~')) return null;
        }
        String l = sel.toLowerCase(java.util.Locale.ROOT);
        if (l.startsWith("[href")) return "a" + sel;
        if (l.startsWith("[src")) return "img" + sel + ",iframe" + sel;
        if (l.startsWith("[title") || l.startsWith("[alt")) return "a" + sel + ",img" + sel;
        return null;
    }

    private static boolean cheapOne(String s) {
        // bahagian paling kanan selepas penggabung terakhir (ruang, >, +, ~) di luar [] dan ()
        int depth = 0, cut = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '[' || ch == '(') depth++;
            else if (ch == ']' || ch == ')') depth--;
            else if (depth == 0 && (ch == ' ' || ch == '>' || ch == '+' || ch == '~')) cut = i + 1;
        }
        String last = s.substring(cut).trim();
        if (last.isEmpty()) return false;
        char c0 = last.charAt(0);
        if (Character.isLetter(c0)) return true;                 // tag
        depth = 0;
        for (int i = 0; i < last.length(); i++) {
            char ch = last.charAt(i);
            if (ch == '[' || ch == '(') depth++;
            else if (ch == ']' || ch == ')') depth--;
            else if (depth == 0 && (ch == '#' || ch == '.')) return true;
        }
        return false;
    }

    int hostCount() { return nat != 0 ? Rs.count(nat, 1) : hosts.length; }
    int genericCount() { return nat != 0 ? Rs.count(nat, 2) : genericHide.size(); }

    // ------------------------------------------------------------------ padan
    static final int ALLOW = 0, BLOCK = 1, EMPTY = 2;

    /** Keputusan untuk satu permintaan: true = sekat. */
    boolean blocks(String url, String host, String pageHost) {
        return decide(url, host, pageHost) != ALLOW;
    }

    /**
     * ALLOW, BLOCK (permintaan digagalkan) atau EMPTY (peraturan $redirect=noop: jawab dengan sumber
     * kosong yang berjaya supaya pemain/laman yang menunggu skrip itu tidak tergantung).
     */
    int decide(String url, String host, String pageHost) {
        if (host == null) return ALLOW;
        if (nat != 0) {
            // objek mesti hidup sepanjang panggilan: pembersih membebaskan enjin asli
            try { return Rs.decide(nat, url, host, pageHost); } finally { Reference.reachabilityFence(this); }
        }
        if (inSet(allowHosts, host)) return ALLOW;
        boolean third = pageHost != null && !site(host).equals(site(pageHost));
        boolean hit = inSet(hosts, host) || (third && inSet(hosts3p, host));
        String u = null;
        List<String> toks = null;
        if (!hit) {
            u = url.toLowerCase();
            toks = tokens(u);
            hit = anyMatch(index, untokened, toks, u, host, pageHost, third);
        }
        boolean rd = false;
        if (!rdIndex.isEmpty() || !rdUntokened.isEmpty()) {
            if (u == null) { u = url.toLowerCase(); toks = tokens(u); }
            rd = anyMatch(rdIndex, rdUntokened, toks, u, host, pageHost, third);
        }
        if (!hit && !rd) return ALLOW;
        if (!exIndex.isEmpty() || !exUntokened.isEmpty()) {
            if (u == null) { u = url.toLowerCase(); toks = tokens(u); }
            if (anyMatch(exIndex, exUntokened, toks, u, host, pageHost, third)) return ALLOW;
        }
        return rd ? EMPTY : BLOCK;
    }

    /** Hos (atau mana-mana domain induknya) ada dalam senarai. */
    boolean hostListed(String host) {
        if (host == null) return false;
        if (nat != 0) {
            try { return Rs.hostListed(nat, host); } finally { Reference.reachabilityFence(this); }
        }
        return inSet(hosts, host);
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
        if (nat != 0) {
            try {
                String s = Rs.hideCss(nat, host, generic);
                return s == null ? "" : s;
            } finally { Reference.reachabilityFence(this); }
        }
        StringBuilder sb = new StringBuilder();
        if (listed(noCosmetic, host)) return "";
        if (generic && !listed(noGeneric, host)) {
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

    private static boolean listed(Set<String> set, String host) {
        if (set.isEmpty() || host == null) return false;
        for (String h = host; h != null; ) {
            if (set.contains(h)) return true;
            int dot = h.indexOf('.');
            h = dot < 0 ? null : h.substring(dot + 1);
        }
        return false;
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
