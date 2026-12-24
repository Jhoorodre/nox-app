package android.icu.text;

import java.util.Comparator;
import java.util.Locale;

public class Collator implements Comparator<Object> {
    public static final int PRIMARY = java.text.Collator.PRIMARY;
    public static final int SECONDARY = java.text.Collator.SECONDARY;
    public static final int TERTIARY = java.text.Collator.TERTIARY;
    public static final int IDENTICAL = java.text.Collator.IDENTICAL;
    private final java.text.Collator delegate;

    protected Collator(java.text.Collator delegate) {
        this.delegate = delegate;
    }

    public static Collator getInstance() { return new RuleBasedCollator(java.text.Collator.getInstance()); }
    public static Collator getInstance(Locale locale) { return new RuleBasedCollator(java.text.Collator.getInstance(locale)); }
    public void setStrength(int strength) { delegate.setStrength(strength); }
    public int getStrength() { return delegate.getStrength(); }
    public int compare(String source, String target) { return delegate.compare(source, target); }
    @Override public int compare(Object o1, Object o2) { return delegate.compare(String.valueOf(o1), String.valueOf(o2)); }
}
