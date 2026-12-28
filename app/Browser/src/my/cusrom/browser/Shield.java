package my.cusrom.browser;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;

/**
 * Senarai penapis: EasyList, EasyPrivacy, uBlock, AdGuard Mobile, ABPindo (iklan & penjejak) dan senarai hos dewasa. Dimuat turun
 * semasa digunakan (tidak dibundel dalam APK), disimpan setempat, dikemas kini setiap minggu.
 * Senarai benih kecil terbina dalam melindungi sebelum muat turun pertama selesai.
 */
final class Shield {
    static final String[][] ADS = {
        {"easylist", "https://easylist.to/easylist/easylist.txt"},
        {"easyprivacy", "https://easylist.to/easylist/easyprivacy.txt"},
        // uBlock Origin: iklan & penjejak yang tiada dalam EasyList (peraturan $redirect dll.)
        {"ubo", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt"},
        {"ubo-privacy", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt"},
        // AdGuard Mobile Ads: rangkaian iklan app/laman mudah alih
        {"adguard-mobile", "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_11_Mobile/filter.txt"},
        // ABPindo: laman Malaysia & Indonesia
        {"abpindo", "https://raw.githubusercontent.com/ABPindo/indonesianadblockrules/master/subscriptions/abpindo.txt"},
        // StevenBlack unified hosts (adware + malware): hos iklan/penjejak yang tiada peraturan ||hos^
        // dalam senarai ABP; sama jenis liputan dengan DNS peribadi penyekat iklan.
        {"hosts", "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"},
    };
    static final String[][] ADULT = {
        {"adult", "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts"},
    };
    static final long WEEK = 7L * 24 * 3600 * 1000;
    /** Senarai dianggap lapuk selepas sehari; semakan bila Browser dibuka paling kerap sejam sekali. */
    static final long DAY = 24L * 3600 * 1000, OPEN_CHECK = 3600L * 1000;
    private static final long MAX_BYTES = 12L * 1024 * 1024;

    // Benih: rangkaian iklan/penjejak utama + titik hujung iklan YouTube (ditulis sendiri).
    private static final String SEED_ADS = String.join("\n",
            "||doubleclick.net^", "||googlesyndication.com^", "||googleadservices.com^",
            "||adservice.google.com^", "||google-analytics.com^", "||googletagmanager.com^",
            "||googletagservices.com^", "||amazon-adsystem.com^", "||adnxs.com^", "||taboola.com^",
            "||outbrain.com^", "||criteo.com^", "||criteo.net^", "||scorecardresearch.com^",
            "||quantserve.com^", "||adsrvr.org^", "||pubmatic.com^", "||rubiconproject.com^",
            "||openx.net^", "||moatads.com^", "||smartadserver.com^", "||adform.net^", "||mgid.com^",
            "||propellerads.com^", "||popads.net^", "||popcash.net^", "||exoclick.com^",
            "||onclickads.net^", "||hotjar.com^", "||app-measurement.com^", "||adcolony.com^",
            "||unityads.unity3d.com^", "||applovin.com^", "||inmobi.com^", "||yandexadexchange.net^",
            "||youtube.com/api/stats/ads^", "||youtube.com/pagead/", "||youtube.com/ptracking^",
            "||youtube.com/get_midroll_", "||youtube.com/youtubei/v1/log_event");
    private static final String SEED_ADULT = String.join("\n",
            "0.0.0.0 pornhub.com", "0.0.0.0 xvideos.com", "0.0.0.0 xnxx.com", "0.0.0.0 xhamster.com",
            "0.0.0.0 redtube.com", "0.0.0.0 youporn.com", "0.0.0.0 spankbang.com", "0.0.0.0 eporner.com",
            "0.0.0.0 chaturbate.com", "0.0.0.0 stripchat.com", "0.0.0.0 brazzers.com",
            "0.0.0.0 onlyfans.com", "0.0.0.0 tube8.com", "0.0.0.0 beeg.com", "0.0.0.0 rule34.xxx");

    static volatile Filters ads = seed(SEED_ADS);
    static volatile Filters adult = seed(SEED_ADULT);
    static volatile boolean adultLoaded;
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    /** Dibuka selepas muatan pertama (iklan, dan dewasa jika hidup) selesai. */
    private static final CountDownLatch READY = new CountDownLatch(1);

    /**
     * Dipanggil dari shouldInterceptRequest (thread rangkaian WebView, bukan UI): tunggu sekejap
     * supaya laman pertama selepas app dibuka juga ditapis. Had 1.5 s supaya muat turun kali
     * pertama yang perlahan tidak menahan laman.
     */
    static void awaitReady() {
        if (READY.getCount() == 0) return;
        try {
            if (!READY.await(1500, TimeUnit.MILLISECONDS)) READY.countDown();   // tamat masa: jangan tunggu lagi
        } catch (InterruptedException ignored) { }
    }

    private Shield() { }

    private static Filters seed(String s) {
        Filters.Builder b = new Filters.Builder();
        b.addText(s);
        return b.build();
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "lists");
        d.mkdirs();
        return d;
    }

    /** Muat senarai dari storan (dan muat turun jika tiada/lapuk). Di thread latar. */
    static void load(Context c, boolean download) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            Store st = new Store(app);
            try {
                // Dari storan dahulu supaya laman tidak menunggu muat turun.
                ads = build(app, ADS, SEED_ADS, false);
                if (st.on(Store.ADULT)) loadAdult(app, false);
            } catch (Throwable t) {
                Log.w(Glue.TAG, "muat senarai: " + t);
            } finally {
                READY.countDown();
            }
            try {
                if (download && stale(app, st)) {
                    ads = build(app, ADS, SEED_ADS, true);
                    if (st.on(Store.ADULT)) loadAdult(app, true);
                }
            } catch (Throwable t) {
                Log.w(Glue.TAG, "kemas kini senarai: " + t);
            }
        });
    }

    /** Paksa muat turun semula senarai (fail lama kekal jika gagal). */
    static void refresh(Context c) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            try {
                boolean changed = false;
                for (String[] l : ADS) changed |= fetch(l[1], new File(dir(app), l[0] + ".txt")) == NEW;
                if (changed) ads = build(app, ADS, SEED_ADS, false);
                new Store(app).p.edit().putLong("lists_checked", System.currentTimeMillis()).apply();
                if (new Store(app).on(Store.ADULT)) {
                    for (String[] l : ADULT) fetch(l[1], new File(dir(app), l[0] + ".txt"));
                    loadAdult(app, false);
                }
            } catch (Throwable t) {
                Log.w(Glue.TAG, "segar senarai: " + t);
            }
        });
    }

    private static boolean stale(Context c, Store st) {
        long now = System.currentTimeMillis();
        for (String[][] lists : new String[][][]{ADS, st.on(Store.ADULT) ? ADULT : new String[0][]}) {
            for (String[] l : lists) {
                File f = new File(dir(c), l[0] + ".txt");
                if (!f.isFile() || now - f.lastModified() > DAY) return true;
            }
        }
        return false;
    }

    static void loadAdult(Context c, boolean download) {
        adult = build(c, ADULT, SEED_ADULT, download);
        adultLoaded = true;
    }

    private static Filters build(Context c, String[][] lists, String seed, boolean download) {
        long t0 = System.currentTimeMillis();
        if (download) for (String[] l : lists) {
            File f = new File(dir(c), l[0] + ".txt");
            if (!f.isFile() || System.currentTimeMillis() - f.lastModified() > DAY) fetch(l[1], f);
        }
        // hasil huraian disimpan: pembukaan seterusnya membacanya terus selagi senarai sama
        File done = new File(dir(c), lists[0][0] + ".bin");
        long key = key(c, lists, seed);
        Filters old = Filters.restore(done, key);
        if (old != null) {
            Log.i(Glue.TAG, "penapis (rust, simpanan): " + old.ruleCount + " peraturan, " + old.hostCount() + " hos, " + (System.currentTimeMillis() - t0) + " ms");
            return old;
        }
        Filters.Builder b = new Filters.Builder();
        b.addText(seed);
        boolean whole = true;
        for (String[] l : lists) {
            File f = new File(dir(c), l[0] + ".txt");
            if (!f.isFile()) continue;
            try {
                b.addFile(f);
            } catch (Throwable e) {
                // Senarai rosak: buang supaya muat turun seterusnya mengganti, bukan gagal setiap kali.
                Log.w(Glue.TAG, "senarai " + l[0] + ": " + e);
                f.delete();
                whole = false;
            }
        }
        Filters f = b.build();
        Log.i(Glue.TAG, "penapis (" + (Rs.OK ? "rust" : "java") + "): " + f.ruleCount + " peraturan, " + f.hostCount() + " hos, "
                + f.genericCount() + " CSS umum (" + f.droppedGeneric + " mahal dibuang), "
                + (System.currentTimeMillis() - t0) + " ms");
        if (whole) f.save(done, key);
        return f;
    }

    /**
     * Susunan senarai, saiznya dan benih. Kandungan baharu membuang simpanan itu sendiri (lihat fetch); tarikh fail
     * tidak dipakai kerana ia diubah pada setiap semakan 304.
     */
    private static long key(Context c, String[][] lists, String seed) {
        long k = seed.hashCode();
        for (String[] l : lists) {
            File f = new File(dir(c), l[0] + ".txt");
            for (long v : new long[] {l[0].hashCode(), f.length()}) k = (k ^ v) * 0x100000001b3L + 0x9E3779B97F4A7C15L;
        }
        return k;
    }

    static final int FAIL = 0, SAME = 1, NEW = 2;

    /**
     * Semakan setiap kali Browser dibuka (paling kerap sejam sekali): permintaan bersyarat (ETag /
     * If-Modified-Since), jadi senarai yang tidak berubah tidak dimuat turun semula.
     */
    static void checkOnOpen(Context c) {
        Context app = c.getApplicationContext();
        Store st = new Store(app);
        long last = st.p.getLong("lists_checked", 0), now = System.currentTimeMillis();
        if (now - last < OPEN_CHECK && now >= last) return;
        st.p.edit().putLong("lists_checked", now).apply();
        refresh(app);
    }

    /** Muat turun bersyarat; FAIL, SAME (tidak berubah, 304) atau NEW (fail baharu disimpan). */
    static int fetch(String url, File out) {
        File tmp = new File(out.getPath() + ".part");
        File tag = new File(out.getPath() + ".etag");
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(url).openConnection();
            h.setUseCaches(false);   // senarai sentiasa terkini, tidak dari cache HTTP
            h.setConnectTimeout(15000);
            h.setReadTimeout(30000);
            h.setRequestProperty("User-Agent", "CusRomBrowser");
            if (out.isFile()) {
                h.setIfModifiedSince(out.lastModified());
                if (tag.isFile()) {
                    String et = new String(java.nio.file.Files.readAllBytes(tag.toPath()), StandardCharsets.UTF_8).trim();
                    if (!et.isEmpty()) h.setRequestProperty("If-None-Match", et);
                }
            }
            int code = h.getResponseCode();
            if (code == 304 && out.isFile()) {
                out.setLastModified(System.currentTimeMillis());   // disemak: masih terkini
                return SAME;
            }
            if (code != 200) return FAIL;
            String etag = h.getHeaderField("ETag");
            long n = 0;
            try (InputStream in = h.getInputStream(); OutputStream o = new FileOutputStream(tmp)) {
                byte[] buf = new byte[32768];
                int r;
                while ((r = in.read(buf)) > 0) {
                    n += r;
                    if (n > MAX_BYTES) throw new java.io.IOException("terlalu besar");
                    o.write(buf, 0, r);
                }
            }
            // simpanan enjin dibuang SEBELUM senarai bertukar, jadi ia tidak pernah lebih lama daripada senarai
            File[] done = out.getParentFile().listFiles((d, x) -> x.endsWith(".bin"));
            if (done != null) for (File f : done) f.delete();
            boolean ok = tmp.renameTo(out);
            if (ok) {
                out.setLastModified(System.currentTimeMillis());
                try (OutputStream o = new FileOutputStream(tag)) {
                    o.write((etag == null ? "" : etag).getBytes(StandardCharsets.UTF_8));
                }
            }
            Log.i(Glue.TAG, "muat turun senarai " + out.getName() + " " + (n / 1024) + " KB");
            return ok ? NEW : FAIL;
        } catch (Exception e) {
            Log.w(Glue.TAG, "muat turun senarai gagal " + url + ": " + e);
            tmp.delete();
            return FAIL;
        } finally {
            if (h != null) h.disconnect();
        }
    }

    /** Tarikh kemas kini senarai iklan terkini (0 = belum). */
    static long updated(Context c) {
        long t = 0;
        for (String[] l : ADS) t = Math.max(t, new File(dir(c), l[0] + ".txt").lastModified());
        return t;
    }

    // ------------------------------------------------------------------ laman tanpa perisai
    static Set<String> offSites(Store s) {
        return new HashSet<>(s.p.getStringSet("shield_off", new HashSet<>()));
    }

    static boolean siteOff(Store s, String host) {
        return host != null && s.p.getStringSet("shield_off", new HashSet<>()).contains(Filters.site(host));
    }

    static void setSiteOff(Store s, String host, boolean off) {
        Set<String> set = offSites(s);
        if (off) set.add(Filters.site(host)); else set.remove(Filters.site(host));
        s.p.edit().putStringSet("shield_off", set).apply();
    }
}
