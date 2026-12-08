package my.cusrom.assistant.face;

import android.content.Intent;
import android.service.trust.TrustAgentService;
import android.util.Log;
import my.cusrom.assistant.R;

/**
 * Face unlock melalui "Active Unlock" (mekanisme rasmi Android, sama seperti buka-dengan-jam Google):
 *   1. Selepas unlock dengan PIN/cap jari -> beri trust BOLEH-DIPERBAHARUI.
 *   2. Skrin tutup -> sistem turunkan ke TRUSTABLE (skrin kunci tetap perlukan pengesahan).
 *   3. Skrin hidup & pengguna mungkin mahu buka -> imbas muka; jika padan -> perbaharui trust
 *      dengan DISMISS_KEYGUARD -> terus ke skrin utama.
 * Peraturan keselamatan Android kekal: PIN wajib selepas restart, selepas ~4 jam tanpa PIN,
 * dan selepas mod Lockdown.
 */
public class FaceTrustAgent extends TrustAgentService {
    static final String TAG = "CusRomFace";
    private static volatile FaceTrustAgent sInstance;
    private volatile boolean locked;
    /**
     * Trust boleh-diperbaharui sudah diberi dalam sambungan agent ini (selepas PIN/cap jari).
     * Tanpanya Android tidak akan menerima face (selepas reboot, trust tamat, atau proses agent
     * dimulakan semula) -> jangan hidupkan kamera sia-sia.
     */
    private volatile boolean armed;
    /** Pad PIN sudah ditunjukkan dalam kitaran kunci ini. */
    private volatile boolean bouncerShown;
    /** Pengguna sudah leret ke pad PIN sendiri dalam kitaran ini: jangan buka PIN di atasnya. */
    private volatile boolean userSwiped;
    /** Masa trust boleh-baharu terakhir dipasang/diperbaharui (elapsedRealtime). */
    private volatile long armedAt;
    /**
     * TrustManagerService: trust boleh-baharu tamat selepas 8 jam tanpa diperbaharui (atau 24 jam
     * tanpa PIN) dengan setUntrustable() — agent TIDAK diberitahu. Selepas itu grant di skrin kunci
     * diabaikan senyap. Jadi berhenti imbas sendiri selepas 8 jam; PIN seterusnya pasang semula.
     */
    private static final long RENEW_IDLE_MS = 8L * 60 * 60 * 1000;

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        // Agent boleh dicipta semula semasa phone terkunci (reboot / proses dimulakan semula)
        locked = deviceLocked();
        armed = false;
        updateManaging();
        // Agent dicipta semula semasa phone TIDAK terkunci (contoh proses dibunuh): pengguna
        // sudah sahkan PIN sejak boot, jadi pasang semula trust boleh-baharu supaya kunci
        // seterusnya masih boleh dibuka dengan muka. TrustAgentService menangguhkan grant
        // sehingga sambungan siap.
        if (!locked) armRenewableTrust();
        Log.i(TAG, "agent aktif, muka berdaftar=" + FaceStore.enrolled(this) + " armed=" + armed);
    }

    @Override
    public void onDestroy() {
        if (sInstance == this) sInstance = null;
        super.onDestroy();
    }

    private boolean ready() { return FaceStore.enabled(this) && FaceStore.enrolled(this); }

    private boolean deviceLocked() {
        try {
            android.app.KeyguardManager km = getSystemService(android.app.KeyguardManager.class);
            return km != null && km.isDeviceLocked();
        } catch (Exception e) { return true; }
    }

    /** Urus trust hanya bila face unlock diaktifkan & muka berdaftar. */
    private void updateManaging() {
        boolean r = ready();
        try {
            if (!r) { revokeTrust(); armed = false; }
            setManagingTrust(r);
        } catch (Exception e) { Log.w(TAG, "managing", e); }
    }

    /**
     * Dipanggil FaceActivity selepas daftar/padam/aktif/nyahaktif (proses yang sama). Pengguna baru
     * sahaja sahkan PIN untuk mendaftar & phone tidak terkunci -> terus sedia (tanpa reboot / tanpa
     * perlu buka dengan PIN sekali lagi).
     */
    static void settingsChanged() {
        FaceTrustAgent a = sInstance;
        if (a == null) return;
        a.updateManaging();
        try {
            android.app.KeyguardManager km = a.getSystemService(android.app.KeyguardManager.class);
            if (a.ready() && km != null && !km.isDeviceLocked()) {
                a.locked = false;
                a.armRenewableTrust();
            }
        } catch (Exception e) { Log.w(TAG, "arm selepas tetapan", e); }
    }

    /** Pengguna berjaya buka dengan PIN/corak/kata laluan. */
    @Override
    public void onUnlockAttempt(boolean successful) {
        if (successful) armRenewableTrust();
    }

    @Override
    public void onDeviceUnlocked() {
        locked = false;
        FaceScanService.sFails = 0;
        FaceScanService.sNoFace = 0;
        FaceScanService.stop(this);
        updateManaging();
        armRenewableTrust();
    }

    @Override
    public void onDeviceLocked() {
        locked = true;
        bouncerShown = false;
        FaceLockUi.reset();
        userSwiped = false;
        FaceScanService.sNoFace = 0;
        FaceScanService.sFails = 0;   // skrin dimatikan -> beri peluang semula
        updateManaging();
    }

    /** Skrin kunci dipaparkan & pengguna mungkin mahu buka (skrin hidup). */
    @Override
    public void onUserMayRequestUnlock() { startScan("may"); }

    /** Pengguna leret/ketik untuk buka. */
    @Override
    public void onUserRequestedUnlock(boolean dismissKeyguard) {
        userSwiped = true;
        FaceLockUi.suppress();   // pad PIN di depan: ikon tidak bertindih teks PIN
        startScan("requested");
    }

    @Override
    public void onTrustTimeout() {
        armed = false;
        Log.i(TAG, "trust tamat masa — PIN diperlukan");
    }

    private void armRenewableTrust() {
        if (!ready()) { revokeTrust(); armed = false; return; }
        try {
            grantTrust(getString(R.string.face_trust_ready), 0, FLAG_GRANT_TRUST_TEMPORARY_AND_RENEWABLE);
            armed = true;
            armedAt = android.os.SystemClock.elapsedRealtime();
        } catch (Exception e) { Log.w(TAG, "arm", e); }
    }

    private void startScan(String why) {
        if (!ready() || FaceScanService.sFails >= FaceScanService.MAX_FAILS) return;
        if (FaceScanService.sNoFace >= FaceScanService.MAX_NO_FACE) {
            Log.i(TAG, "tiada muka " + FaceScanService.sNoFace + " kali — kamera tidak dihidupkan lagi kitaran ini");
            return;
        }
        if (armed && android.os.SystemClock.elapsedRealtime() - armedAt > RENEW_IDLE_MS) {
            armed = false;
            Log.i(TAG, "trust boleh-baharu tamat (8 jam) — PIN diperlukan");
        }
        if (!armed) { Log.i(TAG, "PIN diperlukan dahulu (selepas restart / trust tamat) — tidak imbas"); return; }
        Log.i(TAG, "mula imbas (" + why + ")");
        FaceScanService.sTrigger = android.os.SystemClock.elapsedRealtime();
        try {
            startForegroundService(new Intent(this, FaceScanService.class));
        } catch (Exception e) { Log.w(TAG, "tak dapat mula imbasan", e); }
    }

    /**
     * Imbasan gagal (muka dikesan, tak padan). Cuba semula automatik dalam celik skrin yang sama;
     * pada kali ke-3, tarik trust & buka pad PIN — sekali sahaja setiap kitaran kunci.
     */
    static void onScanFailed(int fails) {
        FaceTrustAgent a = sInstance;
        if (a == null || !a.deviceLocked()) return;
        if (fails < FaceScanService.MAX_FAILS) {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                android.os.PowerManager pm = a.getSystemService(android.os.PowerManager.class);
                if (a.deviceLocked() && pm != null && pm.isInteractive()) a.startScan("ulang " + (fails + 1));
            }, 400);
            return;
        }
        if (a.bouncerShown || a.userSwiped || !a.getSharedPreferences("face", MODE_PRIVATE).getBoolean("pin_after_fails", true)) return;
        a.bouncerShown = true;
        Log.i(TAG, fails + " kali gagal — tunjuk PIN");
        try { a.revokeTrust(); } catch (Exception e) { Log.w(TAG, "revoke", e); }
        a.armed = false;   // dipulihkan oleh onUnlockAttempt(true)/onDeviceUnlocked selepas PIN
        try {
            a.startActivity(new Intent(a, BouncerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (Exception e) { Log.w(TAG, "tak dapat buka PIN", e); }
    }

    /** Dipanggil FaceScanService bila muka padan. */
    static void onFaceMatched() {
        FaceTrustAgent a = sInstance;
        if (a == null) return;
        try {
            // Mod "leret" (seperti iPhone): mangga di skrin kunci bertukar terbuka, pengguna leret untuk masuk
            boolean swipe = a.getSharedPreferences("face", MODE_PRIVATE).getBoolean("swipe", false);
            a.grantTrust(a.getString(R.string.face_trust_recognized), 0,
                    FLAG_GRANT_TRUST_TEMPORARY_AND_RENEWABLE | (swipe ? 0 : FLAG_GRANT_TRUST_DISMISS_KEYGUARD));
            Log.i(TAG, "muka padan -> buka kunci");
            // Grant diabaikan senyap bila sistem sudah tarik trust (tamat 24 jam / dasar).
            // Kalau masih terkunci selepas 2 s DAN tiada onDeviceUnlocked sejak grant (yang
            // memperbaharui armedAt), berhenti imbas sehingga PIN dimasukkan. Semakan armedAt
            // elak salah-kesan bila pengguna kunci semula dalam 2 s selepas buka kunci berjaya.
            final long grantAt = android.os.SystemClock.elapsedRealtime();
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (a.armedAt >= grantAt) return;
                if (a.deviceLocked()) {
                    a.armed = false;
                    FaceLockUi.hide();   // jangan biar mangga terbuka bila masih terkunci
                    Log.i(TAG, "grant diabaikan sistem — PIN diperlukan, imbasan dihentikan");
                } else {
                    a.armedAt = android.os.SystemClock.elapsedRealtime();
                }
            }, 2000);
        } catch (Exception e) { Log.w(TAG, "grant", e); }
    }

    static boolean isLocked() {
        FaceTrustAgent a = sInstance;
        return a == null || a.locked || a.deviceLocked();
    }
}
