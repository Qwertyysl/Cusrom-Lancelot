package my.cusrom.assistant.about;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.widget.Toast;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import my.cusrom.assistant.R;

/**
 * Log penuh tanpa komputer, disimpan ke Download/CusRom dan boleh dikongsi: semua penimbal logcat (main, system, crash, events, radio,
 * kernel jika dibenarkan), sifat sistem dan maklumat peranti, dalam satu fail zip. Dihantar
 * sebagai lampiran (log penuh terlalu besar untuk teks Intent). Perlu READ_LOGS (priv-app).
 */
public final class LogShare {
    static final String AUTHORITY = "my.cusrom.assistant.logs";

    /** Baris logcat dari proses lain; 0 = Android hanya memberi log Assistant sendiri (akses log ditolak). */
    private static volatile int otherLines;

    /** Sebab zip tidak dapat dibuat, untuk dipapar. */
    private static volatile String gagal = "";

    public static void share(Activity a) {
        android.widget.ProgressBar bar = new android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        android.widget.FrameLayout box = new android.widget.FrameLayout(a);
        int m = Math.round(24 * a.getResources().getDisplayMetrics().density);
        box.setPadding(m, m / 2, m, m);
        box.addView(bar);
        android.app.AlertDialog wait = new android.app.AlertDialog.Builder(a).setTitle(R.string.log_collecting).setView(box).setCancelable(false).show();
        Context c = a.getApplicationContext();
        new Thread(() -> {
            File f = collect(c);
            boolean limited = otherLines == 0;
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                wait.dismiss();
                if (f == null) failed(a, gagal.contains("ENOSPC") ? a.getString(R.string.log_no_space) : a.getString(R.string.log_failed) + "\n" + gagal, null);
                else if (limited) {
                    // Android 13+: READ_LOGS perlu persetujuan pengguna setiap kali ("Benarkan akses
                    // semua log peranti?"); tanpanya log sistem tiada dan log tidak berguna untuk diagnosis.
                    new android.app.AlertDialog.Builder(a)
                            .setTitle(R.string.log_limited_title)
                            .setMessage(R.string.log_limited_msg)
                            .setPositiveButton(R.string.log_retry, (d, w) -> share(a))
                            .setNegativeButton(R.string.log_save_anyway, (d, w) -> save(a, f))
                            .show();
                } else save(a, f);
            });
        }, "CusRomLogShare").start();
    }

    private static final String FOLDER = android.os.Environment.DIRECTORY_DOWNLOADS + "/CusRom";

    /** Salin zip ke Download/CusRom melalui MediaStore, kemudian tunjuk di mana ia berada. */
    private static void save(Activity a, File f) {
        android.content.ContentResolver cr = a.getApplicationContext().getContentResolver();
        new Thread(() -> {
            Uri u = null;
            String err = null;
            try {
                ContentValues v = new ContentValues();
                v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, f.getName());
                v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip");
                v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
                v.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
                u = cr.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u == null) throw new java.io.IOException("MediaStore");
                try (InputStream in = new java.io.FileInputStream(f); java.io.OutputStream o = cr.openOutputStream(u, "w")) {
                    byte[] b = new byte[1 << 16];
                    for (int r; (r = in.read(b)) > 0; ) o.write(b, 0, r);
                }
                v.clear();
                v.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
                cr.update(u, v, null, null);
                android.util.Log.i("CusRomLog", "disimpan: " + FOLDER + "/" + f.getName());
            } catch (Exception e) {
                android.util.Log.w("CusRomLog", "simpan log", e);
                err = String.valueOf(e.getMessage());
                if (err.contains("ENOSPC")) err = a.getString(R.string.log_no_space);
                if (u != null) try { cr.delete(u, null, null); } catch (RuntimeException ignored) { }
            }
            final String why = err;
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (why != null) { failed(a, why, f); return; }
                new android.app.AlertDialog.Builder(a)
                        .setTitle(R.string.log_saved)
                        .setMessage(FOLDER + "/" + f.getName() + "\n" + android.text.format.Formatter.formatFileSize(a, f.length()))
                        .setPositiveButton(R.string.log_open_folder, (d, w) -> folder(a))
                        .setNeutralButton(R.string.log_send, (d, w) -> send(a, f))
                        .setNegativeButton(R.string.log_close, null)
                        .show();
            });
        }, "CusRomLogSave").start();
    }

    /** `f` != null: zip masih ada dalam app, jadi ia masih boleh dikongsi. */
    private static void failed(Activity a, String why, File f) {
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(a).setTitle(R.string.log_not_saved).setMessage(why)
                .setPositiveButton(R.string.log_retry, (d, w) -> { if (f == null) share(a); else save(a, f); })
                .setNegativeButton(R.string.log_close, null);
        if (f != null) b.setNeutralButton(R.string.log_send, (d, w) -> send(a, f));
        b.show();
    }

    private static void folder(Activity a) {
        String path = android.os.Environment.getExternalStorageDirectory() + "/" + FOLDER;
        try {
            a.startActivity(new Intent(Intent.ACTION_MAIN).setClassName("my.cusrom.files", "my.cusrom.files.MainActivity").putExtra("folder", path));
        } catch (RuntimeException e) {
            try { a.startActivity(new Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)); }
            catch (RuntimeException x) { Toast.makeText(a, path, Toast.LENGTH_LONG).show(); }
        }
    }

    private static void send(Activity a, File f) {
        Uri u = Uri.parse("content://" + AUTHORITY + "/" + f.getName());
        Intent i = new Intent(Intent.ACTION_SEND).setType("application/zip")
                .putExtra(Intent.EXTRA_SUBJECT, "CusRom log " + f.getName())
                .putExtra(Intent.EXTRA_TEXT, header())
                .putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri(f.getName(), u));
        a.startActivity(Intent.createChooser(i, a.getString(R.string.log_send))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    static File dir(Context c) {
        File d = new File(c.getCacheDir(), "logs");
        d.mkdirs();
        return d;
    }

    private static String header() {
        return ContributorsActivity.prop("ro.cusrom.release") + " · " + Build.DISPLAY
                + " · kernel " + System.getProperty("os.version", "");
    }

    private static File collect(Context c) {
        File[] old = dir(c).listFiles();
        if (old != null) for (File o : old) o.delete();   // simpan satu sahaja
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File f = new File(dir(c), "cusrom-log-" + stamp + ".zip");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            z.putNextEntry(new ZipEntry("info.txt"));
            z.write((header() + "\n" + torchInfo(c) + "\n").getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            otherLines = 0;
            // Log penuh melalui servis sistem CusRom (tanpa dialog persetujuan Android); jika tiada
            // (ROM lama) atau gagal, guna logcat app sendiri seperti sebelum ini.
            boolean got = systemDump(c, z);
            if (!got) {
                got = logcat(z, "logcat.txt", "all");
                if (!got) got = logcat(z, "logcat.txt", "main,system,crash,events,radio");
                cmd(z, "logcat-kernel.txt", "logcat", "-d", "-b", "kernel", "-v", "threadtime");
                cmd(z, "dmesg.txt", "dmesg");
            }
            cmd(z, "getprop.txt", "getprop");
            dropbox(c, z);
            // log ditolak: maklumat peranti dan rekod ranap masih berguna, dan pengguna diberitahu (otherLines == 0)
            if (!got) otherLines = 0;
        } catch (Exception e) {
            android.util.Log.w("CusRomLog", "kumpul log", e);
            gagal = String.valueOf(e.getMessage());
            f.delete();
            return null;
        }
        return f;
    }

    /**
     * Rekod DropBox 3 hari terakhir: log kernel boot sebelumnya (SYSTEM_LAST_KMSG, kekal selepas
     * paksa restart), sebab boot, watchdog/ANR system_server, tombstone, ranap app. Inilah yang
     * menunjukkan apa berlaku sebelum skrin hitam / phone tidak bangun.
     */
    private static void dropbox(Context c, ZipOutputStream z) {
        StringBuilder sum = new StringBuilder();
        try {
            android.os.DropBoxManager db = c.getSystemService(android.os.DropBoxManager.class);
            long since = System.currentTimeMillis() - 3L * 24 * 3600 * 1000;
            // Senarai dahulu (tag + masa), kemudian tulis: tag penting dahulu, selebihnya terbaharu dahulu,
            // supaya had saiz tidak membuang rekod boot terakhir.
            java.util.List<Object[]> all = new java.util.ArrayList<>();
            android.os.DropBoxManager.Entry e;
            long t = since;
            while ((e = db.getNextEntry(null, t)) != null) {
                t = e.getTimeMillis();
                if (!DUMP_TAG.equals(e.getTag())) all.add(new Object[]{e.getTag(), t});
                e.close();
            }
            java.util.List<String> key = java.util.Arrays.asList("cusrom_blackbox", "SYSTEM_LAST_KMSG", "SYSTEM_BOOT",
                    "SYSTEM_RESTART", "system_server_watchdog", "system_server_anr", "system_server_crash",
                    "system_server_native_crash", "SYSTEM_TOMBSTONE", "SYSTEM_FSCK", "SYSTEM_RECOVERY_LOG");
            all.sort((x, y) -> {
                int kx = key.indexOf(x[0]), ky = key.indexOf(y[0]);
                if ((kx < 0) != (ky < 0)) return kx < 0 ? 1 : -1;
                return Long.compare((Long) y[1], (Long) x[1]);
            });
            // Rakaman hang besar (~5 MB setiap satu): dua terbaharu dahulu, yang lama selepas semua rekod lain,
            // supaya rekod ranap app tidak tertinggal di luar had saiz
            java.util.List<Object[]> lama = new java.util.ArrayList<>();
            int bb = 0;
            for (Object[] x : all) if ("cusrom_blackbox".equals(x[0]) && ++bb > 2) lama.add(x);
            all.removeAll(lama);
            all.addAll(lama);
            SimpleDateFormat fmt = new SimpleDateFormat("MMdd-HHmmss", Locale.US);
            byte[] b = new byte[65536];
            long total = 0;
            int i = 0, written = 0;
            for (Object[] x : all) {
                String tag = (String) x[0];
                long tm = (Long) x[1];
                if (total >= 32L * 1024 * 1024) {
                    sum.append("tidak dimuat ").append(fmt.format(new Date(tm))).append(' ').append(tag).append('\n');
                    continue;
                }
                e = db.getNextEntry(tag, tm - 1);
                if (e == null) continue;
                try (InputStream in = e.getInputStream()) {
                    if (in == null) continue;
                    z.putNextEntry(new ZipEntry(String.format(Locale.US, "dropbox/%03d-%s-%s.txt",
                            i++, fmt.format(new Date(tm)), tag)));
                    // rakaman hang: bahagian akhir yang penting, jadi tidak dipotong pada 1 MB
                    long n = 0, cap = "cusrom_blackbox".equals(tag) ? 8L << 20 : 1L << 20;
                    int r;
                    while (n < cap && (r = in.read(b)) > 0) { z.write(b, 0, r); n += r; }
                    z.closeEntry();
                    total += n;
                    written++;
                } catch (Exception ex) {
                    sum.append("gagal ").append(tag).append(": ").append(ex).append('\n');
                } finally {
                    e.close();
                }
            }
            sum.insert(0, "entri 3 hari: " + all.size() + ", ditulis: " + written + "\n");
        } catch (Exception ex) {
            sum.append("dropbox tidak dapat dibaca: ").append(ex).append('\n');
        }
        try {
            z.putNextEntry(new ZipEntry("dropbox.txt"));
            z.write(sum.toString().getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        } catch (Exception ignored) { }
    }

    /**
     * Minta servis sistem (LogDump dalam system_server) menyimpan logcat penuh + kernel ke DropBox,
     * kemudian salin ke zip sebagai logcat-full.txt. false jika servis tiada, gagal atau tamat masa.
     */
    private static boolean systemDump(Context c, ZipOutputStream z) {
        android.content.ContentResolver cr = c.getContentResolver();
        try {
            if (android.provider.Settings.Global.getInt(cr, "cusrom_logdump_ready", 0) != 1) return false;
            long t0 = System.currentTimeMillis();
            String nonce = Long.toString(t0);
            android.provider.Settings.Global.putString(cr, "cusrom_logdump_req", nonce);
            boolean ok = false;
            for (int i = 0; i < 150 && !ok; i++) {      // had ~45 s
                Thread.sleep(300);
                String d = android.provider.Settings.Global.getString(cr, "cusrom_logdump_done");
                if ((nonce + ":fail").equals(d)) return false;
                ok = nonce.equals(d);
            }
            if (!ok) return false;
            android.os.DropBoxManager db = c.getSystemService(android.os.DropBoxManager.class);
            android.os.DropBoxManager.Entry e = db.getNextEntry(DUMP_TAG, t0 - 1000), last = null;
            while (e != null) {           // entri terbaharu
                if (last != null) last.close();
                last = e;
                e = db.getNextEntry(DUMP_TAG, e.getTimeMillis());
            }
            if (last == null) return false;
            long n = 0;
            int lines = 0;
            try (InputStream in = last.getInputStream()) {
                if (in == null) return false;
                z.putNextEntry(new ZipEntry("logcat-full.txt"));
                byte[] b = new byte[65536];
                int r;
                while ((r = in.read(b)) > 0) {
                    z.write(b, 0, r);
                    n += r;
                    for (int k = 0; k < r; k++) if (b[k] == '\n') lines++;
                }
                z.closeEntry();
            } finally {
                last.close();
            }
            otherLines += lines;
            return n > 0;
        } catch (Exception e) {
            return false;
        }
    }

    static final String DUMP_TAG = "cusrom_logdump";

    /** logcat ke zip, sambil mengira baris dari proses lain (semak sama ada akses log penuh diberi). */
    private static boolean logcat(ZipOutputStream z, String name, String buffers) {
        String me = " " + android.os.Process.myPid() + " ";
        try {
            Process p = new ProcessBuilder("logcat", "-d", "-b", buffers, "-v", "threadtime")
                    .redirectErrorStream(true).start();
            z.putNextEntry(new ZipEntry(name));
            long n = 0;
            int other = 0;
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    byte[] b = (line + "\n").getBytes(StandardCharsets.UTF_8);
                    z.write(b);
                    n += b.length;
                    // threadtime: "MM-DD HH:MM:SS.mmm  PID  TID P TAG: ..."
                    if (line.length() > 24 && Character.isDigit(line.charAt(0))) {
                        String head = line.substring(18, Math.min(line.length(), 32)).replaceAll("\\s+", " ");
                        if (!head.startsWith(me) && !head.startsWith(me.substring(1))) other++;
                    }
                }
            }
            z.closeEntry();
            p.waitFor();
            otherLines += other;
            return n > 0 && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Jalankan arahan dan tulis keluarannya ke satu entri zip. false jika tiada keluaran. */
    private static boolean cmd(ZipOutputStream z, String name, String... argv) {
        try {
            Process p = new ProcessBuilder(argv).redirectErrorStream(true).start();
            z.putNextEntry(new ZipEntry(name));
            long n = 0;
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[65536];
                int r;
                while ((r = in.read(b)) > 0) { z.write(b, 0, r); n += r; }
            }
            z.closeEntry();
            p.waitFor();
            return n > 0 && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Penyedia fail baca-sahaja untuk zip log (tidak dieksport; capaian melalui geran URI). */
    public static final class Provider extends ContentProvider {
        @Override public boolean onCreate() { return true; }

        private File file(Uri u) throws FileNotFoundException {
            String n = u.getLastPathSegment();
            if (n == null || n.contains("/") || !n.endsWith(".zip")) throw new FileNotFoundException();
            File f = new File(dir(getContext()), n);
            if (!f.isFile()) throw new FileNotFoundException();
            return f;
        }

        @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
            return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY);
        }

        @Override public String getType(Uri u) { return "application/zip"; }

        @Override public Cursor query(Uri u, String[] proj, String sel, String[] args, String order) {
            File f;
            try { f = file(u); } catch (FileNotFoundException e) { return null; }
            MatrixCursor m = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            m.addRow(new Object[]{f.getName(), f.length()});
            return m;
        }

        @Override public Uri insert(Uri u, ContentValues v) { return null; }
        @Override public int delete(Uri u, String s, String[] a) { return 0; }
        @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
    }

    /** Sokongan kecerahan lampu suluh (HAL kamera & LED kernel) untuk menilai ciri lampu suluh boleh laras. */
    private static String torchInfo(android.content.Context c) {
        StringBuilder b = new StringBuilder("torch:");
        try {
            android.hardware.camera2.CameraManager cm = c.getSystemService(android.hardware.camera2.CameraManager.class);
            for (String id : cm.getCameraIdList()) {
                android.hardware.camera2.CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                if (!Boolean.TRUE.equals(ch.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE))) continue;
                b.append(" cam").append(id).append(" max=")
                        .append(ch.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL))
                        .append(" def=")
                        .append(ch.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_STRENGTH_DEFAULT_LEVEL));
            }
        } catch (Throwable t) { b.append(" ralat ").append(t.getClass().getSimpleName()); }
        String[] leds = new java.io.File("/sys/class/leds").list();
        b.append(" · leds: ").append(leds == null ? "-" : String.join(",", leds));
        b.append(" · pwm: ").append(my.cusrom.assistant.about.ContributorsActivity.prop("ro.cusrom.torch_pwm"));
        String ks = android.provider.Settings.Global.getString(c.getContentResolver(), "cusrom_torch_kstate");
        b.append(" · kernel: ").append(ks == null ? "-" : ks);
        b.append("\nskrin: ").append(android.provider.Settings.Global.getString(c.getContentResolver(), "cusrom_hz_state"));
        return b.toString();
    }
}
