package android.content;

import java.io.File;

public class Context {
    private final File baseDir;

    public Context(File baseDir) {
        this.baseDir = baseDir;
        if (!baseDir.exists()) baseDir.mkdirs();
    }

    public Context() {
        this(new File(System.getProperty("java.io.tmpdir"), "nox-ext-sandbox"));
    }

    public Context getApplicationContext() { return this; }
    public File getFilesDir() {
        File f = new File(baseDir, "files");
        f.mkdirs();
        return f;
    }
    public File getCacheDir() {
        File f = new File(baseDir, "cache");
        f.mkdirs();
        return f;
    }
    public SharedPreferences getSharedPreferences(String name, int mode) {
        return android.preference.PreferenceManager.getSharedPreferences(this, name);
    }
    public void startActivity(Intent intent) {
        throw new ActivityNotFoundException("startActivity not available in headless desktop extension bridge");
    }
    public String getPackageName() { return "org.projectnox.desktop"; }
    public android.content.res.Resources getResources() { return android.content.res.Resources.getSystem(); }
    public android.content.res.Resources.Theme getTheme() { return null; }
}
