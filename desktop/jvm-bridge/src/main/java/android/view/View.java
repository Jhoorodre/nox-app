package android.view;

public class View {
    public static final int VISIBLE = 0;
    public static final int INVISIBLE = 4;
    public static final int GONE = 8;
    public interface OnClickListener {
        void onClick(View v);
    }
    public void setOnClickListener(OnClickListener l) {}
    public void setVisibility(int visibility) {}
    public ViewParent getParent() { return null; }
    public void measure(int widthMeasureSpec, int heightMeasureSpec) {}
    public void layout(int l, int t, int r, int b) {}
    public void setBackgroundColor(int color) {}
    public void setBackground(Object drawable) {}
    public int getMeasuredWidth() { return 1280; }
    public int getMeasuredHeight() { return 720; }
    public boolean post(Runnable action) {
        if (action == null) return false;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(action);
        return true;
    }
    public boolean postDelayed(Runnable action, long delayMillis) {
        if (action == null) return false;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(action, delayMillis);
        return true;
    }

    public static class MeasureSpec {
        public static final int UNSPECIFIED = 0;
        public static final int EXACTLY = 1 << 30;
        public static final int AT_MOST = 2 << 30;
        private static final int MODE_MASK = 3 << 30;

        public static int makeMeasureSpec(int size, int mode) {
            return (size & ~MODE_MASK) | (mode & MODE_MASK);
        }

        public static int getMode(int measureSpec) {
            return measureSpec & MODE_MASK;
        }

        public static int getSize(int measureSpec) {
            return measureSpec & ~MODE_MASK;
        }
    }
}
