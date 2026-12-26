package android.graphics;

public class RectF {
    public float left;
    public float top;
    public float right;
    public float bottom;

    public RectF() {}

    public RectF(float left, float top, float right, float bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    public RectF(RectF r) {
        if (r != null) set(r.left, r.top, r.right, r.bottom);
    }

    public RectF(Rect r) {
        if (r != null) set(r.left, r.top, r.right, r.bottom);
    }

    public final float width() { return right - left; }
    public final float height() { return bottom - top; }
    public final boolean isEmpty() { return left >= right || top >= bottom; }

    public void set(float left, float top, float right, float bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    public void set(RectF src) {
        if (src != null) set(src.left, src.top, src.right, src.bottom);
    }

    public void set(Rect src) {
        if (src != null) set(src.left, src.top, src.right, src.bottom);
    }

    public void offset(float dx, float dy) {
        left += dx;
        top += dy;
        right += dx;
        bottom += dy;
    }
}
