package android.net;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class Uri {
    private final String raw;

    private Uri(String raw) { this.raw = raw; }

    public static Uri parse(String uriString) { return new Uri(uriString); }

    public String getHost() {
        try { return URI.create(raw).getHost(); } catch (Exception e) { return null; }
    }

    public String getScheme() {
        try { return URI.create(raw).getScheme(); } catch (Exception e) { return null; }
    }

    public String getPath() {
        try { return URI.create(raw).getPath(); } catch (Exception e) { return ""; }
    }

    public String getQuery() {
        try { return URI.create(raw).getQuery(); } catch (Exception e) { return null; }
    }

    public Builder buildUpon() { return new Builder(raw); }

    @Override
    public String toString() { return raw; }

    public static class Builder {
        private final String base;
        private final StringBuilder params = new StringBuilder();

        Builder(String base) { this.base = base; }

        public Builder appendQueryParameter(String key, String value) {
            if (params.length() > 0) params.append('&');
            params.append(URLEncoder.encode(key, StandardCharsets.UTF_8))
                .append('=')
                .append(URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8));
            return this;
        }

        public Uri build() {
            if (params.length() == 0) return new Uri(base);
            String sep = base.contains("?") ? "&" : "?";
            return new Uri(base + sep + params);
        }
    }
}
