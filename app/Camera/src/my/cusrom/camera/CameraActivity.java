package my.cusrom.camera;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraManager;
import android.location.Location;
import android.location.LocationManager;
import android.media.Image;
import android.media.MediaActionSound;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class CameraActivity extends Activity implements GlRender.Host, Cam.Listener, Pano.Host {
    static final String TAG = "CusRomCam";

    static final int M_TIMELAPSE = 0, M_SLOMO = 1, M_VIDEO = 2, M_PHOTO = 3, M_PORTRAIT = 4, M_PANO = 5;
    private static final int[] MODE_NAMES = {R.string.mode_timelapse, R.string.mode_slomo, R.string.mode_video,
            R.string.mode_photo, R.string.mode_portrait, R.string.mode_pano};
    private static final int[] MODE_HINTS = {R.string.hint_timelapse, R.string.hint_slomo, R.string.hint_video,
            R.string.hint_photo, R.string.hint_portrait, R.string.hint_pano};

    /** Jenis intent: biasa, tangkap foto untuk app lain, tangkap video untuk app lain. */
    private static final int I_NONE = 0, I_IMAGE = 1, I_VIDEO = 2;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private Cam cam;
    private GlRender gl;
    private Saver saver;
    private Recorder recorder;
    private Pano pano;
    private MediaActionSound sound;
    private OrientationEventListener orientL;

    private List<Cam.Info> infos = new ArrayList<>();
    private Cam.Info backMain, backWide, front;
    private Cam.Info cur;
    private boolean useFront, useWide;
    private float zoom = 1;
    private int mode = M_PHOTO;
    private final List<Integer> modes = new ArrayList<>();
    private int deviceOrient;
    private int intentKind = I_NONE;
    private int sessionKind = -1;
    private Uri intentOutput;
    protected boolean secure;

    private SurfaceTexture camTex;
    private SurfaceHolder holder;
    private boolean resumed, granted;
    private boolean nightActive;
    private int darkTicks, brightTicks;
    /** HDR+: adegan julat tinggi dikesan dari pratonton; burst sedang diproses (satu pada satu masa). */
    private boolean hdrSceneOn;
    private int hdrSceneTicks;
    private volatile boolean hdrBusy;
    private final java.util.List<byte[]> hdrFrames = new java.util.ArrayList<>();
    private Cam.Shot hdrShot;
    private int hdrExpect, hdrLostN;
    private boolean capturing;
    private Size previewSize = new Size(1440, 1080);
    private volatile Night night;
    private Cam.Shot lastShot;
    private Uri lastUri;
    /** Shot yang menunggu shutter (untuk salinan pratonton ke galeri). */
    private Cam.Shot pendingShot;
    private int lookIdx;
    private final byte[][] luts = new byte[Looks.ALL_LOOKS.length][];

    // paparan
    private int W, insetTop, insetBottom;
    private FrameLayout root, vf;
    private SurfaceView sv;
    private Views.Grid grid;
    private Views.Focus focusV;
    private TextView resChip, recTime, nightBadge, vfLabel, hint, countdown, panoGuide;
    private ImageView flashBtn, moreBtn, thumb, flipBtn;
    /** Foto yang masih diproses (slot -> salinan kecil pratonton untuk paparan semakan). */
    private final java.util.Map<Saver.Slot, Bitmap> processing = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>());
    /** Cincin putar di sekeliling butang foto terakhir semasa ada foto diproses. */
    private ProgressBar thumbRing;
    /** Paparan semakan: foto sementara + bar proses, diganti foto siap secara automatik. */
    private FrameLayout review;
    private ImageView reviewImg;
    private ProgressBar reviewBar;
    private TextView reviewText;
    private Saver.Slot reviewSlot;
    private Uri reviewUri;
    private Views.Shutter shutter;
    private LinearLayout zoomRow, modeRow;
    private FrameLayout modeBox;
    private HorizontalScrollView filterStrip;
    private LinearLayout filterRow;
    private FrameLayout sheet, filterPanel;
    private GridLayout sheetGrid;
    private LinearLayout expRow;
    private SeekBar expBar;
    private ProgressBar panoBar;
    private Bitmap sample;
    private int aeSteps;
    private boolean nightFailed;

    // ------------------------------------------------------------------ kitar hayat

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        w.setStatusBarColor(0xFF000000);
        w.setNavigationBarColor(0xFF000000);
        w.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        w.setDecorFitsSystemWindows(false);
        if (secure) { setShowWhenLocked(true); setTurnScreenOn(true); }

        prefs = new Prefs(this);
        readIntent(getIntent());
        if (!prefs.keep()) { prefs.i("mode", M_PHOTO); prefs.s("look", "none"); }
        if (intentKind == I_NONE) mode = prefs.gi("mode", M_PHOTO);

        CameraManager cm = getSystemService(CameraManager.class);
        infos = Cam.scan(cm);
        prefs.fixSizes(infos);
        for (Cam.Info i : infos) if (prefs.gb(vendorKey(i.id), false)) Cam.markVendorBad(i.id);
        classify();
        useFront = prefs.gb("front", false) && front != null && intentKind == I_NONE;
        if (backMain == null && front != null) useFront = true;
        pano = new Pano(getSystemService(SensorManager.class), this, main);
        buildModes();
        if (!modes.contains(mode)) mode = M_PHOTO;

        cam = new Cam(cm, main, this);
        saver = new Saver(this, main);
        recorder = new Recorder(this);
        gl = new GlRender(this, main);
        gl.scene(this::onScene);
        gl.start();
        sound = new MediaActionSound();
        sound.load(MediaActionSound.SHUTTER_CLICK);
        sound.load(MediaActionSound.START_VIDEO_RECORDING);
        sound.load(MediaActionSound.STOP_VIDEO_RECORDING);

        buildUi();
        lookIdx = Looks.index(prefs.look());
        applyLook();
        refreshFilterStrip();
        orientL = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int o) {
                if (o == ORIENTATION_UNKNOWN) return;
                int r = ((o + 45) / 90 * 90) % 360;
                if (r != deviceOrient) { deviceOrient = r; rotateIcons(); }
            }
        };
        loadLastThumb();
    }

    private void readIntent(Intent i) {
        String a = i == null ? null : i.getAction();
        if (MediaStore.ACTION_IMAGE_CAPTURE.equals(a) || MediaStore.ACTION_IMAGE_CAPTURE_SECURE.equals(a)) {
            intentKind = I_IMAGE; mode = M_PHOTO;
        } else if (MediaStore.ACTION_VIDEO_CAPTURE.equals(a)) {
            intentKind = I_VIDEO; mode = M_VIDEO;
        } else if (MediaStore.INTENT_ACTION_VIDEO_CAMERA.equals(a)) {
            mode = M_VIDEO; prefs.i("mode", M_VIDEO);
        }
        if (intentKind != I_NONE) {
            Object o = i.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri.class);
            intentOutput = o instanceof Uri ? (Uri) o : null;
        }
    }

    private void classify() {
        for (Cam.Info i : infos) {
            if (i.back()) {
                if (backMain == null || i.id.equals("0")) backMain = i;
            } else if (i.facing == 0 /* FRONT */ && front == null) front = i;
        }
        if (backMain != null) {
            for (Cam.Info i : infos) {
                if (!i.back() || i == backMain) continue;
                // ultra-lebar: medan pandangan jauh lebih luas dan sensor bukan 2 MP (makro/kedalaman)
                if (i.pixels() >= 4_000_000 && i.hfov > backMain.hfov * 1.3) {
                    if (backWide == null || i.hfov > backWide.hfov) backWide = i;
                }
            }
        }
        Log.i(TAG, "utama=" + (backMain == null ? null : backMain.id) + " lebar=" + (backWide == null ? null : backWide.id)
                + " depan=" + (front == null ? null : front.id));
    }

    private Cam.Info mainForSlomo() { return backMain != null ? backMain : front; }

    private void buildModes() {
        modes.clear();
        if (intentKind == I_IMAGE) { modes.add(M_PHOTO); return; }
        if (intentKind == I_VIDEO) { modes.add(M_VIDEO); return; }
        modes.add(M_TIMELAPSE);
        Cam.Info s = mainForSlomo();
        if (s != null && s.hs && s.hsSizes.length > 0) modes.add(M_SLOMO);
        modes.add(M_VIDEO);
        modes.add(M_PHOTO);
        modes.add(M_PORTRAIT);
        if (pano.supported()) modes.add(M_PANO);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        orientL.enable();
        granted = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        if (!granted) {
            requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        reopen();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code == 1) {
            granted = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
            if (granted) reopen();
            else { Toast.makeText(this, R.string.err_permission, Toast.LENGTH_LONG).show(); finish(); }
        }
    }

    @Override protected void onPause() {
        resumed = false;
        orientL.disable();
        if (recorder.active()) stopRec();
        if (pano.running()) pano.stop();
        main.removeCallbacks(tick);
        portraitLive(false);
        cancelCountdown();
        cam.close();
        super.onPause();
    }

    @Override protected void onDestroy() {
        cam.quit();
        gl.release();
        saver.shutdown();
        pExec.shutdownNow();
        sound.release();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ buka kamera ikut mod

    private boolean isVideoMode() { return mode == M_VIDEO || mode == M_SLOMO || mode == M_TIMELAPSE; }

    private float photoAspect() { return prefs.ratio() == Prefs.RATIO_169 ? 16 / 9f : 4 / 3f; }

    private void reopen() {
        if (!resumed || !granted || camTex == null || holder == null) return;
        cur = useFront ? front : (useWide && backWide != null ? backWide : backMain);
        if (cur == null) { onError("no camera"); return; }
        int kind; Size still = null; Range<Integer> fps = null;
        switch (mode) {
            case M_VIDEO: {
                int q = prefs.videoQ();
                boolean has60 = hasFps(cur, 60);
                previewSize = q == 1 ? new Size(1280, 720) : new Size(1920, 1080);
                if (!contains(cur.priv, previewSize)) previewSize = Cam.pick(cur.priv, 16 / 9f, 0, 1920);
                fps = new Range<>(q == 2 && has60 ? 60 : 30, q == 2 && has60 ? 60 : 30);
                kind = Cam.S_VIDEO;
                break;
            }
            case M_TIMELAPSE:
                previewSize = contains(cur.priv, new Size(1920, 1080)) ? new Size(1920, 1080) : Cam.pick(cur.priv, 16 / 9f, 0, 1920);
                fps = new Range<>(30, 30);
                kind = Cam.S_VIDEO;
                break;
            case M_SLOMO: {
                useFront = false; useWide = false;
                cur = mainForSlomo();
                Size best = null; int bestFps = 0;
                for (Size s : cur.hsSizes) {
                    int f = slomoFps(cur, s);
                    if (s.getWidth() == 1280 && s.getHeight() == 720 && f >= 120) { best = s; bestFps = f; break; }
                    if (best == null || f > bestFps) { best = s; bestFps = f; }
                }
                previewSize = best;
                fps = new Range<>(bestFps, bestFps);
                kind = Cam.S_SLOMO;
                break;
            }
            case M_PANO:
                previewSize = Cam.pick(cur.priv, 4 / 3f, 1440L * 1080, 1440);
                kind = Cam.S_PREVIEW;
                break;
            default: {
                float a = photoAspect();
                previewSize = Cam.pick(cur.priv, a, a > 1.5f ? 1920L * 1080 : 1440L * 1080, 1920);
                boolean wantNight = !nightFailed && mode == M_PHOTO && (prefs.night() == Prefs.NIGHT_ON || (prefs.night() == Prefs.NIGHT_AUTO && nightActive));
                // Auto malam: jangan turunkan resolusi. Jika saiz YUV malam lebih kecil dari saiz foto
                // pilihan, guna tangkapan JPEG penuh (HAL sudah ada pengurangan hingar sendiri).
                if (wantNight && prefs.night() == Prefs.NIGHT_AUTO) {
                    Size nsz = nightSize(cur, a), psz = chosenPhotoSize(cur, a);
                    if ((long) nsz.getWidth() * nsz.getHeight() < (long) psz.getWidth() * psz.getHeight()) {
                        Log.i(TAG, "auto malam dilangkau: yuv " + nsz + " < foto " + psz);
                        wantNight = false;
                    }
                }
                if (wantNight) {
                    still = nightSize(cur, a);
                    kind = Cam.S_NIGHT;
                } else {
                    still = chosenPhotoSize(cur, a);
                    kind = Cam.S_PHOTO;
                }
                fps = new Range<>(15, 30);
                if (cur.fps != null && !hasRange(cur, fps)) fps = null;
                break;
            }
        }
        nightBadge.setVisibility(kind == Cam.S_NIGHT ? View.VISIBLE : View.GONE);
        boolean swap = cur.orient % 180 == 90;
        gl.setContentSize(swap ? previewSize.getHeight() : previewSize.getWidth(), swap ? previewSize.getWidth() : previewSize.getHeight());
        layoutViewfinder();
        cam.setFlash(prefs.flash());
        cam.setHdr(prefs.hdr());
        cam.setTorch(isVideoMode() && prefs.flash() == Prefs.FLASH_ON);
        cam.setExposure(0);
        sessionKind = kind;
        zoom = useWide ? 1 : Math.min(zoom, 8);
        cam.setZoom(zoom);
        aeSteps = 0;
        if (expBar != null && cur.aeRange != null) {
            expBar.setMax(cur.aeRange.getUpper() - cur.aeRange.getLower());
            expBar.setProgress(-cur.aeRange.getLower());
        }
        Log.i(TAG, "buka " + cur.id + " mod=" + mode + " sesi=" + kind + " pratonton=" + previewSize + " still=" + still + " fps=" + fps);
        cam.open(cur, camTex, kind, previewSize, still, fps);
        refreshUi();
    }

    /** Kunci tetapan saiz foto: kamera utama berkongsi dengan Tetapan, kamera lain ikut ID. */
    private String sizeKey(Cam.Info i) {
        return "psize_" + prefs.ratio() + (i == backMain ? "" : "_" + i.id);
    }

    private Size chosenPhotoSize(Cam.Info i, float aspect) {
        String want = prefs.gs(sizeKey(i), "");
        if (!want.isEmpty()) {
            for (Size s : i.jpeg) if ((s.getWidth() + "x" + s.getHeight()).equals(want)) return s;
        }
        return Cam.pick(i.jpeg, aspect, 0, 0);
    }

    /** Saiz YUV mod malam: ikut saiz foto pilihan (sama atau terdekat lebih kecil), dalam bajet memori. */
    private Size nightSize(Cam.Info i, float aspect) {
        Size want = chosenPhotoSize(i, aspect);
        long wantArea = (long) want.getWidth() * want.getHeight();
        long budget = Runtime.getRuntime().maxMemory() / 2;
        for (Size y : i.yuv) {
            if (Math.abs(y.getWidth() / (float) y.getHeight() - aspect) > 0.02f) continue;
            long area = (long) y.getWidth() * y.getHeight();
            if (area > wantArea || Night.bytesNeeded(y.getWidth(), y.getHeight()) > budget) continue;
            return y;
        }
        return Cam.pick(i.yuv, aspect, 8_000_000, 0);
    }

    /** Saiz JPEG (MP berbeza) bagi nisbah semasa, terbesar dahulu, maksimum 4. */
    List<Size> photoSizes(Cam.Info i, float aspect) {
        List<Size> out = new ArrayList<>();
        int lastMp = -1;
        for (Size s : i.jpeg) {
            if (Math.abs(s.getWidth() / (float) s.getHeight() - aspect) > 0.02f) continue;
            int mp = Math.round(s.getWidth() * (float) s.getHeight() / 1e6f);
            if (mp == lastMp || mp < 1) continue;
            lastMp = mp;
            out.add(s);
            if (out.size() == 4) break;
        }
        return out;
    }

    private static boolean contains(Size[] a, Size s) { for (Size x : a) if (x.equals(s)) return true; return false; }

    private static boolean hasFps(Cam.Info i, int f) {
        if (i.fps == null) return false;
        for (Range<Integer> r : i.fps) if (r.getLower() == f && r.getUpper() == f) return true;
        return false;
    }

    private static boolean hasRange(Cam.Info i, Range<Integer> want) {
        for (Range<Integer> r : i.fps) if (r.equals(want)) return true;
        return false;
    }

    private int slomoFps(Cam.Info i, Size s) {
        try {
            CameraManager cm = getSystemService(CameraManager.class);
            android.hardware.camera2.params.StreamConfigurationMap m = cm.getCameraCharacteristics(i.id)
                    .get(android.hardware.camera2.CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            int best = 0;
            for (Range<Integer> r : m.getHighSpeedVideoFpsRangesFor(s))
                if (r.getLower().equals(r.getUpper())) best = Math.max(best, r.getUpper());
            return best;
        } catch (Exception e) { return 0; }
    }

    // ------------------------------------------------------------------ panggilan balik GL / kamera

    @Override public void onCameraTexture(SurfaceTexture st) { camTex = st; reopen(); }

    @Override public void onFirstFrame() { }

    @Override public void onReady(Cam.Info info, Size preview) {
        if (capturing && lastShot != null) discard(lastShot.slot);   // tangkapan terputus oleh buka semula
        capturing = false;
        if (info.hiBad && !prefs.gb(Prefs.hiBadKey(info.id), false)) {
            // HAL tolak saiz resolusi tinggi: ingat, supaya cip/auto malam guna saiz sebenar
            Log.w(TAG, "kamera " + info.id + ": saiz resolusi tinggi ditolak, guna saiz biasa");
            prefs.b(Prefs.hiBadKey(info.id), true);
            prefs.fixSizes(java.util.Collections.singletonList(info));
        }
        refreshUi();
    }

    @Override public void onError(String why) {
        Log.e(TAG, "ralat kamera: " + why);
        if (capturing && lastShot != null) discard(lastShot.slot);
        capturing = false;
        if (sessionKind == Cam.S_NIGHT && !nightFailed) {
            // sesi YUV penuh tidak disokong: matikan malam untuk sesi ini, buka semula sebagai foto biasa
            Log.w(TAG, "mod malam dimatikan (sesi gagal)");
            nightFailed = true; nightActive = false;
            reopen();
            return;
        }
        Toast.makeText(this, R.string.err_camera, Toast.LENGTH_SHORT).show();
        refreshUi();
    }

    @Override public void onStats(int iso, long exp) {
        if (nightFailed || mode != M_PHOTO || prefs.night() != Prefs.NIGHT_AUTO || capturing || recorder.active()) return;
        // Auto malam bila gelap: dedahan panjang DAN ISO tinggi (bilik bercahaya biasa tidak sampai
        // kedua-duanya). Syarat lama "burst malam lebih kecil dari saiz foto" dibuang: ia hampir
        // sentiasa benar pada telefon ini, jadi malam tidak pernah hidup dalam gelap sebenar.
        int isoTop = cur != null && cur.isoMax > 0 ? Math.max(1200, cur.isoMax / 2) : 1600;
        boolean dark = iso >= isoTop && exp >= 40_000_000L;
        boolean bright = iso < 800 && exp < 33_000_000L;
        if (!nightActive) {
            darkTicks = dark ? darkTicks + 1 : 0;
            if (darkTicks >= 3) { nightActive = true; darkTicks = 0; Log.i(TAG, "malam auto: hidup iso=" + iso); reopen(); }
        } else {
            brightTicks = bright ? brightTicks + 1 : 0;
            if (brightTicks >= 6) { nightActive = false; brightTicks = 0; Log.i(TAG, "malam auto: mati iso=" + iso); reopen(); }
        }
    }

    @Override public void onShutter() {
        previewToGallery();
        sound.play(MediaActionSound.SHUTTER_CLICK);
        shutter.flash();
        vf.animate().alpha(0.3f).setDuration(60).withEndAction(() -> vf.animate().alpha(1).setDuration(160).start()).start();
    }

    /**
     * Foto terus masuk galeri: bingkai pratonton (GL) dengan label "Memproses…" disimpan sebaik
     * shutter, dan foto penuh (HDR vendor, malam, gaya) menulis ganti entri yang sama bila siap.
     */
    private void previewToGallery() {
        Cam.Shot shot = pendingShot;
        pendingShot = null;
        if (shot == null || shot.slot == null) return;
        shot.shutterSeen = true;
        if (shot.previewTried) placePreview(shot);
        // bingkai tidak sampai (pratonton dihentikan HAL semasa tangkapan): kad "Memproses…"
        else main.postDelayed(() -> { shot.previewTried = true; placePreview(shot); }, 400);
    }

    private void placePreview(Cam.Shot shot) {
        Saver.Slot sl = shot.slot;
        if (shot.placed || sl == null || sl.closed) { if (shot.preview != null && !shot.placed) shot.preview.recycle(); return; }
        shot.placed = true;
        Bitmap b = shot.preview;
        shot.preview = null;
        if (b == null || dark(b)) {
            if (b != null) b.recycle();
            int w = sv != null && sv.getWidth() > 0 ? sv.getWidth() : 1080, hh = sv != null && sv.getHeight() > 0 ? sv.getHeight() : 1440;
            b = Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888);
            b.eraseColor(0xFF202124);
        }
        Bitmap up = b;
        int rot = shot.deviceOrient;   // telefon diputar ikut jam: atas adegan di tepi kiri skrin
        if (rot != 0) {
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.postRotate(rot);
            up = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            if (up != b) b.recycle();
        }
        if (!up.isMutable()) { Bitmap mu = up.copy(Bitmap.Config.ARGB_8888, true); up.recycle(); up = mu; }
        // paparan semakan & ikon kecil: gambar bersih (semakan sudah ada teks + bar proses sendiri);
        // label "Memproses…" hanya dilukis pada salinan galeri supaya app Galeri tahu ia belum siap
        int big = Math.max(up.getWidth(), up.getHeight());
        float sc = big > 1280 ? 1280f / big : 1f;
        processing.put(sl, Bitmap.createScaledBitmap(up, Math.max(1, Math.round(up.getWidth() * sc)),
                Math.max(1, Math.round(up.getHeight() * sc)), true));
        updateRing();
        thumb.setImageBitmap(Bitmap.createScaledBitmap(up, 240, Math.max(1, up.getHeight() * 240 / up.getWidth()), true));
        label(up, getString(R.string.processing));
        saver.placeholder(sl, up, shot, u -> { if (!sl.closed || lastUri == null) lastUri = u; });
    }

    private void discard(Saver.Slot sl) {
        saver.discard(sl);
        main.post(() -> finished(sl, null));
    }

    /** Foto siap (uri) atau gagal (null): buang dari senarai proses, kemas kini cincin & paparan semakan. */
    private void finished(Saver.Slot sl, Uri uri) {
        if (sl == null) return;
        Bitmap b = processing.remove(sl);
        updateRing();
        if (review != null && reviewSlot == sl) {
            if (uri == null) { closeReview(); Toast.makeText(this, R.string.err_save, Toast.LENGTH_SHORT).show(); }
            else showFinal(uri);
        }
        if (b != null && (review == null || reviewSlot != sl)) b.recycle();
    }

    private void updateRing() {
        if (thumbRing != null) thumbRing.setVisibility(processing.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** Slot yang masih diproses untuk uri galeri ini (entri pratonton), atau yang terbaharu. */
    private Saver.Slot pendingFor(Uri u) {
        Saver.Slot last = null;
        synchronized (processing) {
            for (Saver.Slot sl : processing.keySet()) {
                if (u != null && u.equals(sl.uri)) return sl;
                last = sl;
            }
        }
        return last;
    }

    /**
     * Semakan foto yang sedang diproses: gambar sementara + bar proses. Foto siap menggantinya
     * secara automatik; ketik untuk buka dalam galeri. Diputar ikut cara telefon dipegang
     * (aktiviti dikunci potret), sama seperti ikon.
     */
    private void showReview(Saver.Slot sl) {
        closeReview();
        reviewSlot = sl;
        reviewUri = null;
        review = new FrameLayout(this);
        review.setBackgroundColor(0xFF000000);
        review.setClickable(true);
        int rot = deviceOrient;
        boolean side = rot == 90 || rot == 270;
        int rw = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int rh = root.getHeight() > 0 ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
        FrameLayout box = new FrameLayout(this);
        box.setRotation(-rot);
        review.addView(box, new FrameLayout.LayoutParams(side ? rh : rw, side ? rw : rh, Gravity.CENTER));
        reviewImg = new ImageView(this);
        reviewImg.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap b = processing.get(sl);
        if (b != null && !b.isRecycled()) reviewImg.setImageBitmap(b);
        reviewImg.setOnClickListener(v -> { if (reviewUri != null) { Uri u = reviewUri; closeReview(); lastUri = u; viewUri(); } });
        box.addView(reviewImg, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(dp(32), dp(12), dp(32), (side ? 0 : insetBottom) + dp(28));
        reviewText = new TextView(this);
        reviewText.setTextColor(0xFFFFFFFF);
        reviewText.setTextSize(14);
        reviewText.setGravity(Gravity.CENTER);
        reviewText.setText(R.string.processing);
        bottom.addView(reviewText, new LinearLayout.LayoutParams(-2, -2));
        reviewBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        reviewBar.setIndeterminate(true);
        reviewBar.setIndeterminateTintList(ColorStateList.valueOf(0xFFFFFFFF));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(6));
        bl.topMargin = dp(10);
        bottom.addView(reviewBar, bl);
        box.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        ImageView close = new ImageView(this);
        close.setImageResource(android.R.drawable.ic_menu_close_clear_cancel);
        close.setColorFilter(0xFFFFFFFF);
        close.setPadding(dp(12), dp(12), dp(12), dp(12));
        close.setContentDescription(getString(android.R.string.cancel));
        close.setOnClickListener(v -> closeReview());
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.START);
        cl.topMargin = (side ? 0 : insetTop) + dp(8);
        cl.leftMargin = dp(8);
        box.addView(close, cl);
        root.addView(review, new FrameLayout.LayoutParams(-1, -1));
        review.setAlpha(0f);
        review.animate().alpha(1f).setDuration(180).start();
    }

    /** Foto siap: muat versi diproses ke paparan semakan dan sembunyikan bar. */
    private void showFinal(Uri uri) {
        reviewUri = uri;
        final FrameLayout r = review;
        int max = Math.max(root.getWidth(), root.getHeight());
        new Thread(() -> {
            Bitmap b = null;
            // fail ditulis ganti di tempat yang sama: cuba semula sebentar jika belum boleh dibaca
            for (int tryN = 0; b == null && tryN < 4; tryN++) try {
                if (tryN > 0) Thread.sleep(250);
                b = android.graphics.ImageDecoder.decodeBitmap(
                        android.graphics.ImageDecoder.createSource(getContentResolver(), uri),
                        (dec, info, src) -> {
                            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                            int k = 1;
                            while (Math.max(w, h) / (k * 2) >= Math.max(1, max)) k *= 2;
                            dec.setTargetSampleSize(k);
                        });
            } catch (Exception e) { Log.w(TAG, "semakan " + uri + " cubaan " + tryN, e); }
            final Bitmap fb = b;
            main.post(() -> {
                if (review != r || r == null) { if (fb != null) fb.recycle(); return; }
                if (fb != null) {
                    reviewImg.setAlpha(0.4f);
                    reviewImg.setImageBitmap(fb);
                    reviewImg.animate().alpha(1f).setDuration(250).start();
                }
                reviewBar.setVisibility(View.GONE);
                reviewText.setText(R.string.review_done);
            });
        }, "CusRomReview").start();
    }

    private void closeReview() {
        if (review == null) return;
        root.removeView(review);
        review = null;
        reviewImg = null;
        reviewSlot = null;
        reviewUri = null;
    }

    /** Bingkai hampir hitam (salinan gagal / pratonton belum dilukis). */
    private static boolean dark(Bitmap b) {
        long s = 0;
        int n = 0;
        for (int y = 1; y < 8; y++) for (int x = 1; x < 8; x++) {
            int c = b.getPixel(b.getWidth() * x / 8, b.getHeight() * y / 8);
            s += ((c >> 16) & 255) + ((c >> 8) & 255) + (c & 255);
            n += 3;
        }
        return s / Math.max(1, n) < 6;
    }

    /** Pil "Memproses…" di tengah bawah gambar sementara. */
    private static void label(Bitmap b, String text) {
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        float u = Math.min(b.getWidth(), b.getHeight()) / 100f;
        android.graphics.Paint tp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        tp.setColor(0xFFFFFFFF);
        tp.setTextSize(4.2f * u);
        tp.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 500, false));
        float tw = tp.measureText(text);
        float pw = tw + 8 * u, ph = 9 * u;
        float cx = b.getWidth() / 2f, cy = b.getHeight() - 14 * u;
        android.graphics.Paint bg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        bg.setColor(0x99000000);
        c.drawRoundRect(cx - pw / 2, cy - ph / 2, cx + pw / 2, cy + ph / 2, ph / 2, ph / 2, bg);
        c.drawText(text, cx - tw / 2, cy - (tp.ascent() + tp.descent()) / 2, tp);
    }

    /** Thread imej: JPEG penuh. */
    /** Tiada JPEG dalam masa: jika HDR vendor digunakan, matikan dan buka semula kamera. */
    private final Runnable photoTimeout = () -> {
        if (!capturing) return;
        Log.e(TAG, "foto tamat masa, vendor=" + cam.lastShotVendor);
        cam.hdrReset();
        capturing = false;
        if (lastShot != null) discard(lastShot.slot);
        if (cam.lastShotVendor && cur != null) { onVendorBad(cur.id); return; }
        Toast.makeText(this, R.string.err_camera, Toast.LENGTH_SHORT).show();
        refreshUi();
    };

    @Override public void onVendorBad(String id) {
        Cam.markVendorBad(id);
        prefs.b(vendorKey(id), true);
        capturing = false;
        reopen();
    }

    /** Ikut binaan ROM: diuji semula selepas kemas kini. */
    static String buildTag() { return android.os.Build.VERSION.INCREMENTAL; }
    private static String vendorKey(String id) { return "vendorbad_" + id + "_" + buildTag(); }

    @Override public void onJpeg(byte[] jpeg, Cam.Shot shot) {
        main.removeCallbacks(photoTimeout);
        Saver.Job j = baseJob(shot);
        j.jpeg = jpeg;
        main.post(() -> submit(j));
    }

    /** Thread imej: bingkai malam. */
    @Override public void onNightFrame(Image yuv, int index, int count, Cam.Shot shot) {
        try {
            if (index == 0) { night = new Night(yuv.getWidth(), yuv.getHeight()); lastShot = shot; }
            if (night == null) return;
            night.add(yuv);
            final int done = index + 1;
            main.post(() -> countdown(getString(R.string.night_hold, done, count)));
            if (done == count) {
                int iso = cam.iso();
                Bitmap b = night.finish(iso >= 1600 ? 1f : iso >= 600 ? 0.6f : 0.3f);
                night = null;
                Saver.Job j = baseJob(shot);
                j.bitmap = b;
                main.post(() -> { main.removeCallbacks(nightTimeout); countdown(null); submit(j); });
            }
        } catch (OutOfMemoryError e) {
            Log.e(TAG, "malam: memori tidak cukup", e);
            night = null;
            Cam.Shot ls = lastShot;
            main.post(() -> { countdown(null); capturing = false; if (ls != null) discard(ls.slot); Toast.makeText(this, R.string.err_save, Toast.LENGTH_SHORT).show(); });
        }
    }

    /**
     * Statistik pratonton (thread utama): adegan HDR bila banyak piksel terbakar, atau sebahagian
     * terbakar dengan kawasan gelap yang luas (cahaya belakang). Dua bacaan berturut sebelum tukar.
     */
    private void onScene(float clip, float dark) {
        boolean want = clip >= 0.025f || (clip >= 0.008f && dark >= 0.15f);
        boolean calm = clip < 0.012f && !(clip >= 0.004f && dark >= 0.2f);
        boolean flip = hdrSceneOn ? calm : want;
        hdrSceneTicks = flip ? hdrSceneTicks + 1 : 0;
        if (hdrSceneTicks >= 2) {
            hdrSceneTicks = 0;
            hdrSceneOn = !hdrSceneOn;
            Log.i(TAG, "HDR+ adegan: " + (hdrSceneOn ? "hidup" : "mati") + String.format(java.util.Locale.ROOT,
                    " terbakar=%.3f gelap=%.3f", clip, dark));
            cam.setHdrScene(hdrSceneOn && !hdrBusy);
        }
    }

    /** Thread imej: bingkai HDR+ disimpan (JPEG), digabung bila lengkap atau tamat masa. */
    @Override public void onHdrFrame(byte[] jpeg, int index, int count, Cam.Shot shot) {
        synchronized (hdrFrames) {
            boolean first = hdrBegin(shot, count);
            hdrFrames.add(jpeg);
            if (first) main.post(() -> {
                main.removeCallbacks(photoTimeout);
                main.removeCallbacks(hdrTimeout);
                main.postDelayed(hdrTimeout, 4000);
            });
            hdrCheckDone();
        }
    }

    @Override public void onHdrLost(Cam.Shot shot, int count) {
        synchronized (hdrFrames) {
            hdrBegin(shot, count);
            hdrLostN++;
            hdrCheckDone();
        }
    }

    /** Dalam kunci hdrFrames: keadaan baharu bila burst untuk tangkapan lain. */
    private boolean hdrBegin(Cam.Shot shot, int count) {
        if (hdrShot == shot && hdrExpect > 0) return false;
        hdrFrames.clear();
        hdrShot = shot; hdrExpect = count; hdrLostN = 0;
        return true;
    }

    /** Dalam kunci hdrFrames: semua bingkai sampai atau hilang. */
    private void hdrCheckDone() {
        if (hdrExpect <= 0 || hdrFrames.size() + hdrLostN < hdrExpect) return;
        hdrExpect = 0;
        if (hdrFrames.isEmpty()) {
            Log.w(TAG, "HDR+: semua bingkai hilang, ambil foto biasa");
            main.post(() -> {
                main.removeCallbacks(hdrTimeout);
                main.removeCallbacks(photoTimeout);
                main.postDelayed(photoTimeout, 8000);
                cam.retakeNormal();
            });
        } else main.post(() -> { main.removeCallbacks(hdrTimeout); hdrProcess(); });
    }

    private final Runnable hdrTimeout = () -> {
        Log.w(TAG, "HDR+: burst tidak lengkap, siapkan dengan bingkai yang ada");
        cam.hdrReset();
        synchronized (hdrFrames) { hdrExpect = 0; }
        hdrProcess();
    };

    /** Thread utama: gabung bingkai di thread latar; tangkapan seterusnya biasa sehingga siap. */
    private void hdrProcess() {
        final java.util.List<byte[]> frames;
        final Cam.Shot shot;
        synchronized (hdrFrames) {
            if (hdrFrames.isEmpty()) return;
            frames = new java.util.ArrayList<>(hdrFrames);
            hdrFrames.clear();
            shot = hdrShot;
            hdrExpect = 0;
        }
        hdrBusy = true;
        cam.setHdrScene(false);
        capturing = false;
        refreshUi();
        new Thread(() -> {
            Bitmap out = null;
            long t0 = System.currentTimeMillis();
            try {
                out = hdrMerge(frames);
            } catch (Throwable t) {
                Log.e(TAG, "HDR+: gabungan gagal", t);
            }
            final Bitmap res = out;
            Log.i(TAG, "HDR+: " + frames.size() + " bingkai diproses dalam " + (System.currentTimeMillis() - t0) + " ms");
            main.post(() -> {
                hdrBusy = false;
                cam.setHdrScene(hdrSceneOn);
                if (res == null) {
                    if (shot != null) discard(shot.slot);
                    Toast.makeText(this, R.string.err_save, Toast.LENGTH_SHORT).show();
                    refreshUi();
                    return;
                }
                Saver.Job j = baseJob(shot);
                j.bitmap = res;
                submit(j);
            });
        }, "hdrplus").start();
    }

    /** JPEG bingkai -> YUV -> HdrPlus. Bitmap hasil dalam orientasi sensor (seperti mod malam). */
    private static Bitmap hdrMerge(java.util.List<byte[]> frames) {
        HdrPlus hp = null;
        byte[] Y = null, U = null, V = null;
        int w = 0, h = 0;
        for (byte[] jpg : frames) {
            Bitmap b = android.graphics.BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
            if (b == null) continue;
            if (hp == null) {
                w = b.getWidth() & ~1; h = b.getHeight() & ~1;
                hp = new HdrPlus(w, h);
                Y = new byte[w * h]; U = new byte[(w / 2) * (h / 2)]; V = new byte[(w / 2) * (h / 2)];
            } else if (b.getWidth() < w || b.getHeight() < h) { b.recycle(); continue; }
            int[] row = new int[w], acc = new int[w];
            for (int y = 0; y < h; y++) {
                b.getPixels(row, 0, w, 0, y, w, 1);
                HdrPlus.toYuv(row, w, y, Y, U, V, acc);
            }
            b.recycle();
            hp.add(Y, U, V);
        }
        if (hp == null || hp.frames() == 0) return null;
        Bitmap out = Bitmap.createBitmap(hp.w, hp.h, Bitmap.Config.ARGB_8888);
        final int ow = hp.w;
        hp.finish(Cam.HDR_EV, (y, line) -> out.setPixels(line, 0, ow, 0, y, ow, 1));
        Log.i(TAG, "HDR+:" + hp.note);
        return out;
    }

    /** Bingkai burst hilang: siapkan dengan bingkai yang sudah diterima. */
    private final Runnable nightTimeout = () -> cam.post(() -> {
        Night n = night;
        if (n == null) return;
        night = null;
        Log.w(TAG, "malam: burst tidak lengkap, siapkan dengan bingkai yang ada");
        Bitmap b = n.finish(0.6f);
        Saver.Job j = baseJob(lastShot);
        j.bitmap = b;
        main.post(() -> { countdown(null); submit(j); });
    });

    private Saver.Job baseJob(Cam.Shot shot) {
        Saver.Job j = new Saver.Job();
        j.shot = shot;
        Looks.Look k = Looks.ALL_LOOKS[lookIdx];
        j.look = k; j.lut = lut(lookIdx);
        j.mix = prefs.strength(k.id) / 100f;
        j.grain = prefs.grain(k) / 100f;
        j.hal = prefs.halation(k) / 100f;
        j.square = prefs.ratio() == Prefs.RATIO_11;
        j.mirror = prefs.mirror();
        j.portrait = mode == M_PORTRAIT;
        j.blur = prefs.portraitBlur() / 100f;
        if (j.portrait) {
            float[] an = portraitAnchor(j.mirror);
            j.ax = an[0]; j.ay = an[1];
        }
        j.output = intentKind == I_IMAGE ? intentOutput : null;
        j.location = location();
        if (shot != null) j.slot = shot.slot;
        return j;
    }

    private void submit(Saver.Job j) {
        saver.submit(j, new Saver.Done() {
            @Override public void saved(Uri uri, Bitmap t) {
                capturing = false;
                lastUri = uri;
                if (t != null) thumb.setImageBitmap(t);
                finished(j.slot, uri);
                if (intentKind == I_IMAGE) {
                    Intent r = new Intent();
                    if (intentOutput == null && t != null) r.putExtra("data", t);
                    else r.setData(uri);
                    setResult(RESULT_OK, r);
                    finish();
                }
                refreshUi();
            }
            @Override public void failed() {
                capturing = false;
                finished(j.slot, null);
                Toast.makeText(CameraActivity.this, R.string.err_save, Toast.LENGTH_SHORT).show();
                refreshUi();
            }
        });
        capturing = false;
        refreshUi();
    }

    // ------------------------------------------------------------------ tangkap / rakam

    private Runnable countdownStep;

    private void onShutterPressed() {
        closeSheets();
        if (countdownStep != null) { cancelCountdown(); return; }
        switch (mode) {
            case M_PANO: togglePano(); return;
            case M_VIDEO: case M_SLOMO: case M_TIMELAPSE:
                if (recorder.active()) { stopRec(); return; }
                withTimer(this::startRec);
                return;
            default:
                if (capturing) return;
                withTimer(this::takePhoto);
        }
    }

    private void withTimer(Runnable r) {
        int t = mode == M_PANO ? 0 : prefs.timer();
        if (t == 0) { r.run(); return; }
        final int[] left = {t};
        countdownStep = new Runnable() {
            @Override public void run() {
                if (left[0] == 0) { countdown(null); countdownStep = null; r.run(); return; }
                countdown(String.valueOf(left[0]));
                shutter.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                left[0]--;
                main.postDelayed(this, 1000);
            }
        };
        countdownStep.run();
    }

    private void cancelCountdown() {
        if (countdownStep != null) { main.removeCallbacks(countdownStep); countdownStep = null; countdown(null); }
    }

    private void countdown(String s) {
        countdown.setText(s == null ? "" : s);
        countdown.setVisibility(s == null ? View.GONE : View.VISIBLE);
        countdown.setTextSize(s != null && s.length() > 3 ? 16 : 96);
    }

    private void takePhoto() {
        capturing = true;
        if (sessionKind == Cam.S_NIGHT) {
            main.removeCallbacks(nightTimeout);
            main.postDelayed(nightTimeout, 8000);
        } else if (sessionKind == Cam.S_PHOTO) {
            main.removeCallbacks(photoTimeout);
            main.postDelayed(photoTimeout, 8000);
        }
        Cam.Shot s = new Cam.Shot();
        s.deviceOrient = deviceOrient;
        // slot dicipta sebelum tangkapan: JPEG yang tiba sebelum salinan pratonton tetap guna slot ini
        if (intentKind == I_NONE && (sessionKind == Cam.S_PHOTO || sessionKind == Cam.S_NIGHT)) s.slot = new Saver.Slot();
        pendingShot = s;
        lastShot = s;
        if (s.slot != null) {
            // bingkai pratonton diambil sekarang (pratonton pasti berjalan), digunakan semasa shutter
            gl.snapshot(b -> {
                s.preview = b;
                s.previewTried = true;
                if (s.shutterSeen) placePreview(s);
            });
        }
        cam.takePhoto(s);
        refreshUi();
    }

    private void startRec() {
        try {
            int w = previewSize.getWidth(), h = previewSize.getHeight();
            int needed = (cur != null && !cur.back()) ? (360 - deviceOrient) % 360 : deviceOrient;
            int hint = (90 + needed) % 360;
            int fps = 30; double capture = 0; boolean audio = true;
            if (mode == M_VIDEO) { fps = hasFps(cur, 60) && prefs.videoQ() == 2 ? 60 : 30; }
            else if (mode == M_SLOMO) { capture = slomoFps(cur, previewSize); audio = false; }
            else if (mode == M_TIMELAPSE) { capture = 2; audio = false; }
            if (audio && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) audio = false;
            android.view.Surface s = recorder.start(w, h, fps, capture, hint, audio, location(),
                    intentKind == I_VIDEO ? intentOutput : null);
            gl.setEncoder(s, w, h, 90);
            sound.play(MediaActionSound.START_VIDEO_RECORDING);
            shutter.setRecording(true);
            main.post(tick);
        } catch (Exception e) {
            Log.e(TAG, "mula rakam", e);
            if (recorder.active()) { gl.clearEncoder(); recorder.stop(); }
            Toast.makeText(this, R.string.err_record, Toast.LENGTH_SHORT).show();
        }
        refreshUi();
    }

    private void stopRec() {
        gl.clearEncoder();
        Uri u = recorder.stop();
        sound.play(MediaActionSound.STOP_VIDEO_RECORDING);
        shutter.setRecording(false);
        main.removeCallbacks(tick);
        if (u != null) { lastUri = u; loadThumb(u); }
        if (intentKind == I_VIDEO) {
            setResult(u != null ? RESULT_OK : RESULT_CANCELED, new Intent().setData(u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            finish();
        }
        refreshUi();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!recorder.active()) return;
            long s = (System.currentTimeMillis() - recorder.started) / 1000;
            recTime.setText(String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60));
            main.postDelayed(this, 500);
        }
    };

    private void togglePano() {
        if (pano.running()) { pano.stop(); return; }
        double hfov = 1.0;
        if (cur != null && cur.phys != null) {
            float side = cur.orient % 180 == 90 ? cur.phys.getHeight() : cur.phys.getWidth();
            hfov = 2 * Math.atan(side / (2 * cur.focal));
        }
        pano.start(hfov, sv.getWidth(), sv.getHeight());
        gl.setStripSink(pano);
        panoBar.setProgress(0);
        sound.play(MediaActionSound.START_VIDEO_RECORDING);
        refreshUi();
    }

    @Override public void onPanoProgress(float f) { panoBar.setProgress(Math.round(f * 1000)); }

    @Override public void onPanoDone(Bitmap result) {
        gl.setStripSink(null);
        sound.play(MediaActionSound.STOP_VIDEO_RECORDING);
        if (result != null) {
            Saver.Job j = new Saver.Job();
            j.raw = true; j.bitmap = result; j.location = location();
            capturing = true;
            submit(j);
        } else {
            Toast.makeText(this, R.string.pano_short, Toast.LENGTH_SHORT).show();
        }
        refreshUi();
    }

    private Location location() {
        if (!prefs.location() || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null;
        LocationManager lm = getSystemService(LocationManager.class);
        Location best = null;
        try {
            for (String p : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (SecurityException ignored) { }
        return best;
    }

    // ------------------------------------------------------------------ gaya

    private byte[] lut(int i) {
        if (luts[i] == null) luts[i] = Looks.lut(Looks.ALL_LOOKS[i]);
        return luts[i];
    }

    private void applyLook() {
        Looks.Look k = Looks.ALL_LOOKS[lookIdx];
        boolean none = "none".equals(k.id);
        gl.setLook(lut(lookIdx), none ? 0 : prefs.strength(k.id) / 100f, prefs.grain(k) / 100f, prefs.halation(k) / 100f);
    }

    private void pickLook(int i) {
        if (i == lookIdx && i != 0) { openFilterPanel(); return; }
        lookIdx = i;
        prefs.s("look", Looks.ALL_LOOKS[i].id);
        applyLook();
        filterStrip.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        refreshFilterStrip();
        refreshUi();
    }

    // ------------------------------------------------------------------ UI

    private int dp(float v) { return Ui.dp(this, v); }

    private ImageView icon(int res, int sizeDp, int padDp, int bg) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        v.setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp));
        if (bg != 0) v.setBackground(Ui.round(bg, dp(sizeDp) / 2f));
        v.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        return v;
    }

    private FrameLayout.LayoutParams at(int w, int h, int gravity, int l, int t, int r, int bt) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, gravity);
        p.setMargins(l, t, r, bt);
        return p;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        setContentView(root);
        W = getResources().getDisplayMetrics().widthPixels;
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            insetTop = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()).top;
            insetBottom = ins.getInsets(WindowInsets.Type.systemBars()).bottom;
            relayout();
            return ins;
        });

        vf = new FrameLayout(this);
        vf.setClipChildren(true);
        root.addView(vf, new FrameLayout.LayoutParams(W, W * 4 / 3));
        sv = new SurfaceView(this);
        vf.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        sv.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) {
                boolean first = holder == null;
                holder = h;
                gl.setWindow(h.getSurface(), w, hh);
                if (first) reopen();
            }
            @Override public void surfaceDestroyed(SurfaceHolder h) { holder = null; gl.clearWindow(); }
        });
        grid = new Views.Grid(this);
        vf.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        focusV = new Views.Focus(this);
        vf.addView(focusV, new FrameLayout.LayoutParams(-1, -1));

        nightBadge = Ui.text(this, getString(R.string.night_badge), 12, Ui.INK, true);
        nightBadge.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_moon_small, 0, 0, 0);
        nightBadge.setCompoundDrawablePadding(dp(5));
        nightBadge.setPadding(dp(10), dp(5), dp(10), dp(5));
        nightBadge.setBackground(Ui.round(Ui.YELLOW, dp(14)));
        vf.addView(nightBadge, at(-2, -2, Gravity.TOP | Gravity.START, dp(14), dp(14), 0, 0));

        vfLabel = Ui.text(this, "", 12, Ui.INK, true);
        vfLabel.setLetterSpacing(0.06f);
        vfLabel.setPadding(dp(12), dp(6), dp(12), dp(6));
        vfLabel.setBackground(Ui.round(Ui.YELLOW, dp(8)));
        vf.addView(vfLabel, at(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, dp(14), 0, 0));
        // potret: tekan label -> slider kabur (f/nombor), kesan terus kelihatan dalam pratonton
        vfLabel.setOnClickListener(v -> {
            if (mode != M_PORTRAIT) return;
            blurRow.setVisibility(blurRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            vfLabel.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        });
        blurRow = new LinearLayout(this);
        blurRow.setGravity(Gravity.CENTER_VERTICAL);
        blurRow.setPadding(dp(14), dp(6), dp(14), dp(6));
        blurRow.setBackground(Ui.round(0xB0000000, dp(22)));
        blurRow.setVisibility(View.GONE);
        TextView bt = Ui.text(this, getString(R.string.portrait_blur), 12, 0xFFFFFFFF, true);
        blurRow.addView(bt);
        blurBar = new SeekBar(this);
        blurBar.setMax(100);
        blurBar.setProgress(prefs.portraitBlur());
        blurBar.setContentDescription(getString(R.string.portrait_blur));
        blurBar.setProgressTintList(ColorStateList.valueOf(Ui.YELLOW));
        blurBar.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
        blurRow.addView(blurBar, new LinearLayout.LayoutParams(0, -2, 1));
        blurBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int pr, boolean user) {
                if (!user) return;
                prefs.i("pblur", pr);
                gl.setPortrait(pr / 100f);
                vfLabel.setText(portraitLabel());
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        vf.addView(blurRow, at(-1, -2, Gravity.BOTTOM, dp(20), 0, dp(20), dp(16)));

        panoGuide = Ui.text(this, getString(R.string.pano_guide), 14, 0xFFFFFFFF, true);
        panoGuide.setShadowLayer(dp(4), 0, 0, 0xAA000000);
        vf.addView(panoGuide, at(-1, -2, Gravity.CENTER, dp(24), dp(70), dp(24), 0));
        panoBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        panoBar.setMax(1000);
        panoBar.setProgressTintList(ColorStateList.valueOf(Ui.YELLOW));
        vf.addView(panoBar, at(-1, dp(6), Gravity.CENTER, dp(24), 0, dp(24), 0));

        countdown = Ui.text(this, "", 96, 0xFFFFFFFF, true);
        countdown.setShadowLayer(dp(8), 0, 0, 0xAA000000);
        countdown.setVisibility(View.GONE);
        vf.addView(countdown, new FrameLayout.LayoutParams(-1, -1));

        // gerak isyarat pemidang: ketik fokus, cubit zum, leret tukar mod
        ScaleGestureDetector sg = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                if (useWide || mode == M_SLOMO) return true;
                float max = cam.maxZoom();
                zoom = Math.max(1, Math.min(max, zoom * d.getScaleFactor()));
                cam.setZoom(zoom);
                refreshZoom();
                return true;
            }
        });
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapUp(MotionEvent e) {
                if (closeSheets()) return true;
                focusV.show(e.getX(), e.getY());
                if (mode == M_PORTRAIT) portraitTap(e.getX(), e.getY());
                cam.focus(e.getX() / vf.getWidth(), e.getY() / vf.getHeight(), cur != null && !cur.back());
                return true;
            }
        });
        vf.setOnTouchListener((v, e) -> {
            sg.onTouchEvent(e);
            boolean swiped = swipe(e, sg.isInProgress());
            if (!sg.isInProgress() && !swiped) gd.onTouchEvent(e);
            return true;
        });
        // leret di kawasan bawah (bukan butang) juga menukar mod
        root.setOnTouchListener((v, e) -> { swipe(e, false); return true; });

        // bar atas
        resChip = Ui.text(this, "", 12, 0xFFFFFFFF, true);
        resChip.setPadding(dp(12), 0, dp(12), 0);
        resChip.setBackground(Ui.round(Ui.GLASS, dp(15)));
        resChip.setOnClickListener(v -> cycleRes());
        root.addView(resChip, at(-2, dp(30), Gravity.TOP | Gravity.START, dp(16), 0, 0, 0));
        recTime = Ui.text(this, "00:00:00", 15, 0xFFFFFFFF, true);
        recTime.setFontFeatureSettings("tnum");
        recTime.setPadding(dp(10), dp(4), dp(10), dp(4));
        recTime.setBackground(Ui.round(0xFFFF3B30, dp(6)));
        root.addView(recTime, at(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, 0, 0, 0));
        flashBtn = icon(R.drawable.ic_bolt_auto, 34, 8, Ui.GLASS);
        flashBtn.setOnClickListener(v -> cycleFlash());
        root.addView(flashBtn, at(dp(34), dp(34), Gravity.TOP | Gravity.END, 0, 0, dp(60), 0));
        moreBtn = icon(R.drawable.ic_more, 34, 8, Ui.GLASS);
        moreBtn.setContentDescription(getString(R.string.a11y_controls));
        moreBtn.setOnClickListener(v -> toggleSheet());
        root.addView(moreBtn, at(dp(34), dp(34), Gravity.TOP | Gravity.END, 0, 0, dp(16), 0));

        // butang zum
        zoomRow = new LinearLayout(this);
        zoomRow.setGravity(Gravity.CENTER_VERTICAL);
        zoomRow.setPadding(dp(4), dp(4), dp(4), dp(4));
        zoomRow.setBackground(Ui.round(0x59000000, dp(22)));
        root.addView(zoomRow, at(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, 0, 0, 0));

        // jalur filter
        filterStrip = new HorizontalScrollView(this);
        filterStrip.setHorizontalScrollBarEnabled(false);
        filterRow = new LinearLayout(this);
        filterRow.setPadding(dp(12), 0, dp(12), 0);
        filterStrip.addView(filterRow);
        filterStrip.setVisibility(View.GONE);
        root.addView(filterStrip, at(-1, dp(84), Gravity.BOTTOM, 0, 0, 0, 0));
        buildFilterStrip();

        // karusel mod
        modeBox = new FrameLayout(this);
        modeRow = new LinearLayout(this);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        modeBox.addView(modeRow, new FrameLayout.LayoutParams(dp(96) * Math.max(1, modes.size()), -1, Gravity.START));
        root.addView(modeBox, at(-1, dp(36), Gravity.BOTTOM, 0, 0, 0, 0));
        for (int i = 0; i < modes.size(); i++) {
            final int m = modes.get(i);
            TextView t = Ui.text(this, getString(MODE_NAMES[m]).toUpperCase(Locale.getDefault()), 12, 0xFFFFFFFF, true);
            t.setLetterSpacing(0.06f);
            t.setSingleLine(true);
            modeRow.addView(t, new LinearLayout.LayoutParams(dp(96), -1));
        }
        // karusel: leret kiri/kanan atau ketik label
        modeBox.setOnTouchListener((v, e) -> {
            if (swipe(e, false)) return true;
            if (e.getAction() == MotionEvent.ACTION_UP && Math.abs(e.getX() - downX) < dp(12)) {
                int i = (int) Math.floor((e.getX() - modeRow.getTranslationX()) / dp(96));
                if (i >= 0 && i < modes.size()) setMode(modes.get(i));
            }
            return true;
        });
        if (modes.size() <= 1) modeBox.setVisibility(View.INVISIBLE);

        // baris bawah
        thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(Ui.round(0xFF2C2C2E, dp(10)));
        thumb.setClipToOutline(true);
        thumb.setContentDescription(getString(R.string.a11y_gallery));
        thumb.setOnClickListener(v -> openGallery());
        root.addView(thumb, at(dp(50), dp(50), Gravity.BOTTOM | Gravity.START, dp(28), 0, 0, 0));
        thumbRing = new ProgressBar(this);
        thumbRing.setIndeterminate(true);
        thumbRing.setIndeterminateTintList(ColorStateList.valueOf(0xFFFFFFFF));
        thumbRing.setClickable(false);
        thumbRing.setVisibility(processing.isEmpty() ? View.GONE : View.VISIBLE);
        root.addView(thumbRing, at(dp(62), dp(62), Gravity.BOTTOM | Gravity.START, dp(22), 0, 0, 0));
        shutter = new Views.Shutter(this);
        shutter.setOnClickListener(v -> onShutterPressed());
        root.addView(shutter, at(dp(78), dp(78), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0, 0, 0));
        flipBtn = icon(R.drawable.ic_flip, 48, 12, Ui.GLASS);
        flipBtn.setContentDescription(getString(R.string.a11y_flip));
        flipBtn.setOnClickListener(v -> flip());
        root.addView(flipBtn, at(dp(48), dp(48), Gravity.BOTTOM | Gravity.END, 0, 0, dp(28), 0));
        hint = Ui.text(this, "", 11, 0xFFA1A1A6, false);
        root.addView(hint, at(-1, -2, Gravity.BOTTOM, dp(16), 0, dp(16), 0));

        buildSheet();
        buildFilterPanel();
        relayout();
        refreshUi();
    }

    private int vfTop() { return insetTop + dp(52); }

    /** Tinggi pemidang ikut nisbah / mod. */
    private int vfHeight() {
        if (isVideoMode()) return W * 16 / 9;
        if (mode == M_PANO) return W * 4 / 3;
        int r = prefs.ratio();
        return r == Prefs.RATIO_169 ? W * 16 / 9 : r == Prefs.RATIO_11 ? W : W * 4 / 3;
    }

    private void layoutViewfinder() {
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) vf.getLayoutParams();
        int h = vfHeight();
        int top = vfTop();
        if (h == W) top += W / 6;            // 1:1 di tengah kawasan 4:3
        if (p.height != h || p.topMargin != top) {
            p.width = W; p.height = h; p.topMargin = top;
            vf.setLayoutParams(p);
        }
    }

    private void relayout() {
        if (resChip == null) return;
        int barTop = insetTop + dp(9);
        ((FrameLayout.LayoutParams) resChip.getLayoutParams()).topMargin = barTop + dp(2);
        ((FrameLayout.LayoutParams) recTime.getLayoutParams()).topMargin = barTop + dp(5);
        ((FrameLayout.LayoutParams) flashBtn.getLayoutParams()).topMargin = barTop;
        ((FrameLayout.LayoutParams) moreBtn.getLayoutParams()).topMargin = barTop;
        ((FrameLayout.LayoutParams) zoomRow.getLayoutParams()).topMargin = vfTop() + W * 4 / 3 - dp(56);
        int shutterBottom = insetBottom + dp(40);
        ((FrameLayout.LayoutParams) shutter.getLayoutParams()).bottomMargin = shutterBottom;
        ((FrameLayout.LayoutParams) thumb.getLayoutParams()).bottomMargin = shutterBottom + dp(14);
        if (thumbRing != null) ((FrameLayout.LayoutParams) thumbRing.getLayoutParams()).bottomMargin = shutterBottom + dp(8);
        ((FrameLayout.LayoutParams) flipBtn.getLayoutParams()).bottomMargin = shutterBottom + dp(15);
        ((FrameLayout.LayoutParams) hint.getLayoutParams()).bottomMargin = insetBottom + dp(14);
        ((FrameLayout.LayoutParams) modeBox.getLayoutParams()).bottomMargin = shutterBottom + dp(90);
        ((FrameLayout.LayoutParams) filterStrip.getLayoutParams()).bottomMargin = shutterBottom + dp(132);
        layoutViewfinder();
        root.requestLayout();
    }

    // ------------------------------------------------------------------ potret langsung

    private LinearLayout blurRow;
    private SeekBar blurBar;
    private volatile boolean pOn;
    /** Kerja pengesanan subjek (satu thread; bingkai baharu dilangkau selagi bingkai lalu belum siap). */
    private final java.util.concurrent.ExecutorService pExec = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicBoolean pBusy = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile long pLast;
    /** Titik subjek yang ditekan (koordinat kandungan 0..1), -1 = tiada (guna muka / tengah). */
    private volatile float pTapX = -1, pTapY = -1;
    /** Topeng terlicin (ditulis thread pExec sahaja) dan saiznya. */
    private volatile float[] pEma;
    private volatile int pMW, pMH;

    /** "KESAN KEDALAMAN · f/2.8": kekuatan 0..1 dipetakan ke f/16..f/1.4 (logaritma). */
    private String portraitLabel() {
        float s = prefs.portraitBlur() / 100f;
        double f = 16 * Math.pow(1.4 / 16, s);
        return getString(R.string.portrait_label) + "  \u00b7  f/" + String.format(java.util.Locale.ROOT, f < 10 ? "%.1f" : "%.0f", f);
    }

    /**
     * Hidup/mati kabur langsung pratonton. Subjek dikesan dari bingkai pratonton sebenar (~10 kali
     * sesaat, lihat Portrait.detect): ketajaman fokus, warna berbanding latar, muka / titik tekan.
     */
    private void portraitLive(boolean on) {
        if (on == pOn) { if (on) gl.setPortrait(prefs.portraitBlur() / 100f); return; }
        pOn = on;
        pTapX = pTapY = -1;
        if (on) {
            pExec.execute(() -> pEma = null);
            gl.setPortrait(prefs.portraitBlur() / 100f);
            gl.frames(portraitFrames);
        } else {
            gl.frames(null);
            gl.setPortrait(0);
        }
    }

    /**
     * Titik subjek untuk foto: titik tekan, atau pusat jisim topeng pratonton semasa (subjek yang
     * dilihat pengguna), dipetakan dari ruang kandungan pratonton ke foto tegak (putaran telefon;
     * kamera depan tanpa cermin -> x diterbalikkan).
     */
    private float[] portraitAnchor(boolean mirrorSaved) {
        float ax = pTapX, ay = pTapY;
        float[] e = pEma;
        if (ax < 0 && e != null) {
            int w = pMW, h = pMH;
            double sx = 0, sy = 0, sm = 0;
            if (w * h == e.length)
                for (int y = 0; y < h; y++)
                    for (int x = 0; x < w; x++) {
                        float v = e[y * w + x];
                        if (v < 0.5f) continue;
                        sx += v * (x + 0.5f) / w; sy += v * (y + 0.5f) / h; sm += v;
                    }
            if (sm > e.length * 0.01) { ax = (float) (sx / sm); ay = (float) (sy / sm); }
        }
        if (ax < 0) return new float[]{0.5f, 0.55f};
        float cw = 1f, ch = gl.contentRatio();
        double a = Math.toRadians(-deviceOrient);
        float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
        float px = (ax - 0.5f) * cw, py = (ay - 0.5f) * ch;
        boolean side = (deviceOrient % 180) != 0;
        float uw = side ? ch : cw, uh = side ? cw : ch;
        float nx = (px * cs + py * sn) / uw + 0.5f, ny = (px * -sn + py * cs) / uh + 0.5f;
        if (cur != null && !cur.back() && !mirrorSaved) nx = 1 - nx;
        return new float[]{Portrait.clamp(nx), Portrait.clamp(ny)};
    }

    /** Tekan pada pratonton (mod potret): titik itu jadi subjek. Koordinat paparan -> kandungan. */
    private void portraitTap(float vx, float vy) {
        int vw = vf.getWidth(), vh = vf.getHeight();
        if (vw <= 0 || vh <= 0) return;
        float ca = 1f / gl.contentRatio(), ta = vw / (float) vh, sx = 1, sy = 1;
        if (ca > ta) sx = ca / ta; else sy = ta / ca;
        pTapX = Portrait.clamp(0.5f + (vx / vw - 0.5f) / sx);
        pTapY = Portrait.clamp(0.5f + (vy / vh - 0.5f) / sy);
    }

    private final GlRender.FrameSink portraitFrames = new GlRender.FrameSink() {
        @Override public boolean want() {
            return pOn && resumed && !pBusy.get() && android.os.SystemClock.uptimeMillis() - pLast >= 90;
        }

        @Override public void frame(int[] px, int w, int h) {
            pBusy.set(true);
            pLast = android.os.SystemClock.uptimeMillis();
            final boolean front = cur != null && !cur.back();
            final int orient = deviceOrient;
            pExec.execute(() -> {
                try {
                    if (!pOn) return;
                    float[][] faces = cam.previewFaces(front);
                    boolean hf = faces.length > 0;
                    float[] prior = Portrait.priorMap(w, h, faces, orient);
                    float ax = pTapX >= 0 ? pTapX : 0.5f, ay = pTapY >= 0 ? pTapY : 0.55f;
                    float[] prev = pEma != null && pEma.length == w * h ? pEma : null;
                    float[] m = Portrait.detect(px, w, h, prior, hf && pTapX < 0, ax, ay, prev);
                    if (prev == null) { pMW = w; pMH = h; pEma = m; }
                    else for (int i = 0; i < m.length; i++) prev[i] += (m[i] - prev[i]) * 0.5f;
                    float[] e = pEma;
                    byte[] b = new byte[e.length];
                    for (int i = 0; i < e.length; i++) b[i] = (byte) Math.round(Portrait.clamp(e[i]) * 255);
                    if (pOn) gl.setPortraitMask(b, w, h);
                } catch (Throwable t) {
                    Log.w("CusRomCamera", "pengesanan subjek", t);
                } finally {
                    pBusy.set(false);
                }
            });
        }
    };

    private void rotateIcons() {
        float r = -deviceOrient;
        if (r < -180) r += 360;
        for (View v : new View[]{thumb, flipBtn, flashBtn, moreBtn, zoomRow, resChip})
            v.animate().rotation(r).setDuration(250).start();
    }

    private void refreshUi() {
        if (shutter == null) return;
        boolean video = isVideoMode();
        boolean rec = recorder.active();
        boolean busy = rec || pano.running();
        shutter.setVideo(video);
        shutter.setEnabled(!capturing || video || mode == M_PANO);
        shutter.setContentDescription(getString(video ? (rec ? R.string.a11y_stop : R.string.a11y_record)
                : mode == M_PANO ? (pano.running() ? R.string.a11y_stop : R.string.a11y_pano) : R.string.a11y_shutter));
        recTime.setVisibility(rec ? View.VISIBLE : View.GONE);
        resChip.setVisibility(rec ? View.GONE : View.VISIBLE);
        resChip.setText(resLabel());
        modeBox.setVisibility(busy || modes.size() <= 1 ? View.INVISIBLE : View.VISIBLE);
        thumb.setVisibility(busy ? View.INVISIBLE : View.VISIBLE);
        flipBtn.setVisibility(busy || front == null || mode == M_SLOMO ? View.INVISIBLE : View.VISIBLE);
        flipBtn.setEnabled(!capturing);
        hint.setText(mode == M_VIDEO ? getString(MODE_HINTS[mode], videoLabel()) : getString(MODE_HINTS[mode]));
        grid.setVisibility(prefs.grid() ? View.VISIBLE : View.GONE);
        panoGuide.setVisibility(mode == M_PANO ? View.VISIBLE : View.GONE);
        panoBar.setVisibility(mode == M_PANO && pano.running() ? View.VISIBLE : View.GONE);
        if (mode == M_PORTRAIT) { vfLabel.setText(portraitLabel()); vfLabel.setVisibility(View.VISIBLE); }
        else { vfLabel.setVisibility(View.GONE); blurRow.setVisibility(View.GONE); }
        portraitLive(mode == M_PORTRAIT && !busy);
        // kilat
        boolean flashOk = cur != null && cur.flash && mode != M_PANO;
        flashBtn.setVisibility(flashOk && !busy ? View.VISIBLE : (flashOk && rec ? View.VISIBLE : View.GONE));
        int f = prefs.flash();
        if (video) {
            flashBtn.setImageResource(f == Prefs.FLASH_ON ? R.drawable.ic_bolt : R.drawable.ic_bolt_off);
            flashBtn.setImageTintList(ColorStateList.valueOf(f == Prefs.FLASH_ON ? Ui.YELLOW : 0xFFFFFFFF));
        } else {
            flashBtn.setImageResource(f == Prefs.FLASH_ON ? R.drawable.ic_bolt : f == Prefs.FLASH_OFF ? R.drawable.ic_bolt_off : R.drawable.ic_bolt_auto);
            flashBtn.setImageTintList(ColorStateList.valueOf(f == Prefs.FLASH_ON ? Ui.YELLOW : 0xFFFFFFFF));
        }
        flashBtn.setContentDescription(getString(R.string.a11y_flash) + ": " + flashLabel());
        // karusel
        int idx = modes.indexOf(mode);
        for (int i = 0; i < modeRow.getChildCount(); i++) {
            TextView t = (TextView) modeRow.getChildAt(i);
            boolean on = i == idx;
            t.setTextColor(on ? Ui.YELLOW : 0xFFFFFFFF);
            t.setBackground(on ? new android.graphics.drawable.InsetDrawable(Ui.round(0x33FFFFFF, dp(15)), dp(4), dp(3), dp(4), dp(3)) : null);
        }
        float target = W / 2f - dp(96) * (idx + 0.5f);
        modeRow.animate().translationX(target).setDuration(250).start();
        refreshZoom();
        refreshSheet();
    }

    private String resLabel() {
        switch (mode) {
            case M_VIDEO: return videoLabel();
            case M_SLOMO: return previewSize.getHeight() + "p · " + slomoFps(mainForSlomo(), previewSize);
            case M_TIMELAPSE: return previewSize.getHeight() + "p";
            case M_PANO: return getString(R.string.mode_pano).toUpperCase(Locale.getDefault());
            default:
                if (cur == null) return "";
                if (nightActive && prefs.night() == Prefs.NIGHT_AUTO || prefs.night() == Prefs.NIGHT_ON && mode == M_PHOTO) {
                    return mp(nightSize(cur, photoAspect())) + " · " + ratioLabel();
                }
                return mp(chosenPhotoSize(cur, photoAspect())) + " · " + ratioLabel();
        }
    }

    private String mp(Size s) {
        int w = s.getWidth(), h = s.getHeight();
        if (prefs.ratio() == Prefs.RATIO_11) { int m = Math.min(w, h); w = m; h = m; }
        return Math.round(w * (float) h / 1e6f) + " MP";
    }

    private String ratioLabel() {
        int r = prefs.ratio();
        return r == Prefs.RATIO_169 ? "16:9" : r == Prefs.RATIO_11 ? "1:1" : "4:3";
    }

    private String videoLabel() {
        int q = prefs.videoQ();
        boolean has60 = cur != null && hasFps(cur, 60);
        return (q == 1 ? "720p" : "1080p") + " · " + (q == 2 && has60 ? 60 : 30);
    }

    private String flashLabel() {
        int f = prefs.flash();
        return getString(f == Prefs.FLASH_ON ? R.string.on : f == Prefs.FLASH_OFF ? R.string.off : R.string.auto);
    }

    private void refreshZoom() {
        zoomRow.removeAllViews();
        if (mode == M_SLOMO || mode == M_PANO) { zoomRow.setVisibility(View.GONE); return; }
        zoomRow.setVisibility(View.VISIBLE);
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        int active;
        if (!useFront && backWide != null) {
            labels.add(".6"); acts.add(() -> { useWide = true; zoom = 1; reopen(); });
        }
        labels.add("1"); acts.add(() -> { boolean re = useWide; useWide = false; zoom = 1; if (re) reopen(); else { cam.setZoom(1); refreshZoom(); } });
        labels.add("2"); acts.add(() -> { boolean re = useWide; useWide = false; zoom = 2; if (re) reopen(); else { cam.setZoom(2); refreshZoom(); } });
        if (useWide) active = 0;
        else active = labels.indexOf(zoom >= 2 ? "2" : "1");
        for (int i = 0; i < labels.size(); i++) {
            boolean on = i == active;
            String l = labels.get(i);
            if (on) l = useWide ? ".6×" : (Math.abs(zoom - Math.round(zoom)) < 0.05f ? Math.round(zoom) + "×" : String.format(Locale.US, "%.1f×", zoom));
            TextView t = Ui.text(this, l, 12, on ? Ui.YELLOW : 0xFFFFFFFF, true);
            int s = dp(on ? 40 : 30);
            t.setBackground(Ui.round(0xB3141414, s / 2f));
            final Runnable r = acts.get(i);
            t.setOnClickListener(v -> { r.run(); v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); });
            t.setContentDescription(getString(R.string.a11y_zoom) + " " + labels.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
            lp.setMargins(dp(3), 0, dp(3), 0);
            zoomRow.addView(t, lp);
        }
    }

    private void setMode(int m) {
        if (m == mode || recorder.active() || pano.running()) return;
        cancelCountdown();
        mode = m;
        if (intentKind == I_NONE) prefs.i("mode", m);
        if (m == M_SLOMO) { useFront = false; useWide = false; }
        nightActive = false;
        modeBox.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        closeSheets();
        reopen();
    }

    private float downX, downY;
    private boolean swipeDone, multi;

    /** Leret mendatar: true jika gerak isyarat ini sudah menukar mod (jangan dianggap ketik). */
    private boolean swipe(MotionEvent e, boolean scaling) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); swipeDone = false; multi = false;
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                multi = true;
                return false;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP: {
                if (swipeDone) return true;
                if (multi || scaling || recorder.active() || pano.running()) return false;
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (Math.abs(dx) > dp(56) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                    swipeDone = true;
                    closeSheets();
                    shiftMode(dx < 0 ? 1 : -1);
                    return true;
                }
                return false;
            }
            default:
                return swipeDone;
        }
    }

    private void shiftMode(int d) {
        int i = modes.indexOf(mode) + d;
        if (i >= 0 && i < modes.size()) setMode(modes.get(i));
    }

    private void flip() {
        if (front == null || recorder.active()) return;
        useFront = !useFront;
        useWide = false;
        zoom = 1;
        if (intentKind == I_NONE) prefs.b("front", useFront);
        flipBtn.animate().rotationBy(180).setDuration(300).start();
        reopen();
    }

    private void cycleFlash() {
        int f = prefs.flash();
        if (isVideoMode()) f = f == Prefs.FLASH_ON ? Prefs.FLASH_OFF : Prefs.FLASH_ON;
        else f = (f + 1) % 3;
        prefs.i("flash", f);
        cam.setFlash(f);
        cam.setTorch(isVideoMode() && f == Prefs.FLASH_ON);
        refreshUi();
    }

    private void cycleRes() {
        if (mode == M_VIDEO) {
            boolean has60 = cur != null && hasFps(cur, 60);
            int q = (prefs.videoQ() + 1) % (has60 ? 3 : 2);
            prefs.i("videoq", q);
            reopen();
        } else if (mode == M_PHOTO || mode == M_PORTRAIT) {
            if (cur == null) return;
            List<Size> s = photoSizes(cur, photoAspect());
            Log.i(TAG, "cip resolusi: kamera " + cur.id + " pilihan " + s);
            if (s.size() < 2) { Toast.makeText(this, R.string.res_only_one, Toast.LENGTH_SHORT).show(); return; }
            Size c0 = chosenPhotoSize(cur, photoAspect());
            int i = 0;
            for (int k = 0; k < s.size(); k++) if (s.get(k).equals(c0)) i = k;
            Size n = s.get((i + 1) % s.size());
            prefs.s(sizeKey(cur), n.getWidth() + "x" + n.getHeight());
            resChip.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            reopen();
        }
    }

    // ------------------------------------------------------------------ helaian kawalan

    private void buildSheet() {
        sheet = new FrameLayout(this);
        sheet.setVisibility(View.GONE);
        sheet.setOnClickListener(v -> closeSheets());
        root.addView(sheet, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Ui.round(0xE0242428, dp(30)));
        panel.setPadding(dp(10), dp(20), dp(10), dp(14));
        panel.setClickable(true);
        sheetGrid = new GridLayout(this);
        sheetGrid.setColumnCount(4);
        panel.addView(sheetGrid, new LinearLayout.LayoutParams(-1, -2));
        expRow = new LinearLayout(this);
        expRow.setGravity(Gravity.CENTER_VERTICAL);
        expRow.setPadding(dp(8), dp(14), dp(8), 0);
        expBar = new SeekBar(this);
        expBar.setProgressTintList(ColorStateList.valueOf(Ui.YELLOW));
        expBar.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
        expRow.addView(expBar, new LinearLayout.LayoutParams(0, -2, 1));
        expRow.setVisibility(View.GONE);
        panel.addView(expRow, new LinearLayout.LayoutParams(-1, -2));
        TextView settings = Ui.text(this, getString(R.string.settings), 13, 0xFFC7C7CC, true);
        settings.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_settings_small, 0, 0, 0);
        settings.setCompoundDrawablePadding(dp(6));
        settings.setPadding(dp(12), dp(16), dp(12), dp(4));
        settings.setOnClickListener(v -> { closeSheets(); startActivity(new Intent(this, SettingsActivity.class)); });
        if (!secure) panel.addView(settings, new LinearLayout.LayoutParams(-2, -2, Gravity.END));
        sheet.addView(panel, at(-1, -2, Gravity.TOP, dp(12), 0, dp(12), 0));
        expBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (!user || cur == null || cur.aeRange == null) return;
                aeSteps = cur.aeRange.getLower() + p;
                cam.setExposure(aeSteps);
                refreshSheet();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
    }

    private void toggleSheet() {
        if (sheet.getVisibility() == View.VISIBLE) { closeSheets(); return; }
        closeSheets();
        View panel = sheet.getChildAt(0);
        ((FrameLayout.LayoutParams) panel.getLayoutParams()).topMargin = vfTop() + dp(150);
        sheet.setVisibility(View.VISIBLE);
        panel.setAlpha(0); panel.setScaleX(0.94f); panel.setScaleY(0.94f);
        panel.animate().alpha(1).scaleX(1).scaleY(1).setDuration(180).start();
        refreshSheet();
    }

    private boolean closeSheets() {
        boolean any = false;
        if (sheet != null && sheet.getVisibility() == View.VISIBLE) { sheet.setVisibility(View.GONE); expRow.setVisibility(View.GONE); any = true; }
        if (filterPanel != null && filterPanel.getVisibility() == View.VISIBLE) { filterPanel.setVisibility(View.GONE); any = true; }
        if (filterStrip != null && filterStrip.getVisibility() == View.VISIBLE) { filterStrip.setVisibility(View.GONE); any = true; }
        return any;
    }

    private interface Tap { void run(); }

    private void tile(int icon, int label, String value, boolean active, boolean enabled, Tap tap) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView c = icon(icon, 52, 14, active ? Ui.YELLOW : Ui.TILE);
        c.setImageTintList(ColorStateList.valueOf(active ? Ui.INK : 0xFFFFFFFF));
        t.addView(c, new LinearLayout.LayoutParams(dp(52), dp(52)));
        TextView l = Ui.text(this, getString(label).toUpperCase(Locale.getDefault()), 10, 0xFFFFFFFF, true);
        l.setLetterSpacing(0.06f);
        l.setPadding(0, dp(6), 0, dp(2));
        l.setSingleLine(true);
        t.addView(l, new LinearLayout.LayoutParams(-2, -2));
        TextView v = Ui.text(this, value, 11, active ? Ui.YELLOW : 0xFFC7C7CC, false);
        v.setSingleLine(true);
        t.addView(v, new LinearLayout.LayoutParams(-2, -2));
        t.setAlpha(enabled ? 1 : 0.35f);
        t.setContentDescription(getString(label) + ": " + value);
        if (enabled) t.setOnClickListener(x -> { tap.run(); refreshSheet(); });
        GridLayout.LayoutParams p = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
        p.width = 0;
        p.setMargins(0, 0, 0, dp(14));
        sheetGrid.addView(t, p);
    }

    private void refreshSheet() {
        if (sheetGrid == null || sheet.getVisibility() != View.VISIBLE) return;
        sheetGrid.removeAllViews();
        boolean photo = mode == M_PHOTO || mode == M_PORTRAIT;
        boolean video = isVideoMode();
        boolean flashOk = cur != null && cur.flash && mode != M_PANO;
        tile(prefs.flash() == Prefs.FLASH_OFF ? R.drawable.ic_bolt_off : R.drawable.ic_bolt, R.string.ctl_flash,
                video ? getString(prefs.flash() == Prefs.FLASH_ON ? R.string.on : R.string.off) : flashLabel(),
                prefs.flash() == Prefs.FLASH_ON || (!video && prefs.flash() == Prefs.FLASH_AUTO), flashOk, this::cycleFlash);
        int n = prefs.night();
        tile(R.drawable.ic_moon, R.string.ctl_night, getString(n == Prefs.NIGHT_ON ? R.string.on : n == Prefs.NIGHT_AUTO ? R.string.auto : R.string.off),
                n != Prefs.NIGHT_OFF, mode == M_PHOTO, () -> { prefs.i("night", (n + 1) % 3); nightActive = false; reopen(); });
        boolean hdrOk = mode == M_PHOTO && cur != null && (cur.vendorHdr() || cam.hdrPlusPossible()) && sessionKind == Cam.S_PHOTO;
        boolean hdrOn = prefs.hdr() && hdrOk && (cam.vendorActive() || cam.hdrPlusPossible());
        tile(R.drawable.ic_hdr, R.string.ctl_hdr, getString(hdrOn ? R.string.auto : R.string.off), hdrOn, hdrOk,
                () -> { prefs.b("hdr", !prefs.hdr()); reopen(); });
        int t = prefs.timer();
        tile(R.drawable.ic_timer, R.string.ctl_timer, t == 0 ? getString(R.string.off) : t + " s", t != 0, mode != M_PANO,
                () -> prefs.i("timer", t == 0 ? 3 : t == 3 ? 10 : 0));
        String ev = "±0.0";
        if (cur != null && cur.aeRange != null && cur.aeStep != null) {
            float e = aeSteps * cur.aeStep.floatValue();
            ev = Math.abs(e) < 0.05f ? "±0.0" : String.format(Locale.US, "%+.1f", e);
        }
        tile(R.drawable.ic_exposure, R.string.ctl_exposure, ev, !ev.equals("±0.0"), cur != null && cur.aeRange != null && cur.aeRange.getUpper() > 0,
                () -> {
                    if (cur == null || cur.aeRange == null) return;
                    expRow.setVisibility(expRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                });
        tile(R.drawable.ic_ratio, R.string.ctl_ratio, ratioLabel(), false, photo,
                () -> { prefs.i("ratio", (prefs.ratio() + 1) % 3); reopen(); });
        tile(R.drawable.ic_res, R.string.ctl_res, resLabel(), true, mode == M_VIDEO || photo, this::cycleRes);
        tile(R.drawable.ic_filter, R.string.ctl_filter, getString(Looks.ALL_LOOKS[lookIdx].name), lookIdx != 0, mode != M_PANO,
                () -> { closeSheets(); filterStrip.setVisibility(View.VISIBLE); refreshFilterStrip(); });
        tile(R.drawable.ic_grid, R.string.ctl_grid, getString(prefs.grid() ? R.string.on : R.string.off), prefs.grid(), true,
                () -> { prefs.b("grid", !prefs.grid()); refreshUi(); });
    }

    // ------------------------------------------------------------------ filter

    private Bitmap sampleScene() {
        if (sample != null) return sample;
        int s = dp(54);
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, s, new int[]{0xFF2F5D8A, 0xFFE9A66B, 0xFFF3C98B, 0xFF33402F, 0xFF26301F},
                new float[]{0, .56f, .62f, .64f, 1}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, s, s, p);
        p.setShader(null);
        p.setColor(0xFFFFE2A8);
        c.drawCircle(s * .68f, s * .5f, s * .1f, p);
        p.setColor(0xFF3A2F2A);
        c.drawCircle(s * .32f, s * .52f, s * .1f, p);
        c.drawRect(s * .2f, s * .62f, s * .44f, s, p);
        sample = b;
        return b;
    }

    private Bitmap thumbFor(int i) {
        Bitmap src = sampleScene();
        Bitmap out = src.copy(Bitmap.Config.ARGB_8888, true);
        if (i == 0) return out;
        int w = out.getWidth(), h = out.getHeight();
        int[] px = new int[w * h];
        out.getPixels(px, 0, w, 0, 0, w, h);
        byte[] l = lut(i);
        for (int k = 0; k < px.length; k++) px[k] = Looks.sample(l, px[k], 1f);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    private void buildFilterStrip() {
        filterRow.removeAllViews();
        for (int i = 0; i < Looks.ALL_LOOKS.length; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(thumbFor(i));
            iv.setClipToOutline(true);
            iv.setBackground(Ui.round(0xFF000000, dp(12)));
            iv.setPadding(dp(2), dp(2), dp(2), dp(2));
            item.addView(iv, new LinearLayout.LayoutParams(dp(58), dp(58)));
            TextView t = Ui.text(this, getString(Looks.ALL_LOOKS[i].name), 10, 0xFFFFFFFF, true);
            t.setSingleLine(true);
            t.setPadding(0, dp(5), 0, 0);
            item.addView(t, new LinearLayout.LayoutParams(-2, -2));
            item.setOnClickListener(v -> pickLook(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(72), -1);
            filterRow.addView(item, lp);
        }
        refreshFilterStrip();
    }

    private void refreshFilterStrip() {
        for (int i = 0; i < filterRow.getChildCount(); i++) {
            LinearLayout item = (LinearLayout) filterRow.getChildAt(i);
            boolean on = i == lookIdx;
            item.getChildAt(0).setBackground(Ui.round(on ? Ui.YELLOW : 0xFF000000, dp(12)));
            ((TextView) item.getChildAt(1)).setTextColor(on ? Ui.YELLOW : 0xFFFFFFFF);
        }
    }

    private TextView fpTitle, fpDesc;
    private final SeekBar[] fpBars = new SeekBar[3];
    private final TextView[] fpVals = new TextView[3];

    private void buildFilterPanel() {
        filterPanel = new FrameLayout(this);
        filterPanel.setVisibility(View.GONE);
        filterPanel.setOnClickListener(v -> closeSheets());
        root.addView(filterPanel, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setClickable(true);
        p.setBackground(Ui.round(0xF01C1C1E, dp(26)));
        p.setPadding(dp(20), dp(18), dp(20), dp(16));
        fpTitle = Ui.text(this, "", 17, 0xFFFFFFFF, true);
        fpTitle.setGravity(Gravity.START);
        p.addView(fpTitle, new LinearLayout.LayoutParams(-1, -2));
        fpDesc = Ui.text(this, "", 13, 0xFFC7C7CC, false);
        fpDesc.setGravity(Gravity.START);
        fpDesc.setLineSpacing(0, 1.2f);
        fpDesc.setPadding(0, dp(6), 0, dp(10));
        p.addView(fpDesc, new LinearLayout.LayoutParams(-1, -2));
        int[] labels = {R.string.f_strength, R.string.f_grain, R.string.f_halation};
        for (int i = 0; i < 3; i++) {
            final int which = i;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView l = Ui.text(this, getString(labels[i]), 12, 0xFFC7C7CC, false);
            l.setGravity(Gravity.START);
            row.addView(l, new LinearLayout.LayoutParams(dp(78), -2));
            SeekBar s = new SeekBar(this);
            s.setMax(100);
            s.setProgressTintList(ColorStateList.valueOf(Ui.YELLOW));
            s.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
            row.addView(s, new LinearLayout.LayoutParams(0, dp(40), 1));
            TextView v = Ui.text(this, "", 12, 0xFFFFFFFF, false);
            v.setFontFeatureSettings("tnum");
            row.addView(v, new LinearLayout.LayoutParams(dp(30), -2));
            fpBars[i] = s; fpVals[i] = v;
            s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int pr, boolean user) {
                    fpVals[which].setText(String.valueOf(pr));
                    if (!user) return;
                    Looks.Look k = Looks.ALL_LOOKS[lookIdx];
                    prefs.i((which == 0 ? "str_" : which == 1 ? "grain_" : "hal_") + k.id, pr);
                    applyLook();
                }
                @Override public void onStartTrackingTouch(SeekBar sb) { }
                @Override public void onStopTrackingTouch(SeekBar sb) { }
            });
            p.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        filterPanel.addView(p, at(-1, -2, Gravity.BOTTOM, dp(12), 0, dp(12), 0));
    }

    private void openFilterPanel() {
        Looks.Look k = Looks.ALL_LOOKS[lookIdx];
        int kindRes = k.kind == Looks.VIDEO ? R.string.kind_video : k.kind == Looks.PHOTO ? R.string.kind_photo : R.string.kind_all;
        fpTitle.setText(getString(k.name) + " · " + getString(kindRes));
        fpDesc.setText(k.desc);
        fpBars[0].setProgress(prefs.strength(k.id));
        fpBars[1].setProgress(prefs.grain(k));
        fpBars[2].setProgress(prefs.halation(k));
        View p = filterPanel.getChildAt(0);
        ((FrameLayout.LayoutParams) p.getLayoutParams()).bottomMargin = insetBottom + dp(12);
        filterPanel.setVisibility(View.VISIBLE);
        p.setTranslationY(dp(40)); p.setAlpha(0);
        p.animate().translationY(0).alpha(1).setDuration(200).start();
    }

    // ------------------------------------------------------------------ galeri

    private void loadLastThumb() {
        new Thread(() -> {
            Uri best = null; long bestT = 0;
            for (Uri base : new Uri[]{MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)}) {
                Bundle q = new Bundle();
                q.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, MediaStore.MediaColumns.OWNER_PACKAGE_NAME + "=?");
                q.putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, new String[]{getPackageName()});
                q.putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, new String[]{MediaStore.MediaColumns.DATE_ADDED});
                q.putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
                q.putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 1);
                try (Cursor c = getContentResolver().query(base, new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED}, q, null)) {
                    if (c != null && c.moveToFirst() && c.getLong(1) > bestT) { bestT = c.getLong(1); best = ContentUris.withAppendedId(base, c.getLong(0)); }
                } catch (Exception e) { Log.w(TAG, "thumb", e); }
            }
            if (best != null && !secure) { final Uri u = best; main.post(() -> { lastUri = u; loadThumb(u); }); }
        }).start();
    }

    private void loadThumb(Uri u) {
        new Thread(() -> {
            try {
                Bitmap b = getContentResolver().loadThumbnail(u, new Size(240, 240), null);
                main.post(() -> thumb.setImageBitmap(b));
            } catch (Exception e) { Log.w(TAG, "thumb " + u, e); }
        }).start();
    }

    private void openGallery() {
        if (lastUri == null) return;
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (secure && km.isKeyguardLocked()) {
            km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override public void onDismissSucceeded() { viewUri(); }
            });
            return;
        }
        viewUri();
    }

    private void viewUri() {
        Saver.Slot pend = pendingFor(lastUri);
        if (pend != null) { showReview(pend); return; }
        String type = getContentResolver().getType(lastUri);
        Gallery.open(this, prefs, lastUri, type);
    }

    // ------------------------------------------------------------------ kekunci

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_CAMERA) {
            if (e.getRepeatCount() == 0) onShutterPressed();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_CAMERA) return true;
        return super.onKeyUp(code, e);
    }

    @Override public void onBackPressed() {
        if (review != null) { closeReview(); return; }
        if (closeSheets()) return;
        super.onBackPressed();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
    }
}
