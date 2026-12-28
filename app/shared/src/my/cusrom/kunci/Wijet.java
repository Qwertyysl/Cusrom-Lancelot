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
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;

/**
 * Widget skrin kunci: baris bulat di bawah jam dan kad di atas ikon notifikasi. Seperti Muka, kelas yang sama dipakai oleh
 * editor dan SystemUI. Ia hanya melukis: sentuhan terus kepada skrin kunci. Benda yang tiada datanya tidak dipaparkan.
 */
public final class Wijet extends View {
    public static final int BATERI = 1, PENGGERA = 2, ACARA = 4, SEKAT = 8, STORAN = 16, RAM = 32;
    public static final int[] SEMUA = {BATERI, PENGGERA, ACARA, SEKAT, STORAN, RAM};
    /** Nama rentetan (dan sebahagian ikon) dalam sumber Assistant, ikut susunan SEMUA. */
    public static final String[] NAMA = {"kw_bateri", "kw_penggera", "kw_acara", "kw_sekat", "kw_storan", "kw_ram"};
    public static final int MAKS_BULAT = 4, MAKS_KAD = 3;
    private static final String PAKEJ = "my.cusrom.assistant";
    private static final long MASUK = 520;

    /** Pilihan pengguna. */
    public static final class Pilihan {
        public boolean bulat = true, kad = true;
        /** Asal: tiada maklumat berulang antara bulatan dan kad. */
        public int isiBulat = PENGGERA | STORAN | RAM, isiKad = ACARA | BATERI | SEKAT;

        public Bundle ke() {
            Bundle b = new Bundle();
            b.putBoolean("bulat", bulat);
            b.putBoolean("kad", kad);
            b.putInt("isiBulat", isiBulat);
            b.putInt("isiKad", isiKad);
            return b;
        }

        public static Pilihan dari(Bundle b) {
            Pilihan p = new Pilihan();
            if (b == null) return p;
            p.bulat = b.getBoolean("bulat", true);
            p.kad = b.getBoolean("kad", true);
            p.isiBulat = b.getInt("isiBulat", p.isiBulat) & 63;
            p.isiKad = b.getInt("isiKad", p.isiKad) & 63;
            return p;
        }

        public Pilihan salin() { return dari(ke()); }
        public boolean sama(Pilihan q) { return bulat == q.bulat && kad == q.kad && isiBulat == q.isiBulat && isiKad == q.isiKad; }
    }

