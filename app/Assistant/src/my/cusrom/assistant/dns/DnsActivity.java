package my.cusrom.assistant.dns;

import android.app.Activity;
import android.app.AlertDialog;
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
import my.cusrom.assistant.ui.Ui;

/** Rangkaian › DNS peribadi pratetap */
public class DnsActivity extends Activity {
    private final List<Ui.Row> rows = new ArrayList<>();
    private TextView heroTitle, heroSub;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "DNS peribadi", "Sekat iklan untuk semua app, tanpa VPN");
        Ui.Pal p = Ui.pal(this);
        LinearLayout hero = Ui.hero(root, Ui.TONE_SECONDARY);
        heroTitle = Ui.text(this, "", 24, p.onSecondaryC, false);
        heroSub = Ui.text(this, "", 14, Ui.alpha(p.onSecondaryC, 0.8f), false);
        hero.addView(heroTitle);
        hero.addView(heroSub);

        Ui.section(root, "Pelayan");
        LinearLayout g = Ui.group(root);
        rows.add(Ui.choice(g, "Mati", "DNS biasa daripada rangkaian", () -> { Dns.setMode(this, "off"); refresh(); }));
        rows.add(Ui.choice(g, "Automatik", "DNS-over-TLS jika rangkaian menyokong", () -> { Dns.setMode(this, "opportunistic"); refresh(); }));
        for (String[] ps : Dns.PRESETS) {
            rows.add(Ui.choice(g, ps[0], ps[2], () -> { Dns.setHost(this, ps[1]); refresh(); }));
        }
        rows.add(Ui.choice(g, "Hostname sendiri", "NextDNS, ControlD, dll.", this::askCustom));
        Ui.note(root, "Semua pertanyaan DNS disulitkan (DNS-over-TLS) ke pelayan yang dipilih.");
        refresh();
    }

    private void askCustom() {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setHint("abc123.dns.nextdns.io");
        e.setText(Dns.host(this));
        new AlertDialog.Builder(this).setTitle("Hostname DNS-over-TLS").setView(e)
                .setPositiveButton("Simpan", (d, w) -> {
                    String h = e.getText().toString().trim().toLowerCase();
                    if (Dns.validHost(h)) Dns.setHost(this, h);
                    else new AlertDialog.Builder(this).setMessage("Hostname tak sah: " + h).setPositiveButton("OK", null).show();
                    refresh();
                })
                .setNegativeButton("Batal", (d, w) -> refresh()).show();
    }

    private void refresh() {
        String m = Dns.mode(this), h = Dns.host(this);
        int sel;
        if ("off".equals(m)) sel = 0;
        else if (!"hostname".equals(m)) sel = 1;
        else {
            sel = rows.size() - 1;
            for (int i = 0; i < Dns.PRESETS.length; i++) if (Dns.PRESETS[i][1].equals(h)) sel = i + 2;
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
            if (n == null) return "Tiada rangkaian";
            LinkProperties lp = cm.getLinkProperties(n);
            if (lp == null) return "-";
            if (lp.isPrivateDnsActive()) {
                String s = lp.getPrivateDnsServerName();
                return "Disambung" + (s != null ? " · " + s : " · automatik");
            }
            return "hostname".equals(Dns.mode(this)) ? "Menyambung… / gagal" : "Tidak disulitkan";
        } catch (Exception e) {
            return "-";
        }
    }
}
