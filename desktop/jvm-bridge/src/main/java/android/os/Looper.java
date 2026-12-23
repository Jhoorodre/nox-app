package android.os;

/**
 * Minimal desktop stub for {@code android.os.Looper} used by extensions
 * that check main-thread state or initialize OkHttp/Cookie interceptors.
 */
public class Looper {
    private static final Looper MAIN_LOOPER = new Looper();
    private static final ThreadLocal<Looper> THREAD_LOOPER = new ThreadLocal<>();

    public static Looper getMainLooper() {
        return MAIN_LOOPER;
    }

    public static Looper myLooper() {
        return THREAD_LOOPER.get();
    }

    public static void prepare() {
        if (THREAD_LOOPER.get() == null) {
            THREAD_LOOPER.set(new Looper());
        }
    }

    public static void loop() {
        // No-op in headless desktop bridge worker.
    }

    public boolean isCurrentThread() {
        return false;
    }

    public Thread getThread() {
        return Thread.currentThread();
    }
}
