package my.cusrom.files;

import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;
import android.util.Log;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Storan, ringkasan kategori (MediaStore) dan tong "Baru dipadam". */
final class Storan {
    static final String SAMPAH = ".CusRomSampah";
    static final long HARI = 86_400_000L;

    static final class Vol {
        String root, name;
        boolean dalaman;
        long total, free;
    }

    /** saiz ikut F.type; muat = folder muat turun. */
    static final class Ringkas {
        final long[] saiz = new long[8];
        long muat;
        final List<F> terkini = new ArrayList<>();
    }

    private Storan() { }

    static List<Vol> semua(Context c) {
        List<Vol> o = new ArrayList<>();
        for (StorageVolume v : c.getSystemService(StorageManager.class).getStorageVolumes()) {
            File d = v.getDirectory();
            if (d == null || !Environment.MEDIA_MOUNTED.equals(v.getState())) continue;
            Vol x = new Vol();
            x.root = d.getPath();
            x.dalaman = v.isPrimary();
            String s = v.getDescription(c);
            x.name = x.dalaman ? c.getString(R.string.internal) : s != null && !s.isEmpty() ? s : c.getString(R.string.sd);
            x.total = d.getTotalSpace();
            x.free = d.getUsableSpace();
            if (x.dalaman) try { x.total = c.getSystemService(StorageStatsManager.class).getTotalBytes(StorageManager.UUID_DEFAULT); } catch (Exception ignored) { }
            if (x.dalaman) o.add(0, x); else o.add(x);
        }
        return o;
    }

    static String muatTurun() { return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).getPath(); }

    /** type < 0 = semua (ringkasan); selainnya senarai kategori itu dimasukkan ke dalam `out`, terbaharu dahulu. */
    static Ringkas media(Context c, int type, List<F> out) {
        Ringkas r = new Ringkas();
        Uri u = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
        String muat = muatTurun() + "/";
        try (Cursor q = c.getContentResolver().query(u, new String[]{"_data", "_size", "date_modified"}, "mime_type IS NOT NULL", null, "date_modified DESC")) {
            while (q != null && q.moveToNext()) {
                String p = q.getString(0);
                if (p == null || p.contains("/.") || p.contains("/Android/")) continue;
                F f = new F(p, false, q.getLong(1), q.getLong(2) * 1000);
                r.saiz[f.type] += f.size;
                if (p.startsWith(muat)) r.muat += f.size;
                if (r.terkini.size() < 12) r.terkini.add(f);
                if (f.type == type) out.add(f);
            }
        } catch (RuntimeException e) { Log.w(Tugas.TAG, "media", e); }
        return r;
    }

    // ------------------------------------------------------------------ baru dipadam
    static final class Buang {
        File folder;
        F f;
        String asal;
        long bila;
    }

    /** Namakan semula ke tong pada storan yang sama. Pulang yang tidak berjaya. */
    static List<F> buang(Context c, List<F> fs) {
        List<F> gagal = new ArrayList<>();
        List<Vol> vs = semua(c);
        int n = 0;
        for (F f : fs) {
            File d = null;
            for (Vol v : vs) if (f.path.startsWith(v.root + "/")) d = new File(v.root, SAMPAH + "/" + System.currentTimeMillis() + "-" + n++);
            boolean ok = false;
            if (d != null && d.mkdirs()) {
                try {
                    // laluan asal ditulis dahulu: item dalam tong sentiasa boleh dipulihkan
                    Files.write(new File(d, "asal").toPath(), f.path.getBytes(StandardCharsets.UTF_8));
                    File isi = new File(d, "isi");
                    ok = isi.mkdir() && new File(f.path).renameTo(new File(isi, f.name));
                } catch (Exception e) { Log.w(Tugas.TAG, "buang", e); }
                if (!ok) { new File(d, "asal").delete(); new File(d, "isi").delete(); d.delete(); }
            }
            if (!ok) gagal.add(f);
        }
        return gagal;
    }

    static List<Buang> tong(Context c) {
        List<Buang> o = new ArrayList<>();
        for (Vol v : semua(c)) {
            File[] l = new File(v.root, SAMPAH).listFiles();
            if (l != null) for (File d : l) {
                try {
                    File[] isi = new File(d, "isi").listFiles();
                    if (isi == null || isi.length == 0) continue;
                    Buang b = new Buang();
                    b.folder = d;
                    b.bila = Long.parseLong(d.getName().split("-")[0]);
                    b.asal = new String(Files.readAllBytes(new File(d, "asal").toPath()), StandardCharsets.UTF_8);
                    b.f = new F(isi[0].getPath(), isi[0].isDirectory(), isi[0].length(), isi[0].lastModified());
                    o.add(b);
                } catch (Exception e) { Log.w(Tugas.TAG, "tong " + d, e); }
            }
        }
        o.sort((a, b) -> Long.compare(b.bila, a.bila));
        return o;
    }

    static boolean pulih(Buang b) {
        File t = new File(b.asal);
        if (t.getParentFile() == null || !(t.getParentFile().isDirectory() || t.getParentFile().mkdirs())) return false;
        int dot = b.f.dir ? -1 : t.getName().lastIndexOf('.');
        String n = dot > 0 ? t.getName().substring(0, dot) : t.getName(), e = dot > 0 ? t.getName().substring(dot) : "";
        for (int i = 1; t.exists(); i++) t = new File(t.getParentFile(), n + " (" + i + ")" + e);
        if (!new File(b.f.path).renameTo(t)) return false;
        new File(b.folder, "asal").delete();
        new File(b.folder, "isi").delete();
        b.folder.delete();
        return true;
    }

    /** Folder tong yang melebihi 30 hari. */
    static List<String> tamat(Context c) {
        List<String> o = new ArrayList<>();
        for (Buang b : tong(c)) if (System.currentTimeMillis() - b.bila > 30 * HARI) o.add(b.folder.getPath());
        return o;
    }
}
