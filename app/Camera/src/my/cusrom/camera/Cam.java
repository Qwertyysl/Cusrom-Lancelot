package my.cusrom.camera;

import android.annotation.SuppressLint;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.Face;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.util.Range;
import android.util.Rational;
import android.util.Size;
import android.util.SizeF;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Pengawal Camera2. Semua kerja kamera pada thread "cam"; panggilan balik ke thread utama. */
final class Cam {
    static final String TAG = "CusRomCam";

    /** Jenis sesi. */
    static final int S_PHOTO = 0, S_NIGHT = 1, S_VIDEO = 2, S_SLOMO = 3, S_PREVIEW = 4;

    interface Listener {
        void onReady(Info info, Size preview);
        void onError(String why);
        void onStats(int iso, long exposureNs);
        void onJpeg(byte[] jpeg, Shot shot);
        void onNightFrame(Image yuv, int index, int count, Shot shot);
        /** Bingkai burst HDR+ (JPEG, EV negatif). Thread imej; imej sudah ditutup. */
        void onHdrFrame(byte[] jpeg, int index, int count, Shot shot);
        /** Satu bingkai burst HDR+ hilang (gagal / penimbal hilang). Thread kamera. */
        void onHdrLost(Shot shot, int count);
        void onShutter();
        /** HAL gagal dengan tag HDR vendor pada kamera ini (simpan supaya tidak diulang). */
        void onVendorBad(String id);
    }

    /** Ciri satu kamera (dibaca sekali). */
    static final class Info {
        String id; int facing, orient, level;
        Rect active; float focal = 4; SizeF phys;
        Size[] jpeg = new Size[0], yuv = new Size[0], priv = new Size[0], hsSizes = new Size[0];
        Size[] jpegStd = new Size[0];   // saiz JPEG biasa sahaja (tanpa senarai resolusi tinggi)
        int isoMax = 0;
        Range<Integer> isoRange; Range<Long> expRange;
        boolean flash, hs, manual;
        Range<Integer>[] fps;
        Range<Float> zoomRange; float maxDigital = 1;
        Range<Integer> aeRange; Rational aeStep;
        int faceMode;
        double hfov;
        boolean back() { return facing == CameraCharacteristics.LENS_FACING_BACK; }
        long pixels() { return active == null ? 0 : (long) active.width() * active.height(); }
        /** Ciri MediaTek (tag vendor, dicari ikut nama): MFNR berbilang bingkai dan HDR foto. */
        CaptureRequest.Key<int[]> kMfb, kHdr, kHdrSession;
        int mfbVal = -1, hdrVal = -1;
        boolean sceneHdr;
        /** HAL menolak saiz resolusi tinggi (sesi gagal): guna saiz biasa sahaja. */
        volatile boolean hiBad;
        boolean vendorHdr() { return kMfb != null && mfbVal >= 0 || kHdr != null && hdrVal >= 0 || sceneHdr; }
    }

    // Nama dan nilai dari mtk_metadata_tag.h / app kamera MediaTek (DeviceDescription, HdrRequestConfigure)
    private static final String MTK_MFB_MODES = "com.mediatek.mfnrfeature.availablemfbmodes";
    private static final String MTK_MFB = "com.mediatek.mfnrfeature.mfbmode";
    private static final String MTK_HDR_MODES = "com.mediatek.hdrfeature.availableHdrModesPhoto";
    private static final String MTK_HDR = "com.mediatek.hdrfeature.hdrMode";
    private static final String MTK_HDR_SESSION = "com.mediatek.hdrfeature.SessionParamhdrMode";
    private static final int MFB_MFLL = 1, MFB_AUTO = 0xFF, HDR_ON = 1, HDR_AUTO = 2;

