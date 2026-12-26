package dalvik.system;

import java.io.File;

/**
 * Desktop JVM compatibility shim for Android's {@code dalvik.system.DexClassLoader}.
 */
public class DexClassLoader extends BaseDexClassLoader {
    public DexClassLoader(
            String dexPath,
            String optimizedDirectory,
            String librarySearchPath,
            ClassLoader parent
    ) {
        super(
                dexPath,
                (optimizedDirectory != null && !optimizedDirectory.isEmpty()) ? new File(optimizedDirectory) : null,
                librarySearchPath,
                parent
        );
    }
}
