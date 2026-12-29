package my.cusrom.browser;

import java.io.File;
import java.io.IOException;
import java.lang.ref.Reference;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Enjin penapis gaya Adblock Plus (subset): peraturan hos (||hos^), corak URL dengan * ^ | ||,
 * pilihan $third-party / $domain=, pengecualian @@, dan sembunyi elemen (##). Fail hosts
 * ("0.0.0.0 hos") juga diterima.
 *
 * Kelas ini hanya pemegang enjin Rust (Rs, app/rust/core/src/filters.rs), yang diuji sama dengan rujukan
 * asalnya oleh app/rust/parity. Tanpa pustaka itu tiada apa disekat: laman tetap dibuka.
 */
final class Filters {
    static final int ALLOW = 0, BLOCK = 1, EMPTY = 2;

    /** Pemegang enjin Rust; 0 = kosong. */
    private long nat;
    int ruleCount, droppedGeneric;

    private Filters own(final long h) {
        if (h == 0) return this;
        nat = h;
        ruleCount = Rs.count(h, 0);
        droppedGeneric = Rs.count(h, 3);
        Rs.CLEANER.register(this, () -> Rs.free(h));
        return this;
    }

    /** Enjin yang sudah dihurai pada pembukaan lalu; null = hurai semula. */
    static Filters restore(File f, long key) {
        long h = Rs.OK && f.isFile() ? Rs.restore(f.getPath(), key) : 0;
        return h == 0 ? null : new Filters().own(h);
    }

    void save(File f, long key) {
        if (nat == 0) return;
        try { Rs.save(nat, f.getPath(), key); } finally { Reference.reachabilityFence(this); }
    }

    static final class Builder {
        private long nb = Rs.OK ? Rs.builderNew() : 0;

        void addText(String s) { if (nb != 0) Rs.builderText(nb, s); }

        void addFile(File file) throws IOException {
            if (nb != 0 && !Rs.builderFile(nb, file.getPath())) throw new IOException("baca " + file.getName());
        }

        Filters build() {
            long b = nb;
            nb = 0;
            return new Filters().own(b == 0 ? 0 : Rs.build(b));
        }
    }

    int hostCount() { return nat == 0 ? 0 : Rs.count(nat, 1); }
    int genericCount() { return nat == 0 ? 0 : Rs.count(nat, 2); }

    /** Keputusan untuk satu permintaan: true = sekat. */
    boolean blocks(String url, String host, String pageHost) { return decide(url, host, pageHost) != ALLOW; }

    /**
     * ALLOW, BLOCK (permintaan digagalkan) atau EMPTY (peraturan $redirect=noop: jawab dengan sumber
     * kosong yang berjaya supaya pemain/laman yang menunggu skrip itu tidak tergantung).
     */
    int decide(String url, String host, String pageHost) {
        if (host == null || nat == 0) return ALLOW;
        // objek mesti hidup sepanjang panggilan: pembersih membebaskan enjin asli
        try { return Rs.decide(nat, url, host, pageHost); } finally { Reference.reachabilityFence(this); }
    }

    /** Hos (atau mana-mana domain induknya) ada dalam senarai. */
    boolean hostListed(String host) {
        if (host == null || nat == 0) return false;
        try { return Rs.hostListed(nat, host); } finally { Reference.reachabilityFence(this); }
    }

    /** CSS sembunyi elemen untuk hos ini: umum + khusus. */
    String hideCss(String host, boolean generic) {
        if (nat == 0) return "";
        try {
            String s = Rs.hideCss(nat, host, generic);
            return s == null ? "" : s;
        } finally { Reference.reachabilityFence(this); }
    }

    private static final Set<String> SLD = new HashSet<>(Arrays.asList(
            "com", "net", "org", "gov", "edu", "co", "ac", "or", "ne", "go", "mil", "nic"));

    /** Anggaran domain berdaftar (eTLD+1): kunci tetapan perisai dan ikon setiap laman. */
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
}
