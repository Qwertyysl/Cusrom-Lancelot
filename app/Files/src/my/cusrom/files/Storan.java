package my.cusrom.files;

import android.app.usage.StorageStatsManager;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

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
        /** saiz dan muat sudah dikira. */
        boolean siap;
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

    private static final Uri SEMUA = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
    private static final String NYATA = "mime_type IS NOT NULL AND _data NOT LIKE '%/.%' AND _data NOT LIKE '%/Android/%'";

    /** Fail terkini sahaja: had diberi kepada pangkalan data, jadi tidak bergantung pada bilangan fail. */
    static List<F> terkini(Context c) {
        List<F> o = new ArrayList<>();
        Bundle a = new Bundle();
        a.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, NYATA);
        a.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "date_modified DESC");
        a.putInt(ContentResolver.QUERY_ARG_LIMIT, 12);
        try (Cursor q = c.getContentResolver().query(SEMUA, new String[]{"_data", "_size", "date_modified"}, a, null)) {
            while (q != null && q.moveToNext() && o.size() < 12) o.add(new F(q.getString(0), false, q.getLong(1), q.getLong(2) * 1000));
        } catch (RuntimeException e) { Log.w(Tugas.TAG, "terkini", e); }
        return o;
    }

    /** Jumlah saiz setiap kategori dan folder muat turun; false = dihentikan atau gagal. */
    static boolean jumlah(Context c, Ringkas r, BooleanSupplier henti) {
        String muat = muatTurun() + "/";
        try (Cursor q = c.getContentResolver().query(SEMUA, new String[]{"_data", "_size"}, NYATA, null, null)) {
            if (q == null) return false;
            while (q.moveToNext()) {
                if ((q.getPosition() & 255) == 0 && henti.getAsBoolean()) return false;
                String p = q.getString(0);
                long s = q.getLong(1);
                r.saiz[F.type(p.substring(p.lastIndexOf('/') + 1))] += s;
                if (p.startsWith(muat)) r.muat += s;
            }
            return true;
        } catch (RuntimeException e) { Log.w(Tugas.TAG, "jumlah", e); return false; }
    }

    /** Satu kategori, terbaharu dahulu. `awal` menerima skrin pertama sebelum selebihnya dibaca. */
    static List<F> kategori(Context c, int type, BooleanSupplier henti, Consumer<List<F>> awal) {
        List<F> o = new ArrayList<>();
        String t = type == F.IMG ? "1" : type == F.AUD ? "2" : type == F.VID ? "3" : null;
        String jenis = t == null ? " AND media_type NOT IN (1,2,3)"
                : " AND (media_type=" + t + " OR mime_type LIKE '" + (type == F.IMG ? "image" : type == F.AUD ? "audio" : "video") + "/%')";
        try (Cursor q = c.getContentResolver().query(SEMUA, new String[]{"_data", "_size", "date_modified"}, NYATA + jenis, null, "date_modified DESC")) {
            while (q != null && q.moveToNext()) {
                if ((q.getPosition() & 255) == 0 && henti.getAsBoolean()) break;
                F f = new F(q.getString(0), false, q.getLong(1), q.getLong(2) * 1000);
                if (f.type != type) continue;
                o.add(f);
                if (o.size() == 40) awal.accept(new ArrayList<>(o));
            }
        } catch (RuntimeException e) { Log.w(Tugas.TAG, "kategori", e); }
        return o;
    }

    // ------------------------------------------------------------------ laman utama dari bukaan lepas
    static String simpan(List<Vol> vol, Ringkas r) {
        try {
            JSONArray vs = new JSONArray(), fs = new JSONArray(), z = new JSONArray();
            for (Vol v : vol) vs.put(new JSONArray().put(v.root).put(v.name).put(v.dalaman).put(v.total).put(v.free));
            for (F f : r.terkini) fs.put(new JSONArray().put(f.path).put(f.size).put(f.time));
            for (long s : r.saiz) z.put(s);
            return new JSONObject().put("v", vs).put("f", fs).put("s", z).put("m", r.muat).toString();
        } catch (JSONException e) { return ""; }
    }

    static Ringkas buka(String j, List<Vol> vol) {
        if (j.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(j);
            JSONArray vs = o.getJSONArray("v"), fs = o.getJSONArray("f"), z = o.getJSONArray("s");
            Ringkas r = new Ringkas();
            List<Vol> l = new ArrayList<>();
            for (int i = 0; i < vs.length(); i++) {
                JSONArray a = vs.getJSONArray(i);
                Vol v = new Vol();
                v.root = a.getString(0);
                v.name = a.getString(1);
                v.dalaman = a.getBoolean(2);
                v.total = a.getLong(3);
                v.free = a.getLong(4);
                l.add(v);
            }
            for (int i = 0; i < fs.length(); i++) { JSONArray a = fs.getJSONArray(i); r.terkini.add(new F(a.getString(0), false, a.getLong(1), a.getLong(2))); }
            for (int i = 0; i < r.saiz.length; i++) r.saiz[i] = z.getLong(i);
            r.muat = o.getLong("m");
            r.siap = true;
            vol.addAll(l);
            return r;
        } catch (JSONException e) { return null; }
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
