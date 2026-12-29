package my.cusrom.assistant.theme;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.Toast;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** Paparan › Fon & ikon › Pek ikon: pemilih launcher CusRom + pek ikon luar untuk Mod PC. */
public class IconPackActivity extends Activity {
    private static final int REQ_IMPORT = 7;
    private LinearLayout root;
    private int fixed;
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = Ui.page(this, getString(R.string.iconpack_title), getString(R.string.iconpack_sub));
        fixed = root.getChildCount();
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
    }

    private void build() {
        while (root.getChildCount() > fixed) root.removeViewAt(fixed);

        // 1. Skrin utama: pemilihnya dalam launcher CusRom sendiri
        LinearLayout tg = Ui.group(root);
        Ui.nav(tg, R.drawable.ic_m_palette, getString(R.string.iconpack_home), getString(R.string.iconpack_home_sub), () -> {
            Intent i = new Intent().setClassName("my.cusrom.launcher", "my.cusrom.launcher.Utama").putExtra("pek", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { startActivity(i); } catch (RuntimeException ignored) { }
        });

        // 2. Pek ikon luar (Mod PC)
        Ui.section(root, getString(R.string.iconpack_sec_pc));
        LinearLayout pg = Ui.group(root);
        String sel = IconPacks.selected(this);
        Ui.Row def = Ui.choice(pg, getString(R.string.iconpack_pc_default), null, () -> { IconPacks.select(this, null); build(); });
        def.mark(sel == null);
        IconPreview.attach(def, IconPreview.original(this, 5), 2);
        for (IconPacks.Pack p : IconPacks.list(this)) {
            String sub = p.file != null ? getString(R.string.iconpack_imported) : getString(R.string.iconpack_installed);
            Ui.Row r = Ui.choice(pg, p.label, sub, () -> { IconPacks.select(this, p.pkg); build(); });
            r.mark(p.pkg.equals(sel));
            IconPreview.attach(r, IconPreview.pack(this, p, 5), 2);
            if (p.file != null) r.view.setOnLongClickListener(v -> { confirmRemove(p); return true; });
        }
        LinearLayout ag = Ui.group(root);
        Ui.nav(ag, R.drawable.ic_m_download, getString(R.string.iconpack_import), getString(R.string.iconpack_import_sub), () -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/vnd.android.package-archive");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/vnd.android.package-archive", "application/octet-stream"});
            try { startActivityForResult(i, REQ_IMPORT); } catch (Exception e) { toast(R.string.iconpack_import_fail); }
        });
        Ui.nav(ag, R.drawable.ic_m_palette, getString(R.string.iconpack_store), getString(R.string.iconpack_store_sub), () -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=icon%20pack&c=apps"))); }
            catch (Exception e) { toast(R.string.iconpack_store_fail); }
        });
        Ui.note(root, getString(R.string.iconpack_note));
    }

    private void confirmRemove(IconPacks.Pack p) {
        new AlertDialog.Builder(this).setTitle(p.label).setMessage(R.string.iconpack_remove_msg)
                .setPositiveButton(R.string.iconpack_remove, (d, w) -> { IconPacks.remove(this, p); build(); })
                .setNegativeButton(R.string.theme_cancel, null).show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_IMPORT || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        new Thread(() -> {
            String pkg = IconPacks.importApk(this, u);
            h.post(() -> {
                if (pkg == null) { toast(R.string.iconpack_import_fail); return; }
                IconPacks.select(this, pkg);
                toast(R.string.iconpack_import_ok);
                if (!isDestroyed()) build();
            });
        }, "iconpack-import").start();
    }

    private void toast(int s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
