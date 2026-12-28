package my.cusrom.camera;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

/**
 * App galeri untuk butang foto terakhir. Urutan: pilihan pengguna dalam Tetapan, Galeri CusRom, galeri lalai sistem
 * (jika bukan Google Photos), galeri sistem lain, kemudian pemilih Android.
 */
final class Gallery {
    private static final String TAG = "CusRomCam";
    static final String KEY = "gallery";
    private static final String PHOTOS = "com.google.android.apps.photos";
    private static final String OURS = "my.cusrom.gallery";
    private static final String REVIEW = "com.android.camera.action.REVIEW";
    /** URI content contoh: penapis galeri biasanya mensyaratkan skema content. */
    private static final Uri SAMPLE = Uri.parse("content://media/external/images/media/1");

    private Gallery() { }

    /** App yang boleh membuka foto (satu entri setiap pakej, tanpa app ini). */
    static List<ResolveInfo> apps(Context c) {
        PackageManager pm = c.getPackageManager();
        List<ResolveInfo> out = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        Intent probe = new Intent(Intent.ACTION_VIEW).setDataAndType(SAMPLE, "image/jpeg");
        for (ResolveInfo r : pm.queryIntentActivities(probe, 0)) {
            String p = r.activityInfo.packageName;
            if (p.equals(c.getPackageName()) || seen.contains(p)) continue;
            seen.add(p); out.add(r);
        }
        return out;
    }

    private static boolean handles(Context c, String pkg, Uri u, String type) {
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, type).setPackage(pkg);
        return !c.getPackageManager().queryIntentActivities(i, 0).isEmpty();
    }

    /** Pakej sasaran, atau null untuk pemilih sistem. */
    static String target(Context c, Prefs prefs, Uri u, String type) {
        PackageManager pm = c.getPackageManager();
        String want = prefs.gs(KEY, "");
        if (!want.isEmpty() && handles(c, want, u, type)) return want;
        if (handles(c, OURS, u, type)) return OURS;
        ResolveInfo d = pm.resolveActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, type), PackageManager.MATCH_DEFAULT_ONLY);
        String def = d == null || d.activityInfo == null ? null : d.activityInfo.packageName;
        // "android" = ResolverActivity (tiada lalai dipilih)
        if (def != null && !def.equals("android") && !def.equals(PHOTOS) && !def.equals(c.getPackageName())) return def;
        String photos = null;
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_VIEW).setDataAndType(u, type), 0)) {
            String p = r.activityInfo.packageName;
            if (p.equals(c.getPackageName())) continue;
            if (p.equals(PHOTOS)) { photos = p; continue; }
            boolean sys = (r.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (sys && !p.startsWith("com.google.")) return p;
        }
        return def != null && !def.equals("android") ? def : photos;
    }

    static void open(Context c, Prefs prefs, Uri u, String type) {
        String pkg = target(c, prefs, u, type);
        Log.i(TAG, "galeri: " + pkg + " untuk " + type);
        if (pkg != null) {
            for (String act : new String[]{REVIEW, Intent.ACTION_VIEW}) {
                Intent i = new Intent(act).setDataAndType(u, type).setPackage(pkg)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try { c.startActivity(i); return; } catch (Exception ignored) { }
            }
        }
        try {
            c.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) { Log.w(TAG, "galeri", e); }
    }
}
