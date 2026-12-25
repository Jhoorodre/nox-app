package android.webkit;

import android.content.Context;
import android.view.ViewGroup;
import org.projectnox.desktop.bridge.UnsupportedDesktopApiException;
import java.util.Map;

/**
 * Desktop WebView bridge shim.
 * When the desktop host provides reverse-RPC WebView execution (NOX_WEBVIEW_RPC=1),
 * calls execute inside a real hidden WebKitGTK (Linux) or WebView2 (Windows) window
 * (or headless Chromium CDP in standalone audits) and dispatch callbacks/cookies back.
 * Otherwise throws UnsupportedDesktopApiException clearly.
 */
public class WebView extends ViewGroup {
    private final String instanceId = "wv-" + java.util.UUID.randomUUID().toString().substring(0, 8);
    private WebViewClient client = new WebViewClient();
    private WebChromeClient chromeClient = new WebChromeClient();
    private WebSettings settings = new WebSettings();
    private volatile String currentUrl = "";
    private volatile boolean destroyed = false;

    public WebView(Context context) {
        if (!WebViewRpcBridge.isAvailable()) {
            throw new UnsupportedDesktopApiException("android.webkit.WebView", "Use the integrated desktop WebView window for interactive login");
        }
    }

    public String getInstanceId() { return instanceId; }
    public String getUrl() { return currentUrl; }
    public void setWebViewClient(WebViewClient client) { this.client = client != null ? client : new WebViewClient(); }
    public void setWebChromeClient(WebChromeClient client) { this.chromeClient = client != null ? client : new WebChromeClient(); }
    public WebSettings getSettings() { return settings; }
    public void addJavascriptInterface(Object object, String name) {}
    public void removeJavascriptInterface(String name) {}
    public void setLayerType(int layerType, Object paint) {}
    public void clearCache(boolean includeDiskFiles) {}
    public void clearHistory() {}
    public void onPause() {}
    public void onResume() {}

    public void loadUrl(String url) {
        loadUrl(url, null);
    }

    public void loadUrl(String url, Map<String, String> additionalHttpHeaders) {
        if (destroyed || url == null || url.isEmpty()) return;
        this.currentUrl = url;
        WebViewRpcBridge.loadUrl(this, client, chromeClient, instanceId, url, settings.getUserAgentString(), additionalHttpHeaders);
    }

    public void loadDataWithBaseURL(String baseUrl, String data, String mimeType, String encoding, String historyUrl) {
        if (destroyed) return;
        this.currentUrl = baseUrl != null ? baseUrl : "about:blank";
        WebViewRpcBridge.loadData(this, client, instanceId, baseUrl, data, mimeType, encoding);
    }

    public void evaluateJavascript(String script, ValueCallback<String> resultCallback) {
        if (destroyed) {
            if (resultCallback != null) resultCallback.onReceiveValue("null");
            return;
        }
        String res = WebViewRpcBridge.evalJs(instanceId, script);
        if (resultCallback != null) resultCallback.onReceiveValue(res);
    }

    public static ClassLoader getWebViewClassLoader() {
        return WebView.class.getClassLoader();
    }

    public void stopLoading() {
        WebViewRpcBridge.stop(instanceId);
    }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        WebViewRpcBridge.destroy(instanceId);
    }
}
