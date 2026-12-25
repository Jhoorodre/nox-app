package android.graphics.drawable;

/** Minimal Android ColorDrawable stub for headless WebView setup in extensions. */
public class ColorDrawable extends Drawable {
    private int color;

    public ColorDrawable() { this.color = 0; }
    public ColorDrawable(int color) { this.color = color; }

    public int getColor() { return color; }
    public void setColor(int color) { this.color = color; }
}
