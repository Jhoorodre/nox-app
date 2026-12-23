package android.widget;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;

public class EditText extends TextView {
    public EditText() { super(); }
    public EditText(Context context) { super(context); }
    public void addTextChangedListener(TextWatcher watcher) {}
    public void setSelection(int index) {}
    public void setSelection(int start, int stop) {}
}
