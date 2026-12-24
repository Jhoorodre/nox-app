package android.content.res;

import android.util.DisplayMetrics;

public class Resources {
    private static final Resources SYSTEM = new Resources();
    private final DisplayMetrics displayMetrics = new DisplayMetrics();
    private final Configuration configuration = new Configuration();

    public static Resources getSystem() { return SYSTEM; }
    public DisplayMetrics getDisplayMetrics() { return displayMetrics; }
    public Configuration getConfiguration() { return configuration; }
    public String getString(int id) { return ""; }
    public String getString(int id, Object... formatArgs) { return ""; }
    public int getIdentifier(String name, String defType, String defPackage) { return 0; }
    public int getColor(int id) { return 0; }
    public int getColor(int id, Object theme) { return 0; }
    public float getDimension(int id) { return 0f; }
    public int getDimensionPixelSize(int id) { return 0; }
    public boolean getBoolean(int id) { return false; }
    public int getInteger(int id) { return 0; }
    public String[] getStringArray(int id) { return new String[0]; }

    public static class Theme {}
}
