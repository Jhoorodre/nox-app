package android.graphics;

public class Paint {
    public Paint() {}
    public Paint(int flags) {}
    public float measureText(String text) { return text == null ? 0f : text.length() * 8f; }
    public float getTextSize() { return 14f; }
    public void setTextSize(float textSize) {}
    public int getColor() { return 0; }
    public void setColor(int color) {}
}
