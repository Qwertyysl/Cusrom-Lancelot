package my.cusrom.battery.face;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** Skrin tetapan Face Unlock: daftar, uji, kepekaan, padam. */
public class FaceActivity extends Activity implements CameraFrames.Listener {
    private static final int TARGET = 20;           // bilangan templat semasa daftar
    private static final long GAP_MS = 250;         // jarak masa antara sampel
    private static final String KEY_AGENTS = "enabled_trust_agents";
    private static final String KEY_WAKE = "active_unlock_on_wake";
    private static final String KEY_INTENT = "active_unlock_on_unlock_intent";

    private enum Mode { IDLE, ENROLL, TEST }
    private volatile Mode mode = Mode.IDLE;
    private CameraFrames cam;
    private final List<float[]> captured = new ArrayList<>();
    private long lastCapture;
    private int noFace;
    private boolean flip;

    private ImageView preview;
    private TextView status, info;
    private Button enrollBtn, testBtn, deleteBtn;
    private Switch enableSw;
    private SeekBar sens;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        flip = getSharedPreferences("face", MODE_PRIVATE).getBoolean("flip", false);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView title = new TextView(this);
        title.setText("Face Unlock CusROM");
        title.setTextSize(22);
        root.addView(title);

        info = new TextView(this);
        info.setTextSize(13);
        info.setPadding(0, pad / 2, 0, pad / 2);
        root.addView(info);

