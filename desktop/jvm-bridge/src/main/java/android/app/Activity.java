package android.app;

import android.content.ContextWrapper;
import android.content.Intent;
import android.os.Bundle;
import java.io.File;

public class Activity extends ContextWrapper {
    public Activity() {
        super(new File(System.getProperty("java.io.tmpdir"), "nox-ext-sandbox"));
    }
    protected void onCreate(Bundle savedInstanceState) {}
    public Intent getIntent() { return new Intent(); }
    public void finish() {}
}
