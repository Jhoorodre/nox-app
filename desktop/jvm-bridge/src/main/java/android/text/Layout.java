package android.text;

public abstract class Layout {
    public enum Alignment {
        ALIGN_NORMAL,
        ALIGN_OPPOSITE,
        ALIGN_CENTER,
    }

    public int getHeight() { return 0; }
    public int getWidth() { return 0; }
    public int getLineCount() { return 0; }
    public void draw(android.graphics.Canvas canvas) {}
}
