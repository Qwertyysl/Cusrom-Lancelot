package my.cusrom.assistant.lock;

import android.content.Context;
import android.content.Intent;
import java.util.HashSet;
import java.util.Set;
import my.cusrom.assistant.helper.Features;

/**
 * Kunci app: bila app terkunci dibuka (ikon, notifikasi, Recents), skrin pengesahan
 * (BiometricPrompt sistem: cap jari / PIN) dipaparkan di atasnya. Sekali dibuka, app
 * kekal terbuka sehingga skrin dimatikan.
 */
public final class AppLock {
    private static final Set<String> sUnlocked = new HashSet<>();
    private final Context ctx;

    public AppLock(Context c) { ctx = c; }

    public static void markUnlocked(String pkg) { synchronized (sUnlocked) { sUnlocked.add(pkg); } }

    public void onScreenOff() { synchronized (sUnlocked) { sUnlocked.clear(); } }

    public void onForeground(String pkg) {
        if (!Features.set(ctx, "locked").contains(pkg)) return;
        synchronized (sUnlocked) { if (sUnlocked.contains(pkg)) return; }
        Intent i = new Intent(ctx, LockActivity.class)
                .putExtra("pkg", pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION
                        | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        ctx.startActivity(i);
    }
}
