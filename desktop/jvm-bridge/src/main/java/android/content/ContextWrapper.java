package android.content;

import android.content.pm.ApplicationInfo;
import java.io.File;

public class ContextWrapper extends Context {
    private final Context base;
    private final ApplicationInfo appInfo = new ApplicationInfo();
    public ContextWrapper(Context base) {
        super(base != null ? base.getFilesDir().getParentFile() : new File(System.getProperty("java.io.tmpdir"), "nox-ext-sandbox"));
        this.base = base;
        this.appInfo.dataDir = getFilesDir().getParent();
    }
    public ContextWrapper(File baseDir) {
        super(baseDir);
        this.base = this;
        this.appInfo.dataDir = baseDir != null ? baseDir.getAbsolutePath() : "";
    }
    public Context getBaseContext() { return base; }
    public ApplicationInfo getApplicationInfo() { return appInfo; }
    @Override
    public android.content.res.Resources getResources() {
        return base != null && base != this ? base.getResources() : android.content.res.Resources.getSystem();
    }
    @Override
    public File getCodeCacheDir() {
        return base != null && base != this ? base.getCodeCacheDir() : super.getCodeCacheDir();
    }
    @Override
    public File getExternalCacheDir() {
        return base != null && base != this ? base.getExternalCacheDir() : super.getExternalCacheDir();
    }
    @Override
    public File getExternalFilesDir(String type) {
        return base != null && base != this ? base.getExternalFilesDir(type) : super.getExternalFilesDir(type);
    }
    @Override
    public ClassLoader getClassLoader() {
        return base != null && base != this ? base.getClassLoader() : super.getClassLoader();
    }
}
