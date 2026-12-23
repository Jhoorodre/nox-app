package androidx.preference;

import android.content.Context;
import android.widget.EditText;

public class EditTextPreference extends Preference {
    private String text;
    private OnBindEditTextListener bindListener;
    public EditTextPreference(Context context) { super(context); }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public void setOnBindEditTextListener(OnBindEditTextListener l) { this.bindListener = l; }
    public OnBindEditTextListener getOnBindEditTextListener() { return bindListener; }
    public interface OnBindEditTextListener {
        void onBindEditText(EditText editText);
    }
}
