package my.cusrom.assistant.notif;

import android.app.Notification;
import android.os.Bundle;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masa berjalan dari notifikasi berterusan, dalam tiga bentuk:
 *  - kronometer klasik (EXTRA_SHOW_CHRONOMETER + when), cth rakam skrin SystemUI;
 *  - MetricStyle Android 17 (extras "android.metrics", nilai TimeDifference), cth pemasa dan
 *    jam randik Clock: zeroTime / zeroElapsedRealtime semasa berjalan, pausedDuration bila dijeda;
 *  - teks tempoh yang app kemas kini setiap saat (Perakam LineageOS: "Recording 0:12").
 */
final class Timing {
    static final String RECORDER = "org.lineageos.recorder";
    private static final Pattern DUR = Pattern.compile("\\b(\\d+:\\d{2}(?::\\d{2})?)\\b");

    /** Masa dinding (ms) titik sifar; null bila dijeda. */
    final Long zero;
    /** Tempoh beku bila dijeda (ms); null bila berjalan. */
    final Long paused;
    final boolean down;
    /** Teks siap (bentuk app sendiri); null jika dikira dari zero/paused. */
    final String text;
    /** Kronometer klasik mengira turun dibundarkan ke atas; MetricStyle Clock sudah menambah 1 s sendiri. */
    private final boolean ceil;

    private Timing(Long zero, Long paused, boolean down, String text) { this(zero, paused, down, text, false); }

    private Timing(Long zero, Long paused, boolean down, String text, boolean ceil) {
        this.zero = zero; this.paused = paused; this.down = down; this.text = text; this.ceil = ceil;
    }

    static boolean recorder(String pkg) { return RECORDER.equals(pkg); }

    /** null jika notifikasi tidak membawa masa berjalan. */
    static Timing of(String pkg, Notification x) {
        Bundle e = x == null ? null : x.extras;
        if (e == null) return null;
        if (e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && x.when > 0)
            return new Timing(x.when, null, e.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN), null, true);
        Timing m = metric(e);
        if (m != null) return m;
        if (recorder(pkg)) {
            CharSequence t = e.getCharSequence(Notification.EXTRA_TEXT);
            Matcher mt = t == null ? null : DUR.matcher(t);
            if (mt != null && mt.find()) return new Timing(null, null, false, mt.group(1));
        }
        return null;
    }

    private static Timing metric(Bundle e) {
        ArrayList<Bundle> list;
        try { list = e.getParcelableArrayList("android.metrics", Bundle.class); }
        catch (Throwable t) { return null; }
        if (list == null || list.isEmpty()) return null;
        int crit = e.getInt("android.metrics.criticalIndex", 0);
        // metrik kritikal dahulu, kemudian yang pertama bernilai masa
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < list.size(); i++) {
                if (pass == 0 && i != crit) continue;
                Bundle m = list.get(i);
                Bundle v = m == null ? null : m.getBundle("value");
                if (v == null || v.getInt("_type") != 1) continue;   // TYPE_TIME_DIFFERENCE
                boolean down = v.getBoolean("countDown");
                if (v.containsKey("zeroTime")) return new Timing(v.getLong("zeroTime"), null, down, null);
                if (v.containsKey("zeroElapsedRealtime")) {
                    long z = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - v.getLong("zeroElapsedRealtime"));
                    return new Timing(z, null, down, null);
                }
                if (v.containsKey("pausedDuration")) return new Timing(null, v.getLong("pausedDuration"), down, null);
            }
        }
        return null;
    }

    boolean running() { return zero != null; }

    /** Tempoh untuk dipapar (ms), tidak negatif. */
    long millis() {
        if (zero == null) return Math.max(0, paused == null ? 0 : paused);
        long now = System.currentTimeMillis();
        return Math.max(0, down ? zero - now + (ceil ? 999 : 0) : now - zero);
    }

    /** Teks m:ss atau j:mm:ss. */
    String format() {
        if (text != null) return text;
        long sec = millis() / 1000;
        return sec >= 3600
                ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d", sec / 60, sec % 60);
    }

    /** ms hingga detik seterusnya berubah (untuk penjadual tik). */
    long nextTickIn() {
        if (zero == null) return 1000;
        long d = down ? zero - System.currentTimeMillis() : System.currentTimeMillis() - zero;
        return 1000 - Math.floorMod(d, 1000L) + 5;
    }
}
