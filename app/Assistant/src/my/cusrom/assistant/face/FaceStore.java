package my.cusrom.assistant.face;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Simpan templat muka & ambang padanan dalam storan peribadi app (tak keluar dari phone). */
public final class FaceStore {
    private static final String FILE = "face_templates.bin";
    private static final String PREFS = "face";

    public static List<float[]> load(Context c) {
        List<float[]> out = new ArrayList<>();
        File f = new File(c.getFilesDir(), FILE);
        if (!f.isFile()) return out;
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
            int n = in.readInt(), len = in.readInt();
            if (len != FaceEngine.FEAT) return out;
            for (int i = 0; i < n; i++) {
                float[] t = new float[len];
                for (int j = 0; j < len; j++) t[j] = in.readFloat();
                out.add(t);
            }
        } catch (Exception ignored) { }
        return out;
    }

    public static void save(Context c, List<float[]> templates) throws Exception {
        File tmp = new File(c.getFilesDir(), FILE + ".tmp");
        try (DataOutputStream o = new DataOutputStream(new FileOutputStream(tmp))) {
            o.writeInt(templates.size());
            o.writeInt(FaceEngine.FEAT);
            for (float[] t : templates) for (float v : t) o.writeFloat(v);
        }
        if (!tmp.renameTo(new File(c.getFilesDir(), FILE))) throw new Exception("rename failed: " + FILE);
        prefs(c).edit().putFloat("threshold", computeThreshold(templates)).apply();
    }

    public static void clear(Context c) {
        new File(c.getFilesDir(), FILE).delete();
        prefs(c).edit().remove("threshold").apply();
    }

    public static boolean enrolled(Context c) { return new File(c.getFilesDir(), FILE).isFile(); }

    /** Ambang = persentil-90 jarak jiran terdekat antara templat sendiri x faktor kepekaan. */
    static float computeThreshold(List<float[]> t) {
        int n = t.size();
        float[] nn = new float[n];
        for (int i = 0; i < n; i++) {
            float best = Float.MAX_VALUE;
            for (int j = 0; j < n; j++) if (i != j) best = Math.min(best, FacePixels.distance(t.get(i), t.get(j), best));
            nn[i] = best;
        }
        Arrays.sort(nn);
        return nn[Math.min(n - 1, (int) (n * 0.9f))];
    }

    public static float threshold(Context c) {
        return prefs(c).getFloat("threshold", 0f) * sensitivity(c);
    }

    /** 1.0 = ketat (paling selamat) .. 1.6 = longgar (lebih mudah buka). Lalai 1.3. */
    public static float sensitivity(Context c) { return prefs(c).getFloat("sensitivity", 1.3f); }
    public static void setSensitivity(Context c, float v) { prefs(c).edit().putFloat("sensitivity", v).apply(); }

    public static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", true); }
    public static void setEnabled(Context c, boolean v) { prefs(c).edit().putBoolean("enabled", v).apply(); }

    /** Jarak ke templat terdekat. */
    public static float bestDistance(List<float[]> templates, float[] f) {
        float best = Float.MAX_VALUE;
        for (float[] t : templates) best = Math.min(best, FacePixels.distance(t, f, best));
        return best;
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
}
