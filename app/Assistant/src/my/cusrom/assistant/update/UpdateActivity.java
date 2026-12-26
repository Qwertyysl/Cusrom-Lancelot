package my.cusrom.assistant.update;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;
import my.cusrom.assistant.about.ContributorsActivity;
import my.cusrom.assistant.ui.Ui;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Kemas kini CusRom (gantian muka depan Updater LineageOS): kucing CusRom, versi semasa, semakan
 * terus ke GitHub. Kemas kini dari phone: Updater LineageOS memuat turun & mengesahkan zip, kemudian
 * butang "Pasang" di sini menghantar phone ke recovery asal dengan --show_text (lihat
 * {@link RecoveryInstall}). lancelot-tool di PC (3-UPDATE-ROM) kekal sebagai jalan alternatif.
 */
public class UpdateActivity extends Activity {
    private TextView status, detail;
    private ProgressButton action;
    private TextView install;
    private volatile boolean installing;
    private LinearLayout logBox;
    private String[] log = new String[0];   // baris rata (header versi + item), untuk dialog
    private int logItems;                    // bilangan item sebenar (tanpa header)
    private String logVer = "";
    private boolean wantLog;   // dibuka dari menu Changelog Updater
    private final Handler h = new Handler(Looper.getMainLooper());
    private android.widget.ProgressBar bar;
    /** Build terbaru dalam feed (bila lebih baharu) — dipadankan dengan keadaan enjin OTA. */
    private String feedFile = "", feedLine = "";
    private long feedSize;
    /** datetime build feed: nama fail sama untuk build pada hari yang sama, jadi dipadan sekali. */
    private long feedDt;
    private android.database.ContentObserver otaObs;
    /** Butiran sambungan (enjin OTA): tajuk, kumpulan, baris ringkasan, panel peta + sambungan. */
    private TextView connSec;
    private LinearLayout connBox;
    private Ui.Row connRow;
    private ConnView connView;
    private static boolean connOpen;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.update_title), null);
        Ui.Pal p = Ui.pal(this);

        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView cat = new ImageView(this);
        cat.setImageResource(R.drawable.cusrom_cat);
        cat.setColorFilter(null);
        hero.addView(cat, new LinearLayout.LayoutParams(Ui.dp(this, 140), Ui.dp(this, 140)));
        status = Ui.text(this, getString(R.string.update_checking), 22, p.onPrimaryC, false);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, Ui.dp(this, 12), 0, 0);
        hero.addView(status);
        detail = Ui.text(this, "", 14, Ui.alpha(p.onPrimaryC, 0.85f), false);
        detail.setGravity(Gravity.CENTER);
        detail.setPadding(0, Ui.dp(this, 6), 0, 0);
        hero.addView(detail);
        // Butang utama berubah bentuk: Muat turun -> kemajuan dalam butang -> Mengesahkan -> Pasang -> Memasang
        action = ProgressButton.add(hero, getString(R.string.update_recheck), this::check);
        install = Ui.button(hero, getString(R.string.update_install), Ui.BTN_TONAL, () -> { });
        install.setVisibility(android.view.View.GONE);
        bar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(p.onPrimaryC));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.alpha(p.onPrimaryC, 0.25f)));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 6));
        bl.setMargins(Ui.dp(this, 24), Ui.dp(this, 12), Ui.dp(this, 24), 0);
        hero.addView(bar, 3, bl);
        bar.setVisibility(android.view.View.GONE);

        // Butiran sambungan: hanya semasa memuat turun / dijeda
        connSec = Ui.section(root, getString(R.string.update_conn_title));
        connBox = Ui.group(root);
        connRow = Ui.row(connBox, R.drawable.ic_m_speed, getString(R.string.update_conn_show), "", () -> {
            connOpen = !connOpen;
            renderConns();
        });
        connView = new ConnView(this);
        connBox.addView(connView, new LinearLayout.LayoutParams(-1, -2));
        showConns(false);

        // Changelog terus dari feed OTA (medan "changelog"), tanpa perlu ke GitHub
        Ui.section(root, getString(R.string.update_whats_new));
        logBox = Ui.group(root);
        logBox.setPadding(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 14));
        logBox.addView(Ui.text(this, getString(R.string.update_checking), 14, p.onSurfaceVar, false));

        Ui.section(root, getString(R.string.update_section_phone));
        LinearLayout g = Ui.group(root);
        Ui.value(g, getString(R.string.update_version), ContributorsActivity.romName());
        long local = UpdateCheckService.localDate();
        Ui.value(g, getString(R.string.update_build_date), local == 0 ? "–" : DateFormat.format("d MMM yyyy, HH:mm", local * 1000).toString());
        String kern = ContributorsActivity.prop("ro.cusrom.kernel");
        if (kern.isEmpty()) kern = System.getProperty("os.version", "");
        Ui.value(g, getString(R.string.kernel), kern.isEmpty() ? "–" : kern);

        // Updater LineageOS hanya sebagai sandaran (disorok automatik selepas OTA pertama berjaya)
        if (!OtaEngine.available(this) || !OtaEngine.updaterHidden(this)) {
            Ui.section(root, getString(R.string.section_other));
            LinearLayout o = Ui.group(root);
            Ui.nav(o, R.drawable.ic_m_update, getString(R.string.update_backup_updater),
                    getString(R.string.update_backup_updater_sub), this::openUpdater);
        }
        Ui.note(root, getString(R.string.update_note));
        android.net.Uri u = getIntent().getData();
        wantLog = u != null && "/changelog".equals(u.getPath());
        check();
    }

    private void check() {
        if (installing) return;
        install.setVisibility(android.view.View.GONE);
        bar.setVisibility(android.view.View.GONE);
        feedFile = "";
        action.setEnabled(true);
        action.setVisibility(android.view.View.VISIBLE);
        status.setText(R.string.update_checking);
        detail.setText("");
        action.normal(getString(R.string.update_recheck));
        action.setOnClickListener(v -> check());
        new Thread(() -> {
            JSONObject best = null;
            Exception err = null;
            try { best = UpdateCheckService.latest(); } catch (Exception e) { err = e; }
            final JSONObject fb = best;
            final Exception fe = err;
            final JSONObject cl = UpdateCheckService.changelog();
            h.post(() -> show(fb, fe, cl));
        }, "update-ui").start();
    }

    private void show(JSONObject best, Exception err, JSONObject cl) {
        if (isFinishing() || isDestroyed()) return;
        fillLog(cl);
        if (wantLog) { wantLog = false; if (logItems > 0) showChangelog(); }
        if (err != null) {
            status.setText(R.string.update_check_failed);
            detail.setText(R.string.update_check_failed_detail);
            return;
        }
        if (best == null) {   // senarai OTA kosong ([])
            status.setText(R.string.update_none);
            detail.setText(R.string.update_none_detail);
            action.setVisibility(android.view.View.GONE);   // tiada apa untuk dibuat
            return;
        }
        long remote = best.optLong("datetime");
        String when = DateFormat.format("d MMM yyyy", remote * 1000).toString();
        if (remote <= UpdateCheckService.localDate()) {
            status.setText(R.string.update_latest);
            detail.setText(getString(R.string.update_installed, when));
            action.setVisibility(android.view.View.GONE);   // sudah terkini: tiada butang
            return;
        }
        long size = best.optLong("size", 0);
        JSONArray files = best.optJSONArray("files");
        if (size == 0 && files != null && files.length() > 0) size = files.optJSONObject(0).optLong("size", 0);
        String ver = best.optString("version", "");
        String filename = best.optString("filename", "");
        if (filename.isEmpty() && files != null && files.length() > 0) {
            filename = files.optJSONObject(0).optString("filename", "");
        }
        final String fname = filename;
        status.setText(R.string.update_available);
        // Feed baharu ada nama build ("CusRom 20261211 R2"); feed lama: versi + tarikh
        String bname = best.optString("name", "");
        String line = (bname.isEmpty()
                ? (ver.isEmpty() ? "" : getString(R.string.update_version_fmt, ver) + " · ")
                        + getString(R.string.update_build_fmt, when)
                : bname)
                + (size > 0 ? " · " + Formatter.formatShortFileSize(this, size) : "");
        if (OtaEngine.available(this) && !fname.isEmpty()) {
            // Satu tempat: muat turun, sahkan & pasang semuanya di sini (enjin OTA dalam sistem)
            feedFile = new java.io.File(fname).getName();
            feedLine = line;
            feedSize = size;
            feedDt = remote;
            OtaEngine.send(this, "query");
            render();
            return;
        }
        detail.setText(line + "\n" + getString(R.string.update_install_hint));
        // Langkah 1: muat turun & sahkan dalam Updater LineageOS; langkah 2: pasang dari sini
        action.normal(getString(R.string.update_download));
        action.setOnClickListener(v -> openUpdater());
        if (!fname.isEmpty()) {
            install.setVisibility(android.view.View.VISIBLE);
            install.setText(R.string.update_install);
            install.setOnClickListener(v -> confirmInstall(fname));
        }
    }

    // ------------------------------------------------------------------ enjin OTA
    @Override
    protected void onResume() {
        super.onResume();
        otaObs = new android.database.ContentObserver(h) {
            @Override public void onChange(boolean self) { render(); }
        };
        getContentResolver().registerContentObserver(
                android.provider.Settings.Global.getUriFor(OtaEngine.KEY_STATE), false, otaObs);
        getContentResolver().registerContentObserver(
                android.provider.Settings.Global.getUriFor(OtaEngine.KEY_CONNS), false, otaObs);
        OtaProgressService.resumeIfActive(this);
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (otaObs != null) getContentResolver().unregisterContentObserver(otaObs);
        otaObs = null;
    }

    /** Baki masa: "40 s lagi" / "3 min lagi". */
    static String eta(android.content.Context c, long secs) {
        return secs >= 60 ? c.getString(R.string.update_min_left, (secs + 59) / 60) : c.getString(R.string.update_sec_left, Math.max(1, secs));
    }

    private void render() {
        if (feedFile.isEmpty() || installing || isFinishing()) return;
        OtaEngine.State st = OtaEngine.state(this);
        // Fail kosong = ralat sebelum nama fail diketahui (contoh tiada rangkaian) -> milik feed ini
        // Build lain dengan nama fail sama (build kedua hari yang sama) bukan milik feed ini.
        // Semasa menyemak, keadaan masih membawa nama muat turun sebelum ini.
        boolean mine = "checking".equals(st.state) || (st.file.isEmpty() || feedFile.equals(st.file))
                && (st.datetime == 0 || st.datetime == feedDt);
        String s = mine ? st.state : "idle";
        int pct = st.total > 0 ? (int) (st.done * 1000 / st.total) : 0;
        install.setVisibility(android.view.View.GONE);
        action.setEnabled(true);
        switch (s) {
            case "checking":
            case "downloading":
                status.setText(R.string.update_downloading);
                bar.setVisibility(android.view.View.GONE);
                if (st.total <= 0) action.busy(getString(R.string.update_downloading));
                else action.progress(getString(R.string.update_dl_btn, pct / 10), pct / 1000f, ProgressButton.ICON_PAUSE);
                if (st.total <= 0) detail.setText(feedLine);
                else {
                    StringBuilder d = new StringBuilder(getString(R.string.update_dl_progress, pct / 10,
                            Formatter.formatShortFileSize(this, st.done), Formatter.formatShortFileSize(this, st.total)));
                    if (st.speed > 0) {
                        d.append("\n").append(Formatter.formatShortFileSize(this, st.speed)).append("/s");
                        if (st.total > st.done) d.append(" · ").append(eta(this, (st.total - st.done) / st.speed));
                        if (st.conns > 1) d.append(" · ").append(getString(R.string.update_conns, st.conns));
                    }
                    detail.setText(d);
                }
                // ketik bar kemajuan = jeda
                action.setOnClickListener(v -> {
                    action.setEnabled(false);
                    action.setText(R.string.update_pausing);
                    OtaEngine.send(this, "pause");
                });
                discardButton(st);
                showConns("downloading".equals(s));
                return;
            case "verifying":
                showConns(false);
                status.setText(R.string.update_verifying);
                bar.setVisibility(android.view.View.GONE);
                detail.setText(feedLine);
                action.busy(getString(R.string.update_verifying));
                action.setEnabled(false);
                return;
            case "used":   // Pasang sedang berjalan (aktiviti dibina semula semasa penyediaan)
                showConns(false);
                bar.setVisibility(android.view.View.GONE);
                status.setText(R.string.update_preparing);
                detail.setText(feedLine);
                action.busy(getString(R.string.update_installing));
                action.setEnabled(false);
                return;
            case "ready":
                showConns(false);
                bar.setVisibility(android.view.View.GONE);
                status.setText(R.string.update_ready);
                detail.setText(feedLine);
                action.normal(getString(R.string.update_install));
                action.setOnClickListener(v -> confirmInstall(
                        new java.io.File(OtaEngine.DIR, feedFile).getPath(), true));
                return;
            default:
                bar.setVisibility(android.view.View.GONE);
                status.setText("paused".equals(s) ? R.string.update_paused : R.string.update_available);
                if (("paused".equals(s) || "failed".equals(s)) && st.done > 0) discardButton(st);
                showConns(false);
                String extra = "";
                if ("failed".equals(s)) extra = "\n" + (OtaEngine.netError(st.msg)
                        ? getString(R.string.update_net_error) : getString(R.string.update_dl_failed, st.msg));
                else if ("paused".equals(s) && st.total > 0) extra = "\n" + getString(R.string.update_dl_progress,
                        pct / 10, Formatter.formatShortFileSize(this, st.done), Formatter.formatShortFileSize(this, st.total));
                detail.setText(feedLine + extra);
                if ("paused".equals(s) && st.total > 0) {
                    action.progress(getString(R.string.update_resume_pct, pct / 10), pct / 1000f, ProgressButton.ICON_PLAY);
                } else {
                    action.normal(getString("failed".equals(s) && st.done > 0 ? R.string.update_resume : R.string.update_get));
                }
                action.setOnClickListener(v -> startDownload());
        }
    }

    /** Batal = buang bahagian yang sudah dimuat turun (Jeda menyimpannya). */
    private void discardButton(OtaEngine.State st) {
        install.setVisibility(android.view.View.VISIBLE);
        install.setText(R.string.update_cancel_dl);
        install.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setMessage(getString(R.string.update_discard_ask, Formatter.formatShortFileSize(this, st.done)))
                .setNegativeButton(R.string.update_keep, null)
                .setPositiveButton(R.string.update_discard, (d, w) -> OtaEngine.send(this, "cancel"))
                .show());
    }

    private void showConns(boolean on) {
        int v = on ? android.view.View.VISIBLE : android.view.View.GONE;
        if (connSec == null || connSec.getVisibility() == v && !on) return;
        connSec.setVisibility(v);
        connBox.setVisibility(v);
        if (on) renderConns();
    }

    private void renderConns() {
        ConnView.Snap sn = ConnView.parse(android.provider.Settings.Global.getString(getContentResolver(), OtaEngine.KEY_CONNS));
        connRow.title.setText(connOpen ? R.string.update_conn_hide : R.string.update_conn_show);
        connRow.setSub(sn == null ? "" : ConnView.summary(this, sn));
        connView.setVisibility(connOpen && sn != null ? android.view.View.VISIBLE : android.view.View.GONE);
        if (connOpen) connView.set(sn);
    }

    private void startDownload() {
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        if (cm != null && cm.isActiveNetworkMetered()) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.update_metered_title)
                    .setMessage(getString(R.string.update_metered_msg,
                            Formatter.formatShortFileSize(this, feedSize)))
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.update_get, (d, w) -> OtaEngine.send(this, "start"))
                    .show();
            return;
        }
        OtaEngine.send(this, "start");
    }

    private void confirmInstall(String filename) { confirmInstall(filename, false); }

    private void confirmInstall(String filename, boolean engine) {
        if (!RecoveryInstall.batteryOk(this)) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.update_install)
                    .setMessage(getString(R.string.update_battery_low, RecoveryInstall.MIN_BATTERY))
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.update_install)
                .setMessage(engine ? R.string.update_install_steps2 : R.string.update_install_steps)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.update_install_go, (d, w) -> doInstall(filename, engine))
                .show();
    }

    private void doInstall(String filename, boolean engine) {
        if (installing) return;
        // Bukti OTA melalui enjin: selepas boot ke build ini, Updater LineageOS disorok
        if (engine) {
            OtaEngine.markPending(this, UpdateCheckService.localDate());
            OtaEngine.send(this, "consume");
        }
        installing = true;
        action.setEnabled(false);
        install.setEnabled(false);
        install.setVisibility(android.view.View.GONE);
        action.progress(getString(R.string.update_installing_pct, 0), 0f, ProgressButton.ICON_NONE);
        status.setText(R.string.update_preparing);
        detail.setText("");
        new Thread(() -> {
            try {
                RecoveryInstall.install(this, engine ? new java.io.File(filename) : RecoveryInstall.packageFile(filename),
                        p -> h.post(() -> {
                            detail.setText(getString(R.string.update_preparing_pct, p));
                            action.progress(getString(R.string.update_installing_pct, p), p / 100f, ProgressButton.ICON_NONE);
                        }));
            } catch (Exception e) {
                android.util.Log.w("CusRomUpdate", "pasang", e);
                final String msg = "";
                if (engine) { OtaEngine.markPending(this, 0); OtaEngine.send(this, "discard"); }
                h.post(() -> {
                    installing = false;
                    if (isFinishing() || isDestroyed()) return;
                    action.setEnabled(true);
                    install.setEnabled(true);
                    action.normal(getString(engine ? R.string.update_get : R.string.update_download));
                    status.setText(R.string.update_install_failed);
                    detail.setText(getString(engine ? R.string.update_install_failed_detail2
                            : R.string.update_install_failed_detail, msg));
                });
            }
        }, "update-install").start();
    }

    /**
     * Semua release lebih baharu daripada build yang dipasang (A -> C termasuk B), dari
     * "history" fail sampingan. Tiada history (fail lama) -> entri atas sahaja. Sudah terkini
     * -> changelog build yang dipasang. Baris header bermula dengan HDR.
     */
    private static final String HDR = "\u0000";

    private void fillLog(JSONObject cl) {
        // EN/MS ikut bahasa sistem (changelog_ms ditulis CI dari changelog/release.json)
        boolean ms = "ms".equals(java.util.Locale.getDefault().getLanguage());
        java.util.List<JSONObject> rel = new java.util.ArrayList<>();
        JSONArray hist = cl == null ? null : cl.optJSONArray("history");
        if (hist != null) for (int i = 0; i < hist.length(); i++) {
            JSONObject o = hist.optJSONObject(i);
            if (o != null) rel.add(o);
        }
        if (rel.isEmpty() && cl != null) rel.add(cl);
        java.util.Collections.sort(rel, (x, y) -> Long.compare(y.optLong("datetime"), x.optLong("datetime")));
        long local = UpdateCheckService.localDate();
        java.util.List<JSONObject> pick = new java.util.ArrayList<>();
        for (JSONObject o : rel) if (local > 0 && o.optLong("datetime") > local && lines(o, ms).length > 0) pick.add(o);
        if (pick.isEmpty()) {   // terkini: senarai build yang dipasang (atau terbaharu yang ada isi)
            for (JSONObject o : rel) if (o.optLong("datetime") == local && lines(o, ms).length > 0) { pick.add(o); break; }
            if (pick.isEmpty()) for (JSONObject o : rel) if (lines(o, ms).length > 0) { pick.add(o); break; }
        }
        boolean multi = pick.size() > 1;
        java.util.List<String> flat = new java.util.ArrayList<>();
        logItems = 0;
        for (JSONObject o : pick) {
            if (multi) flat.add(HDR + header(o));
            for (String l : lines(o, ms)) { flat.add(l); logItems++; }
        }
        log = flat.toArray(new String[0]);
        logVer = pick.isEmpty() ? "" : multi
                ? getString(R.string.update_log_since, pick.size()) : pick.get(0).optString("version", "");
        logBox.removeAllViews();
        Ui.Pal p = Ui.pal(this);
        if (logItems == 0) {
            logBox.addView(Ui.text(this, getString(R.string.update_log_none), 14, p.onSurfaceVar, false));
            return;
        }
        if (multi) logBox.addView(Ui.text(this, getString(R.string.update_log_since, pick.size()), 13, p.onSurfaceVar, false));
        int shown = 0, i = 0;
        for (; i < log.length && shown < 6; i++) {
            if (log[i].startsWith(HDR)) logBox.addView(head(log[i].substring(1), p));
            else { logBox.addView(bullet(log[i], p)); shown++; }
        }
        if (logItems > shown) {
            TextView more = Ui.text(this, getString(R.string.update_log_more, logItems - shown), 14, p.primary, true);
            more.setPadding(0, Ui.dp(this, 8), 0, 0);
            more.setOnClickListener(v -> showChangelog());
            logBox.addView(more);
        }
    }

    private static String[] lines(JSONObject o, boolean ms) {
        JSONArray a = ms && o.optJSONArray("changelog_ms") != null && o.optJSONArray("changelog_ms").length() > 0
                ? o.optJSONArray("changelog_ms") : o.optJSONArray("changelog");
        java.util.List<String> l = new java.util.ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, "").trim();
            if (!s.isEmpty()) l.add(s);
        }
        return l.toArray(new String[0]);
    }

    private String header(JSONObject o) {
        String nm = o.optString("name", "");
        if (!nm.isEmpty()) {
            return nm + " · " + DateFormat.format("d MMM yyyy", o.optLong("datetime") * 1000);
        }
        String v = o.optString("version", "");
        String tag = o.optString("tag", "");
        String n = tag.lastIndexOf('-') > 0 ? tag.substring(tag.lastIndexOf('-') + 1) : "";
        String when = DateFormat.format("d MMM yyyy", o.optLong("datetime") * 1000).toString();
        return (v.isEmpty() ? "" : v + (n.isEmpty() ? "" : " #" + n) + " · ") + when;
    }

    private TextView head(String s, Ui.Pal p) {
        TextView t = Ui.text(this, s, 13, p.primary, true);
        t.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 2));
        return t;
    }

    private TextView bullet(String line, Ui.Pal p) {
        TextView t = Ui.text(this, "\u2022  " + line, 14, p.onSurface, false);
        t.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
        return t;
    }

    private void showChangelog() {
        if (logItems == 0) return;
        StringBuilder sb = new StringBuilder();
        for (String l : log) {
            if (l.startsWith(HDR)) sb.append(sb.length() > 0 ? "\n" : "").append(l.substring(1)).append("\n\n");
            else sb.append("\u2022  ").append(l).append("\n\n");
        }
        new AlertDialog.Builder(this)
                .setTitle(logVer.isEmpty() ? getString(R.string.update_whats_new)
                        : getString(R.string.update_whats_new) + " · " + logVer)
                .setMessage(sb.toString().trim())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void openUpdater() {
        open(new Intent().setClassName("org.lineageos.updater", "org.lineageos.updater.UpdatesActivity"));
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (Exception e) { /* tiada */ }
    }
}
