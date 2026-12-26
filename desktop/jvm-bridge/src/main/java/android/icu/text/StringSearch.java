package android.icu.text;

import java.text.CharacterIterator;
import java.text.Normalizer;
import java.text.StringCharacterIterator;

public final class StringSearch extends SearchIterator {
    private String pattern;
    private final RuleBasedCollator collator;
    private String cachedTarget = "";
    private int currentIndex = 0;

    public StringSearch(String pattern, CharacterIterator target, RuleBasedCollator collator) {
        super(target);
        this.pattern = pattern == null ? "" : pattern;
        this.collator = collator;
        rebuildCache();
    }

    public StringSearch(String pattern, String target) {
        this(pattern, new StringCharacterIterator(target == null ? "" : target), (RuleBasedCollator) Collator.getInstance());
    }

    private void rebuildCache() {
        if (targetText == null) {
            cachedTarget = "";
            return;
        }
        StringBuilder sb = new StringBuilder();
        int begin = targetText.getBeginIndex();
        int end = targetText.getEndIndex();
        for (int i = begin; i < end; i++) {
            sb.append(targetText.setIndex(i));
        }
        targetText.setIndex(begin);
        cachedTarget = sb.toString();
    }

    @Override
    public void setTarget(CharacterIterator text) {
        super.setTarget(text);
        rebuildCache();
        currentIndex = 0;
    }

    public void setPattern(String pattern) {
        this.pattern = pattern == null ? "" : pattern;
        reset();
    }

    public String getPattern() {
        return this.pattern;
    }

    @Override
    public int getIndex() {
        return currentIndex;
    }

    @Override
    protected int handleNext(int start) {
        if (pattern.isEmpty() || start > cachedTarget.length()) {
            setMatchStart(DONE);
            setMatchLength(0);
            currentIndex = cachedTarget.length();
            return DONE;
        }
        int strength = collator == null ? Collator.TERTIARY : collator.getStrength();
        boolean ignoreCase = strength <= Collator.SECONDARY;
        boolean ignoreAccents = strength == Collator.PRIMARY;
        String needle = normalizeForMatch(pattern, ignoreCase, ignoreAccents);
        int nLen = pattern.length();
        for (int pos = Math.max(0, start); pos <= cachedTarget.length() - nLen; pos++) {
            String slice = cachedTarget.substring(pos, pos + nLen);
            if (normalizeForMatch(slice, ignoreCase, ignoreAccents).equals(needle)) {
                setMatchStart(pos);
                setMatchLength(nLen);
                currentIndex = pos;
                return pos;
            }
        }
        setMatchStart(DONE);
        setMatchLength(0);
        currentIndex = cachedTarget.length();
        return DONE;
    }

    private static String normalizeForMatch(String s, boolean ignoreCase, boolean ignoreAccents) {
        String out = s;
        if (ignoreAccents) {
            out = Normalizer.normalize(out, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        }
        if (ignoreCase) {
            out = out.toLowerCase(java.util.Locale.ROOT);
        }
        return out;
    }
}
