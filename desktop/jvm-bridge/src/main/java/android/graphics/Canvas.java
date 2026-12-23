package android.graphics;

public class Canvas {
    public Canvas() {}
    public Canvas(Bitmap bitmap) {}
    public int save() { return 0; }
    public void restore() {}
    public void translate(float dx, float dy) {}
    public void drawColor(int color) {}
    public void drawBitmap(Bitmap bitmap, float left, float top, Paint paint) {}
    public void drawText(String text, float x, float y, Paint paint) {}
}
