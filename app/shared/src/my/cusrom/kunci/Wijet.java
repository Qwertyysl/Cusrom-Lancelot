package my.cusrom.kunci;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.View;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Widget skrin kunci: baris bulat di bawah jam dan kad di atas ikon notifikasi. Pengguna menyusun sendiri kedua-dua senarai.
 * Seperti Muka, kelas yang sama dipakai oleh editor dan SystemUI. Ia hanya melukis: sentuhan terus kepada skrin kunci, dan
 * widget app lain ("app:pakej/kelas") hanya diberi tempat; SystemUI meletakkan paparan sebenarnya. Benda tanpa data tidak dipapar.
 *
 * Widget baharu: tambah satu baris dalam KATALOG dan isinya dalam isi(). Kunci yang tidak dikenali dilangkau, jadi susunan
 * lama atau baharu sentiasa selamat dibaca.
 */
public final class Wijet extends View {
    /** Kunci, nama rentetan, ikon, boleh jadi bulatan. */
    public static final class Jenis {
        public final String kunci, nama, ikon;
        public final boolean bulat;
        Jenis(String k, String n, String i, boolean b) { kunci = k; nama = n; ikon = i; bulat = b; }
    }

    public static final List<Jenis> KATALOG = Collections.unmodifiableList(Arrays.asList(
            new Jenis("bateri", "kw_bateri", "ic_m_battery", true),
            new Jenis("penggera", "kw_penggera", "ic_m_alarm", true),
            new Jenis("acara", "kw_acara", "ic_m_event", true),
            new Jenis("tarikh", "kw_tarikh", "ic_m_event", true),
            new Jenis("nota", "kw_nota", "ic_m_edit", false),
            new Jenis("sekat", "kw_sekat", "ic_m_shield", true),
            new Jenis("storan", "kw_storan", "ic_m_storage", true),
            new Jenis("ram", "kw_ram", "ic_m_memory", true),
            new Jenis("suhu", "kw_suhu", "ic_m_thermo", true),
            new Jenis("hidup", "kw_hidup", "ic_m_timer", true)));
    public static final String APP = "app:";
    public static final int MAKS_BULAT = 4, MAKS_KAD = 8;
    private static final String PAKEJ = "my.cusrom.assistant";
    private static final long MASUK = 520;
    private static final float TINGGI = 68, TINGGI_APP = 118;

    private static Jenis jenis(String k) {
        for (Jenis j : KATALOG) if (j.kunci.equals(k)) return j;
        return null;
    }

    /** Susunan pengguna: "kunci" atau "kunci|2" (kad selebar skrin). */
    public static final class Pilihan {
        public final ArrayList<String> bulat = new ArrayList<>(Arrays.asList("penggera", "storan", "ram"));
        public final ArrayList<String> kad = new ArrayList<>(Arrays.asList("acara|2", "bateri", "sekat"));
        public String nota = "";

        public Bundle ke() {
            Bundle b = new Bundle();
            b.putString("bulat", String.join("\n", bulat));
            b.putString("kad", String.join("\n", kad));
            b.putString("nota", nota);
            return b;
        }

        public static Pilihan dari(Bundle b) {
            Pilihan p = new Pilihan();
            if (b == null) return p;
            baca(p.bulat, b.getString("bulat"));
            baca(p.kad, b.getString("kad"));
            p.nota = b.getString("nota", "");
            return p;
        }

        private static void baca(ArrayList<String> l, String s) {
            if (s == null) return;
            l.clear();
            for (String x : s.split("\n")) if (!x.isEmpty() && l.size() < MAKS_KAD) l.add(x);
        }

        public static String kunci(String s) { return s.endsWith("|2") ? s.substring(0, s.length() - 2) : s; }
        public static boolean penuh(String s) { return s.endsWith("|2"); }

        public ArrayList<String> senarai(boolean bulatan) { return bulatan ? bulat : kad; }

