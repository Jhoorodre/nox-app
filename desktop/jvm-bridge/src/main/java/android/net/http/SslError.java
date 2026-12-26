package android.net.http;

/** Minimal Android SslError stub for headless/desktop WebViewClient compatibility. */
public class SslError {
    public static final int SSL_NOTYETVALID = 0;
    public static final int SSL_EXPIRED = 1;
    public static final int SSL_IDMISMATCH = 2;
    public static final int SSL_UNTRUSTED = 3;
    public static final int SSL_DATE_INVALID = 4;
    public static final int SSL_INVALID = 5;

    private final int primaryError;
    private final String url;

    public SslError(int error, Object certificate, String url) {
        this.primaryError = error;
        this.url = url != null ? url : "";
    }

    public int getPrimaryError() { return primaryError; }
    public String getUrl() { return url; }
    public boolean hasError(int error) { return error == primaryError; }
}
