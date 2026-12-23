package android.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.view.View;

public class ImageView extends View {
    public ImageView(Context context) {}
    public void setImageDrawable(Drawable drawable) {}
    public void setImageBitmap(Bitmap bm) {}
    public void setImageResource(int resId) {}
    public enum ScaleType { MATRIX, FIT_XY, FIT_START, FIT_CENTER, FIT_END, CENTER, CENTER_CROP, CENTER_INSIDE }
    public void setScaleType(ScaleType scaleType) {}
}
