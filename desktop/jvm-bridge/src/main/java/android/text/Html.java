package android.text;

import org.jsoup.Jsoup;

public class Html {
    public static final int FROM_HTML_MODE_LEGACY = 0;
    public static final int FROM_HTML_MODE_COMPACT = 63;

    public static String fromHtml(String source) {
        return source == null ? "" : Jsoup.parse(source).text();
    }

    public static String fromHtml(String source, int flags) {
        return fromHtml(source);
    }

    public static String escapeHtml(CharSequence text) {
        if (text == null) return "";
        return text.toString()
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;");
    }
}
