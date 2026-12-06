package my.cusrom.assistant.face;

import android.content.Intent;
import android.service.trust.TrustAgentService;
import android.util.Log;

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

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        setManagingTrust(true);
        Log.i(TAG, "agent aktif, muka berdaftar=" + FaceStore.enrolled(this));
    }

    @Override
    public void onDestroy() {
        if (sInstance == this) sInstance = null;
        super.onDestroy();
    }

    private boolean ready() { return FaceStore.enabled(this) && FaceStore.enrolled(this); }

    /** Pengguna berjaya buka dengan PIN/corak/kata laluan. */
    @Override
    public void onUnlockAttempt(boolean successful) {
        if (successful) armRenewableTrust();
    }

    @Override
    public void onDeviceUnlocked() {
        locked = false;
        FaceScanService.sFails = 0;
        FaceScanService.stop(this);
        armRenewableTrust();
    }

    @Override
    public void onDeviceLocked() {
        locked = true;
        FaceScanService.sFails = 0;   // skrin dimatikan -> beri peluang semula
    }

    /** Skrin kunci dipaparkan & pengguna mungkin mahu buka (skrin hidup). */
    @Override
    public void onUserMayRequestUnlock() { startScan("may"); }

    /** Pengguna leret/ketik untuk buka. */
    @Override
    public void onUserRequestedUnlock(boolean dismissKeyguard) { startScan("requested"); }

    @Override
    public void onTrustTimeout() { Log.i(TAG, "trust tamat masa — PIN diperlukan"); }

    private void armRenewableTrust() {
        if (!ready()) { revokeTrust(); return; }
        try {
            grantTrust("Face unlock sedia", 0, FLAG_GRANT_TRUST_TEMPORARY_AND_RENEWABLE);
        } catch (Exception e) { Log.w(TAG, "arm", e); }
    }

    private void startScan(String why) {
        if (!ready() || FaceScanService.sFails >= FaceScanService.MAX_FAILS) return;
        Log.i(TAG, "mula imbas (" + why + ")");
        try {
            startForegroundService(new Intent(this, FaceScanService.class));
        } catch (Exception e) { Log.w(TAG, "tak dapat mula imbasan", e); }
    }

    /** Dipanggil FaceScanService bila muka padan. */
    static void onFaceMatched() {
        FaceTrustAgent a = sInstance;
        if (a == null) return;
        try {
            a.grantTrust("Wajah dikenali", 0,
                    FLAG_GRANT_TRUST_TEMPORARY_AND_RENEWABLE | FLAG_GRANT_TRUST_DISMISS_KEYGUARD);
            Log.i(TAG, "muka padan -> buka kunci");
        } catch (Exception e) { Log.w(TAG, "grant", e); }
    }

    static boolean isLocked() { FaceTrustAgent a = sInstance; return a == null || a.locked; }
}
