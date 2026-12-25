package android.webkit;

import android.content.Context;

public class WebSettings {
    public static final String DEFAULT_DESKTOP_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private String userAgent = DEFAULT_DESKTOP_UA;

    public static String getDefaultUserAgent(Context context) {
        return DEFAULT_DESKTOP_UA;
    }

    public void setJavaScriptEnabled(boolean flag) {}
    public void setDomStorageEnabled(boolean flag) {}
    public void setDatabaseEnabled(boolean flag) {}
    public void setCacheMode(int mode) {}
    public void setMixedContentMode(int mode) {}
    public void setMediaPlaybackRequiresUserGesture(boolean require) {}
    public void setBlockNetworkImage(boolean flag) {}
    public void setLoadsImagesAutomatically(boolean flag) {}
    public void setAllowFileAccess(boolean allow) {}
    public void setAllowContentAccess(boolean allow) {}
    public void setSupportMultipleWindows(boolean support) {}
    public void setJavaScriptCanOpenWindowsAutomatically(boolean flag) {}
    public void setBuiltInZoomControls(boolean enabled) {}
    public void setDisplayZoomControls(boolean enabled) {}
    public String getUserAgentString() { return userAgent; }
    public void setUserAgentString(String ua) { if (ua != null && !ua.isEmpty()) this.userAgent = ua; }
    public void setUseWideViewPort(boolean use) {}
    public void setLoadWithOverviewMode(boolean overview) {}
}
