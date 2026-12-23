package android.graphics;

import java.io.OutputStream;

public class Bitmap {
    public enum Config { ALPHA_8, RGB_565, ARGB_4444, ARGB_8888 }
    public enum CompressFormat { JPEG, PNG, WEBP }
    private final int width;
    private final int height;
    public Bitmap(int w, int h) { this.width = w; this.height = h; }
    public static Bitmap createBitmap(int width, int height, Config config) { return new Bitmap(width, height); }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public boolean compress(CompressFormat format, int quality, OutputStream stream) { return true; }
    public void recycle() {}
}
