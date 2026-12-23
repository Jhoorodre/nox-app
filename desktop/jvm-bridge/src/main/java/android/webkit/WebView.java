package android.webkit;

import org.projectnox.desktop.bridge.UnsupportedDesktopApiException;

public class WebView {
    public WebView(Object context) {
        throw new UnsupportedDesktopApiException(
            "android.webkit.WebView",
            "Interactive WebView not available in Marco 1 headless extension bridge"
        );
    }
}
