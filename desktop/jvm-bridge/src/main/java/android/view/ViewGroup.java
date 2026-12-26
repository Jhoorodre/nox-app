package android.view;

public class ViewGroup extends View {
    public int getChildCount() { return 0; }
    public View getChildAt(int index) { return null; }
    public void addView(View child) {}
    public void addView(View child, LayoutParams params) {}
    public void removeView(View view) {}
    public void removeAllViews() {}
    public void setLayoutParams(LayoutParams params) {}

    public static class LayoutParams {
        public static final int MATCH_PARENT = -1;
        public static final int WRAP_CONTENT = -2;
        public int width;
        public int height;
        public LayoutParams(int width, int height) { this.width = width; this.height = height; }
    }

    public static class MarginLayoutParams extends LayoutParams {
        public int leftMargin, topMargin, rightMargin, bottomMargin;
        public MarginLayoutParams(int width, int height) { super(width, height); }
        public void setMargins(int left, int top, int right, int bottom) {
            leftMargin = left; topMargin = top; rightMargin = right; bottomMargin = bottom;
        }
    }
}
