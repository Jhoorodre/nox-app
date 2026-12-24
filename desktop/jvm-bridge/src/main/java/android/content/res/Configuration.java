package android.content.res;

import android.os.LocaleList;
import java.util.Locale;

public class Configuration {
    public Locale locale = Locale.getDefault();
    public int orientation = 1;
    public int screenWidthDp = 1280;
    public int screenHeightDp = 720;
    public int densityDpi = 160;
    public int uiMode = 0x20; // UI_MODE_NIGHT_YES

    public LocaleList getLocales() {
        return new LocaleList(locale != null ? locale : Locale.getDefault());
    }
}
