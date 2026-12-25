package android.os;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Desktop shim for {@code android.os.Handler}.
 * {@link #post(Runnable)} runs synchronously; {@link #postDelayed(Runnable, long)} schedules
 * on a shared daemon executor when {@code delayMillis > 0} so {@link #removeCallbacks(Runnable)}
 * and {@link #removeCallbacksAndMessages(Object)} cancel pending timeouts cleanly.
 */
public class Handler {
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "nox-handler-scheduler");
        t.setDaemon(true);
        return t;
    });

    private final Looper looper;
    private final ConcurrentHashMap<Runnable, ScheduledFuture<?>> pending = new ConcurrentHashMap<>();

    public Handler() {
        this.looper = Looper.myLooper() != null ? Looper.myLooper() : Looper.getMainLooper();
    }

    public Handler(Looper looper) {
        this.looper = looper != null ? looper : Looper.getMainLooper();
    }

    public Looper getLooper() {
        return looper;
    }

    public boolean post(Runnable r) {
        if (r == null) return false;
        r.run();
        return true;
    }

    public boolean postDelayed(Runnable r, long delayMillis) {
        if (r == null) return false;
        if (delayMillis <= 0) {
            r.run();
            return true;
        }
        ScheduledFuture<?> prev = pending.remove(r);
        if (prev != null) prev.cancel(false);
        ScheduledFuture<?> future = SCHEDULER.schedule(() -> {
            pending.remove(r);
            try {
                r.run();
            } catch (Throwable ignored) {}
        }, delayMillis, TimeUnit.MILLISECONDS);
        pending.put(r, future);
        return true;
    }

    public void removeCallbacks(Runnable r) {
        if (r == null) return;
        ScheduledFuture<?> f = pending.remove(r);
        if (f != null) f.cancel(false);
    }

    public void removeCallbacksAndMessages(Object token) {
        for (ScheduledFuture<?> f : pending.values()) {
            f.cancel(false);
        }
        pending.clear();
    }
}
