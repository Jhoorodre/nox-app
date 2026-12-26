package android.icu.text;

import java.util.Locale;

public abstract class Collator {
    public static final int PRIMARY = java.text.Collator.PRIMARY;
    public static final int SECONDARY = java.text.Collator.SECONDARY;
    public static final int TERTIARY = java.text.Collator.TERTIARY;
    public static final int IDENTICAL = java.text.Collator.IDENTICAL;
    public static final int NO_DECOMPOSITION = java.text.Collator.NO_DECOMPOSITION;
    public static final int CANONICAL_DECOMPOSITION = java.text.Collator.CANONICAL_DECOMPOSITION;

    public static Collator getInstance() {
        return getInstance(Locale.getDefault());
    }

    public static Collator getInstance(Locale locale) {
        return new RuleBasedCollator(java.text.Collator.getInstance(locale));
    }

    public abstract int compare(String source, String target);
    public abstract void setStrength(int newStrength);
    public abstract int getStrength();
    public abstract void setDecomposition(int decompositionMode);
    public abstract int getDecomposition();
}
