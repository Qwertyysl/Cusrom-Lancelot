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
 * terus ke GitHub. Muat turun & pemasangan diserahkan kepada enjin Updater asli (sudah dijenamakan
 * CusRom & ikon kucing) kerana ia yang menulis pakej ke laluan yang boleh dibaca recovery.
 */
public class UpdateActivity extends Activity {
    private TextView status, detail;
    private TextView action;
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Kemas kini CusRom", null);
        Ui.Pal p = Ui.pal(this);

        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView cat = new ImageView(this);
        cat.setImageResource(R.drawable.cusrom_cat);
        cat.setColorFilter(null);
        hero.addView(cat, new LinearLayout.LayoutParams(Ui.dp(this, 140), Ui.dp(this, 140)));
        status = Ui.text(this, "Menyemak...", 22, p.onPrimaryC, false);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, Ui.dp(this, 12), 0, 0);
        hero.addView(status);
        detail = Ui.text(this, "", 14, Ui.alpha(p.onPrimaryC, 0.85f), false);
        detail.setGravity(Gravity.CENTER);
        detail.setPadding(0, Ui.dp(this, 6), 0, 0);
        hero.addView(detail);
        action = Ui.button(hero, "Semak semula", Ui.BTN_FILLED, this::check);

        Ui.section(root, "Phone ini");
        LinearLayout g = Ui.group(root);
        Ui.value(g, "Versi", "CusRom " + ContributorsActivity.prop("ro.lineage.version"));
        long local = UpdateCheckService.localDate();
        Ui.value(g, "Tarikh build", local == 0 ? "–" : DateFormat.format("d MMM yyyy, HH:mm", local * 1000).toString());
        String kern = ContributorsActivity.prop("ro.cusrom.kernel");
        if (kern.isEmpty()) kern = System.getProperty("os.version", "");
        Ui.value(g, "Kernel", kern.isEmpty() ? "–" : kern);

        Ui.section(root, "Lain-lain");
        LinearLayout o = Ui.group(root);
        Ui.nav(o, R.drawable.ic_m_update, "Senarai perubahan", "Nota keluaran di GitHub",
                () -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Qwertyysl/Cusrom-Lancelot/releases"))));
        Ui.nav(o, R.drawable.ic_m_update, "Muat turun & sejarah", "Kemajuan muat turun, eksport & tetapan auto-semak",
                this::openUpdater);
        Ui.note(root, "Assistant menyemak kemas kini sekali sehari melalui Wi-Fi dan memberitahu bila ada versi "
                + "baharu. Pemasangan tidak berlaku tanpa kebenaran anda: phone akan mula semula ke recovery, "
                + "memasang pakej yang disahkan dengan tandatangan CusRom, dan data anda kekal.");
        check();
    }

    private void check() {
        status.setText("Menyemak...");
        detail.setText("");
        action.setText("Semak semula");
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
            status.setText("Tidak dapat menyemak");
            detail.setText("Pastikan internet tersambung, kemudian cuba lagi.");
            return;
        }
        if (best == null) {   // senarai OTA kosong ([])
            status.setText("Tiada kemas kini");
            detail.setText("Kemas kini terus dari phone tidak tersedia. Untuk versi baharu, gunakan "
                    + "lancelot-tool dari PC (pilihan 3-UPDATE-ROM).");
            return;
        }
        long remote = best.optLong("datetime");
        String when = DateFormat.format("d MMM yyyy", remote * 1000).toString();
        if (remote <= UpdateCheckService.localDate()) {
            status.setText("CusRom terkini");
            detail.setText("Build " + when + " sudah dipasang.");
            return;
        }
        long size = best.optLong("size", 0);
        JSONArray files = best.optJSONArray("files");
        if (size == 0 && files != null && files.length() > 0) size = files.optJSONObject(0).optLong("size", 0);
        String ver = best.optString("version", "");
        status.setText("Kemas kini tersedia");
        detail.setText((ver.isEmpty() ? "" : "Versi " + ver + " · ") + "Build " + when
                + (size > 0 ? " · " + Formatter.formatShortFileSize(this, size) : ""));
        action.setText("Muat turun & pasang");
        action.setOnClickListener(v -> openUpdater());
    }

    private void openUpdater() {
        open(new Intent().setClassName("org.lineageos.updater", "org.lineageos.updater.UpdatesActivity"));
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (Exception e) { /* tiada */ }
    }
}
