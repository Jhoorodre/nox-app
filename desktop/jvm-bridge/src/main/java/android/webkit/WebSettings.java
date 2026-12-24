package android.webkit;

import android.content.Context;

public class WebSettings {
    public static final String DEFAULT_DESKTOP_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    public static String getDefaultUserAgent(Context context) {
        return DEFAULT_DESKTOP_UA;
    }

    public void setJavaScriptEnabled(boolean flag) {}
    public void setDomStorageEnabled(boolean flag) {}
    public void setUserAgentString(String ua) {}
    public String getUserAgentString() { return DEFAULT_DESKTOP_UA; }
    public void setUseWideViewPort(boolean use) {}
    public void setLoadWithOverviewMode(boolean overview) {}
}
