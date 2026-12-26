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
    public File getCodeCacheDir() {
        File f = new File(baseDir, "code_cache");
        f.mkdirs();
        return f;
    }
    public File getExternalCacheDir() {
        File f = new File(baseDir, "external_cache");
        f.mkdirs();
        return f;
    }
    public File getExternalFilesDir(String type) {
        File root = new File(baseDir, "external_files");
        File f;
        if (type == null || type.trim().isEmpty()) {
            f = root;
        } else {
            String safe = type.replace('\\', '/').trim();
            while (safe.startsWith("/")) safe = safe.substring(1);
            File candidate = new File(root, safe);
            try {
                String rootCanon = root.getCanonicalPath();
                String candCanon = candidate.getCanonicalPath();
                if (!candCanon.equals(rootCanon) && !candCanon.startsWith(rootCanon + File.separator)) {
                    throw new IllegalArgumentException("Invalid external files dir type: " + type);
                }
                f = candidate;
            } catch (java.io.IOException e) {
                f = root;
            }
        }
        f.mkdirs();
        return f;
    }
    public ClassLoader getClassLoader() {
        return getClass().getClassLoader();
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
