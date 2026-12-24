package android.icu.text;

import java.util.Locale;

public class RuleBasedCollator extends Collator {
    public RuleBasedCollator(String rules) throws java.text.ParseException {
        super(java.text.Collator.getInstance(Locale.ROOT));
    }

    RuleBasedCollator(java.text.Collator delegate) {
        super(delegate != null ? delegate : java.text.Collator.getInstance(Locale.ROOT));
    }

    private boolean numericCollation = false;

    public void setNumericCollation(boolean b) { this.numericCollation = b; }
    public boolean isNumericCollation() { return numericCollation; }
    public Collator freeze() { return this; }
    public boolean isFrozen() { return false; }
}
