package my.cusrom.assistant.update;

import android.app.Activity;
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
 * terus ke GitHub. OTA dari phone dimatikan: versi baharu dipasang melalui lancelot-tool di PC
 * (3-UPDATE-ROM); skrin ini hanya memaklumkan & membuka halaman keluaran.
 */
public class UpdateActivity extends Activity {
    private TextView status, detail;
    private TextView action;
    private final Handler h = new Handler(Looper.getMainLooper());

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
                this::openReleases);
        Ui.nav(o, R.drawable.ic_m_update, getString(R.string.update_downloads), getString(R.string.update_downloads_sub),
                this::openUpdater);
        Ui.note(root, getString(R.string.update_note));
        check();
    }

    private void check() {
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
            h.post(() -> show(fb, fe));
        }, "update-ui").start();
    }

    private void show(JSONObject best, Exception err) {
        if (isFinishing() || isDestroyed()) return;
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
        status.setText(R.string.update_available);
        // OTA dari phone dimatikan: tunjuk versi & arahkan ke lancelot-tool di PC (sama seperti senarai kosong)
        detail.setText((ver.isEmpty() ? "" : getString(R.string.update_version_fmt, ver) + " · ")
                + getString(R.string.update_build_fmt, when)
                + (size > 0 ? " · " + Formatter.formatShortFileSize(this, size) : "")
                + "\n" + getString(R.string.update_install_hint));
        action.setText(R.string.update_view_release);
        action.setOnClickListener(v -> openReleases());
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
