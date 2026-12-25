package android.webkit;

import java.util.Map;

/**
 * Reverse-RPC transport for android.webkit.WebView backed by host WebKitGTK/WebView2
 * (or optional headless Chromium CDP in standalone audits).
 * Protocol uses stderr-free framed lines on stdout prefixed with "__NOX_WV_REQ__:"
 * and host replies delivered via a local loopback HTTP endpoint specified in NOX_WEBVIEW_RPC_URL.
 * Using loopback HTTP avoids deadlocking the synchronous JSON-RPC stdin/stdout loop!
 */
public final class WebViewRpcBridge {
    private static final String RPC_URL = firstNonEmpty(System.getenv("NOX_WEBVIEW_RPC_URL"), System.getProperty("nox.wv.rpc.url"));
    private static final String RPC_TOKEN = firstNonEmpty(System.getenv("NOX_WEBVIEW_RPC_TOKEN"), System.getProperty("nox.wv.rpc.token"));

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a.trim();
        if (b != null && !b.trim().isEmpty()) return b.trim();
        return null;
    }

    private WebViewRpcBridge() {}

    public static boolean isAvailable() {
        return RPC_URL != null && !RPC_URL.trim().isEmpty();
    }

    private static org.json.JSONObject post(org.json.JSONObject payload) {
        if (!isAvailable()) return null;
        try {
            java.net.URL u = java.net.URI.create(RPC_URL).toURL();
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) u.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(45000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (RPC_TOKEN != null && !RPC_TOKEN.isEmpty()) {
                conn.setRequestProperty("X-Nox-Wv-Token", RPC_TOKEN);
            }
            byte[] body = payload.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            try (java.io.OutputStream os = conn.getOutputStream()) {
                os.write(body);
            }
            int code = conn.getResponseCode();
            java.io.InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            if (is == null) return null;
            byte[] resp = is.readAllBytes();
            is.close();
            if (resp.length == 0) return null;
            return new org.json.JSONObject(new String(resp, java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable t) {
            System.err.println("[WV-RPC] error: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            return null;
        }
    }

    public static void loadUrl(WebView view, WebViewClient client, WebChromeClient chromeClient, String id, String url, String ua, Map<String, String> headers) {
        org.json.JSONObject req = new org.json.JSONObject();
        req.put("op", "load_url");
        req.put("id", id);
        req.put("url", url);
        req.put("userAgent", ua != null ? ua : "");
        if (headers != null && !headers.isEmpty()) {
            req.put("headers", new org.json.JSONObject(headers));
        }
        String ck = CookieManager.getInstance().getCookie(url);
        if (ck != null && !ck.isEmpty()) req.put("cookies", ck);

        if (client != null) {
            try { client.onPageStarted(view, url, null); } catch (Throwable ignored) {}
        }
        org.json.JSONObject resp = post(req);
        if (resp == null) return;

        // Sync cookies learned by real WebView back into OkHttp CookieManager
        String newCookies = resp.optString("cookies", "");
        String finalUrl = resp.optString("finalUrl", url);
        if (!newCookies.isEmpty()) {
            for (String part : newCookies.split(";")) {
                String p = part.trim();
                if (!p.isEmpty()) CookieManager.getInstance().setCookie(finalUrl, p);
            }
        }
        // Replay intercepted subresource requests to WebViewClient.shouldInterceptRequest (e.g. animeq m3u8 / mangafire tokens!)
        org.json.JSONArray intercepted = resp.optJSONArray("requests");
        if (intercepted != null && client != null) {
            for (int i = 0; i < intercepted.length(); i++) {
                org.json.JSONObject r = intercepted.optJSONObject(i);
                if (r == null) continue;
                final String rUrl = r.optString("url", "");
                final String rMethod = r.optString("method", "GET");
                final boolean rMain = r.optBoolean("mainFrame", false);
                if (rUrl.isEmpty()) continue;
                final java.util.Map<String, String> rHeaders = new java.util.HashMap<>();
                org.json.JSONObject ho = r.optJSONObject("headers");
                if (ho != null) {
                    for (String k : ho.keySet()) rHeaders.put(k, ho.optString(k, ""));
                }
                WebResourceRequest wr = new WebResourceRequest() {
                    @Override public android.net.Uri getUrl() { return android.net.Uri.parse(rUrl); }
                    @Override public boolean isForMainFrame() { return rMain; }
                    @Override public boolean isRedirect() { return false; }
                    @Override public boolean hasGesture() { return false; }
                    @Override public String getMethod() { return rMethod; }
                    @Override public Map<String, String> getRequestHeaders() { return rHeaders; }
                };
                try { client.shouldInterceptRequest(view, wr); } catch (Throwable ignored) {}
                try { client.shouldInterceptRequest(view, rUrl); } catch (Throwable ignored) {}
            }
        }
        // Replay console messages to WebChromeClient.onConsoleMessage
        org.json.JSONArray consoleArr = resp.optJSONArray("console");
        if (consoleArr != null && chromeClient != null) {
            for (int i = 0; i < consoleArr.length(); i++) {
                org.json.JSONObject c = consoleArr.optJSONObject(i);
                if (c == null) continue;
                String msg = c.optString("message", "");
                String src = c.optString("sourceId", finalUrl);
                int line = c.optInt("line", 0);
                String lvlRaw = c.optString("level", "LOG").toUpperCase();
                ConsoleMessage.MessageLevel lvl = ConsoleMessage.MessageLevel.LOG;
                try {
                    if ("WARNING".equals(lvlRaw) || "WARN".equals(lvlRaw)) lvl = ConsoleMessage.MessageLevel.WARNING;
                    else if ("ERROR".equals(lvlRaw)) lvl = ConsoleMessage.MessageLevel.ERROR;
                    else if ("DEBUG".equals(lvlRaw)) lvl = ConsoleMessage.MessageLevel.DEBUG;
                    else if ("TIP".equals(lvlRaw)) lvl = ConsoleMessage.MessageLevel.TIP;
                } catch (Throwable ignored) {}
                try {
                    chromeClient.onConsoleMessage(new ConsoleMessage(msg, src, line, lvl));
                } catch (Throwable ignored) {}
            }
        }
        if (client != null) {
            try { client.onPageFinished(view, finalUrl); } catch (Throwable ignored) {}
        }
    }

    public static void loadData(WebView view, WebViewClient client, String id, String baseUrl, String data, String mime, String encoding) {
        org.json.JSONObject req = new org.json.JSONObject();
        req.put("op", "load_data");
        req.put("id", id);
        req.put("baseUrl", baseUrl != null ? baseUrl : "about:blank");
        req.put("data", data != null ? data : "");
        req.put("mimeType", mime != null ? mime : "text/html");
        req.put("encoding", encoding != null ? encoding : "UTF-8");
        post(req);
        if (client != null) {
            try { client.onPageFinished(view, baseUrl != null ? baseUrl : "about:blank"); } catch (Throwable ignored) {}
        }
    }

    public static String evalJs(String id, String script) {
        org.json.JSONObject req = new org.json.JSONObject();
        req.put("op", "eval_js");
        req.put("id", id);
        req.put("script", script != null ? script : "");
        org.json.JSONObject resp = post(req);
        if (resp == null) return "null";
        return resp.optString("value", "null");
    }

    public static void stop(String id) {
        org.json.JSONObject req = new org.json.JSONObject();
        req.put("op", "stop");
        req.put("id", id);
        post(req);
    }

    public static void destroy(String id) {
        org.json.JSONObject req = new org.json.JSONObject();
        req.put("op", "destroy");
        req.put("id", id);
        post(req);
    }
}
