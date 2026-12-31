package my.cusrom.files;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.MediaScannerConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.format.Formatter;
import android.util.Log;
import android.widget.Toast;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Operasi fail di latar depan: satu demi satu, terus berjalan walaupun app ditutup. */
public final class Tugas extends Service {
    static final String TAG = "CusRomFail";
    private static final String CH = "kerja";
    private static final int NID = 7;

    static final class Kerja {
        final int op, pilih;
        final List<String> dari;
        final String ke, tajuk;
        long id;
        final long[] st = new long[9];
        boolean jeda;
        private long t0, b0, mula;
        double laju;

        Kerja(int op, List<String> dari, String ke, int pilih, String tajuk) {
            this.op = op;
            this.dari = dari;
            this.ke = ke;
            this.pilih = pilih;
            this.tajuk = tajuk;
        }

        /** Bahagian siap 0..1; -1 = belum diketahui. */
        float bahagian() {
            if (st[0] == Rs.IMBAS) return -1;
            if (st[0] == Rs.KEMAS) return 1;
            return st[2] > 0 ? st[1] / (float) st[2] : st[4] > 0 ? st[3] / (float) st[4] : -1;
        }

        String baris(Context c) {
            if (st[0] == Rs.IMBAS) return c.getString(R.string.j_scan);
            if (st[0] == Rs.KEMAS) return c.getString(R.string.j_clean);
            if (st[2] <= 0) return st[3] + " / " + st[4];
            String s = c.getString(R.string.j_line, Formatter.formatShortFileSize(c, st[1]), Formatter.formatShortFileSize(c, st[2]));
            if (jeda) return s + "  ·  " + c.getString(R.string.j_paused);
            if (laju > 1024) {
                long l = (long) ((st[2] - st[1]) / laju) + 1;
                s += "  ·  " + c.getString(R.string.j_rate, Formatter.formatShortFileSize(c, (long) laju)) + "  ·  "
                        + (l < 90 ? c.getString(R.string.j_left_s, l) : c.getString(R.string.j_left_m, Math.round(l / 60f)));
            }
            return s;
        }
    }

    private static final ArrayDeque<Kerja> Q = new ArrayDeque<>();
    static Kerja kini;
    /** Skrin yang sedang dibuka: dipanggil setiap kemajuan; true = satu kerja baru tamat. */
    static java.util.function.Consumer<Boolean> pemerhati;
    private final Handler h = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wl;
    private long notif, lukis;

    static void tambah(Context c, Kerja k) {
        Q.add(k);
        c.startForegroundService(new Intent(c, Tugas.class));
    }