        preview = new ImageView(this);
        preview.setBackgroundColor(Color.BLACK);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(preview, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pad * 18));

        status = new TextView(this);
        status.setTextSize(16);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, pad / 2, 0, pad / 2);
        root.addView(status);

        enrollBtn = button(root, "Daftar muka", v -> startMode(Mode.ENROLL));
        testBtn = button(root, "Uji pengecaman", v -> startMode(Mode.TEST));
        deleteBtn = button(root, "Padam muka", v -> {
            stopCam();
            FaceStore.clear(this);
            applySystemSettings(false);
            refresh("Muka dipadam. Face unlock dimatikan.");
        });

        enableSw = new Switch(this);
        enableSw.setText("Buka kunci dengan muka");
        enableSw.setOnCheckedChangeListener((s, on) -> {
            FaceStore.setEnabled(this, on);
            applySystemSettings(on && FaceStore.enrolled(this));
        });
        root.addView(enableSw);

        TextView sl = new TextView(this);
        sl.setText("Kepekaan (kiri = ketat/selamat, kanan = mudah buka)");
        sl.setPadding(0, pad, 0, 0);
        root.addView(sl);
        sens = new SeekBar(this);
        sens.setMax(6); // 1.0 .. 1.6
        sens.setProgress(Math.round((FaceStore.sensitivity(this) - 1f) * 10));
        sens.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) { if (u) FaceStore.setSensitivity(FaceActivity.this, 1f + p / 10f); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        root.addView(sens);

        setContentView(root);
        refresh(null);
    }

    private Button button(LinearLayout root, String text, View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setOnClickListener(l);
        root.addView(btn);
        return btn;
    }

    private void refresh(String msg) {
        boolean enrolled = FaceStore.enrolled(this);
        enableSw.setChecked(FaceStore.enabled(this) && enrolled);
        enableSw.setEnabled(enrolled);
        testBtn.setEnabled(enrolled);
        deleteBtn.setEnabled(enrolled);
        enrollBtn.setText(enrolled ? "Daftar semula muka" : "Daftar muka");
        info.setText("Status: " + (enrolled ? "muka berdaftar" : "belum daftar") + "\n\n"
                + "• Selepas restart, kali pertama WAJIB guna PIN.\n"
                + "• Selepas buka dengan PIN, face unlock aktif sehingga ~4 jam tanpa PIN.\n"
                + "• Ini face unlock kelas lemah: gambar/video muka anda mungkin boleh menipunya. "
                + "Jangan guna untuk app bank. Semua data muka kekal dalam phone.");
        status.setText(msg == null ? "" : msg);
    }

    private void startMode(Mode m) {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
            return;
        }
        stopCam();
        captured.clear();
        noFace = 0;
        mode = m;
        status.setText(m == Mode.ENROLL ? "Pandang skrin, gerakkan kepala sedikit kiri/kanan…" : "Pandang skrin…");
        cam = new CameraFrames(this, this);
        cam.start(null);
    }

    @Override
    public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) status.setText("Kebenaran kamera OK — tekan butang sekali lagi");
        else status.setText("Kebenaran kamera diperlukan");
    }

    @Override
    public void onFrame(int[] gray, int w, int h) {
        if (flip) FaceScanService.rotate180(gray);
        showPreview(gray, w, h);
        FaceEngine.Result r = FaceEngine.extract(gray, w, h);
        if (r.feature == null) {
            // Orientasi sensor salah pada sesetengah firmware -> cuba terbalikkan sekali
            if (++noFace == 15 && mode == Mode.ENROLL) {
                flip = !flip;
                getSharedPreferences("face", MODE_PRIVATE).edit().putBoolean("flip", flip).apply();
            }
            ui(r.status);
            return;
        }
        noFace = 0;
        if (mode == Mode.ENROLL) {
            long now = System.currentTimeMillis();
            if (now - lastCapture < GAP_MS) return;
            lastCapture = now;
            captured.add(r.feature);
            ui("Merekod " + captured.size() + "/" + TARGET + "…");
            if (captured.size() >= TARGET) {
                mode = Mode.IDLE;
                try {
                    FaceStore.save(this, new ArrayList<>(captured));
                    FaceStore.setEnabled(this, true);
                    applySystemSettings(true);
                    runOnUiThread(() -> { stopCam(); refresh("Siap! Kunci skrin dan cuba. Tekan \"Uji\" untuk semak."); });
                } catch (Exception e) {
                    runOnUiThread(() -> { stopCam(); refresh("Gagal simpan: " + e.getMessage()); });
                }
            }
        } else if (mode == Mode.TEST) {
            float d = FaceStore.bestDistance(FaceStore.load(this), r.feature);
            float t = FaceStore.threshold(this);
            ui(String.format("%s  (jarak %.2f / ambang %.2f)", d < t ? "✓ DIKENALI" : "✗ tidak padan", d, t));
        }
    }

    private void showPreview(int[] g, int w, int h) {
        int sw = w / 2, sh = h / 2;
        int[] px = new int[sw * sh];
        for (int y = 0; y < sh; y++)
            for (int x = 0; x < sw; x++) {
                int v = g[(y * 2) * w + (w - 1 - x * 2)]; // cermin seperti kamera depan
                px[y * sw + x] = 0xFF000000 | (v << 16) | (v << 8) | v;
            }
        Bitmap bmp = Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888);
        runOnUiThread(() -> preview.setImageBitmap(bmp));
    }

    private void ui(String s) { runOnUiThread(() -> status.setText(s)); }

    @Override
    public void onError(String msg) { runOnUiThread(() -> { stopCam(); status.setText(msg); }); }

    /** Daftarkan agent & hidupkan "Active Unlock" SystemUI (pencetus imbasan bila skrin hidup / bouncer). */
    private void applySystemSettings(boolean on) {
        ContentResolver cr = getContentResolver();
        String me = new ComponentName(this, FaceTrustAgent.class).flattenToString();
        try {
            String cur = Settings.Secure.getString(cr, KEY_AGENTS);
            List<String> list = new ArrayList<>();
            if (cur != null) for (String s : cur.split(",")) if (!s.isEmpty() && !s.equals(me)) list.add(s);
            if (on) list.add(me);
            Settings.Secure.putString(cr, KEY_AGENTS, String.join(",", list));
            // Jangan imbas semasa skrin baru hidup (bersaing dengan proses bangun -> lag/menu power).
            Settings.Secure.putInt(cr, KEY_WAKE, 0);
            Settings.Secure.putInt(cr, KEY_INTENT, on ? 1 : 0);
        } catch (Exception e) {
            Log.w(FaceTrustAgent.TAG, "tetapan sistem", e);
            ui("Amaran: tak dapat ubah tetapan sistem (" + e.getMessage() + ")");
        }
    }

    private void stopCam() {
        mode = Mode.IDLE;
        if (cam != null) { cam.stop(); cam = null; }
    }

    @Override
    protected void onPause() { stopCam(); super.onPause(); }
}
