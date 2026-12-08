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
    private TextView action, install;
    private volatile boolean installing;
    private LinearLayout logBox;
    private String[] log = new String[0];
    private String logVer = "";
    private boolean wantLog;   // dibuka dari menu Changelog Updater
    private final Handler h = new Handler(Looper.getMainLooper());
    private android.widget.ProgressBar bar;
    /** Build terbaru dalam feed (bila lebih baharu) — dipadankan dengan keadaan enjin OTA. */
    private String feedFile = "", feedLine = "";
    private long feedSize;
    private android.database.ContentObserver otaObs;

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
        action = Ui.button(hero, getString(R.string.update_recheck), Ui.BTN_FILLED, this::check);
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

        // Changelog terus dari feed OTA (medan "changelog"), tanpa perlu ke GitHub
        Ui.section(root, getString(R.string.update_whats_new));
        logBox = Ui.group(root);
        logBox.setPadding(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 14));
        logBox.addView(Ui.text(this, getString(R.string.update_checking), 14, p.onSurfaceVar, false));

        Ui.section(root, getString(R.string.update_section_phone));
        LinearLayout g = Ui.group(root);
        Ui.value(g, getString(R.string.update_version), "CusRom " + ContributorsActivity.prop("ro.lineage.version"));
        long local = UpdateCheckService.localDate();
        Ui.value(g, getString(R.string.update_build_date), local == 0 ? "–" : DateFormat.format("d MMM yyyy, HH:mm", local * 1000).toString());
        String kern = ContributorsActivity.prop("ro.cusrom.kernel");
        if (kern.isEmpty()) kern = System.getProperty("os.version", "");
        Ui.value(g, getString(R.string.kernel), kern.isEmpty() ? "–" : kern);

        Ui.section(root, getString(R.string.section_other));
        LinearLayout o = Ui.group(root);
        Ui.nav(o, R.drawable.ic_m_update, getString(R.string.update_changelog), getString(R.string.update_changelog_sub),
                this::showChangelog);
        // Updater LineageOS hanya sebagai sandaran (disorok automatik selepas OTA pertama berjaya)
        if (!OtaEngine.available(this) || !OtaEngine.updaterHidden(this)) {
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
        status.setText(R.string.update_checking);
        detail.setText("");
        action.setText(R.string.update_recheck);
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
        if (wantLog) { wantLog = false; if (log.length > 0) showChangelog(); }
        if (err != null) {
            status.setText(R.string.update_check_failed);
            detail.setText(R.string.update_check_failed_detail);
            return;
        }
        if (best == null) {   // senarai OTA kosong ([])
            status.setText(R.string.update_none);
            detail.setText(R.string.update_none_detail);
            return;
        }
        long remote = best.optLong("datetime");
        String when = DateFormat.format("d MMM yyyy", remote * 1000).toString();
        if (remote <= UpdateCheckService.localDate()) {
            status.setText(R.string.update_latest);
            detail.setText(getString(R.string.update_installed, when));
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
        String line = (ver.isEmpty() ? "" : getString(R.string.update_version_fmt, ver) + " · ")
                + getString(R.string.update_build_fmt, when)
                + (size > 0 ? " · " + Formatter.formatShortFileSize(this, size) : "");
        if (OtaEngine.available(this) && !fname.isEmpty()) {
            // Satu tempat: muat turun, sahkan & pasang semuanya di sini (enjin OTA dalam sistem)
            feedFile = new java.io.File(fname).getName();
            feedLine = line;
            feedSize = size;
            OtaEngine.send(this, "query");
            render();
            return;
        }
        detail.setText(line + "\n" + getString(R.string.update_install_hint));
        // Langkah 1: muat turun & sahkan dalam Updater LineageOS; langkah 2: pasang dari sini
        action.setText(R.string.update_download);
        action.setOnClickListener(v -> openUpdater());
        if (!fname.isEmpty()) {
            install.setVisibility(android.view.View.VISIBLE);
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
        OtaProgressService.resumeIfActive(this);
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (otaObs != null) getContentResolver().unregisterContentObserver(otaObs);
        otaObs = null;
    }

    private void render() {
        if (feedFile.isEmpty() || installing || isFinishing()) return;
        OtaEngine.State st = OtaEngine.state(this);
        // Fail kosong = ralat sebelum nama fail diketahui (contoh tiada rangkaian) -> milik feed ini
        boolean mine = st.file.isEmpty() || feedFile.equals(st.file);
        String s = mine ? st.state : "idle";
        int pct = st.total > 0 ? (int) (st.done * 1000 / st.total) : 0;
        install.setVisibility(android.view.View.GONE);
        action.setEnabled(true);
        switch (s) {
            case "checking":
            case "downloading":
                status.setText(R.string.update_downloading);
                bar.setVisibility(android.view.View.VISIBLE);
                bar.setIndeterminate(st.total <= 0);
                bar.setProgress(pct);
                detail.setText(st.total <= 0 ? feedLine : getString(R.string.update_dl_progress, pct / 10,
                        Formatter.formatShortFileSize(this, st.done), Formatter.formatShortFileSize(this, st.total)));
                action.setText(R.string.cancel);
                action.setOnClickListener(v -> OtaEngine.send(this, "cancel"));
                return;
            case "verifying":
                status.setText(R.string.update_verifying);
                bar.setVisibility(android.view.View.VISIBLE);
                bar.setIndeterminate(true);
                detail.setText(feedLine);
                action.setText(R.string.update_verifying);
                action.setEnabled(false);
                return;
            case "used":   // Pasang sedang berjalan (aktiviti dibina semula semasa penyediaan)
                bar.setVisibility(android.view.View.GONE);
                status.setText(R.string.update_preparing);
                detail.setText(feedLine);
                action.setText(R.string.update_preparing);
                action.setEnabled(false);
                return;
            case "ready":
                bar.setVisibility(android.view.View.GONE);
                status.setText(R.string.update_ready);
                detail.setText(feedLine);
                action.setText(R.string.update_install);
                action.setOnClickListener(v -> confirmInstall(
                        new java.io.File(OtaEngine.DIR, feedFile).getPath(), true));
                return;
            default:
                bar.setVisibility("paused".equals(s) && st.total > 0 ? android.view.View.VISIBLE : android.view.View.GONE);
                bar.setIndeterminate(false);
                bar.setProgress(pct);
                status.setText(R.string.update_available);
                String extra = "";
                if ("failed".equals(s)) extra = "\n" + getString(R.string.update_dl_failed, st.msg);
                else if ("paused".equals(s) && st.total > 0) extra = "\n" + getString(R.string.update_dl_progress,
                        pct / 10, Formatter.formatShortFileSize(this, st.done), Formatter.formatShortFileSize(this, st.total));
                detail.setText(feedLine + extra);
                action.setText("paused".equals(s) || "failed".equals(s) && st.done > 0
                        ? R.string.update_resume : R.string.update_get);
                action.setOnClickListener(v -> startDownload());
        }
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
        status.setText(R.string.update_preparing);
        detail.setText("");
        new Thread(() -> {
            try {
                RecoveryInstall.install(this, engine ? new java.io.File(filename) : RecoveryInstall.packageFile(filename),
                        p -> h.post(() -> detail.setText(getString(R.string.update_preparing_pct, p))));
            } catch (Exception e) {
                android.util.Log.w("CusRomUpdate", "pasang", e);
                final String msg = "";
                if (engine) { OtaEngine.markPending(this, 0); OtaEngine.send(this, "discard"); }
                h.post(() -> {
                    installing = false;
                    if (isFinishing() || isDestroyed()) return;
                    action.setEnabled(true);
                    install.setEnabled(true);
                    status.setText(R.string.update_install_failed);
                    detail.setText(getString(engine ? R.string.update_install_failed_detail2
                            : R.string.update_install_failed_detail, msg));
                });
            }
        }, "update-install").start();
    }

    private void fillLog(JSONObject best) {
        // EN/MS ikut bahasa sistem (changelog_ms ditulis CI dari changelog/release.json)
        boolean ms = "ms".equals(java.util.Locale.getDefault().getLanguage());
        JSONArray a = best == null ? null : ms && best.optJSONArray("changelog_ms") != null
                ? best.optJSONArray("changelog_ms") : best.optJSONArray("changelog");
        log = new String[a == null ? 0 : a.length()];
        for (int i = 0; i < log.length; i++) log[i] = a.optString(i, "");
        logVer = best == null ? "" : best.optString("version", "");
        logBox.removeAllViews();
        Ui.Pal p = Ui.pal(this);
        if (log.length == 0) {
            logBox.addView(Ui.text(this, getString(R.string.update_log_none), 14, p.onSurfaceVar, false));
            return;
        }
        int n = Math.min(log.length, 6);
        for (int i = 0; i < n; i++) logBox.addView(bullet(log[i], p));
        if (log.length > n) {
            TextView more = Ui.text(this, getString(R.string.update_log_more, log.length - n), 14, p.primary, true);
            more.setPadding(0, Ui.dp(this, 8), 0, 0);
            more.setOnClickListener(v -> showChangelog());
            logBox.addView(more);
        }
    }

    private TextView bullet(String line, Ui.Pal p) {
        TextView t = Ui.text(this, "\u2022  " + line, 14, p.onSurface, false);
        t.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
        return t;
    }

    private void showChangelog() {
        if (log.length == 0) { openReleases(); return; }
        StringBuilder sb = new StringBuilder();
        for (String l : log) sb.append("\u2022  ").append(l).append("\n\n");
        new AlertDialog.Builder(this)
                .setTitle(logVer.isEmpty() ? getString(R.string.update_whats_new)
                        : getString(R.string.update_whats_new) + " · " + logVer)
                .setMessage(sb.toString().trim())
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.update_log_github, (d, w) -> openReleases())
                .show();
    }

    private void openReleases() {
        open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Qwertyysl/Cusrom-Lancelot/releases")));
    }

    private void openUpdater() {
        open(new Intent().setClassName("org.lineageos.updater", "org.lineageos.updater.UpdatesActivity"));
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (Exception e) { /* tiada */ }
    }
}
