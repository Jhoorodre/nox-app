package android.graphics;

import java.awt.Font;
import java.io.File;

public class Typeface {
    public static final int NORMAL = 0;
    public static final int BOLD = 1;
    public static final int ITALIC = 2;
    public static final int BOLD_ITALIC = 3;
    public static final Typeface DEFAULT = new Typeface(NORMAL);
    public static final Typeface DEFAULT_BOLD = new Typeface(BOLD);
    public static final Typeface SANS_SERIF = new Typeface(NORMAL);
    public static final Typeface SERIF = new Typeface(NORMAL);
    public static final Typeface MONOSPACE = new Typeface(NORMAL);

    private final int style;
    private final Font awtFont;

    public Typeface() { this(NORMAL, null); }
    public Typeface(int style) { this(style, null); }
    private Typeface(int style, Font awtFont) {
        this.style = style;
        this.awtFont = awtFont;
    }

    public int getStyle() { return style; }
    Font getAwtFont() { return awtFont; }

    public static Typeface create(Typeface family, int style) {
        Font base = family != null ? family.awtFont : null;
        return new Typeface(style, base != null ? base.deriveFont(style) : null);
    }

    public static Typeface create(String familyName, int style) {
        Font f = (familyName == null || familyName.isEmpty()) ? null : new Font(familyName, style, 14);
        return new Typeface(style, f);
    }

    public static Typeface createFromFile(File file) {
        if (file == null || !file.isFile()) return DEFAULT;
        try {
            return new Typeface(NORMAL, Font.createFont(Font.TRUETYPE_FONT, file));
        } catch (Throwable ignored) {
            return DEFAULT;
        }
    }

    public static Typeface createFromFile(String path) {
        return path == null ? DEFAULT : createFromFile(new File(path));
    }
}
