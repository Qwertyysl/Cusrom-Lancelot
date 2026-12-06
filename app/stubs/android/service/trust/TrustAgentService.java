package android.service.trust;

/**
 * STUB untuk compile SAHAJA (@SystemApi, tiada dalam android.jar awam).
 * Tidak dimasukkan ke dalam APK — kelas sebenar datang dari framework Android.
 * Tandatangan disalin dari frameworks/base (lineage-24.0) core/java/android/service/trust/TrustAgentService.java
 */
public class TrustAgentService extends android.app.Service {
    public static final int FLAG_GRANT_TRUST_INITIATED_BY_USER = 1 << 0;
    public static final int FLAG_GRANT_TRUST_DISMISS_KEYGUARD = 1 << 1;
    public static final int FLAG_GRANT_TRUST_TEMPORARY_AND_RENEWABLE = 1 << 2;
    public static final int FLAG_GRANT_TRUST_DISPLAY_MESSAGE = 1 << 3;
    public void onUnlockAttempt(boolean successful) { }
    public void onUserMayRequestUnlock() { }
    public void onUserRequestedUnlock(boolean dismissKeyguard) { }
    public void onTrustTimeout() { }
    public void onDeviceLocked() { }
    public void onDeviceUnlocked() { }
    public final void grantTrust(CharSequence message, long durationMs, int flags) { }
    public final void revokeTrust() { }
    public final void setManagingTrust(boolean managingTrust) { }
    public final void lockUser() { }
    @Override public final android.os.IBinder onBind(android.content.Intent intent) { return null; }
}
