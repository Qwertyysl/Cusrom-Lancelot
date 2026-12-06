package my.cusrom.battery.dns;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import my.cusrom.battery.ui.Ui;

/** Rangkaian › DNS peribadi pratetap */
public class DnsActivity extends Activity {
    private final List<RadioButton> radios = new ArrayList<>();
    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "DNS peribadi");
        Ui.note(root, "Semua pertanyaan DNS disulitkan (DNS-over-TLS) melalui pelayan yang dipilih. "
                + "Sekatan iklan berlaku untuk semua app, tanpa VPN.");
        status = Ui.row(root, "Status", "…");
        Ui.header(root, "Pilih pelayan");
        radios.add(Ui.radio(root, "Mati", "DNS biasa daripada rangkaian", v -> { Dns.setMode(this, "off"); refresh(); }));
        radios.add(Ui.radio(root, "Automatik", "Guna DNS-over-TLS jika rangkaian menyokong", v -> { Dns.setMode(this, "opportunistic"); refresh(); }));
        for (String[] p : Dns.PRESETS) {
            radios.add(Ui.radio(root, p[0], p[2] + "\n" + p[1], v -> { Dns.setHost(this, p[1]); refresh(); }));
        }
        radios.add(Ui.radio(root, "Hostname sendiri…", null, v -> askCustom()));
        refresh();
    }

    private void askCustom() {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setHint("cth: abc123.dns.nextdns.io");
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
            sel = radios.size() - 1;
            for (int i = 0; i < Dns.PRESETS.length; i++) if (Dns.PRESETS[i][1].equals(h)) sel = i + 2;
        }
        for (int i = 0; i < radios.size(); i++) radios.get(i).setChecked(i == sel);
        if (sel == radios.size() - 1) radios.get(sel).setText("Hostname sendiri…\n" + h);
        status.setText(statusText());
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
                return "Aktif" + (s != null ? " (" + s + ")" : " (automatik)");
            }
            return "hostname".equals(Dns.mode(this)) ? "Menyambung… / gagal" : "Tidak aktif";
        } catch (Exception e) {
            return "-";
        }
    }

    @Override public boolean onNavigateUp() { finish(); return true; }
}