    static void kawal(int apa) {
        if (kini == null) return;
        if (apa < 2) kini.jeda = apa == 1;
        Rs.kawal(kini.id, apa);
        if (pemerhati != null) pemerhati.accept(false);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CH, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW));
        wl = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CusRomFail:kerja");
        wl.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent i, int f, int s) {
        if (i != null && i.hasExtra("kawal")) kawal(i.getIntExtra("kawal", 0));
        if (kini == null) seterusnya();
        startForeground(NID, papar(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (kini == null) tutup();
        return START_NOT_STICKY;
    }

    @Override public void onTimeout(int id, int type) { kawal(2); }   // had masa dataSync Android: berhenti dengan bersih

    private void tutup() {
        if (wl.isHeld()) wl.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void seterusnya() {
        kini = Q.poll();
        if (kini == null) return;
        wl.acquire(6 * 3600_000L);
        kini.id = Rs.mula(kini.op, Rs.b(kini.dari), Rs.b(kini.ke == null ? "" : kini.ke), kini.pilih);
        kini.t0 = kini.mula = SystemClock.elapsedRealtime();
        Log.i(TAG, "mula " + kini.op + " " + kini.dari.size());
        h.removeCallbacks(detik);
        h.postDelayed(detik, 60);
    }

    private final Runnable detik = this::detik;

    private void detik() {
        Kerja k = kini;
        if (k == null) return;
        if (!Rs.status(k.id, k.st)) k.st[0] = Rs.RALAT;
        long now = SystemClock.elapsedRealtime();
        if (now - k.t0 >= 700) {
            double r = (k.st[1] - k.b0) * 1000.0 / (now - k.t0);
            if (!k.jeda) k.laju = k.laju == 0 ? r : k.laju * 0.7 + r * 0.3;
            k.t0 = now;
            k.b0 = k.st[1];
        }
        if (k.st[0] >= Rs.SIAP) { tamat(k); return; }
        if (now - notif > 900) {
            notif = now;
            getSystemService(NotificationManager.class).notify(NID, papar());
        }
        // tamat dikesan cepat, tetapi skrin dilukis jarang supaya tidak bersaing dengan salinan
        if (pemerhati != null && now - lukis >= 400) { lukis = now; pemerhati.accept(false); }
        h.postDelayed(detik, 100);
    }

    private void tamat(Kerja k) {
        String ralat = new String(Rs.teks(k.id, 1), StandardCharsets.UTF_8);
        List<String> imbas = new ArrayList<>();
        for (String p : new String(Rs.teks(k.id, 2), StandardCharsets.UTF_8).split("\0")) if (!p.isEmpty()) imbas.add(p);
        if (k.op == Rs.PINDAH || k.op == Rs.PADAM) imbas.addAll(k.dari);
        String cara = new String(Rs.teks(k.id, 3), StandardCharsets.UTF_8);
        long ms = Math.max(1, SystemClock.elapsedRealtime() - k.mula);
        Rs.kawal(k.id, 3);
        Log.i(TAG, "tamat op=" + k.op + " tahap=" + k.st[0] + " fail=" + k.st[3] + " bait=" + k.st[1] + " ms=" + ms + " MBs=" + k.st[1] / ms / 100 / 10f + " cara=" + cara + " gagal=" + k.st[5] + (ralat.isEmpty() ? "" : " " + ralat));
        if (!imbas.isEmpty()) MediaScannerConnection.scanFile(this, imbas.toArray(new String[0]), null, null);
        String m;
        switch ((int) k.st[0]) {
            case Rs.SIAP: m = k.st[5] > 0 ? getString(R.string.done_err, k.st[5], ralat) : getString(R.string.done); break;
            case Rs.BATAL: m = getString(k.st[8] > 0 ? R.string.e_cancel_part : R.string.e_cancel); break;
            case Rs.PENUH: m = getString(k.st[8] > 0 ? R.string.e_full_part : R.string.e_full); break;
            default: m = "DALAM_DIRI".equals(ralat) ? getString(R.string.e_self) : "KATA_LALUAN".equals(ralat) ? getString(R.string.e_pass) : getString(R.string.e_fail, ralat);
        }
        Toast.makeText(this, m, k.st[0] == Rs.SIAP && k.st[5] == 0 ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
        kini = null;
        seterusnya();
        if (pemerhati != null) pemerhati.accept(true);
        if (kini == null) tutup();
    }

    private Notification papar() {
        Kerja k = kini;
        Notification.Builder b = new Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_folder).setOngoing(true).setOnlyAlertOnce(true)
                .setContentTitle(k == null ? getString(R.string.done) : k.tajuk)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (k != null) {
            float f = k.bahagian();
            b.setContentText(k.baris(this)).setProgress(1000, Math.round(Math.max(0, f) * 1000), f < 0);
            b.addAction(aksi(k.jeda ? 0 : 1, k.jeda ? R.string.resume : R.string.pause)).addAction(aksi(2, R.string.cancel));
        }
        return b.build();
    }

    private Notification.Action aksi(int apa, int nama) {
        PendingIntent p = PendingIntent.getService(this, 10 + apa, new Intent(this, Tugas.class).putExtra("kawal", apa), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_pause), getString(nama), p).build();
    }

    static List<String> laluan(List<F> f) {
        String[] p = new String[f.size()];
        for (int i = 0; i < p.length; i++) p[i] = f.get(i).path;
        return Arrays.asList(p);
    }
}
