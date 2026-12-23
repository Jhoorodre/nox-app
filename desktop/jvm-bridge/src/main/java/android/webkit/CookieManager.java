package android.webkit;

import eu.kanade.tachiyomi.network.DesktopCookieJar;

public class CookieManager {
    private static final CookieManager INSTANCE = new CookieManager();
    public static CookieManager getInstance() { return INSTANCE; }
    public String getCookie(String url) { return DesktopCookieJar.getCookieHeader(url); }
    public void setCookie(String url, String value) { DesktopCookieJar.setCookie(url, value); }
    public void flush() { DesktopCookieJar.flush(); }
    public void removeAllCookies(Object callback) { DesktopCookieJar.clearAll(); }
    public void removeAllCookie() { DesktopCookieJar.clearAll(); }
    public boolean hasCookies() { return !DesktopCookieJar.INSTANCE.listCookies(null).isEmpty(); }
    public void setAcceptCookie(boolean accept) {}
    public void setAcceptThirdPartyCookies(WebView webview, boolean accept) {}
}
