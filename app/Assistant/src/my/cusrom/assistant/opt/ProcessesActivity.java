package my.cusrom.assistant.opt;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** RAM & app: jumlah memori + app ikut PSS, Tamatkan (force-stop), tekan lama = kecualikan. */
public class ProcessesActivity extends Activity {
    private TextView used, free;
    private LinearLayout list;
    private final java.util.Set<String> ended = new java.util.HashSet<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.opt_apps), null);
        Ui.Pal p = Ui.pal(this);
        LinearLayout hero = Ui.hero(root, Ui.TONE_SURFACE);
        used = Ui.text(this, "", 26, p.onSurface, false);
        hero.addView(used);
        free = Ui.text(this, "", 14, p.primary, true);
        free.setPadding(0, Ui.dp(this, 4), 0, 0);
        hero.addView(free);
        Ui.section(root, getString(R.string.opt_top));
        list = Ui.group(root);
        Ui.note(root, getString(R.string.opt_keep_hint));
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private void load() {
        Optimizer.Snapshot s = Optimizer.quick(this);
        used.setText(getString(R.string.opt_used, Optimizer.size(s.ramTotal - s.ramAvail), Optimizer.size(s.ramTotal)));
        free.setText(getString(R.string.opt_free, Optimizer.size(s.ramAvail)));
        new Thread(() -> {
            List<Optimizer.AppMem> apps = Optimizer.topApps(this, 15);
            runOnUiThread(() -> { if (!isDestroyed()) fill(apps); });
        }, "opt-ram").start();
    }

    private void fill(List<Optimizer.AppMem> apps) {
        list.removeAllViews();
        Ui.Pal p = Ui.pal(this);
        java.util.Set<String> keep = Optimizer.keep(this);
        for (Optimizer.AppMem a : apps) {
            boolean kept = keep.contains(a.pkg), done = ended.contains(a.pkg);
            boolean locked = a.isProtected || done;
            int tag = done ? R.string.opt_ended : kept ? R.string.opt_tag_kept : a.isProtected ? R.string.opt_tag_prot
                    : a.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE ? R.string.opt_tag_open : R.string.opt_tag_bg;
            Ui.Row r = Ui.row(list, 0, a.label.toString(), getString(tag), null);
            if (a.icon != null) {
                ImageView iv = new ImageView(this);
                iv.setImageDrawable(a.icon);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
                ilp.rightMargin = Ui.dp(this, 16);
                r.view.addView(iv, 0, ilp);
            }
            TextView mb = Ui.text(this, done ? "–" : Optimizer.size(a.pssKb * 1024), 15, p.onSurface, true);
            r.view.addView(mb);
            TextView end = Ui.text(this, getString(done ? R.string.opt_ended : kept ? R.string.opt_tag_kept : R.string.opt_end), 13,
                    locked || kept ? p.onSurfaceVar : p.primary, true);
            end.setGravity(android.view.Gravity.CENTER);
            end.setMinHeight(Ui.dp(this, 36));
            end.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
            android.graphics.drawable.GradientDrawable bd = new android.graphics.drawable.GradientDrawable();
            bd.setCornerRadius(Ui.dp(this, 18));
            bd.setStroke(Ui.dp(this, 1), p.outline);
            end.setBackground(bd);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-2, -2);
            elp.leftMargin = Ui.dp(this, 12);
            r.view.addView(end, elp);
            if (!locked && !kept) end.setOnClickListener(v -> confirmEnd(a));
            if (!a.isProtected) {
                r.view.setLongClickable(true);
                r.view.setOnLongClickListener(v -> { Optimizer.toggleKeep(this, a.pkg); load(); return true; });
            }
        }
    }

    private void confirmEnd(Optimizer.AppMem a) {
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.opt_end_title, a.label))
                .setMessage(R.string.opt_end_msg)
                .setPositiveButton(R.string.opt_end, (d, w) -> {
                    if (Optimizer.forceStop(this, a.pkg)) ended.add(a.pkg);
                    load();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
