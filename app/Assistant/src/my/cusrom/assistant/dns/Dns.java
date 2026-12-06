package my.cusrom.assistant.dns;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;

/**
 * Pratetap Private DNS (DNS-over-TLS). Ditulis terus ke tetapan Private DNS asal Android —
 * enjin DNS sistem (netd/DnsResolver) yang menjalankannya, sama seperti isi tangan di Settings.
 */
public final class Dns {
    public static final String MODE = "private_dns_mode";          // off | opportunistic | hostname
    public static final String SPEC = "private_dns_specifier";

    /** {tajuk, hostname, keterangan} */
    public static final String[][] PRESETS = {
        {"AdGuard", "dns.adguard-dns.com", "Sekat iklan & penjejak"},
        {"Bancuh (Singapura)", "sg-dns1.bancuh.com", "Sekat iklan, penipuan, kandungan dewasa & judi; SafeSearch"},
        {"Tiarap", "dot.tiar.app", "Sekat iklan & malware, tanpa log"},
        {"Cloudflare", "one.one.one.one", "Laju, tiada sekatan"},
        {"Quad9", "dns.quad9.net", "Sekat domain berbahaya"},
        {"Google", "dns.google", "Tiada sekatan"},
    };

    public static String mode(Context c) {
        String m = Settings.Global.getString(c.getContentResolver(), MODE);
        return m == null ? "opportunistic" : m;
    }

    public static String host(Context c) {
        String h = Settings.Global.getString(c.getContentResolver(), SPEC);
        return h == null ? "" : h;
    }

    public static void setHost(Context c, String host) {
        ContentResolver cr = c.getContentResolver();
        Settings.Global.putString(cr, SPEC, host);
        Settings.Global.putString(cr, MODE, "hostname");
        c.getSharedPreferences("dns", Context.MODE_PRIVATE).edit().putString("last", host).apply();
    }

    public static void setMode(Context c, String mode) {
        Settings.Global.putString(c.getContentResolver(), MODE, mode);
    }

    public static String last(Context c) {
        return c.getSharedPreferences("dns", Context.MODE_PRIVATE).getString("last", PRESETS[0][1]);
    }

    public static String label(Context c) {
        String m = mode(c);
        if ("off".equals(m)) return "Mati";
        if (!"hostname".equals(m)) return "Automatik";
        String h = host(c);
        for (String[] p : PRESETS) if (p[1].equals(h)) return p[0];
        return h;
    }

    /** Hostname sah: huruf/angka/sengkang/titik, sekurang-kurangnya satu titik. */
    public static boolean validHost(String h) {
        return h != null && h.matches("(?i)^(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");
    }
}
