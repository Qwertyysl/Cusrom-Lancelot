package my.cusrom.assistant.dns;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;
import my.cusrom.assistant.R;

/**
 * Pratetap Private DNS (DNS-over-TLS). Ditulis terus ke tetapan Private DNS asal Android —
 * enjin DNS sistem (netd/DnsResolver) yang menjalankannya, sama seperti isi tangan di Settings.
 */
public final class Dns {
    public static final String MODE = "private_dns_mode";          // off | opportunistic | hostname
    public static final String SPEC = "private_dns_specifier";

    /** Pratetap: hostname, nama & keterangan (R.string) — indeks sepadan. */
    public static final String[] HOSTS = {
        "dns.adguard-dns.com", "sg-dns1.bancuh.com", "dot.tiar.app", "one.one.one.one", "dns.quad9.net", "dns.google",
    };
    public static final int[] NAMES = {
        R.string.dns_adguard, R.string.dns_bancuh, R.string.dns_tiarap,
        R.string.dns_cloudflare, R.string.dns_quad9, R.string.dns_google,
    };
    public static final int[] DESCS = {
        R.string.dns_adguard_desc, R.string.dns_bancuh_desc, R.string.dns_tiarap_desc,
        R.string.dns_cloudflare_desc, R.string.dns_quad9_desc, R.string.dns_google_desc,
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
        return c.getSharedPreferences("dns", Context.MODE_PRIVATE).getString("last", HOSTS[0]);
    }

    public static String label(Context c) {
        String m = mode(c);
        if ("off".equals(m)) return c.getString(R.string.state_off);
        if (!"hostname".equals(m)) return c.getString(R.string.dns_auto);
        String h = host(c);
        for (int i = 0; i < HOSTS.length; i++) if (HOSTS[i].equals(h)) return c.getString(NAMES[i]);
        return h;
    }

    /** Hostname sah: huruf/angka/sengkang/titik, sekurang-kurangnya satu titik. */
    public static boolean validHost(String h) {
        return h != null && h.matches("(?i)^(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");
    }
}
