package my.cusrom.assistant.opt;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.util.LinkedHashMap;
import java.util.Map;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/**
 * Diagnostik memori: zRAM, tekanan memori (PSI), app freezer & mampatan app cache, nilai lmkd.
 * Data dikumpul servis CusRom dalam system_server (MemDiag) — app tidak boleh membaca fail ini.
 * Ini data untuk menala zRAM/lmkd berdasarkan ukuran sebenar, bukan tekaan.
 */
public class MemDiagActivity extends Activity {
    static final String KEY_QUERY = "cusrom_mem_query";
    static final String KEY_OUT = "cusrom_mem_diag";
    static final String KEY_COMPACT = "cusrom_compaction";
    private final Handler h = new Handler(Looper.getMainLooper());
    private LinearLayout box;
    private ContentObserver obs;
    private String raw = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.mem_title), null);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        root.addView(box);
        Ui.button(root, getString(R.string.mem_copy), Ui.BTN_TONAL, this::copy);
        Ui.note(root, getString(R.string.mem_note));
    }

    @Override
    protected void onResume() {
        super.onResume();
        obs = new ContentObserver(h) {
            @Override public void onChange(boolean self) { render(); }
        };
        getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY_OUT), false, obs);
        try {
            Settings.Global.putString(getContentResolver(), KEY_QUERY, String.valueOf(System.currentTimeMillis()));
        } catch (Exception ignored) { }
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (obs != null) getContentResolver().unregisterContentObserver(obs);
    }

    private void render() {
        raw = Settings.Global.getString(getContentResolver(), KEY_OUT);
        box.removeAllViews();
        if (raw == null || raw.isEmpty()) {
            Ui.value(Ui.group(box), getString(R.string.mem_status), getString(R.string.mem_waiting));
            return;
        }
        Map<String, String> m = new LinkedHashMap<>();
        for (String kv : raw.split(";")) {
            int i = kv.indexOf('=');
            if (i > 0) m.put(kv.substring(0, i), kv.substring(i + 1));
        }
        long total = l(m.get("mem_total_kb")) * 1024, avail = l(m.get("mem_avail_kb")) * 1024;
        long swT = l(m.get("swap_total_kb")) * 1024, swF = l(m.get("swap_free_kb")) * 1024;
        long orig = l(m.get("zram_orig")), compr = l(m.get("zram_compr")), used = l(m.get("zram_used"));

        Ui.section(box, getString(R.string.mem_sec_ram));
        LinearLayout g = Ui.group(box);
        Ui.value(g, getString(R.string.mem_total), Optimizer.size(total));
        Ui.value(g, getString(R.string.mem_avail), Optimizer.size(avail));
        Ui.value(g, getString(R.string.mem_zram), getString(R.string.mem_zram_fmt,
                Optimizer.size(swT - swF), Optimizer.size(swT), s(m.get("zram_alg"))));
        Ui.value(g, getString(R.string.mem_ratio), compr > 0
                ? String.format(java.util.Locale.ROOT, "%.1fx  (%s → %s)", orig / (double) compr,
                        Optimizer.size(orig), Optimizer.size(used)) : "–");
        Ui.value(g, getString(R.string.mem_psi), getString(R.string.mem_psi_fmt,
                s(m.get("psi_some")), s(m.get("psi_full"))));

        Ui.section(box, getString(R.string.mem_sec_android));
        LinearLayout a = Ui.group(box);
        Ui.value(a, getString(R.string.mem_freezer), onOff(m.get("freezer")));
        if ("1".equals(m.get("kernel_compact"))) {
            boolean pref = "1".equals(m.get("compaction_pref"));
            Ui.toggle(a, R.drawable.ic_m_memory, getString(R.string.mem_compact),
                    getString(R.string.mem_compact_sub, onOff(m.get("compaction"))), pref, on -> {
                        try {
                            Settings.Global.putString(getContentResolver(), KEY_COMPACT, on ? "1" : "0");
                        } catch (Exception e) {
                            Toast.makeText(this, R.string.mem_compact_fail, Toast.LENGTH_SHORT).show();
                        }
                    });
        } else {
            Ui.value(a, getString(R.string.mem_compact), getString(R.string.mem_no_kernel));
        }
        StringBuilder lmk = new StringBuilder();
        for (String k : new String[]{"swap_free_low_percentage", "thrashing_limit", "psi_partial_stall_ms"}) {
            String v = m.get("lmk_" + k);
            if (v != null && !v.isEmpty()) lmk.append(lmk.length() > 0 ? ", " : "").append(k).append('=').append(v);
        }
        Ui.value(a, getString(R.string.mem_lmkd), lmk.length() == 0 ? getString(R.string.mem_default) : lmk.toString());
        if (m.containsKey("error")) Ui.value(a, getString(R.string.mem_status), s(m.get("error")));
    }

    private String onOff(String v) {
        return "1".equals(v) ? getString(R.string.mem_on) : "0".equals(v) ? getString(R.string.mem_off) : "?";
    }

    private static String s(String v) { return v == null || v.isEmpty() ? "–" : v; }

    private static long l(String v) {
        try { return Long.parseLong(v.trim()); } catch (Exception e) { return 0; }
    }

    private void copy() {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm == null || raw == null) return;
        cm.setPrimaryClip(ClipData.newPlainText("CusRom memory", raw));
        Toast.makeText(this, R.string.mem_copied, Toast.LENGTH_SHORT).show();
    }
}
