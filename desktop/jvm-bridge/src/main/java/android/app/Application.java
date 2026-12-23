package android.app;

import android.content.ContextWrapper;
import android.os.Bundle;
import java.io.File;

public class Application extends ContextWrapper {
    public Application(File baseDir) { super(baseDir); }
    public Application() { super(new File(System.getProperty("java.io.tmpdir"), "nox-ext-sandbox")); }
    public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback) {}
    public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback) {}

    public interface ActivityLifecycleCallbacks {
        void onActivityCreated(Activity activity, Bundle savedInstanceState);
        void onActivityStarted(Activity activity);
        void onActivityResumed(Activity activity);
        void onActivityPaused(Activity activity);
        void onActivityStopped(Activity activity);
        void onActivitySaveInstanceState(Activity activity, Bundle outState);
        void onActivityDestroyed(Activity activity);
    }
}
