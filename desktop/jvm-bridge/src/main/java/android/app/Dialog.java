package android.app;

import android.content.Context;
import android.content.DialogInterface;
import android.view.View;

public class Dialog implements DialogInterface {
    public Dialog(Context context) {}
    public void show() {}
    @Override public void dismiss() {}
    @Override public void cancel() {}
    public boolean isShowing() { return false; }
    public void setContentView(View view) {}
    public void setTitle(CharSequence title) {}
    public void setOnShowListener(DialogInterface.OnShowListener l) {}
    public void setOnDismissListener(DialogInterface.OnDismissListener l) {}
    public void setOnCancelListener(DialogInterface.OnCancelListener l) {}
}
