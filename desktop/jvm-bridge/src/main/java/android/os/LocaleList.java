package android.os;

import java.util.Locale;

public class LocaleList {
    private static final LocaleList DEFAULT = new LocaleList(Locale.getDefault());
    private final Locale[] locales;

    public LocaleList(Locale... list) {
        this.locales = list != null && list.length > 0 ? list : new Locale[]{Locale.ENGLISH};
    }

    public static LocaleList getDefault() { return DEFAULT; }
    public int size() { return locales.length; }
    public Locale get(int index) { return locales[index]; }
    public boolean isEmpty() { return locales.length == 0; }
}
