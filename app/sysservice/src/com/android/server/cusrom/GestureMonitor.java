package com.android.server.cusrom;

import android.content.Context;
import android.os.HandlerThread;
import android.util.Slog;
import android.view.InputEvent;
import android.view.InputEventReceiver;
import android.view.InputMonitor;
import android.view.MotionEvent;
import java.util.function.Consumer;

/**
 * Gesture monitor paparan lalai: sumber sentuhan untuk leret 3 jari. Pendengar sentuhan biasa hanya
 * memerhati, jadi app di bawah tetap menerima leretan (skrin ikut meleret). Monitor membolehkan
 * pilferPointers(): InputDispatcher menghantar ACTION_CANCEL kepada app dan baki gerak isyarat hanya
 * sampai ke sini. Thread sendiri (bukan pengendali servis yang membuat I/O) dan setiap acara
 * diselesaikan segera supaya pemantau tidak dianggap tidak bertindak balas.
 */
final class GestureMonitor extends InputEventReceiver {
    private final InputMonitor monitor;
    private final Consumer<MotionEvent> sink;

    private GestureMonitor(InputMonitor m, HandlerThread t, Consumer<MotionEvent> sink) {
        super(m.getInputChannel(), t.getLooper());
        monitor = m;
        this.sink = sink;
    }

    static GestureMonitor create(Context c, Consumer<MotionEvent> sink) {
        try {
            Object im = c.getSystemService(Context.INPUT_SERVICE);
            InputMonitor m = (InputMonitor) im.getClass()
                    .getMethod("monitorGestureInput", String.class, int.class)
                    .invoke(im, "CusRom3Finger", 0 /* DEFAULT_DISPLAY */);
            HandlerThread t = new HandlerThread("CusRom3Finger", android.os.Process.THREAD_PRIORITY_DISPLAY);
            t.start();
            return new GestureMonitor(m, t, sink);
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "gesture monitor", t);
            return null;
        }
    }

    @Override
    public void onInputEvent(InputEvent event) {
        try {
            if (event instanceof MotionEvent) sink.accept((MotionEvent) event);
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "sentuhan", t);
        } finally {
            finishInputEvent(event, false);
        }
    }

    /** Batalkan sentuhan semasa untuk semua tetingkap lain (gerak isyarat 3 jari milik kita). */
    void pilfer() {
        try {
            monitor.pilferPointers();
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "pilfer", t);
        }
    }
}
