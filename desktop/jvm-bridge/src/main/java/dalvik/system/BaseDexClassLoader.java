package dalvik.system;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Desktop JVM compatibility shim for Android's {@code dalvik.system.BaseDexClassLoader}.
 *
 * <p>Extensions such as {@code comix} attempt to load optional Android-only helper APKs
 * (e.g. {@code assets/cronet-runtime.apk}) and gracefully fall back to OkHttp when the
 * class cannot be loaded. If a supplied path is already a standard JVM JAR containing
 * {@code .class} entries, it is added to the underlying {@link URLClassLoader}. Raw
 * Android DEX/APK archives without JVM class entries cannot execute directly on HotSpot
 * and fail cleanly with {@link ClassNotFoundException} inside {@link #findClass(String)}.
 */
public class BaseDexClassLoader extends URLClassLoader {
    private final String dexPath;
    private final File optimizedDirectory;
    private final String librarySearchPath;

    public BaseDexClassLoader(
            String dexPath,
            File optimizedDirectory,
            String librarySearchPath,
            ClassLoader parent
    ) {
        super(resolveJvmJarUrls(dexPath), parent != null ? parent : BaseDexClassLoader.class.getClassLoader());
        this.dexPath = dexPath;
        this.optimizedDirectory = optimizedDirectory;
        this.librarySearchPath = librarySearchPath;
    }

    private static URL[] resolveJvmJarUrls(String dexPath) {
        if (dexPath == null || dexPath.trim().isEmpty()) {
            return new URL[0];
        }
        List<URL> urls = new ArrayList<>();
        for (String part : dexPath.split(File.pathSeparator)) {
            if (part == null || part.trim().isEmpty()) continue;
            File f = new File(part.trim());
            if (!f.isFile()) continue;
            if (containsJvmClasses(f)) {
                try {
                    urls.add(f.toURI().toURL());
                } catch (Exception ignored) {
                }
            }
        }
        return urls.toArray(new URL[0]);
    }

    private static boolean containsJvmClasses(File file) {
        try (ZipFile zip = new ZipFile(file)) {
            java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.endsWith(".class")) {
                    return true;
                }
            }
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        try {
            return super.findClass(name);
        } catch (ClassNotFoundException e) {
            throw new ClassNotFoundException(
                    "Android DEX dynamic loading is unavailable on desktop JVM (dexPath=" + dexPath + ", class=" + name + ")",
                    e
            );
        }
    }

    public String getDexPath() {
        return dexPath;
    }

    public File getOptimizedDirectory() {
        return optimizedDirectory;
    }

    public String getLibrarySearchPath() {
        return librarySearchPath;
    }
}