    private final Context asal;
    private Context sumber;
    private final TextPaint tebal = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG), nipis = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint cat = new Paint(Paint.ANTI_ALIAS_FLAG), cincin = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF(), jam = new RectF();
    private final HashMap<String, Drawable> ikon = new HashMap<>();
    private final ArrayList<Integer> bulat = new ArrayList<>(), separuh = new ArrayList<>();
    private Pilihan pilih = new Pilihan();
    private Bundle d = new Bundle();
    private boolean contoh, landskap, rosak, acaraKad, bulatIkutKad, adaBulat;
    private float dasar, tengahKad, lebarKad, u, bulatX, bulatY, bulatD, bulatJ, kadX, kadY, kadW, kadT, naik;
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

    /** Tepi bawah baris bulat jika ia di bawah jam; 0 jika tidak. */
    public float bawahBulat() { return adaBulat && !bulatIkutKad && bulatY > jam.top ? bulatY + bulatD : 0; }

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

    private boolean ada(int apa) {
        if (contoh) return true;
        switch (apa) {
            case BATERI: return d.getInt("bateri", -1) >= 0;
            case PENGGERA: return d.getLong("penggera") > System.currentTimeMillis();
            case ACARA: return d.getLong("acara_tamat") > System.currentTimeMillis();
            case SEKAT: return d.getLong("sekat", -1) >= 0;
            case STORAN: return d.getLong("storan_semua") > 0;
            default: return d.getLong("ram_semua") > 0;
        }
    }

    /** Data yang boleh dibaca oleh mana-mana proses. Panggil di luar thread utama. */
    public static void tempatan(Context c, Bundle b) {
        Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i != null) {
            int s = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
            boolean cas = s == BatteryManager.BATTERY_STATUS_CHARGING || s == BatteryManager.BATTERY_STATUS_FULL;
            b.putInt("bateri", i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)));
            b.putBoolean("cas", cas);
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
        bulat.clear();
        separuh.clear();
        acaraKad = false;
        if (pilih.bulat) for (int i : SEMUA) if ((pilih.isiBulat & i) != 0 && bulat.size() < MAKS_BULAT && ada(i)) bulat.add(i);
        if (pilih.kad) {
            acaraKad = (pilih.isiKad & ACARA) != 0 && ada(ACARA);
            for (int i : SEMUA) if (i != ACARA && (pilih.isiKad & i) != 0 && separuh.size() < 2 && ada(i)) separuh.add(i);
        }
        bulatD = (landskap ? 50 : 64) * u;
        bulatJ = (landskap ? 8 : 12) * u;
        kadW = landskap ? Math.min(lebarKad, 330 * u) : w - 32 * u;
        kadX = (landskap ? tengahKad : w / 2f) - kadW / 2;
        adaBulat = !bulat.isEmpty();
        bulatIkutKad = false;
        float lebar = bulat.size() * bulatD + (bulat.size() - 1) * bulatJ;
        bulatX = Math.max(w * 0.03f, Math.min(w * 0.97f - lebar, (landskap ? jam.centerX() : w / 2f) - lebar / 2));
        bulatY = jam.bottom + 14 * u;
        kadT = tinggiKad();
        if (landskap) {
            kadY = 46 * u;
            if (kadY + kadT > dasar) buangBaris();
            // jam dua baris memenuhi tinggi skrin: bulatan pindah ke bawah kad di sebelah kanan
            if (adaBulat && bulatY + bulatD > h - 24 * u) {
                bulatIkutKad = true;
                bulatY = kadY + kadT + (kadT > 0 ? 10 * u : 0);
                bulatX = tengahKad - lebar / 2;
                if (bulatY + bulatD > dasar) adaBulat = false;
            }
        } else {
            // jam boleh ditarik ke mana-mana: kad acara mengalah dahulu, kemudian semua kad, kemudian bulatan naik ke atas jam
            kadY = dasar - kadT;
            boolean atas = false;
            if (adaBulat && bulatY + bulatD > (kadT > 0 ? kadY - 10 * u : dasar)) {
                float y = jam.top - bulatD - 12 * u;
                if (y > 40 * u) { bulatY = y; atas = true; }
            }
            float had = adaBulat && !atas ? bulatY + bulatD + 10 * u : jam.bottom + 10 * u;
            while (kadT > 0 && kadY < had) { buangBaris(); kadY = dasar - kadT; }
            if (adaBulat && !atas && bulatY + bulatD > dasar) adaBulat = false;
        }
        invalidate();
    }

    private float tinggiKad() {
        float a = acaraKad ? 60 * u : 0, b = separuh.isEmpty() ? 0 : 68 * u;
        return a + b + (a > 0 && b > 0 ? 10 * u : 0);
    }

    private void buangBaris() {
        if (acaraKad && !separuh.isEmpty()) acaraKad = false;
        else { acaraKad = false; separuh.clear(); }
        kadT = tinggiKad();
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
        float turun = had(naik), pudarKad = 1 - had(turun * 1.7f);
        if (adaBulat) {
            float ikut = bulatIkutKad ? pudarKad : 1f;
            for (int i = 0; i < bulat.size() && ikut > 0.01f; i++) {
                float m = lembut((t - 60 * i) / (float) MASUK), x = bulatX + i * (bulatD + bulatJ), y = bulatY + (1 - m) * 14 * u;
                int s = lapis(c, x, y, x + bulatD, y + bulatD, m * ikut);
                bulatan(c, bulat.get(i), x + bulatD / 2, y + bulatD / 2, bulatD / 2);
                c.restoreToCount(s);
            }
        }
        if (kadT > 0 && pudarKad > 0.01f) {
            float m = lembut((t - 120) / (float) MASUK), y = kadY + (1 - m) * 22 * u + turun * 46 * u;
            int s = lapis(c, kadX, y, kadX + kadW, y + kadT, m * pudarKad);
            // potret: acara di atas dua kad kecil; landskap: sebaliknya
            float ya = landskap && !separuh.isEmpty() ? y + 78 * u : y;
            if (acaraKad) acara(c, kadX, ya, kadW, 60 * u);
            if (acaraKad && ya == y) y += 70 * u;
            float sw = separuh.size() == 2 ? (kadW - 10 * u) / 2 : kadW;
            for (int i = 0; i < separuh.size(); i++) kad(c, separuh.get(i), kadX + i * (sw + 10 * u), y, sw, 68 * u);
            c.restoreToCount(s);
        }
        if (t < MASUK + 60 * MAKS_BULAT) postInvalidateOnAnimation();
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

    private float pecah(int apa) {
        switch (apa) {
            case BATERI: return Math.max(0, d.getInt("bateri")) / 100f;
            case STORAN: return bahagi("storan");
            case RAM: return bahagi("ram");
            default: return -1;
        }
    }

    private float bahagi(String k) { long s = d.getLong(k + "_semua"); return s <= 0 ? 0 : 1 - d.getLong(k + "_bebas") / (float) s; }

    private String peratus(float v) { return NumberFormat.getPercentInstance(bahasa()).format(Math.round(v * 100) / 100.0); }

    private static String ikonBagi(int apa) {
        switch (apa) {
            case BATERI: return "ic_m_battery";
            case PENGGERA: return "ic_m_alarm";
            case SEKAT: return "ic_m_shield";
            case STORAN: return "ic_m_storage";
            default: return "ic_m_memory";
        }
    }

    private void bulatan(Canvas c, int apa, float cx, float cy, float j) {
        cat.setColor(bulatLatar);
        c.drawCircle(cx, cy, j, cat);
        float k = j / 32, dalam = j * 1.62f, nilai = pecah(apa);
        if (nilai >= 0) lingkar(c, cx, cy, j - 5 * k, 4 * k, nilai, bulatAksen, 0x30FFFFFF);
        if (apa == ACARA) {
            teks(c, tebal, waktu(d.getLong("acara_mula"), true), cx, cy + 2 * k, 17 * k, dalam, 0xFFFFFFFF, Paint.Align.CENTER);
            teks(c, nipis, tajuk(), cx, cy + 15 * k, 10 * k, dalam * 0.86f, 0xFFFFFFFF, Paint.Align.CENTER);
            return;
        }
        gambar(c, ikonBagi(apa), cx, cy - 9 * k, 18 * k, 0xFFFFFFFF);
        String s = apa == PENGGERA ? waktu(d.getLong("penggera"), true) : apa == SEKAT ? ringkas(Math.max(0, d.getLong("sekat")))
                : String.format(bahasa(), "%d", Math.round(nilai * 100));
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
        c.drawRoundRect(x + 14 * u, y + 15 * u, x + 18 * u, y + h - 15 * u, 2 * u, 2 * u, cat);
        String bila = b == 0 ? kata("kw_tiada_acara") : d.getBoolean("acara_hari") ? kata("kw_sepanjang_hari")
                : DateUtils.formatDateRange(getContext(), a, b, DateUtils.FORMAT_SHOW_TIME | (DateUtils.isToday(a) ? 0 : DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_ALL));
        teks(c, tebal, tajuk(), x + 28 * u, y + 27 * u, 15.5f * u, w - 44 * u, kadHuruf, Paint.Align.LEFT);
        teks(c, nipis, bila, x + 28 * u, y + 45 * u, 13 * u, w - 44 * u, kadSub, Paint.Align.LEFT);
    }

    private void kad(Canvas c, int apa, float x, float y, float w, float h) {
        latar(c, x, y, w, h);
        float nilai = pecah(apa), cy = y + h / 2, cx = x + 34 * u;
        int trek = kadSub & 0xFFFFFF | 0x33000000;
        if (nilai >= 0) lingkar(c, cx, cy, 19 * u, 4 * u, nilai, kadAksen, trek);
        gambar(c, apa == BATERI && d.getBoolean("cas") ? "ic_m_bolt" : ikonBagi(apa), cx, cy, (nilai >= 0 ? 18 : 26) * u, nilai >= 0 ? kadHuruf : kadAksen);
        String a, b;
        switch (apa) {
            case BATERI: {
                long t = d.getLong("baki", -1);
                boolean cas = d.getBoolean("cas");
                a = peratus(nilai);
                b = t <= 0 ? kata(cas ? "kw_mengecas" : "kw_bateri") : kata(cas ? "kw_penuh_dalam" : "kw_baki", tempoh(t));
                break;
            }
            case PENGGERA: {
                long t = d.getLong("penggera");
                a = waktu(t, false);
                b = t == 0 ? kata("kw_penggera") : DateUtils.isToday(t) ? kata("kw_penggera")
                        : DateFormat.format(DateFormat.getBestDateTimePattern(bahasa(), "EEEE"), t).toString();
                break;
            }
            case SEKAT: a = NumberFormat.getIntegerInstance(bahasa()).format(Math.max(0, d.getLong("sekat"))); b = kata("kw_sekat_hari"); break;
            default: {
                String k = apa == STORAN ? "storan" : "ram";
                a = peratus(nilai);
                b = kata("kw_bebas", android.text.format.Formatter.formatShortFileSize(sumber, d.getLong(k + "_bebas")));
            }
        }
        float tx = x + 62 * u, tw = w - 74 * u;
        teks(c, tebal, a, tx, cy - 1 * u, 17 * u, tw, kadHuruf, Paint.Align.LEFT);
        teks(c, nipis, b, tx, cy + 16 * u, 12.5f * u, tw, kadSub, Paint.Align.LEFT);
    }

    private String tempoh(long ms) {
        long m = Math.max(1, ms / 60000);
        return m < 60 ? kata("kw_minit", m) : kata("kw_jam", Math.round(m / 60f));
    }
}
