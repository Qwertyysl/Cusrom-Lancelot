package my.cusrom.assistant.face;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.graphics.Outline;
import android.view.ViewOutlineProvider;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;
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
    private static final int REQ_CONFIRM = 2;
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
    private TextView enrollBtn, testBtn, deleteBtn;
    private Switch enableSw;
    private SeekBar sensBar;
    /** Tindakan sensitif yang menunggu pengesahan PIN/corak/kata laluan. */
    private Runnable pending;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        flip = getSharedPreferences("face", MODE_PRIVATE).getBoolean("flip", false);
        LinearLayout root = Ui.page(this, "Face unlock", null);
        Ui.Pal p = Ui.pal(this);

        LinearLayout hero = Ui.hero(root, Ui.TONE_SURFACE);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        int sz = Ui.dp(this, 200);
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        preview.setBackgroundColor(Ui.alpha(p.onSurface, 0.08f));
        preview.setImageResource(R.drawable.ic_m_face);
        preview.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.alpha(p.onSurfaceVar, 0.5f)));
        preview.setPadding(sz / 4, sz / 4, sz / 4, sz / 4);
        preview.setClipToOutline(true);
        preview.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        hero.addView(preview, new LinearLayout.LayoutParams(sz, sz));
        status = Ui.text(this, "", 16, p.onSurface, true);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, Ui.dp(this, 16), 0, 0);
        hero.addView(status, new LinearLayout.LayoutParams(-1, -2));
        enrollBtn = Ui.button(hero, "Daftar muka", Ui.BTN_FILLED, () -> {
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                startMode(Mode.ENROLL);   // minta kebenaran kamera dahulu
                return;
            }
            confirmThen("Sahkan untuk mendaftar muka", () -> startMode(Mode.ENROLL));
        });
        testBtn = Ui.button(hero, "Uji pengecaman", Ui.BTN_TONAL, () -> startMode(Mode.TEST));

        Ui.section(root, "Tetapan");
        LinearLayout g = Ui.group(root);
        enableSw = Ui.toggle(g, R.drawable.ic_m_face, "Buka kunci dengan muka", "Selepas PIN pertama selepas restart",
                FaceStore.enabled(this), on -> {
                    FaceStore.setEnabled(this, on);
                    applySystemSettings(on && FaceStore.enrolled(this));
                });
        sensBar = Ui.slider(g, "Kepekaan", 6, sensStep(),
                v -> v <= 1 ? "Ketat" : v >= 5 ? "Mudah" : "Sederhana",
                (v, done) -> {
                    if (!done) return;
                    if (v <= sensStep()) {          // lebih ketat: selamat, terus simpan
                        FaceStore.setSensitivity(this, 1f + v / 10f);
                        return;
                    }
                    // lebih mudah dibuka: wajib sahkan PIN dahulu
                    sensBar.setProgress(sensStep());
                    confirmThen("Sahkan untuk ubah kepekaan", () -> {
                        FaceStore.setSensitivity(this, 1f + v / 10f);
                        sensBar.setProgress(v);
                    });
                });
        deleteBtn = Ui.button(root, "Padam data muka", Ui.BTN_TEXT, () ->
                confirmThen("Sahkan untuk padam data muka", () -> {
                    stopCam();
                    FaceStore.clear(this);
                    applySystemSettings(false);
                    refresh("Muka dipadam. Face unlock dimatikan.");
                }));
        info = Ui.note(root, "");
        refresh(null);
    }

    private int sensStep() { return Math.round((FaceStore.sensitivity(this) - 1f) * 10); }

    /**
     * Daftar/padam muka & longgarkan kepekaan hanya selepas PIN/corak/kata laluan peranti disahkan.
     * Tiada kunci skrin selamat (intent null) -> terus (face unlock sendiri perlukan PIN).
     */
    private void confirmThen(String title, Runnable action) {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        Intent ci = km == null ? null
                : km.createConfirmDeviceCredentialIntent(title, "Masukkan PIN, corak atau kata laluan anda");
        if (ci == null) { action.run(); return; }
        pending = action;
        try {
            startActivityForResult(ci, REQ_CONFIRM);
        } catch (Exception e) {
            pending = null;
            Log.w(FaceTrustAgent.TAG, "pengesahan PIN", e);
            status.setText("Tidak dapat membuka pengesahan PIN");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_CONFIRM) return;
        Runnable r = pending;
        pending = null;
        if (res == RESULT_OK && r != null) r.run();
        else status.setText("Pengesahan dibatalkan");
    }

    private void refresh(String msg) {
        boolean enrolled = FaceStore.enrolled(this);
        enableSw.setChecked(FaceStore.enabled(this) && enrolled);
        ((View) enableSw.getParent()).setEnabled(enrolled);
        ((View) enableSw.getParent()).setAlpha(enrolled ? 1f : 0.5f);
        testBtn.setVisibility(enrolled ? View.VISIBLE : View.GONE);
        deleteBtn.setVisibility(enrolled ? View.VISIBLE : View.GONE);
        enrollBtn.setText(enrolled ? "Daftar semula" : "Daftar muka");
        info.setText("Selepas restart, kali pertama wajib guna PIN; selepas itu face unlock aktif sehingga "
                + "~4 jam. Kamera hanya hidup bila anda sendiri menghidupkan skrin, tidak dalam poket, dan "
                + "berhenti selepas 3 cubaan gagal. Ini face unlock kelas lemah — gambar/video muka mungkin "
                + "boleh menipunya, jadi app bank tetap minta cap jari/PIN. Semua data muka kekal dalam phone.");
        status.setText(msg != null ? msg : enrolled ? "Muka berdaftar" : "Belum didaftar");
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
        runOnUiThread(() -> { preview.setPadding(0, 0, 0, 0); preview.setImageTintList(null); preview.setImageBitmap(bmp); });
    }

    private void ui(String s) { runOnUiThread(() -> status.setText(s)); }

    @Override
    public void onError(String msg) { runOnUiThread(() -> { stopCam(); status.setText(msg); }); }

    /**
     * Hidupkan "Active Unlock" SystemUI (pencetus imbasan bila skrin hidup / bouncer) & maklumkan
     * agent supaya ia hanya mengurus trust bila muka berdaftar & diaktifkan. (Senarai trust agent
     * dibaca TrustManager dari LockSettings, bukan Settings.Secure — jadi tidak ditulis di sini.)
     */
    private void applySystemSettings(boolean on) {
        FaceTrustAgent.settingsChanged();
        ContentResolver cr = getContentResolver();
        try {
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
