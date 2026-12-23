package android.app;

import android.content.ContextWrapper;
import java.io.File;

public class Application extends ContextWrapper {
    public Application(File baseDir) { super(baseDir); }
    public Application() { super(new File(System.getProperty("java.io.tmpdir"), "nox-ext-sandbox")); }
}
