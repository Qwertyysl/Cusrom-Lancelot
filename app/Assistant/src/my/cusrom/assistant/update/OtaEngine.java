package my.cusrom.assistant.update;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;

/**
 * Pihak Assistant bagi enjin OTA CusRom (com.android.server.cusrom.OtaDownloader dalam
 * system_server). Assistant hanya menghantar arahan & membaca keadaan; muat turun, sha256 dan
 * pengesahan tandatangan dibuat oleh enjin (SELinux tidak membenarkan priv_app menulis fail OTA).
 */
public final class OtaEngine {
    static final String KEY_CMD = "cusrom_ota_cmd";
    static final String KEY_STATE = "cusrom_ota_state";
    static final String KEY_READY = "cusrom_ota_service";
    /** Butiran sambungan semasa memuat turun (ChunkDownloader.snapshot dalam enjin). */
    static final String KEY_CONNS = "cusrom_ota_conns";
    static final String KEY_HIDE = "cusrom_updater_hidden";
    static final String DIR = "/data/ota_package";
    static final String PREF_PENDING = "ota_pending_from";

    private OtaEngine() { }

    /** Enjin dimuatkan dalam system_server pada boot ini (cusrom-services.dex disuntik). */
    public static boolean available(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), KEY_READY, 0) == 1;
    }

    public static boolean updaterHidden(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), KEY_HIDE, 0) == 1;
    }

    static void send(Context c, String cmd) {
        try {
            Settings.Global.putString(c.getContentResolver(), KEY_CMD, cmd + ":" + System.currentTimeMillis());
        } catch (Exception ignored) { }
        // pemberitahuan kemajuan (enjin dalam system_server tidak memapar apa-apa sendiri)
        if ("start".equals(cmd)) OtaProgressService.ensure(c);
    }

    static final class State {
        String state = "idle", file = "", msg = "";
        long done, total, datetime;
        /** Semasa memuat turun: kelajuan (bait/s) dan sambungan aktif dari enjin; 0 jika enjin lama. */
        long speed;
        int conns;
    }

    /** Ralat rangkaian (DNS, putus, tamat masa) dipapar sebagai mesej mesra, bukan teks Java mentah. */
    static boolean netError(String msg) {
        if (msg == null) return false;
        String m = msg.toLowerCase(java.util.Locale.ROOT);
        return m.contains("resolve host") || m.contains("timeout") || m.contains("timed out")
                || m.contains("network is unreachable") || m.contains("connection reset")
                || m.contains("connection abort") || m.contains("failed to connect") || m.contains("unexpected end");
    }

    static State state(Context c) {
        State s = new State();
        String v = Settings.Global.getString(c.getContentResolver(), KEY_STATE);
        if (v == null) return s;
        String[] p = v.split("\\|", -1);
        if (p.length < 6) return s;
        s.state = p[0];
        s.done = parse(p[1]);
        s.total = parse(p[2]);
        s.file = p[3];
        s.datetime = parse(p[4]);
        s.msg = p[5];
        if ("downloading".equals(s.state) && s.msg.matches("\\d+,\\d+")) {
            int k = s.msg.indexOf(',');
            s.speed = parse(s.msg.substring(0, k));
            s.conns = (int) parse(s.msg.substring(k + 1));
            s.msg = "";
        }
        return s;
    }

    /** Dipanggil sebelum reboot ke recovery (from = tarikh build semasa); 0 = batal. */
    static void markPending(Context c, long from) {
        c.getSharedPreferences("update", Context.MODE_PRIVATE).edit().putLong(PREF_PENDING, from).commit();
    }

    /**
     * Semasa boot: jika OTA dari enjin ini dipasang (build kini lebih baharu daripada build ketika
     * Pasang ditekan), jalan Assistant terbukti berfungsi -> sorok Updater LineageOS.
     */
    public static void onBoot(Context c) {
        try {
            long from = c.getSharedPreferences("update", Context.MODE_PRIVATE).getLong(PREF_PENDING, 0);
            if (from == 0) return;
            if (UpdateCheckService.localDate() > from) {
                ContentResolver cr = c.getContentResolver();
                Settings.Global.putInt(cr, KEY_HIDE, 1);
            }
            // Dinilai sekali sahaja: dibatalkan dalam recovery lalu dikemas kini cara lain bukan bukti
            markPending(c, 0);
        } catch (Exception ignored) { }
    }

    private static long parse(String s) {
        try { return Long.parseLong(s); } catch (Exception e) { return 0; }
    }
}
