package android.net;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class Uri {
    private final String raw;

    private Uri(String raw) { this.raw = raw; }

    public static Uri parse(String uriString) { return new Uri(uriString); }

    public static String encode(String s) {
        if (s == null) return null;
        return URLEncoder.encode(s, StandardCharsets.UTF_8)
            .replace("+", "%20")
            .replace("%21", "!")
            .replace("%27", "'")
            .replace("%28", "(")
            .replace("%29", ")")
            .replace("%7E", "~");
    }

    public static String encode(String s, String allow) {
        if (s == null) return null;
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean safe = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || "_-!.~'()*".indexOf(c) >= 0 || (allow != null && allow.indexOf(c) >= 0);
            if (safe) {
                out.append(c);
            } else {
                for (byte b : String.valueOf(c).getBytes(StandardCharsets.UTF_8)) {
                    out.append(String.format("%%%02X", b & 0xFF));
                }
            }
        }
        return out.toString();
    }

    public String getHost() {
        try { return URI.create(raw).getHost(); } catch (Exception e) { return null; }
    }

    public String getScheme() {
        try { return URI.create(raw).getScheme(); } catch (Exception e) { return null; }
    }

    public String getPath() {
        try { return URI.create(raw).getPath(); } catch (Exception e) { return ""; }
    }

    public java.util.List<String> getPathSegments() {
        String p = getPath();
        if (p == null || p.isEmpty()) return java.util.Collections.emptyList();
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String seg : p.split("/")) {
            if (!seg.isEmpty()) out.add(seg);
        }
        return out;
    }

    public String getLastPathSegment() {
        java.util.List<String> segs = getPathSegments();
        return segs.isEmpty() ? null : segs.get(segs.size() - 1);
    }

    public String getQuery() {
        try { return URI.create(raw).getQuery(); } catch (Exception e) { return null; }
    }

    public String getQueryParameter(String key) {
        String q = getQuery();
        if (q == null || key == null) return null;
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            String v = eq >= 0 ? pair.substring(eq + 1) : "";
            if (key.equals(java.net.URLDecoder.decode(k, StandardCharsets.UTF_8))) {
                return java.net.URLDecoder.decode(v, StandardCharsets.UTF_8);
            }
        }
        return null;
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
