package my.cusrom.browser;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Keluaran enjin penapis untuk input tetap. Dijalankan dua kali (dengan dan tanpa libcusbrowser);
 * run.sh membandingkan teksnya. Hujah = fail senarai sebenar tambahan (pilihan).
 */
public final class Parity {
    private static final Random R = new Random(42);
    private static final String[] W = {"ads", "ad", "banner", "track", "pixel", "x1", "cdn", "js", "a", "%20", "img", "über", "Top"};
    private static final String[] HOSTS = {"ads.example.com", "example.com", "cdn.example.com", "foo.co.uk", "ad.foo.co.uk",
            "berita.com.my", "x.berita.com.my", "track.net", "a.b.c.track.net", "localhost", "tapak.my", "1.2.3.4"};
    private static final String[] OPTS = {"", "", "", "$third-party", "$3p", "$~third-party", "$1p", "$script,image",
            "$domain=example.com|~cdn.example.com", "$domain=~berita.com.my", "$redirect=noopjs", "$redirect=noopjs:10,3p",
            "$redirect=gtm.js", "$popup", "$~script", "$from=foo.co.uk,xhr", "$generichide", "$elemhide", "$domain="};
    private static final String[] SELS = {".ad", "#banner", "div > .x", "[href^=\"http://ad\"]", "[src*=ad]", "[title=x]", "[alt]",
            "a[href]", "*", "div > [id]", "p, [a]", "p, .b", ".a:has-text(x)", ".b:style(x)", "[a(]", "[href] > a", ".c,d", "iklan", "[data-x]"};

    private static String pick(String[] a) { return a[R.nextInt(a.length)]; }

    private static String pattern() {
        StringBuilder b = new StringBuilder();
        String[] sep = {"/", "*", "^", ".", "-", "?", "=", "&", "_", ""};
        for (int i = 0, n = 1 + R.nextInt(5); i < n; i++) b.append(pick(W)).append(pick(sep));
        if (R.nextInt(6) == 0) b.insert(0, pick(sep));
        return b.toString();
    }

    private static String rule() {
        switch (R.nextInt(12)) {
            case 0: return "0.0.0.0 " + pick(HOSTS) + (R.nextBoolean() ? " # nota" : "");
            case 1: return "127.0.0.1  " + pick(HOSTS) + "#x";
            case 2: return "##" + pick(SELS);
            case 3: return "#@#" + pick(SELS);
            case 4: return pick(HOSTS) + ",~a.com, " + pick(HOSTS) + "##" + pick(SELS);
            case 5: return pick(HOSTS) + "#@#" + pick(SELS);
            case 6: return "||" + pick(HOSTS) + "^" + pick(OPTS);
            case 7: return "@@||" + pick(HOSTS) + (R.nextBoolean() ? "^" : "/" + pattern()) + pick(OPTS);
            case 8: return "||" + pick(HOSTS) + "/" + pattern() + pick(OPTS);
            case 9: return "|https://" + pick(HOSTS) + "/" + pattern() + (R.nextBoolean() ? "|" : "") + pick(OPTS);
            case 10: return new String[]{"! nota", "[Adblock]", "/re.*x/", "#x", "", "  ", "a#?#b", "a$$b", "|", "||", "*", "@@", "$", "##", "||*ad|", "|*ad|", "*x*|"}[R.nextInt(17)];
            default: return (R.nextInt(5) == 0 ? "@@" : "") + pattern() + (R.nextInt(5) == 0 ? "|" : "") + pick(OPTS);
        }
    }

    private static String url(String h) {
        StringBuilder b = new StringBuilder(R.nextBoolean() ? "https://" : "http://").append(h);
        if (R.nextInt(8) == 0) b.append(":8080");
        String[] sep = {"/", ".", "-", "?", "=", "&", "_", "", "é"};
        b.append('/');
        for (int i = 0, n = R.nextInt(7); i < n; i++) b.append(pick(W)).append(pick(sep));
        return b.toString();
    }

    private static void dump(String name, Filters f, List<String> hosts, List<String> pages, int n) throws Exception {
        if (Rs.OK) {   // keputusan diambil daripada enjin yang disimpan dan dibaca semula
            File t = File.createTempFile("tapis", ".bin");
            f.save(t, 7);
            if (Filters.restore(t, 8) != null) throw new AssertionError("kunci salah diterima");
            long t0 = System.nanoTime();
            f = Filters.restore(t, 7);
            if (f == null) throw new AssertionError("simpanan tidak dapat dibaca");
            System.err.printf("%s: dibaca semula %d us, %d KB%n", name, (System.nanoTime() - t0) / 1000, t.length() / 1024);
            t.delete();
        }
        System.out.println("== " + name + " peraturan=" + f.ruleCount + " css=" + f.genericCount() + " buang=" + f.droppedGeneric);
        StringBuilder b = new StringBuilder();
        int[] tot = new int[3];
        List<String[]> q = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String h = hosts.get(R.nextInt(hosts.size()));
            q.add(new String[]{url(h), h, R.nextInt(6) == 0 ? null : pages.get(R.nextInt(pages.size()))});
        }
        for (String[] a : q) f.decide(a[0], a[1], a[2]);        // panaskan
        long t0 = System.nanoTime();
        for (String[] a : q) { int v = f.decide(a[0], a[1], a[2]); tot[v]++; b.append(v); }
        System.err.printf("%s: %.2f us setiap keputusan%n", name, (System.nanoTime() - t0) / 1000.0 / n);
        System.out.println(b + " " + tot[0] + "/" + tot[1] + "/" + tot[2]);
        for (int i = 0; i < Math.min(pages.size(), 40); i++) {
            String p = pages.get(i);
            System.out.println(p + " " + f.hostListed(p) + "\n" + f.hideCss(p, true) + "--\n" + f.hideCss(p, false));
        }
    }

    public static void main(String[] args) throws Exception {
        System.err.println("enjin: " + (Rs.OK ? "rust" : "java"));
        List<String> hs = java.util.Arrays.asList(HOSTS);
        for (int t = 0; t < 400; t++) {
            Filters.Builder b = new Filters.Builder();
            StringBuilder s = new StringBuilder();
            for (int i = 0, n = 1 + R.nextInt(60); i < n; i++) s.append(rule()).append(R.nextInt(9) == 0 ? "\r\n" : "\n");
            b.addText(s.toString());
            dump("rawak" + t, b.build(), hs, hs, 200);
        }
        if (args.length == 0) return;
        long t0 = System.nanoTime();
        Filters.Builder b = new Filters.Builder();
        for (String a : args) b.addFile(new File(a));
        Filters f = b.build();
        System.err.printf("bina senarai sebenar: %d ms%n", (System.nanoTime() - t0) / 1000000);
        // hos sebenar dari senarai itu sendiri supaya peraturan benar-benar dipukul
        List<String> real = new ArrayList<>(hs);
        for (String a : args) for (String l : java.nio.file.Files.readAllLines(new File(a).toPath())) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(?:\\|\\||0\\.0\\.0\\.0 |)([a-z0-9.-]+\\.[a-z]{2,})").matcher(l);
            if (R.nextInt(20) == 0 && m.find()) real.add(m.group(1));
        }
        java.util.Collections.shuffle(real, R);
        dump("sebenar", f, real, real, 50000);
        if (Rs.OK) return;
        Runtime rt = Runtime.getRuntime(); System.gc(); System.gc();
        System.err.println("heap Java selepas bina: " + (rt.totalMemory() - rt.freeMemory()) / 1048576 + " MB " + f.ruleCount);
    }
}