        public int cari(boolean bulatan, String k) {
            ArrayList<String> l = senarai(bulatan);
            for (int i = 0; i < l.size(); i++) if (kunci(l.get(i)).equals(k)) return i;
            return -1;
        }

        public Pilihan salin() { return dari(ke()); }
        public boolean sama(Pilihan q) { return bulat.equals(q.bulat) && kad.equals(q.kad) && nota.equals(q.nota); }
    }

    /** Satu widget yang dipapar. */
    public static final class Petak {
        public final String kunci;
        public final boolean bulat;
        public final RectF r = new RectF();
        float x, y;
        Petak(String k, boolean b) { kunci = k; bulat = b; }
    }

    private final Context asal;
    private Context sumber;
    private final TextPaint tebal = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG), nipis = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint cat = new Paint(Paint.ANTI_ALIAS_FLAG), cincin = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF(), jam = new RectF();
    private final HashMap<String, Drawable> ikon = new HashMap<>();
    private final ArrayList<Petak> petak = new ArrayList<>();
    private final HashMap<String, Drawable> gambarApp = new HashMap<>();
    private final HashMap<String, String> namaApp = new HashMap<>();
    private Set<String> app = Collections.emptySet();
    private Pilihan pilih = new Pilihan();
    private Bundle d = new Bundle();
    private boolean contoh, landskap, rosak, bulatIkutKad;
    private float dasar, tengahKad, lebarKad, u, naik, seretX, seretY;
    private String seretK;
    private boolean seretBulat;
    private int versi;
    private long masukPada = -9999;
    private int kadLatar, kadHuruf, kadSub, kadAksen, bulatLatar, bulatAksen;

    /** `sumber`: konteks pakej Assistant (rentetan, ikon, fon). */
    public Wijet(Context c, Context sumber) {
        super(c);
        asal = sumber;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        cincin.setStyle(Paint.Style.STROKE);
        cincin.setStrokeCap(Paint.Cap.ROUND);
        Typeface t = Muka.huruf(sumber.getAssets(), 0, 600);
        tebal.setTypeface(t);
        nipis.setTypeface(Typeface.create(Typeface.DEFAULT, 400, false));
        tema();
    }

    // ---------------------------------------------------------------- kandungan
    public void pilihan(Pilihan p) { pilih = p; kira(); }

    /** Editor: benda tanpa data ditunjuk sebagai tempat kosong. */
    public void contoh() { contoh = true; }

    public void data(Bundle b) { d = b; kira(); }

    /** 0 = ikon notifikasi, 1 = kad notifikasi naik: kad widget turun dan pudar. */
    public void naik(float p) { if (p != naik) { naik = p; invalidate(); } }

    public void masuk() { masukPada = SystemClock.uptimeMillis(); invalidate(); }

    public boolean rosak() { return rosak; }

    /** Bertambah setiap kali susunan berubah. */
    public int versi() { return versi; }
    public List<Petak> petak() { return petak; }
    public float unit() { return u; }
    public static float pudar(float naik) { return 1 - had(had(naik) * 1.7f); }
    public float turun(float naik) { return had(naik) * 46 * u; }

    /** SystemUI: widget app lain yang berjaya dihoskan. */
    public void app(Set<String> kunci) { app = kunci; kira(); }

    /** Editor: gambar contoh widget app lain. */
    public void app(String kunci, String nama, Drawable d) { gambarApp.put(kunci, d); namaApp.put(kunci, nama); invalidate(); }

    /** Tepi bawah baris bulat jika ia di bawah jam; 0 jika tidak. */
    public float bawahBulat() {
        for (Petak p : petak) if (p.bulat) return !bulatIkutKad && p.r.top > jam.top ? p.r.bottom : 0;
        return 0;
    }

    public Petak di(float x, float y) {
        for (Petak p : petak) if (p.r.contains(x, y)) return p;
        return null;
    }

    public boolean muat(boolean bulatan, String k) {
        for (Petak p : petak) if (p.bulat == bulatan && p.kunci.equals(k)) return true;
        return false;
    }

    /** Editor: widget yang diangkat mengikut jari; null = letak. */
    public void seret(Petak p, float x, float y) {
        seretK = p == null ? null : p.kunci;
        seretBulat = p != null && p.bulat;
        seretX = x;
        seretY = y;
        invalidate();
    }

    /** `kotakJam` dan `dasar` (tepi bawah yang boleh dipakai kad) dalam piksel paparan ini; landskap: kad berpusat di `tengah`. */
    public void letak(RectF kotakJam, float dasar, float tengah, float lebar) {
        if (jam.equals(kotakJam) && Math.abs(this.dasar - dasar) < 1 && tengahKad == tengah && lebarKad == lebar && u != 0) return;
        jam.set(kotakJam);
        this.dasar = dasar;
        tengahKad = tengah;
        lebarKad = lebar;
        kira();
    }

    @Override protected void onSizeChanged(int w, int h, int a, int b) { super.onSizeChanged(w, h, a, b); kira(); }

    @Override protected void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); tema(); kira(); }

    private void tema() {
        Configuration k = getResources().getConfiguration();
        sumber = asal.createConfigurationContext(k);
        ikon.clear();
        boolean gelap = (k.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        Context c = getContext();
        kadLatar = c.getColor(gelap ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_10);
        kadHuruf = c.getColor(gelap ? android.R.color.system_neutral1_50 : android.R.color.system_neutral1_900);
        kadSub = c.getColor(gelap ? android.R.color.system_neutral2_200 : android.R.color.system_neutral2_700);
        kadAksen = c.getColor(gelap ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
        bulatLatar = c.getColor(android.R.color.system_neutral1_900);
        bulatAksen = c.getColor(android.R.color.system_accent1_200);
    }

    private String kata(String nama, Object... a) {
        int id = sumber.getResources().getIdentifier(nama, "string", PAKEJ);
        return id == 0 ? "" : sumber.getString(id, a);
    }

    private Drawable ikon(String nama) {
        return ikon.computeIfAbsent(nama, n -> {
            int id = sumber.getResources().getIdentifier(n, "drawable", PAKEJ);
            Drawable v = id == 0 ? null : sumber.getDrawable(id);
            return v == null ? new android.graphics.drawable.ColorDrawable(0) : v.mutate();
        });
    }

    private boolean ada(String k, boolean bulatan) {
        if (k.startsWith(APP)) return !bulatan && (contoh || app.contains(k));
        Jenis j = jenis(k);
        if (j == null || bulatan && !j.bulat) return false;
        if (contoh) return true;
        switch (k) {
            case "bateri": return d.getInt("bateri", -1) >= 0;
            case "penggera": return d.getLong("penggera") > System.currentTimeMillis();
            case "acara": return d.getLong("acara_tamat") > System.currentTimeMillis();
            case "sekat": return d.getLong("sekat", -1) >= 0;
            case "storan": return d.getLong("storan_semua") > 0;
            case "ram": return d.getLong("ram_semua") > 0;
            case "suhu": return d.getInt("suhu") != 0;
            case "nota": return !pilih.nota.isEmpty();
            default: return true;
        }
    }

    /** Data yang boleh dibaca oleh mana-mana proses. Panggil di luar thread utama. */
    public static void tempatan(Context c, Bundle b) {
        Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i != null) {
            int s = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
            boolean cas = (s == BatteryManager.BATTERY_STATUS_CHARGING || s == BatteryManager.BATTERY_STATUS_FULL) && i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            b.putInt("bateri", i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)));
            b.putBoolean("cas", cas);
            b.putInt("suhu", i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0));
            try {
                java.time.Duration t = cas ? null : c.getSystemService(PowerManager.class).getBatteryDischargePrediction();
                b.putLong("baki", cas ? c.getSystemService(BatteryManager.class).computeChargeTimeRemaining() : t == null ? -1 : t.toMillis());
            } catch (RuntimeException e) { Log.i("CusRomKunci", "baki bateri: " + e); }
        }
        AlarmManager.AlarmClockInfo a = c.getSystemService(AlarmManager.class).getNextAlarmClock();
        if (a != null) b.putLong("penggera", a.getTriggerTime());
        StatFs f = new StatFs(Environment.getDataDirectory().getPath());
        b.putLong("storan_semua", f.getTotalBytes());
        b.putLong("storan_bebas", f.getAvailableBytes());
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        c.getSystemService(ActivityManager.class).getMemoryInfo(m);
        b.putLong("ram_semua", m.totalMem);
        b.putLong("ram_bebas", m.availMem);
    }

    // ---------------------------------------------------------------- susun atur (unit: 1/360 sisi pendek)
    private void kira() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0 || jam.isEmpty()) return;
        landskap = w > h;
        u = Math.min(w, h) / 360f;
        ArrayList<Petak> lama = new ArrayList<>(petak), bulat = new ArrayList<>();
        ArrayList<ArrayList<Petak>> baris = new ArrayList<>();
        petak.clear();
        for (String s : pilih.bulat) {
            String k = Pilihan.kunci(s);
            if (bulat.size() < MAKS_BULAT && ada(k, true)) bulat.add(new Petak(k, true));
        }
        boolean buka = false;   // baris akhir masih ada ruang separuh
        for (String s : pilih.kad) {
            String k = Pilihan.kunci(s);
            if (!ada(k, false)) continue;
            if (Pilihan.penuh(s) || !buka) baris.add(new ArrayList<>());
            baris.get(baris.size() - 1).add(new Petak(k, false));
            buka = !Pilihan.penuh(s) && !buka;
        }
        float bulatD = (landskap ? 50 : 64) * u, bulatJ = (landskap ? 8 : 12) * u;
        float kadW = landskap ? Math.min(lebarKad, 330 * u) : w - 32 * u, kadX = (landskap ? tengahKad : w / 2f) - kadW / 2;
        float lebar = bulat.size() * bulatD + (bulat.size() - 1) * bulatJ;
        float bulatX = Math.max(w * 0.03f, Math.min(w * 0.97f - lebar, (landskap ? jam.centerX() : w / 2f) - lebar / 2));
        float bulatY = jam.bottom + 14 * u, kadY;
        bulatIkutKad = false;
        // yang terakhir dalam senarai mengalah dahulu apabila ruang tidak cukup
        if (landskap) {
            kadY = 46 * u;
            muatkan(baris, dasar - kadY);
            // jam dua baris memenuhi tinggi skrin: bulatan pindah ke bawah kad di sebelah kanan
            if (!bulat.isEmpty() && bulatY + bulatD > h - 24 * u) {
                bulatIkutKad = true;
                bulatY = kadY + tinggi(baris) + (baris.isEmpty() ? 0 : 10 * u);
                bulatX = tengahKad - lebar / 2;
                if (bulatY + bulatD > dasar) bulat.clear();
            }
        } else {
            // jam boleh ditarik ke mana-mana: tiada ruang di bawahnya, bulatan naik ke atas jam
            boolean atas = false;
            if (!bulat.isEmpty() && bulatY + bulatD > dasar - (baris.isEmpty() ? 0 : TINGGI * u + 10 * u)) {
                float y = jam.top - bulatD - 12 * u;
                if (y > 40 * u) { bulatY = y; atas = true; }
                else if (bulatY + bulatD > dasar) bulat.clear();
            }
            float had = bulat.isEmpty() || atas ? jam.bottom + 10 * u : bulatY + bulatD + 10 * u;
            muatkan(baris, dasar - had);
            kadY = dasar - tinggi(baris);
        }
        for (int i = 0; i < bulat.size(); i++) {
            float x = bulatX + i * (bulatD + bulatJ);
            bulat.get(i).r.set(x, bulatY, x + bulatD, bulatY + bulatD);
            petak.add(bulat.get(i));
        }
        for (ArrayList<Petak> b : baris) {
            float t = tinggiBaris(b), sw = b.size() == 2 ? (kadW - 10 * u) / 2 : kadW;
            for (int i = 0; i < b.size(); i++) {
                float x = kadX + i * (sw + 10 * u);
                b.get(i).r.set(x, kadY, x + sw, kadY + t);
                petak.add(b.get(i));
            }
            kadY += t + 10 * u;
        }
        for (Petak p : petak) {
            p.x = p.r.left;
            p.y = p.r.top;
            // editor: jiran bergerak ke tempat baharu, bukan melompat
            if (contoh) for (Petak q : lama) if (q.bulat == p.bulat && q.kunci.equals(p.kunci)) { p.x = q.x; p.y = q.y; }
        }
        versi++;
        invalidate();
    }

    /** Baris widget app direndahkan dahulu; jika masih tidak muat, baris terakhir mengalah. */
    private void muatkan(ArrayList<ArrayList<Petak>> baris, float ruang) {
        rapat = false;
        if (tinggi(baris) > ruang) rapat = true;
        while (!baris.isEmpty() && tinggi(baris) > ruang) baris.remove(baris.size() - 1);
    }

    private boolean rapat;
    private float tinggiBaris(ArrayList<Petak> b) {
        if (!rapat) for (Petak p : b) if (p.kunci.startsWith(APP)) return TINGGI_APP * u;
        return TINGGI * u;
    }

    private float tinggi(ArrayList<ArrayList<Petak>> baris) {
        float t = 0;
        for (ArrayList<Petak> b : baris) t += tinggiBaris(b) + 10 * u;
        return Math.max(0, t - 10 * u);
    }

    // ---------------------------------------------------------------- lukisan
    @Override protected void onDraw(Canvas c) {
        if (rosak || u == 0) return;
        int s = c.save();
        try { lukis(c); } catch (Throwable t) { Log.w("CusRomKunci", "widget", t); rosak = true; }
        c.restoreToCount(s);
    }

    private static float had(float v) { return Math.max(0f, Math.min(1f, v)); }

    private static float lembut(float x) { float y = 1 - had(x); return 1 - y * y * y; }

    private void lukis(Canvas c) {
        long t = SystemClock.uptimeMillis() - masukPada;
        float pudarKad = pudar(naik), turun = turun(naik);
        int b = 0, k = 0;
        boolean gerak = t < MASUK + 60L * petak.size() + 120;
        Petak angkat = null;
        for (Petak p : petak) {
            float ikut = p.bulat && !bulatIkutKad ? 1f : pudarKad;
            float m = lembut((t - (p.bulat ? 60 * b++ : 120 + 50 * k++)) / (float) MASUK);
            if (seretK != null && p.bulat == seretBulat && p.kunci.equals(seretK)) {
                p.x = seretX - p.r.width() / 2;
                p.y = seretY - p.r.height() / 2;
                angkat = p;
                continue;
            }
            if (p.x != p.r.left || p.y != p.r.top) {
                p.x += (p.r.left - p.x) * 0.28f;
                p.y += (p.r.top - p.y) * 0.28f;
                if (Math.abs(p.x - p.r.left) + Math.abs(p.y - p.r.top) < 1) { p.x = p.r.left; p.y = p.r.top; }
                gerak = true;
            }
            if (m * ikut > 0.01f) satu(c, p, p.y + (1 - m) * (p.bulat ? 14 : 22) * u + (p.bulat ? 0 : turun), m * ikut);
        }
        if (angkat != null) {
            c.save();
            c.scale(1.06f, 1.06f, angkat.x + angkat.r.width() / 2, angkat.y + angkat.r.height() / 2);
            satu(c, angkat, angkat.y, 0.9f);
            c.restore();
        }
        if (gerak) postInvalidateOnAnimation();
    }

    private void satu(Canvas c, Petak p, float y, float a) {
        float w = p.r.width(), h = p.r.height();
        int s = lapis(c, p.x, y, p.x + w, y + h, a);
        if (p.bulat) bulatan(c, p.kunci, p.x + w / 2, y + h / 2, w / 2);
        else if (!p.kunci.startsWith(APP)) kad(c, p.kunci, p.x, y, w, h);
        else if (contoh) contohApp(c, p.kunci, p.x, y, w, h);
        c.restoreToCount(s);
    }

    private void contohApp(Canvas c, String k, float x, float y, float w, float h) {
        // gelap: banyak widget app ditulis dengan warna putih
        cat.setColor(bulatLatar);
        c.drawRoundRect(x, y, x + w, y + h, 22 * u, 22 * u, cat);
        Drawable v = gambarApp.get(k);
        float bawah = y + h - 28 * u, atas = y + 10 * u;
        if (v != null && v.getIntrinsicWidth() > 0) {
            float s = Math.min((w - 24 * u) / v.getIntrinsicWidth(), (bawah - atas) / Math.max(1, v.getIntrinsicHeight()));
            float gw = v.getIntrinsicWidth() * s / 2, gh = v.getIntrinsicHeight() * s / 2, cx = x + w / 2, cy = (atas + bawah) / 2;
            v.setBounds(Math.round(cx - gw), Math.round(cy - gh), Math.round(cx + gw), Math.round(cy + gh));
            v.draw(c);
        }
        String n = namaApp.get(k);
        teks(c, nipis, n == null ? "" : n, x + w / 2, y + h - 11 * u, 12.5f * u, w - 24 * u, 0xFFFFFFFF, Paint.Align.CENTER);
    }

    /** Lapisan hanya semasa pudar. */
    private int lapis(Canvas c, float x, float y, float x2, float y2, float a) {
        return a > 0.995f ? c.save() : c.saveLayerAlpha(x - u, y - u, x2 + u, y2 + u, Math.round(255 * a));
    }

    private void gambar(Canvas c, String nama, float cx, float cy, float s, int warna) {
        Drawable v = ikon(nama);
        v.setTint(warna);
        v.setBounds(Math.round(cx - s / 2), Math.round(cy - s / 2), Math.round(cx + s / 2), Math.round(cy + s / 2));
        v.draw(c);
    }

    private void teks(Canvas c, TextPaint p, String s, float x, float y, float saiz, float lebar, int warna, Paint.Align a) {
        p.setTextSize(saiz);
        // tengah: kecilkan sebelum memotong
        if (a == Paint.Align.CENTER) { float w = p.measureText(s); if (w > lebar) p.setTextSize(Math.max(saiz * 0.72f, saiz * lebar / w)); }
        p.setColor(warna);
        p.setTextAlign(a);
        c.drawText(TextUtils.ellipsize(s, p, lebar, TextUtils.TruncateAt.END).toString(), x, y, p);
    }

    private void lingkar(Canvas c, float cx, float cy, float j, float tebalnya, float nilai, int warna, int trek) {
        cincin.setStrokeWidth(tebalnya);
        cincin.setColor(trek);
        c.drawCircle(cx, cy, j, cincin);
        cincin.setColor(warna);
        r.set(cx - j, cy - j, cx + j, cy + j);
        if (nilai > 0.004f) c.drawArc(r, -90, 360 * had(nilai), false, cincin);
    }

    private Locale bahasa() { return getResources().getConfiguration().getLocales().get(0); }

    private String waktu(long t, boolean pendek) {
        if (t <= 0) return "--:--";
        if (!pendek) return DateFormat.getTimeFormat(getContext()).format(new Date(t));
        return DateFormat.format(DateFormat.is24HourFormat(getContext()) ? "HH:mm" : "h:mm", t).toString();
    }

    private float pecah(String apa) {
        switch (apa) {
            case "bateri": return Math.max(0, d.getInt("bateri")) / 100f;
            case "storan": case "ram": return bahagi(apa);
            default: return -1;
        }
    }

    private float bahagi(String k) { long s = d.getLong(k + "_semua"); return s <= 0 ? 0 : 1 - d.getLong(k + "_bebas") / (float) s; }

    private String peratus(float v) { return NumberFormat.getPercentInstance(bahasa()).format(Math.round(v * 100) / 100.0); }

    private String derajat() { return String.format(bahasa(), "%d\u00b0", Math.round(d.getInt("suhu") / 10f)); }

    private void bulatan(Canvas c, String apa, float cx, float cy, float j) {
        cat.setColor(bulatLatar);
        c.drawCircle(cx, cy, j, cat);
        float k = j / 32, dalam = j * 1.62f, nilai = pecah(apa);
        if (nilai >= 0) lingkar(c, cx, cy, j - 5 * k, 4 * k, nilai, bulatAksen, 0x30FFFFFF);
        boolean tarikh = apa.equals("tarikh");
        if (tarikh || apa.equals("acara")) {
            long kini = System.currentTimeMillis();
            teks(c, tebal, tarikh ? DateFormat.format("d", kini).toString() : waktu(d.getLong("acara_mula"), true), cx, cy + 2 * k, (tarikh ? 21 : 17) * k, dalam, 0xFFFFFFFF, Paint.Align.CENTER);
            teks(c, nipis, tarikh ? DateFormat.format("EEE", kini).toString() : tajuk(), cx, cy + 15 * k, (tarikh ? 11.5f : 10) * k, dalam * 0.86f, 0xFFFFFFFF, Paint.Align.CENTER);
            return;
        }
        gambar(c, jenis(apa).ikon, cx, cy - 9 * k, 18 * k, 0xFFFFFFFF);
        String s;
        switch (apa) {
            case "penggera": s = waktu(d.getLong("penggera"), true); break;
            case "sekat": s = ringkas(Math.max(0, d.getLong("sekat"))); break;
            case "suhu": s = derajat(); break;
            case "hidup": s = tempoh(SystemClock.elapsedRealtime()); break;
            default: s = String.format(bahasa(), "%d", Math.round(nilai * 100));
        }
        teks(c, tebal, s, cx, cy + 15 * k, 15 * k, dalam * (nilai >= 0 ? 0.8f : 0.92f), 0xFFFFFFFF, Paint.Align.CENTER);
    }

    private String ringkas(long n) {
        return n < 1000 ? String.format(bahasa(), "%d", n)
                : android.icu.text.CompactDecimalFormat.getInstance(bahasa(), android.icu.text.CompactDecimalFormat.CompactStyle.SHORT).format(n);
    }

    /** Tajuk disorok (oleh penghantar data) jika kandungan sulit tidak dibenarkan di skrin kunci. */
    private String tajuk() { String s = d.getString("acara"); return TextUtils.isEmpty(s) ? kata("kw_acara") : s; }

    private void latar(Canvas c, float x, float y, float w, float h) {
        cat.setColor(kadLatar);
        c.drawRoundRect(x, y, x + w, y + h, 22 * u, 22 * u, cat);
    }

    private void acara(Canvas c, float x, float y, float w, float h) {
        latar(c, x, y, w, h);
        long a = d.getLong("acara_mula"), b = d.getLong("acara_tamat");
        cat.setColor(kadAksen);
        c.drawRoundRect(x + 14 * u, y + 17 * u, x + 18 * u, y + h - 17 * u, 2 * u, 2 * u, cat);
        String bila = b == 0 ? kata("kw_tiada_acara") : d.getBoolean("acara_hari") ? kata("kw_sepanjang_hari")
                : DateUtils.formatDateRange(getContext(), a, b, DateUtils.FORMAT_SHOW_TIME | (DateUtils.isToday(a) ? 0 : DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_ALL));
        teks(c, tebal, tajuk(), x + 28 * u, y + h / 2 - 3 * u, 15.5f * u, w - 44 * u, kadHuruf, Paint.Align.LEFT);
        teks(c, nipis, bila, x + 28 * u, y + h / 2 + 15 * u, 13 * u, w - 44 * u, kadSub, Paint.Align.LEFT);
    }

    private void kad(Canvas c, String apa, float x, float y, float w, float h) {
        if (apa.equals("acara")) { acara(c, x, y, w, h); return; }
        latar(c, x, y, w, h);
        if (apa.equals("nota")) { nota(c, x, y, w, h); return; }
        float nilai = pecah(apa), cy = y + h / 2, cx = x + 34 * u;
        int trek = kadSub & 0xFFFFFF | 0x33000000;
        if (nilai >= 0) lingkar(c, cx, cy, 19 * u, 4 * u, nilai, kadAksen, trek);
        gambar(c, apa.equals("bateri") && d.getBoolean("cas") ? "ic_m_bolt" : jenis(apa).ikon, cx, cy, (nilai >= 0 ? 18 : 26) * u, nilai >= 0 ? kadHuruf : kadAksen);
        String a, b;
        switch (apa) {
            case "bateri": {
                long t = d.getLong("baki", -1);
                boolean cas = d.getBoolean("cas");
                a = peratus(nilai);
                b = t <= 0 ? kata(cas ? "kw_mengecas" : "kw_bateri") : kata(cas ? "kw_penuh_dalam" : "kw_baki", tempoh(t));
                break;
            }
            case "penggera": {
                long t = d.getLong("penggera");
                a = waktu(t, false);
                b = t == 0 || DateUtils.isToday(t) ? kata("kw_penggera") : hari(t, "EEEE");
                break;
            }
            case "tarikh": a = hari(System.currentTimeMillis(), "dMMMM"); b = hari(System.currentTimeMillis(), "EEEE"); break;
            case "sekat": a = NumberFormat.getIntegerInstance(bahasa()).format(Math.max(0, d.getLong("sekat"))); b = kata("kw_sekat_hari"); break;
            case "suhu": a = derajat() + "C"; b = kata("kw_suhu"); break;
            case "hidup": a = tempoh(SystemClock.elapsedRealtime()); b = kata("kw_hidup_sub"); break;
            default:
                a = peratus(nilai);
                b = kata("kw_bebas", android.text.format.Formatter.formatShortFileSize(sumber, d.getLong(apa + "_bebas")));
        }
        float tx = x + 62 * u, tw = w - 74 * u;
        teks(c, tebal, a, tx, cy - 1 * u, 17 * u, tw, kadHuruf, Paint.Align.LEFT);
        teks(c, nipis, b, tx, cy + 16 * u, 12.5f * u, tw, kadSub, Paint.Align.LEFT);
    }

    private String hari(long t, String corak) { return DateFormat.format(DateFormat.getBestDateTimePattern(bahasa(), corak), t).toString(); }

    private void nota(Canvas c, float x, float y, float w, float h) {
        nipis.setTextSize(14.5f * u);
        nipis.setColor(kadHuruf);
        nipis.setTextAlign(Paint.Align.LEFT);
        String s = pilih.nota.isEmpty() ? kata("kw_nota") : pilih.nota;
        android.text.StaticLayout l = android.text.StaticLayout.Builder.obtain(s, 0, s.length(), nipis, Math.max(1, Math.round(w - 32 * u)))
                .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build();
        c.save();
        c.translate(x + 16 * u, y + (h - l.getHeight()) / 2);
        l.draw(c);
        c.restore();
    }

    private String tempoh(long ms) {
        long m = Math.max(1, ms / 60000);
        return m < 60 ? kata("kw_minit", m) : m < 48 * 60 ? kata("kw_jam", Math.round(m / 60f)) : kata("kw_hari", Math.round(m / 1440f));
    }
}
