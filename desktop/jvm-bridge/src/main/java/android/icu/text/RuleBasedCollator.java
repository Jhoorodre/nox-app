package android.icu.text;

public class RuleBasedCollator extends Collator {
    final java.text.Collator delegate;
    private boolean caseLevel = false;

    public RuleBasedCollator(java.text.Collator delegate) {
        this.delegate = delegate;
    }

    public void setCaseLevel(boolean flag) {
        this.caseLevel = flag;
    }

    public boolean isCaseLevel() {
        return this.caseLevel;
    }

    @Override
    public int compare(String source, String target) {
        return delegate.compare(source, target);
    }

    @Override
    public void setStrength(int newStrength) {
        int mapped = switch (newStrength) {
            case PRIMARY -> java.text.Collator.PRIMARY;
            case SECONDARY -> java.text.Collator.SECONDARY;
            case TERTIARY -> java.text.Collator.TERTIARY;
            default -> java.text.Collator.IDENTICAL;
        };
        delegate.setStrength(mapped);
    }

    @Override
    public int getStrength() {
        return delegate.getStrength();
    }

    @Override
    public void setDecomposition(int decompositionMode) {
        delegate.setDecomposition(decompositionMode == NO_DECOMPOSITION
                ? java.text.Collator.NO_DECOMPOSITION
                : java.text.Collator.CANONICAL_DECOMPOSITION);
    }

    @Override
    public int getDecomposition() {
        return delegate.getDecomposition();
    }
}
