package android.webkit;

public class CookieManager {
    private static final CookieManager INSTANCE = new CookieManager();
    public static CookieManager getInstance() { return INSTANCE; }
    public String getCookie(String url) { return ""; }
    public void setCookie(String url, String value) {}
    public void flush() {}
    public void removeAllCookies(Object callback) {}
}

