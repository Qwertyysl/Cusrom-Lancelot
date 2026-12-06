package my.cusrom.battery.health;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.io.File;
import java.nio.file.Files;
import my.cusrom.battery.ui.Ui;

/** Bateri › Kesihatan bateri */
public class BatteryHealthActivity extends Activity {
    private static final String PS = "/sys/class/power_supply/battery/";
    /** Kapasiti reka bentuk Redmi 9 (5020 mAh) — guna jika kernel tak dedahkan charge_full_design. */
    private static final int DESIGN_FALLBACK_MAH = 5020;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Kesihatan bateri");
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        BatteryManager bm = getSystemService(BatteryManager.class);

        int design = mah(read("charge_full_design"));
        if (design <= 0) design = DESIGN_FALLBACK_MAH;
        int full = mah(read("charge_full"));
        Ui.header(root, "Kapasiti");
        if (full > 0) {
            int pct = Math.min(100, Math.round(full * 100f / design));
            Ui.row(root, "Kesihatan", pct + "%  " + verdict(pct));
            Ui.row(root, "Kapasiti sebenar", full + " mAh");
        } else {
            int soh = stateOfHealth(bm);
            Ui.row(root, "Kesihatan", soh > 0 ? soh + "%  " + verdict(soh) : "Tidak didedahkan kernel");
        }
        Ui.row(root, "Kapasiti asal", design + " mAh");
        int cycles = bi == null ? -1 : bi.getIntExtra("android.os.extra.CYCLE_COUNT", -1);
        if (cycles < 0) cycles = num(read("cycle_count"));
        Ui.row(root, "Kitaran cas", cycles >= 0 ? String.valueOf(cycles) : "Tidak didedahkan kernel");

        Ui.header(root, "Sekarang");
        if (bi != null) {
            Ui.row(root, "Paras", bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) + "%");
            Ui.row(root, "Suhu", String.format("%.1f °C", bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f));
            Ui.row(root, "Voltan", String.format("%.2f V", bi.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000f));
            Ui.row(root, "Status sistem", healthName(bi.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)));
        }
        long chg = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
        if (chg > 0) Ui.row(root, "Cas tersimpan", (chg / 1000) + " mAh");

        Ui.note(root, "Tip: elakkan cas ketika panas (>40 °C) dan guna \"Kawalan cas\" untuk had 80% "
                + "jika phone selalu bersambung ke pengecas. Kesihatan dikira daripada kapasiti penuh "
                + "yang dilaporkan pengawal bateri; nilai stabil selepas beberapa kitaran cas penuh.");
    }

    private static int stateOfHealth(BatteryManager bm) {
        try { // BATTERY_PROPERTY_STATE_OF_HEALTH (Android 14+, SystemApi, id 10)
            return bm.getIntProperty(10);
        } catch (Exception e) { return -1; }
    }

    private static String verdict(int pct) {
        if (pct >= 90) return "(sangat baik)";
        if (pct >= 80) return "(baik)";
        if (pct >= 70) return "(sederhana)";
        return "(pertimbang ganti)";
    }

    private static String healthName(int h) {
        switch (h) {
            case BatteryManager.BATTERY_HEALTH_GOOD: return "Baik";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT: return "Terlalu panas";
            case BatteryManager.BATTERY_HEALTH_DEAD: return "Rosak";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: return "Voltan lebih";
            case BatteryManager.BATTERY_HEALTH_COLD: return "Terlalu sejuk";
            default: return "Tidak diketahui";
        }
    }

    private static String read(String name) {
        try { return new String(Files.readAllBytes(new File(PS + name).toPath())).trim(); }
        catch (Exception e) { return ""; }
    }

    private static int num(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return -1; }
    }

    /** sysfs memberi µAh; tukar ke mAh. */
    private static int mah(String s) {
        int v = num(s);
        if (v <= 0) return -1;
        return v > 100000 ? v / 1000 : v;
    }

    @Override public boolean onNavigateUp() { finish(); return true; }
}
