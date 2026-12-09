package my.cusrom.assistant.helper;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.view.accessibility.AccessibilityEvent;
import my.cusrom.assistant.game.GameSpace;
import my.cusrom.assistant.lock.AppLock;
import my.cusrom.assistant.pocket.Pocket;

/**
 * Pembantu sistem CusRom (servis kebolehcapaian, hanya membaca nama pakej tetingkap depan).
 * Tidak membaca kandungan skrin (canRetrieveWindowContent=false).
 *  - Game Space : kesan game di depan -> panel, mod prestasi, DND, FPS
 *  - Kunci app  : app terkunci di depan -> skrin pengesahan
 *  - Mod poket  : lapisan penghalang sentuhan bila sensor jarak tertutup selepas skrin hidup
 */
public class SystemHelperService extends AccessibilityService {
    private static SystemHelperService sInstance;
    private GameSpace game;
    private AppLock lock;
    private Pocket pocket;
    private String fg = "", fgClass = "";
    /**
     * Kunci app perlu disemak semula untuk app di depan walaupun nama pakejnya sama dengan 'fg'
     * (selepas skrin mati/hidup, atau skrin kunci app ditutup tanpa pengesahan). 'fg' sendiri
     * tidak dikosongkan kerana ia juga mengawal Game Space (elak mula semula sesi game).
     */
    private boolean recheckLock;
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) {
                recheckLock = true;
                fgClass = "";   // skrin panggilan yang dijawab di skrin kunci tidak dianggap masih di depan
                my.cusrom.assistant.face.FaceLockUi.reset();
                lock.onScreenOff();
                pocket.onScreenOff();
                my.cusrom.assistant.notif.Pill.dropAll();   // tiada pil/kad di atas skrin kunci
                try { my.cusrom.assistant.lockscreen.Ls.screen(false); } catch (Throwable t) { android.util.Log.w("CusRomLs", "skrin mati", t); }
                try { my.cusrom.assistant.cc.Cc.screen(false); }   // Pusat Kawalan tidak kekal di atas skrin kunci
                catch (Throwable t) { android.util.Log.w("CusRomCC", "skrin mati", t); }
                my.cusrom.assistant.notif.CallUi.refresh();
            } else if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) {
                try { my.cusrom.assistant.lockscreen.Ls.screen(true); } catch (Throwable t) { android.util.Log.w("CusRomLs", "skrin hidup", t); }
                try { my.cusrom.assistant.cc.Cc.screen(true); } catch (Throwable t) { android.util.Log.w("CusRomCC", "skrin hidup", t); }
                pocket.onScreenOn();
                my.cusrom.assistant.notif.CallUi.refresh();
            } else if (Intent.ACTION_USER_PRESENT.equals(i.getAction())) {
                my.cusrom.assistant.face.FaceLockUi.hide();
                try { my.cusrom.assistant.lockscreen.Ls.userPresent(); } catch (Throwable t) { android.util.Log.w("CusRomLs", "buka", t); }
                try { my.cusrom.assistant.cc.Cc.unlocked(); } catch (Throwable t) { android.util.Log.w("CusRomCC", "buka kunci", t); }
                my.cusrom.assistant.notif.CallUi.refresh();   // panggilan berjalan: pil kembali
                // skrin kunci dibuka: app terakhir di depan muncul semula (mungkin tanpa peristiwa baharu)
                if (recheckLock && !fg.isEmpty()) {
                    recheckLock = false;
                    lock.onForeground(fg);
                }
            }
        }
    };

    public static SystemHelperService get() { return sInstance; }

    @Override
    protected void onServiceConnected() {
        sInstance = this;
        game = new GameSpace(this);
        lock = new AppLock(this);
        pocket = new Pocket(this);
        // bar tugas CusRom (lama) telah dibuang: kosongkan pilihannya
        Features.prefs(this).edit().remove("pc_shell").remove("pc_shell_left").apply();
        my.cusrom.assistant.notif.Pill.attach(this);
        my.cusrom.assistant.notif.CallUi.attach(this);
        try { my.cusrom.assistant.update.OtaProgressService.resumeIfActive(this); } catch (Throwable t) { android.util.Log.w("CusRomOta", "sambung", t); }
        try { my.cusrom.assistant.cc.Cc.attach(this); } catch (Throwable t) { android.util.Log.w("CusRomCC", "attach", t); }
        my.cusrom.assistant.torch.Torch.ensureQsTile(this);
        my.cusrom.assistant.dns.DnsWidget.attach(this);
        try { my.cusrom.assistant.lockscreen.Ls.attach(this); } catch (Throwable t) { android.util.Log.w("CusRomLs", "attach", t); }
        if (my.cusrom.assistant.notif.HeadsUpGate.pillStyle(this)) my.cusrom.assistant.pc.shell.NotifListener.ensureAccess(this);
        my.cusrom.assistant.notif.HeadsUpGate.sync(this);
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screen, f);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.getPackageName() == null) return;
        String pkg = e.getPackageName().toString();
        try { my.cusrom.assistant.lockscreen.Ls.window(pkg, e.getClassName() == null ? null : e.getClassName().toString()); }
        catch (Throwable t) { android.util.Log.w("CusRomLs", "tetingkap", t); }
        // abaikan tetingkap sistem sementara (panel QS, papan kekunci, pembantu kita sendiri)
        if (pkg.equals("com.android.systemui") || pkg.equals(getPackageName())
                || (e.getClassName() != null && e.getClassName().toString().contains("InputMethod"))) return;
        String cls = e.getClassName() == null ? "" : e.getClassName().toString();
        if (!cls.equals(fgClass) || !pkg.equals(fg)) {
            fgClass = cls;
            my.cusrom.assistant.notif.CallUi.refresh();   // skrin panggilan pendail dibuka/ditutup
        }
        if (pkg.equals(fg)) {
            // app yang sama kembali ke depan: hanya kunci app disemak semula (Game Space tidak diulang)
            if (recheckLock) {
                recheckLock = false;
                lock.onForeground(pkg);
            }
            return;
        }
        fg = pkg;
        recheckLock = false;
        lock.onForeground(pkg);
        game.onForeground(pkg);
    }

    public String foreground() { return fg; }

    /** Kelas tetingkap terakhir di depan (cth. InCallActivity pendail). */
    public String foregroundClass() { return fgClass; }

    /** Skrin kunci app ditutup tanpa pengesahan: semak semula bila app itu muncul lagi. */
    public void requestRecheck() { recheckLock = true; }

    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        try { unregisterReceiver(screen); } catch (Exception ignored) { }
        if (game != null) game.stop();
        if (pocket != null) pocket.onScreenOff();
        my.cusrom.assistant.face.FaceLockUi.hide();
        sInstance = null;
        my.cusrom.assistant.notif.Pill.detach();
        try { my.cusrom.assistant.cc.Cc.detach(); } catch (Throwable t) { android.util.Log.w("CusRomCC", "detach", t); }
        my.cusrom.assistant.notif.CallUi.detach();
        my.cusrom.assistant.dns.DnsWidget.detach(this);
        try { my.cusrom.assistant.lockscreen.Ls.detach(); } catch (Throwable ignored) { }
        my.cusrom.assistant.notif.HeadsUpGate.sync(this);   // tiada tetingkap pil: heads-up sistem kembali
        super.onDestroy();
    }
}
