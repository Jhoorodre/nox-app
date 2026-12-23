package android.webkit;

import android.content.Context;
import android.view.ViewGroup;
import org.projectnox.desktop.bridge.UnsupportedDesktopApiException;

public class WebView extends ViewGroup {
    public WebView(Context context) {
        throw new UnsupportedDesktopApiException("android.webkit.WebView", "Use the integrated desktop WebView window for interactive login");
    }
    public void loadUrl(String url) {}
    public void stopLoading() {}
    public void destroy() {}
    public void setWebViewClient(WebViewClient client) {}
    public void setWebChromeClient(WebChromeClient client) {}
    public WebSettings getSettings() { return new WebSettings(); }
}
