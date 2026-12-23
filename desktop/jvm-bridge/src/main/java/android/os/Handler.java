package android.os;

/**
 * Minimal desktop stub for {@code android.os.Handler} so extensions calling
 * {@code new Handler(Looper.getMainLooper()).post(...)} resolve cleanly.
 */
public class Handler {
    private final Looper looper;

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
        r.run();
        return true;
    }

    public void removeCallbacks(Runnable r) {}
    public void removeCallbacksAndMessages(Object token) {}
}