    @SuppressWarnings("unchecked")
    private static void vendor(CameraCharacteristics c, Info i) {
        int[] mfb = null, hdr = null;
        for (CameraCharacteristics.Key<?> k : c.getKeys()) {
            try {
                if (MTK_MFB_MODES.equals(k.getName())) mfb = c.get((CameraCharacteristics.Key<int[]>) k);
                else if (MTK_HDR_MODES.equals(k.getName())) hdr = c.get((CameraCharacteristics.Key<int[]>) k);
            } catch (Exception e) { Log.w(TAG, "tag " + k.getName(), e); }
        }
        List<CaptureRequest.Key<?>> all = new ArrayList<>(c.getAvailableCaptureRequestKeys());
        List<CaptureRequest.Key<?>> sess = c.getAvailableSessionKeys();
        if (sess != null) all.addAll(sess);
        for (CaptureRequest.Key<?> k : all) {
            String n = k.getName();
            if (MTK_MFB.equals(n)) i.kMfb = (CaptureRequest.Key<int[]>) k;
            else if (MTK_HDR.equals(n)) i.kHdr = (CaptureRequest.Key<int[]>) k;
            else if (MTK_HDR_SESSION.equals(n)) i.kHdrSession = (CaptureRequest.Key<int[]>) k;
        }
        if (has(mfb, MFB_AUTO)) i.mfbVal = MFB_AUTO; else if (has(mfb, MFB_MFLL)) i.mfbVal = MFB_MFLL;
        if (has(hdr, HDR_AUTO)) i.hdrVal = HDR_AUTO; else if (has(hdr, HDR_ON)) i.hdrVal = HDR_ON;
        int[] sm = c.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES);
        i.sceneHdr = has(sm, CameraMetadata.CONTROL_SCENE_MODE_HDR);
        Log.i(TAG, "kamera " + i.id + " vendor: mfb=" + Arrays.toString(mfb) + " kunci=" + (i.kMfb != null)
                + " hdr=" + Arrays.toString(hdr) + " kunci=" + (i.kHdr != null) + " sesi=" + (i.kHdrSession != null)
                + " adeganHdr=" + i.sceneHdr + " adegan=" + Arrays.toString(sm));
    }

    private static boolean has(int[] a, int v) { if (a != null) for (int x : a) if (x == v) return true; return false; }

    /** Konteks satu tangkapan (untuk pemprosesan selepas itu). */
    static final class Shot {
        int deviceOrient; boolean front; int sensorOrient;
        Rect faceSpace; Rect[] faces = new Rect[0];
        long time = System.currentTimeMillis();
        /** Entri galeri pratonton (dicipta semasa shutter), diganti foto penuh. */
        volatile Saver.Slot slot;
        /** Bingkai pratonton untuk entri galeri sementara; shutter sudah berlaku; entri sudah diletak. */
        android.graphics.Bitmap preview;
        boolean shutterSeen, previewTried, placed;
        /** Dari TotalCaptureResult tangkapan (untuk EXIF bila JPEG HAL tiada/tidak digunakan). */
        volatile Long exposureNs; volatile Integer iso; volatile Float focal, aperture;

        void fill(TotalCaptureResult r) {
            if (exposureNs != null) return;
            try {
                exposureNs = r.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                iso = r.get(CaptureResult.SENSOR_SENSITIVITY);
                focal = r.get(CaptureResult.LENS_FOCAL_LENGTH);
                aperture = r.get(CaptureResult.LENS_APERTURE);
            } catch (Exception ignored) { }
        }
    }

    private final CameraManager mgr;
    private final Handler main;
    private final Listener l;
    private final HandlerThread thread = new HandlerThread("cam");
    private final HandlerThread imgThread = new HandlerThread("cam-img");
    private Handler h, ih;

    private volatile Shot shotNow;
    private CameraDevice dev;
    private CameraCaptureSession session;
    private ImageReader jpegReader, yuvReader;
    private Info info;
    private Surface preview;
    private int kind;
    private CaptureRequest.Builder rep;
    private Range<Integer> fps;

    // keadaan kawalan
    private int flash = Prefs.FLASH_AUTO;
    private boolean torch;
    private int aeComp;
    private float zoom = 1;
    private volatile Rect[] faces = new Rect[0];
    private volatile int lastIso;
    private volatile long lastExp;
    private Shot pending;
    private int nightLeft, nightCount;
    /** HDR+ gaya Pixel: adegan julat dinamik tinggi (dari pratonton), bingkai burst yang tinggal. */
    private volatile boolean hdrScene;
    private final java.util.concurrent.atomic.AtomicInteger hdrLeft = new java.util.concurrent.atomic.AtomicInteger(),
            hdrGot = new java.util.concurrent.atomic.AtomicInteger();
    private volatile int hdrCount;
    private static final java.util.Set<String> hdrBad = Collections.synchronizedSet(new java.util.HashSet<>());
    static final int HDR_FRAMES = 4;
    static final double HDR_EV = 1.0;
    private boolean precapture;
    private long precaptureStart;
    private int openGen;
    private boolean stdRetry;
    /** HDR+ (MFNR/HDR HAL) diminta pengguna; vendorOff = HAL gagal dengan tag ini (sesi semasa). */
    private boolean hdr = true;
    private boolean vendorOff, sessVendor;
    private static final java.util.Set<String> vendorBad = Collections.synchronizedSet(new java.util.HashSet<>());
    private boolean vendorRetry;
    /** Tangkapan terakhir guna tag vendor (dibaca thread utama untuk tamat masa). */
    volatile boolean lastShotVendor;

    /** Kamera ditanda gagal dengan tag vendor (dari tetapan tersimpan). */
    static void markVendorBad(String id) { vendorBad.add(id); }
    boolean vendorActive() { Info i = info; return hdr && !vendorOff && i != null && i.vendorHdr(); }

    private void vendorFailed(String why) {
        Log.w(TAG, "HDR vendor dimatikan untuk kamera " + info.id + ": " + why);
        vendorOff = true; vendorBad.add(info.id);
        final String id = info.id;
        main.post(() -> l.onVendorBad(id));
    }

    Cam(CameraManager mgr, Handler main, Listener l) {
        this.mgr = mgr; this.main = main; this.l = l;
        thread.start(); imgThread.start();
        h = new Handler(thread.getLooper());
        ih = new Handler(imgThread.getLooper());
    }

    // ------------------------------------------------------------------ imbasan ciri

    static List<Info> scanQuiet(CameraManager m) { return scan(m, false); }

    static List<Info> scan(CameraManager m) { return scan(m, true); }

    private static List<Info> scan(CameraManager m, boolean log) {
        List<Info> out = new ArrayList<>();
        String[] ids;
        try { ids = m.getCameraIdList(); } catch (Exception e) { Log.e(TAG, "senarai kamera", e); return out; }
        if (log) Log.i(TAG, "ID kamera: " + Arrays.toString(ids));
        for (String id : ids) {
            try {
                CameraCharacteristics c = m.getCameraCharacteristics(id);
                Info i = new Info();
                i.id = id;
                Integer f = c.get(CameraCharacteristics.LENS_FACING);
                i.facing = f == null ? -1 : f;
                Integer o = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
                i.orient = o == null ? 90 : o;
                Integer lv = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
                i.level = lv == null ? -1 : lv;
                i.active = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                float[] fl = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                if (fl != null && fl.length > 0) i.focal = fl[0];
                i.phys = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                if (i.phys != null) i.hfov = 2 * Math.atan(i.phys.getWidth() / (2 * i.focal));
                Boolean fa = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                i.flash = fa != null && fa;
                int[] caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
                StreamConfigurationMap map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (caps != null) for (int cap : caps) {
                    if (cap == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO) i.hs = true;
                    if (cap == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) i.manual = true;
                }
                if (map != null) {
                    Size[] s;
                    // Saiz penuh sensor kadang-kadang hanya dalam senarai resolusi tinggi (HAL MediaTek)
                    s = map.getOutputSizes(ImageFormat.JPEG); if (s != null) i.jpegStd = sortDesc(s);
                    s = merge(map.getOutputSizes(ImageFormat.JPEG), map.getHighResolutionOutputSizes(ImageFormat.JPEG));
                    if (s.length > 0) i.jpeg = sortDesc(s);
                    // YUV kekal saiz biasa: burst malam 13MP terlalu berat untuk memori
                    s = map.getOutputSizes(ImageFormat.YUV_420_888); if (s != null) i.yuv = sortDesc(s);
                    Log.i(TAG, "kamera " + id + " jpeg=" + Arrays.toString(map.getOutputSizes(ImageFormat.JPEG))
                            + " jpegHi=" + Arrays.toString(map.getHighResolutionOutputSizes(ImageFormat.JPEG))
                            + " yuv=" + Arrays.toString(i.yuv)
                            + " piksel=" + c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE));
                    s = map.getOutputSizes(SurfaceTexture.class); if (s != null) i.priv = sortDesc(s);
                    if (i.hs) { s = map.getHighSpeedVideoSizes(); if (s != null) i.hsSizes = sortDesc(s); }
                }
                Range<Integer> sr = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
                if (sr != null) i.isoMax = sr.getUpper();
                i.isoRange = sr;
                i.expRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
                i.fps = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
                i.zoomRange = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
                Float md = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
                i.maxDigital = md == null ? 1 : md;
                i.aeRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
                i.aeStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
                try { vendor(c, i); } catch (Exception e) { Log.w(TAG, "vendor " + id, e); }
                int[] fm = c.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES);
                if (fm != null) for (int m2 : fm) i.faceMode = Math.max(i.faceMode, m2);
                out.add(i);
                StringBuilder b = new StringBuilder();
                b.append("kamera ").append(id).append(": arah=").append(i.facing).append(" orient=").append(i.orient)
                        .append(" tahap=").append(i.level).append(" aktif=").append(i.active)
                        .append(" fokal=").append(i.focal).append(" fizikal=").append(i.phys)
                        .append(String.format(" hfov=%.1f", Math.toDegrees(i.hfov)))
                        .append(" kilat=").append(i.flash).append(" manual=").append(i.manual)
                        .append(" muka=").append(i.faceMode).append(" zum=").append(i.zoomRange).append("/").append(i.maxDigital)
                        .append(" ae=").append(i.aeRange).append("x").append(i.aeStep)
                        .append(" fps=").append(Arrays.toString(i.fps))
                        .append(" jpeg=").append(Arrays.toString(i.jpeg))
                        .append(" yuv=").append(Arrays.toString(Arrays.copyOf(i.yuv, Math.min(6, i.yuv.length))))
                        .append(" priv=").append(Arrays.toString(Arrays.copyOf(i.priv, Math.min(10, i.priv.length))))
                        .append(" hs=").append(i.hs);
                if (i.hs && map != null) for (Size hs : i.hsSizes)
                    b.append(" ").append(hs).append("@").append(Arrays.toString(map.getHighSpeedVideoFpsRangesFor(hs)));
                if (log) Log.i(TAG, b.toString());
            } catch (Exception e) {
                Log.w(TAG, "ciri kamera " + id, e);
            }
        }
        return out;
    }

    private static Size[] merge(Size[] a, Size[] b) {
        List<Size> out = new ArrayList<>();
        if (a != null) for (Size x : a) if (!out.contains(x)) out.add(x);
        if (b != null) for (Size x : b) if (!out.contains(x)) out.add(x);
        return out.toArray(new Size[0]);
    }

    private static Size[] sortDesc(Size[] s) {
        Size[] c = s.clone();
        Arrays.sort(c, (a, b) -> Long.compare((long) b.getWidth() * b.getHeight(), (long) a.getWidth() * a.getHeight()));
        return c;
    }

    /** Saiz terbesar dengan nisbah w/h (landskap) tertentu, had luas pilihan (0 = tiada had). */
    static Size pick(Size[] sizes, float aspect, long maxArea, int maxW) {
        for (Size s : sizes) {
            float a = s.getWidth() / (float) s.getHeight();
            if (Math.abs(a - aspect) > 0.02f) continue;
            if (maxArea > 0 && (long) s.getWidth() * s.getHeight() > maxArea) continue;
            if (maxW > 0 && s.getWidth() > maxW) continue;
            return s;
        }
        return sizes.length > 0 ? sizes[sizes.length - 1] : new Size(1280, 720);
    }

    // ------------------------------------------------------------------ buka / sesi

    /** Buka kamera dan sesi. still = saiz JPEG/YUV (S_PHOTO/S_NIGHT), fps untuk video. */
    @SuppressLint("MissingPermission")
    void open(Info inf, SurfaceTexture st, int sessionKind, Size previewSize, Size still, Range<Integer> fpsRange) {
        final int gen = ++openGen;
        h.post(() -> {
            closeNow();
            stdRetry = false; vendorRetry = false; lastShotVendor = false; vendorOff = vendorBad.contains(inf.id);
            info = inf; kind = sessionKind; fps = fpsRange;
            prevAspect = previewSize.getWidth() / (float) previewSize.getHeight();
            st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            preview = new Surface(st);
            if (sessionKind == S_PHOTO) {
                jpegReader = ImageReader.newInstance(still.getWidth(), still.getHeight(), ImageFormat.JPEG, 2);
                jpegReader.setOnImageAvailableListener(this::onJpeg, ih);
            } else if (sessionKind == S_NIGHT) {
                yuvReader = ImageReader.newInstance(still.getWidth(), still.getHeight(), ImageFormat.YUV_420_888, 3);
                yuvReader.setOnImageAvailableListener(this::onYuv, ih);
            }
            try {
                mgr.openCamera(inf.id, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice d) {
                        if (gen != openGen) { d.close(); return; }
                        dev = d;
                        createSession(previewSize);
                    }
                    @Override public void onDisconnected(CameraDevice d) { d.close(); if (dev == d) dev = null; }
                    @Override public void onError(CameraDevice d, int e) {
                        Log.e(TAG, "ralat peranti kamera " + e + " vendor=" + useVendor());
                        if (useVendor()) {
                            // ralat peranti semasa tag HDR vendor aktif: matikan, aktiviti buka semula
                            d.close(); if (dev == d) dev = null;
                            vendorFailed("ralat peranti " + e);
                            return;
                        }
                        d.close(); if (dev == d) dev = null;
                        main.post(() -> l.onError("device " + e));
                    }
                }, h);
            } catch (Exception e) {
                Log.e(TAG, "buka kamera", e);
                main.post(() -> l.onError(String.valueOf(e)));
            }
        });
    }

    private void createSession(Size previewSize) {
        List<OutputConfiguration> outs = new ArrayList<>();
        outs.add(new OutputConfiguration(preview));
        if (jpegReader != null) outs.add(new OutputConfiguration(jpegReader.getSurface()));
        if (yuvReader != null) outs.add(new OutputConfiguration(yuvReader.getSurface()));
        int type = kind == S_SLOMO ? SessionConfiguration.SESSION_HIGH_SPEED : SessionConfiguration.SESSION_REGULAR;
        sessVendor = false;
        SessionConfiguration sc = new SessionConfiguration(type, outs, h::post, new CameraCaptureSession.StateCallback() {
            @Override public void onConfigured(CameraCaptureSession s) {
                session = s;
                if (vendorRetry) { vendorRetry = false; vendorFailed("sesi ditolak dengan parameter HDR"); }
                startRepeating();
                Info i = info;
                main.post(() -> l.onReady(i, previewSize));
            }
            @Override public void onConfigureFailed(CameraCaptureSession s) {
                Log.e(TAG, "sesi gagal: jenis=" + kind + " pratonton=" + previewSize + " vendor=" + sessVendor);
                if (sessVendor) {
                    // parameter sesi HDR MediaTek ditolak: cuba sekali tanpa tag vendor
                    vendorOff = true; vendorRetry = true;
                    Log.w(TAG, "cuba semula tanpa HDR vendor");
                    createSession(previewSize);
                    return;
                }
                vendorRetry = false;   // gagal juga tanpa vendor: bukan salah tag vendor
                // saiz dari senarai resolusi tinggi ditolak HAL: cuba sekali dengan saiz biasa terbesar
                if (kind == S_PHOTO && jpegReader != null && !stdRetry) {
                    Size cur = new Size(jpegReader.getWidth(), jpegReader.getHeight());
                    if (!Arrays.asList(info.jpegStd).contains(cur) && info.jpegStd.length > 0) {
                        stdRetry = true;
                        Size alt = pick(info.jpegStd, cur.getWidth() / (float) cur.getHeight(), 0, 0);
                        Log.w(TAG, "cuba semula dengan saiz biasa " + alt);
                        info.hiBad = true;
                        jpegReader.close();
                        jpegReader = ImageReader.newInstance(alt.getWidth(), alt.getHeight(), ImageFormat.JPEG, 2);
                        jpegReader.setOnImageAvailableListener(Cam.this::onJpeg, ih);
                        createSession(previewSize);
                        return;
                    }
                }
                main.post(() -> l.onError("session"));
            }
        });
        if (useVendor() && info.kHdrSession != null && info.hdrVal >= 0) {
            try {
                CaptureRequest.Builder sb = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                sb.set(info.kHdrSession, new int[]{info.hdrVal});
                sc.setSessionParameters(sb.build());
                sessVendor = true;
            } catch (Exception e) { Log.w(TAG, "parameter sesi HDR", e); }
        }
        try { dev.createCaptureSession(sc); } catch (Exception e) {
            Log.e(TAG, "cipta sesi", e);
            main.post(() -> l.onError(String.valueOf(e)));
        }
    }

    private void startRepeating() {
        if (session == null || dev == null) return;
        try {
            boolean video = kind == S_VIDEO || kind == S_SLOMO;
            rep = dev.createCaptureRequest(video ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW);
            rep.addTarget(preview);
            rep.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
            rep.set(CaptureRequest.CONTROL_AF_MODE, video ? CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                    : CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            if (fps != null) rep.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps);
            if (info.faceMode > 0 && kind != S_SLOMO)
                rep.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE);
            applyControls(rep, false);
            if (session instanceof CameraConstrainedHighSpeedCaptureSession) {
                CameraConstrainedHighSpeedCaptureSession hs = (CameraConstrainedHighSpeedCaptureSession) session;
                hs.setRepeatingBurst(hs.createHighSpeedRequestList(rep.build()), stats, h);
            } else {
                session.setRepeatingRequest(rep.build(), stats, h);
            }
        } catch (Exception e) {
            Log.e(TAG, "permintaan berulang", e);
        }
    }

    private void applyControls(CaptureRequest.Builder b, boolean still) {
        boolean video = kind == S_VIDEO || kind == S_SLOMO;
        b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
        b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
        if (info.flash) {
            if (video || kind == S_PREVIEW) {
                if (torch) b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH);
            } else if (kind == S_PHOTO) {
                if (flash == Prefs.FLASH_AUTO) b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH);
                else if (flash == Prefs.FLASH_ON) b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH);
            }
        }
        b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, aeComp);
        if (useVendor() && !flashFires()) {
            // Mod HDR vendor pada pratonton dan tangkapan (pengesan HDR berjalan pada pratonton);
            // MFNR hanya pada tangkapan. Tiada semasa kilat. Adegan HDR standard hanya jika tiada
            // kunci HDR vendor (adegan boleh mengatasi mod AE/AF).
            try {
                if (info.kHdr != null && info.hdrVal >= 0) {
                    b.set(info.kHdr, new int[]{info.hdrVal});
                    if (info.kHdrSession != null && sessVendor) b.set(info.kHdrSession, new int[]{info.hdrVal});
                } else if (info.sceneHdr && still) {
                    b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_USE_SCENE_MODE);
                    b.set(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_HDR);
                }
                if (still && info.kMfb != null && info.mfbVal >= 0) b.set(info.kMfb, new int[]{info.mfbVal});
            } catch (Exception e) {
                Log.w(TAG, "tag vendor", e);
                vendorOff = true;
            }
        }
        applyZoom(b);
    }

    private void applyZoom(CaptureRequest.Builder b) {
        if (zoomRatioApi()) {
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom);
        } else if (info.active != null) {
            b.set(CaptureRequest.SCALER_CROP_REGION, cropFor(zoom));
        }
    }

    private boolean useVendor() {
        return hdr && !vendorOff && kind == S_PHOTO && info != null && info.vendorHdr();
    }

    private boolean flashFires() {
        return info.flash && kind == S_PHOTO && (flash == Prefs.FLASH_ON || flash == Prefs.FLASH_AUTO && lastIso >= 800);
    }

    void setHdr(boolean on) { h.post(() -> { hdr = on; }); }

    private boolean zoomRatioApi() {
        return info != null && info.zoomRange != null && info.zoomRange.getUpper() > 1.01f;
    }

    float maxZoom() {
        Info i = info;
        if (i == null) return 1;
        float m = i.zoomRange != null && i.zoomRange.getUpper() > 1.01f ? i.zoomRange.getUpper() : i.maxDigital;
        return Math.max(1, Math.min(m, 8));
    }

    private Rect cropFor(float z) {
        Rect a = info.active;
        int w = Math.round(a.width() / z), hh = Math.round(a.height() / z);
        int x = (a.width() - w) / 2, y = (a.height() - hh) / 2;
        return new Rect(x, y, x + w, y + hh);
    }

    /** Ruang koordinat yang diliputi output (untuk memetakan muka ke foto). */
    /** Nisbah aliran pratonton (lebar/tinggi dalam orientasi sensor). */
    private volatile float prevAspect = 4 / 3f;

    /**
     * Muka semasa dalam koordinat kandungan pratonton ternormal {kiri, atas, kanan, bawah} (0..1,
     * tegak potret, ikut cermin kamera depan). Songsangan pemetaan focus(): sensor -> pemidang.
     */
    float[][] previewFaces(boolean mirrored) {
        Info in = info;
        Rect[] fs = faces;
        if (in == null || in.active == null || fs == null || fs.length == 0) return new float[0][];
        Rect cov = coverage();
        // aliran pratonton meliputi kawasan liputan pada nisbahnya sendiri (potong tengah)
        float cl = cov.left, ct = cov.top, cw = cov.width(), ch = cov.height();
        float ca = cw / ch, pa = prevAspect;
        if (pa > ca) { float nh = cw / pa; ct += (ch - nh) / 2; ch = nh; }
        else { float nw = ch * pa; cl += (cw - nw) / 2; cw = nw; }
        List<float[]> out = new ArrayList<>();
        for (Rect r : fs) {
            float[] a = toView((r.left - cl) / cw, (r.top - ct) / ch, in.orient, mirrored);
            float[] b = toView((r.right - cl) / cw, (r.bottom - ct) / ch, in.orient, mirrored);
            float l = Math.min(a[0], b[0]), t = Math.min(a[1], b[1]), rr = Math.max(a[0], b[0]), bb = Math.max(a[1], b[1]);
            if (rr - l > 0.01f && bb - t > 0.01f) out.add(new float[]{l, t, rr, bb});
        }
        return out.toArray(new float[0][]);
    }

    private static float[] toView(float sx, float sy, int orient, boolean mirrored) {
        float x, ny;
        if (orient == 270) { x = sy; ny = 1 - sx; }
        else if (orient == 180) { x = 1 - sx; ny = 1 - sy; }
        else if (orient == 0) { x = sx; ny = sy; }
        else { ny = sx; x = 1 - sy; }
        return new float[]{mirrored ? 1 - x : x, ny};
    }

    private Rect coverage() {
        Rect a = info.active;
        if (zoomRatioApi() || zoom <= 1.001f) return new Rect(0, 0, a.width(), a.height());
        return cropFor(zoom);
    }

    private final CameraCaptureSession.CaptureCallback stats = new CameraCaptureSession.CaptureCallback() {
        int n;
        @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult res) {
            Integer iso = res.get(CaptureResult.SENSOR_SENSITIVITY);
            Long exp = res.get(CaptureResult.SENSOR_EXPOSURE_TIME);
            if (iso != null) lastIso = iso;
            if (exp != null) lastExp = exp;
            Face[] fs = res.get(CaptureResult.STATISTICS_FACES);
            if (fs != null) {
                Rect[] rs = new Rect[fs.length];
                for (int i = 0; i < fs.length; i++) rs[i] = fs[i].getBounds();
                faces = rs;
            }
            if (precapture) {
                Integer ae = res.get(CaptureResult.CONTROL_AE_STATE);
                boolean done = ae == null || ae != CameraMetadata.CONTROL_AE_STATE_PRECAPTURE;
                if ((done && System.currentTimeMillis() - precaptureStart > 150)
                        || System.currentTimeMillis() - precaptureStart > 1200) {
                    precapture = false;
                    stillNow();
                }
            }
            if (++n % 10 == 0) {
                int i2 = lastIso; long e2 = lastExp;
                main.post(() -> l.onStats(i2, e2));
            }
        }
    };

    // ------------------------------------------------------------------ kawalan

    void setFlash(int f) { h.post(() -> { flash = f; startRepeating(); }); }
    void setTorch(boolean on) { h.post(() -> { torch = on; startRepeating(); }); }
    void setExposure(int steps) { h.post(() -> { aeComp = steps; startRepeating(); }); }
    void setZoom(float z) { h.post(() -> { zoom = z; startRepeating(); }); }

    /** Ketik untuk fokus: nx, ny = titik ternormal dalam pemidang potret. */
    void focus(float nx, float ny, boolean mirrored) {
        h.post(() -> {
            if (session == null || dev == null || rep == null || info.active == null || kind == S_SLOMO) return;
            float x = mirrored ? 1 - nx : nx;
            float sx, sy;
            if (info.orient == 270) { sx = 1 - ny; sy = x; } else if (info.orient == 180) { sx = 1 - x; sy = 1 - ny; }
            else if (info.orient == 0) { sx = x; sy = ny; } else { sx = ny; sy = 1 - x; }
            Rect base = zoomRatioApi() ? new Rect(0, 0, info.active.width(), info.active.height()) : cropFor(zoom);
            int cx = base.left + Math.round(sx * base.width()), cy = base.top + Math.round(sy * base.height());
            int half = Math.max(base.width(), base.height()) / 16;
            Rect r = new Rect(Math.max(0, cx - half), Math.max(0, cy - half),
                    Math.min(info.active.width() - 1, cx + half), Math.min(info.active.height() - 1, cy + half));
            MeteringRectangle[] m = {new MeteringRectangle(r, MeteringRectangle.METERING_WEIGHT_MAX - 1)};
            try {
                rep.set(CaptureRequest.CONTROL_AF_REGIONS, m);
                rep.set(CaptureRequest.CONTROL_AE_REGIONS, m);
                rep.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO);
                session.setRepeatingRequest(rep.build(), stats, h);
                rep.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START);
                session.capture(rep.build(), stats, h);
                rep.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
            } catch (Exception e) { Log.w(TAG, "fokus", e); }
            h.removeCallbacks(resumeAf);
            h.postDelayed(resumeAf, 4000);
        });
    }

    private final Runnable resumeAf = () -> {
        if (rep == null) return;
        rep.set(CaptureRequest.CONTROL_AF_REGIONS, null);
        rep.set(CaptureRequest.CONTROL_AE_REGIONS, null);
        startRepeating();
    };

    int iso() { return lastIso; }

    /** Jalankan pada thread imej (siri dengan bingkai malam). */
    void post(Runnable r) { ih.post(r); }
    long exposure() { return lastExp; }

    // ------------------------------------------------------------------ tangkap

    void takePhoto(Shot shot) {
        h.post(() -> {
            if (session == null || dev == null) return;
            shot.sensorOrient = info.orient;
            shot.front = !info.back();
            shot.faceSpace = coverage();
            shot.faces = faces;
            pending = shot;
            boolean needPre = kind == S_PHOTO && info.flash && flash != Prefs.FLASH_OFF;
            if (needPre) {
                try {
                    rep.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START);
                    session.capture(rep.build(), stats, h);
                    rep.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);
                    precaptureStart = System.currentTimeMillis();
                    precapture = true;
                    return;
                } catch (Exception e) { Log.w(TAG, "precapture", e); }
            }
            stillNow();
        });
    }

    void setHdrScene(boolean on) { hdrScene = on; }

    /** Burst HDR+ ditamatkan oleh aktiviti (tamat masa): JPEG seterusnya ialah foto biasa. */
    void hdrReset() { hdrLeft.set(0); }

    /** Tiada bingkai HDR+ diterima: ambil foto biasa untuk tangkapan yang sama. */
    void retakeNormal() {
        h.post(() -> {
            hdrLeft.set(0);
            if (info != null) hdrBad.add(info.id);
            if (session == null || dev == null || pending == null) { main.post(() -> l.onError("capture")); return; }
            stillNow();
        });
    }

    /** HDR+ perisian boleh digunakan pada kamera semasa (kawalan sensor manual). */
    boolean hdrPlusPossible() { Info i = info; return i != null && i.manual && !hdrBad.contains(i.id); }

    private boolean hdrPlusNow() {
        return hdr && hdrScene && kind == S_PHOTO && hdrPlusPossible() && !flashFires()
                && lastExp > 0 && lastIso > 0 && jpegReader != null;
    }

    /**
     * Burst HDR+: dedahan manual 1 stop lebih gelap dari AE pratonton (langit/lampu tidak terbakar),
     * ISO sama; tiada tag HDR/MFNR vendor. Permintaan berulang pratonton tidak diubah, jadi tiada
     * apa yang perlu dipulihkan selepas burst (berjaya atau gagal).
     */
    private void hdrBurst() throws CameraAccessException {
        long exp = (long) (lastExp / Math.pow(2, HDR_EV));
        int iso = lastIso;
        if (info.expRange != null) exp = Math.max(info.expRange.getLower(), Math.min(info.expRange.getUpper(), exp));
        if (info.isoRange != null) iso = Math.max(info.isoRange.getLower(), Math.min(info.isoRange.getUpper(), iso));
        shotNow = pending;
        hdrCount = HDR_FRAMES; hdrGot.set(0); hdrLeft.set(HDR_FRAMES);
        lastShotVendor = false;
        List<CaptureRequest> list = new ArrayList<>();
        for (int i = 0; i < HDR_FRAMES; i++) {
            CaptureRequest.Builder b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(jpegReader.getSurface());
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp);
            b.set(CaptureRequest.SENSOR_SENSITIVITY, iso);
            b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
            applyZoom(b);
            b.set(CaptureRequest.JPEG_QUALITY, (byte) 95);
            b.set(CaptureRequest.JPEG_ORIENTATION, 0);
            b.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY);
            b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY);
            list.add(b.build());
        }
        final String id = info.id;
        Log.i(TAG, "HDR+: " + HDR_FRAMES + " bingkai, exp=" + exp / 1000 + "us (pratonton " + lastExp / 1000 + "us) iso=" + iso);
        session.captureBurst(list, new CameraCaptureSession.CaptureCallback() {
            boolean first = true;
            @Override public void onCaptureStarted(CameraCaptureSession s, CaptureRequest r, long ts, long fn) {
                if (first) { first = false; main.post(l::onShutter); }
            }
            @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult res) {
                Shot p = shotNow; if (p != null) p.fill(res);
            }
            @Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r, android.hardware.camera2.CaptureFailure f) {
                Log.e(TAG, "HDR+: bingkai gagal sebab=" + f.getReason() + " -> HDR+ dimatikan untuk kamera " + id);
                lost();
            }
            @Override public void onCaptureBufferLost(CameraCaptureSession s, CaptureRequest r, Surface t, long fn) {
                Log.e(TAG, "HDR+: penimbal hilang -> HDR+ dimatikan untuk kamera " + id);
                lost();
            }
            private void lost() {
                hdrBad.add(id);
                // aktiviti siapkan dengan bingkai yang ada, atau ambil foto biasa jika tiada
                if (hdrLeft.getAndUpdate(v -> v > 0 ? v - 1 : 0) > 0) l.onHdrLost(shotNow, hdrCount);
            }
        }, h);
    }

    private void stillNow() {
        try {
            if (kind == S_NIGHT) { nightBurst(); return; }
            if (hdrPlusNow()) {
                try { hdrBurst(); return; }
                catch (Exception e) { Log.w(TAG, "HDR+ burst", e); hdrBad.add(info.id); hdrLeft.set(0); }
            }
            shotNow = pending;
            CaptureRequest.Builder b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(jpegReader.getSurface());
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            applyControls(b, true);
            b.set(CaptureRequest.JPEG_QUALITY, (byte) 97);
            b.set(CaptureRequest.JPEG_ORIENTATION, 0);
            b.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY);
            b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY);
            final boolean vend = useVendor() && !flashFires();
            lastShotVendor = vend;
            if (vend) Log.i(TAG, "tangkap HDR+: mfb=" + info.mfbVal + " hdr=" + info.hdrVal + " adegan=" + info.sceneHdr);
            session.capture(b.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r, android.hardware.camera2.CaptureFailure f) {
                    Log.e(TAG, "tangkapan gagal sebab=" + f.getReason() + " vendor=" + vend);
                    if (vend && !vendorOff) {
                        // HAL tidak terima tag MFNR/HDR: matikan untuk kamera ini dan ambil semula biasa
                        vendorFailed("tangkapan gagal");
                        startRepeating();
                        stillNow();
                    } else main.post(() -> l.onError("capture"));
                }
                @Override public void onCaptureStarted(CameraCaptureSession s, CaptureRequest r, long ts, long fn) {
                    main.post(l::onShutter);
                }
                @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult res) {
                    Shot p = shotNow; if (p != null) p.fill(res);
                }
            }, h);
        } catch (Exception e) {
            Log.e(TAG, "tangkap", e);
            main.post(() -> l.onError("capture"));
        }
    }

    /** Burst malam: bilangan bingkai ikut ISO pratonton. */
    private void nightBurst() throws CameraAccessException {
        int iso = lastIso;
        int n = iso >= 1600 ? 8 : iso >= 600 ? 6 : 4;
        nightCount = n; nightLeft = n;
        shotNow = pending;
        List<CaptureRequest> list = new ArrayList<>();
        int comp = aeComp;
        if (info.aeStep != null && info.aeRange != null && iso >= 600) {
            // +2/3 EV: purata bingkai mengurangkan hingar, jadi boleh terima dedahan lebih cerah
            int steps = Math.round(0.67f / info.aeStep.floatValue());
            comp = Math.min(info.aeRange.getUpper(), aeComp + steps);
        }
        for (int i = 0; i < n; i++) {
            CaptureRequest.Builder b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(yuvReader.getSurface());
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            applyControls(b, true);
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, comp);
            b.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY);
            b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY);
            list.add(b.build());
        }
        Log.i(TAG, "malam: " + n + " bingkai, iso=" + iso + " exp=" + lastExp / 1000 + "us comp=" + comp);
        session.captureBurst(list, new CameraCaptureSession.CaptureCallback() {
            boolean first = true;
            @Override public void onCaptureStarted(CameraCaptureSession s, CaptureRequest r, long ts, long fn) {
                if (first) { first = false; main.post(l::onShutter); }
            }
            @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult res) {
                Shot p = shotNow; if (p != null) p.fill(res);
            }
        }, h);
    }

    private void onJpeg(ImageReader r) {
        Image img = r.acquireNextImage();
        if (img == null) return;
        byte[] out;
        try {
            ByteBuffer b = img.getPlanes()[0].getBuffer();
            out = new byte[b.remaining()];
            b.get(out);
        } finally { img.close(); }   // ditutup dahulu: burst HDR+ hanya ada 2 penimbal pembaca
        Shot s = pending;
        if (hdrLeft.getAndUpdate(v -> v > 0 ? v - 1 : 0) > 0) l.onHdrFrame(out, hdrGot.getAndIncrement(), hdrCount, s);
        else l.onJpeg(out, s);
    }

    private void onYuv(ImageReader r) {
        Image img = r.acquireNextImage();
        if (img == null) return;
        int idx = nightCount - nightLeft;
        nightLeft--;
        try { l.onNightFrame(img, idx, nightCount, pending); } finally { img.close(); }
    }

    // ------------------------------------------------------------------ tutup

    void close() { openGen++; h.post(this::closeNow); }

    private void closeNow() {
        precapture = false;
        hdrLeft.set(0);
        if (session != null) { try { session.close(); } catch (Exception ignored) { } session = null; }
        if (dev != null) { dev.close(); dev = null; }
        if (jpegReader != null) { jpegReader.close(); jpegReader = null; }
        if (yuvReader != null) { yuvReader.close(); yuvReader = null; }
        if (preview != null) { preview.release(); preview = null; }
        rep = null;
    }

    void quit() { close(); thread.quitSafely(); imgThread.quitSafely(); }

    static List<Integer> list(int... v) { List<Integer> o = new ArrayList<>(); for (int i : v) o.add(i); return o; }
    static <T> List<T> none() { return Collections.emptyList(); }
}
