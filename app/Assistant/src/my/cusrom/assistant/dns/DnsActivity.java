package my.cusrom.assistant.dns;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** Rangkaian › DNS peribadi pratetap */
public class DnsActivity extends Activity {
    private final List<Ui.Row> rows = new ArrayList<>();
    private TextView heroTitle, heroSub;
    private DnsStatsPanel stats;

    @Override protected void onResume() { super.onResume(); if (stats != null) stats.start(); }
    @Override protected void onPause() { if (stats != null) stats.stop(); super.onPause(); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // Tekan lama jubin: SystemUI mencari QS_TILE_PREFERENCES dalam pakej ini (hanya halaman ini
        // mendaftarnya). Jubin lampu suluh dihala ke kawalan kecerahan.
        android.content.ComponentName tile = getIntent().getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, android.content.ComponentName.class);
        if (tile != null && tile.getClassName().endsWith(".torch.TorchTile")) {
            startActivity(new Intent(this, my.cusrom.assistant.torch.TorchActivity.class));
            finish();
            return;
        }
        LinearLayout root = Ui.page(this, getString(R.string.dns_title), getString(R.string.dns_page_sub));
        Ui.Pal p = Ui.pal(this);
        // Hero (draf A): pembekal & status di atas, nombor disekat besar di bawah
        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        heroTitle = Ui.text(this, "", 14, p.onPrimaryC, true);
        heroSub = Ui.text(this, "", 13, Ui.alpha(p.onPrimaryC, 0.8f), false);
        hero.addView(heroTitle);
        hero.addView(heroSub);
        stats = new DnsStatsPanel(this);
        stats.buildHero(hero);
        stats.buildTop(root);

        Ui.section(root, getString(R.string.dns_servers));
        LinearLayout g = Ui.group(root);
        rows.add(Ui.choice(g, getString(R.string.state_off), getString(R.string.dns_off_sub), () -> { Dns.setMode(this, "off"); refresh(); }));
        rows.add(Ui.choice(g, getString(R.string.dns_auto), getString(R.string.dns_auto_sub), () -> { Dns.setMode(this, "opportunistic"); refresh(); }));
        for (int i = 0; i < Dns.HOSTS.length; i++) {
            final String host = Dns.HOSTS[i];
            rows.add(Ui.choice(g, getString(Dns.NAMES[i]), getString(Dns.DESCS[i]), () -> { Dns.setHost(this, host); refresh(); }));
        }
        rows.add(Ui.choice(g, getString(R.string.dns_custom), getString(R.string.dns_custom_sub), this::askCustom));
        stats.buildLists(root);
        Ui.note(root, getString(R.string.dns_note));
        Ui.note(root, getString(R.string.dns_stats_note));
        refresh();
    }

    private void askCustom() {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setHint("abc123.dns.nextdns.io");
        e.setText(Dns.host(this));
        new AlertDialog.Builder(this).setTitle(R.string.dns_dialog_title).setView(e)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String h = e.getText().toString().trim().toLowerCase();
                    if (Dns.validHost(h)) Dns.setHost(this, h);
                    else new AlertDialog.Builder(this).setMessage(getString(R.string.dns_invalid, h))
                            .setPositiveButton("OK", null).show();
                    refresh();
                })
                .setNegativeButton(R.string.cancel, (d, w) -> refresh()).show();
    }

    private void refresh() {
        String m = Dns.mode(this), h = Dns.host(this);
        int sel;
        if ("off".equals(m)) sel = 0;
        else if (!"hostname".equals(m)) sel = 1;
        else {
            sel = rows.size() - 1;
            for (int i = 0; i < Dns.HOSTS.length; i++) if (Dns.HOSTS[i].equals(h)) sel = i + 2;
        }
        for (int i = 0; i < rows.size(); i++) rows.get(i).mark(i == sel);
        if (sel == rows.size() - 1) rows.get(sel).setSub(h);
        heroTitle.setText(Dns.label(this));
        heroSub.setText(statusText());
    }

    private String statusText() {
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            Network n = cm.getActiveNetwork();
            if (n == null) return getString(R.string.dns_no_network);
            LinkProperties lp = cm.getLinkProperties(n);
            if (lp == null) return "-";
            if (lp.isPrivateDnsActive()) {
                String s = lp.getPrivateDnsServerName();
                return s != null ? getString(R.string.dns_connected, s) : getString(R.string.dns_connected_auto);
            }
            return getString("hostname".equals(Dns.mode(this)) ? R.string.dns_connecting : R.string.dns_unencrypted);
        } catch (Exception e) {
            return "-";
        }
    }
}
