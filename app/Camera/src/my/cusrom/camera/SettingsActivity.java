package my.cusrom.camera;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraManager;
import android.os.Bundle;
import android.util.Range;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import my.cusrom.glass.GlassKit;
import java.util.ArrayList;
import java.util.List;

/** Tetapan kamera: resolusi foto & video, komposisi, simpanan. */
public class SettingsActivity extends Activity {
    private Prefs prefs;
    private LinearLayout list;
    private Cam.Info back, frontI;
    private final List<Cam.Info> infos = new ArrayList<>();

    private boolean glass;
    private int grey = Ui.GREY;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);
        prefs = new Prefs(this);
        glass = GlassKit.page(this, 0xFF121214, true);
        if (glass) grey = 0xFFC7C7CC;   // kelabu biasa kurang kontras atas kaca
        getWindow().setStatusBarColor(glass ? 0 : 0xFF000000);
        getWindow().setNavigationBarColor(glass ? 0 : 0xFF000000);
        infos.addAll(Cam.scanQuiet(getSystemService(CameraManager.class)));
        prefs.fixSizes(infos);
        for (Cam.Info i : infos) {
            if (i.back() && (back == null || i.id.equals("0"))) back = i;
            if (i.facing == 0 && frontI == null) frontI = i;
        }
        ScrollView sv = new ScrollView(this);
        if (!glass) sv.setBackgroundColor(0xFF000000);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        setContentView(sv);
        sv.setOnApplyWindowInsetsListener((v, ins) -> {
            android.graphics.Insets in = ins.getInsets(WindowInsets.Type.systemBars());
            list.setPadding(0, in.top, 0, in.bottom + dp(16));
            return ins;
        });
        build();
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private void build() {
        list.removeAllViews();
        TextView title = Ui.text(this, getString(R.string.settings_title), 26, 0xFFFFFFFF, true);
        title.setGravity(Gravity.START);
        title.setPadding(dp(20), dp(20), dp(20), dp(4));
        list.addView(title);

        group(R.string.g_photo);
        LinearLayout g = card();
        String[] ratios = {"4:3", "16:9", "1:1"};
        for (int r = 0; r < 3; r++) {
            final int ratio = r;
            float aspect = r == Prefs.RATIO_169 ? 16 / 9f : 4 / 3f;
            List<Size> sizes = back == null ? new ArrayList<>() : sizes(back, aspect);
            if (sizes.isEmpty()) continue;
            Size cur = current(sizes, ratio);
            row(g, getString(R.string.s_photo_res, ratios[r]), dims(cur, ratio), mpLabel(cur, ratio), true, v -> {
                String[] items = new String[sizes.size()];
                int sel = 0;
                for (int i = 0; i < sizes.size(); i++) {
                    items[i] = mpLabel(sizes.get(i), ratio) + "  ·  " + dims(sizes.get(i), ratio);
                    if (sizes.get(i).equals(cur)) sel = i;
                }
                new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(getString(R.string.s_photo_res, ratios[ratio]))
                        .setSingleChoiceItems(items, sel, (d, w) -> {
                            Size s = sizes.get(w);
                            prefs.s("psize_" + ratio, s.getWidth() + "x" + s.getHeight());
                            d.dismiss(); build();
                        }).show();
            });
        }
        if (frontI != null && frontI.jpeg.length > 0) {
            Size f = frontI.jpeg[0];
            row(g, getString(R.string.s_front), f.getWidth() + " × " + f.getHeight(), mpLabel(f, 0), false, null);
        }
        row(g, getString(R.string.s_format), getString(R.string.s_format_sub), "JPEG", false, null);

        group(R.string.g_video);
        g = card();
        boolean has60 = back != null && back.fps != null && hasFps(back, 60);
        List<String> vq = new ArrayList<>();
        vq.add("1080p · 30 fps"); vq.add("720p · 30 fps");
        if (has60) vq.add("1080p · 60 fps");
        int q = Math.min(prefs.videoQ(), vq.size() - 1);
        row(g, getString(R.string.s_video), "H.264 · AAC", vq.get(q), true, v ->
                new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(R.string.s_video)
                        .setSingleChoiceItems(vq.toArray(new String[0]), q, (d, w) -> { prefs.i("videoq", w); d.dismiss(); build(); })
                        .show());
        if (back != null && back.hs && back.hsSizes.length > 0)
            row(g, getString(R.string.s_slomo), getString(R.string.s_slomo_sub), back.hsSizes[back.hsSizes.length - 1].getHeight() + "p+", false, null);
        row(g, getString(R.string.s_timelapse), getString(R.string.s_timelapse_sub), "1080p", false, null);

        group(R.string.g_gallery);
        g = card();
        List<android.content.pm.ResolveInfo> apps = Gallery.apps(this);
        String gp = prefs.gs(Gallery.KEY, "");
        String gname = getString(R.string.gallery_auto);
        for (android.content.pm.ResolveInfo r : apps)
            if (r.activityInfo.packageName.equals(gp)) gname = String.valueOf(r.loadLabel(getPackageManager()));
        row(g, getString(R.string.s_gallery), getString(R.string.s_gallery_sub), gname, true, v -> {
            String[] items = new String[apps.size() + 1];
            items[0] = getString(R.string.gallery_auto_long);
            int sel = 0;
            for (int i = 0; i < apps.size(); i++) {
                items[i + 1] = String.valueOf(apps.get(i).loadLabel(getPackageManager()));
                if (apps.get(i).activityInfo.packageName.equals(gp)) sel = i + 1;
            }
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(R.string.s_gallery)
                    .setSingleChoiceItems(items, sel, (d, w) -> {
                        prefs.s(Gallery.KEY, w == 0 ? "" : apps.get(w - 1).activityInfo.packageName);
                        d.dismiss(); build();
                    }).show();
        });

        group(R.string.g_compose);
        g = card();
        toggle(g, R.string.s_grid, R.string.s_grid_sub, "grid", false);
        toggle(g, R.string.s_mirror, R.string.s_mirror_sub, "mirror", true);

        group(R.string.g_keep);
        g = card();
        toggle(g, R.string.s_keep, R.string.s_keep_sub, "keep", true);
        toggle(g, R.string.s_location, R.string.s_location_sub, "location", false);

        TextView note = Ui.text(this, getString(R.string.s_note), 11, 0xFF636366, false);
        note.setGravity(Gravity.START);
        note.setPadding(dp(20), dp(14), dp(20), 0);
        list.addView(note);
    }

    private static boolean hasFps(Cam.Info i, int f) {
        for (Range<Integer> r : i.fps) if (r.getLower() == f && r.getUpper() == f) return true;
        return false;
    }

    private List<Size> sizes(Cam.Info i, float aspect) {
        List<Size> out = new ArrayList<>();
        int last = -1;
        for (Size s : i.jpeg) {
            if (Math.abs(s.getWidth() / (float) s.getHeight() - aspect) > 0.02f) continue;
            int mp = Math.round(s.getWidth() * (float) s.getHeight() / 1e6f);
            if (mp == last || mp < 2) continue;
            last = mp; out.add(s);
            if (out.size() == 4) break;
        }
        return out;
    }

    private Size current(List<Size> sizes, int ratio) {
        String w = prefs.photoSize(ratio);
        for (Size s : sizes) if ((s.getWidth() + "x" + s.getHeight()).equals(w)) return s;
        return sizes.get(0);
    }

    private static String dims(Size s, int ratio) {
        if (ratio == Prefs.RATIO_11) { int m = Math.min(s.getWidth(), s.getHeight()); return m + " × " + m; }
        return s.getWidth() + " × " + s.getHeight();
    }

    private static String mpLabel(Size s, int ratio) {
        long w = s.getWidth(), h = s.getHeight();
        if (ratio == Prefs.RATIO_11) { long m = Math.min(w, h); w = m; h = m; }
        return Math.round(w * h / 1e6) + " MP";
    }

    private void group(int title) {
        TextView t = Ui.text(this, getString(title).toUpperCase(java.util.Locale.getDefault()), 12, grey, true);
        t.setGravity(Gravity.START);
        t.setLetterSpacing(0.06f);
        t.setPadding(dp(20), dp(18), dp(20), dp(6));
        list.addView(t);
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.round(glass ? GlassKit.card(true) : 0xFF1C1C1E, dp(14)));
        c.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(16), 0, dp(16), 0);
        list.addView(c, lp);
        return c;
    }

    private void row(LinearLayout card, String label, String sub, String value, boolean active, View.OnClickListener tap) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(11), dp(14), dp(11));
        r.setMinimumHeight(dp(56));
        if (card.getChildCount() > 0) {
            View line = new View(this);
            line.setBackgroundColor(glass ? 0x24FFFFFF : 0xFF38383A);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
            lp.setMarginStart(dp(14));
            card.addView(line, lp);
        }
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView l = Ui.text(this, label, 15, 0xFFFFFFFF, false);
        l.setGravity(Gravity.START);
        text.addView(l);
        TextView s = Ui.text(this, sub, 11, grey, false);
        s.setGravity(Gravity.START);
        s.setPadding(0, dp(3), 0, 0);
        text.addView(s);
        r.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = Ui.text(this, value, 14, active ? Ui.YELLOW : grey, false);
        v.setPadding(dp(10), 0, 0, 0);
        r.addView(v);
        if (tap != null) { r.setOnClickListener(tap); r.setBackgroundResource(android.R.drawable.list_selector_background); }
        card.addView(r);
    }

    private void toggle(LinearLayout card, int label, int sub, String key, boolean def) {
        boolean on = prefs.gb(key, def);
        row(card, getString(label), getString(sub), getString(on ? R.string.on : R.string.off), on, v -> {
            boolean n = !prefs.gb(key, def);
            if (n && key.equals("location") && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 2);
            }
            prefs.b(key, n);
            build();
        });
    }
}
