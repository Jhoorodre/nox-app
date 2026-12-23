package android.app;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

public class Activity extends Context {
    protected void onCreate(Bundle savedInstanceState) {}
    public Intent getIntent() { return new Intent(); }
    public void finish() {}
}
