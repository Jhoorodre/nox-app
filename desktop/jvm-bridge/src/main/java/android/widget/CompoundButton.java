package android.widget;

import android.content.Context;

public class CompoundButton extends Button {
    private boolean checked = false;
    public CompoundButton() { super(); }
    public CompoundButton(Context context) { super(context); }
    public boolean isChecked() { return checked; }
    public void setChecked(boolean checked) { this.checked = checked; }
    public void toggle() { this.checked = !this.checked; }
}
