package android.content;

import java.io.File;

public class ContextWrapper extends Context {
    private final Context base;
    public ContextWrapper(Context base) {
        super(base != null ? base.getFilesDir().getParentFile() : new File(System.getProperty("java.io.tmpdir"), "nox-ext-sandbox"));
        this.base = base;
    }
    public ContextWrapper(File baseDir) {
        super(baseDir);
        this.base = this;
    }
    public Context getBaseContext() { return base; }
}
