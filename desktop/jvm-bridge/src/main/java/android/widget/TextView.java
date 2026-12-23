package android.widget;

import android.content.Context;
import android.text.method.TransformationMethod;
import android.view.View;

public class TextView extends View {
    private int inputType = 0;
    private CharSequence text = "";
    public TextView() {}
    public TextView(Context context) {}
    public CharSequence getText() { return text; }
    public void setText(CharSequence text) { this.text = text != null ? text : ""; }
    public void setTextSize(float size) {}
    public void setInputType(int type) { this.inputType = type; }
    public int getInputType() { return inputType; }
    public void setTransformationMethod(TransformationMethod method) {}
    public void setHint(CharSequence hint) {}
    public void setError(CharSequence error) {}
}
