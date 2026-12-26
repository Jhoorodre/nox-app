package android.util;

import java.nio.charset.StandardCharsets;

public class Base64 {
    public static final int DEFAULT = 0;
    public static final int NO_PADDING = 1;
    public static final int NO_WRAP = 2;
    public static final int URL_SAFE = 8;

    public static byte[] decode(String str, int flags) {
        return decode(str.getBytes(StandardCharsets.UTF_8), flags);
    }

    public static byte[] decode(byte[] input, int flags) {
        if ((flags & URL_SAFE) != 0) {
            try {
                return java.util.Base64.getUrlDecoder().decode(input);
            } catch (IllegalArgumentException ignored) {
                return java.util.Base64.getMimeDecoder().decode(
                    new String(input, StandardCharsets.UTF_8).replace('-', '+').replace('_', '/')
                );
            }
        }
        return java.util.Base64.getMimeDecoder().decode(input);
    }

    public static String encodeToString(byte[] input, int flags) {
        java.util.Base64.Encoder e = (flags & URL_SAFE) != 0
            ? java.util.Base64.getUrlEncoder()
            : java.util.Base64.getEncoder();
        if ((flags & NO_PADDING) != 0) e = e.withoutPadding();
        return e.encodeToString(input);
    }

    public static byte[] encode(byte[] input, int flags) {
        return encodeToString(input, flags).getBytes(StandardCharsets.UTF_8);
    }
}
