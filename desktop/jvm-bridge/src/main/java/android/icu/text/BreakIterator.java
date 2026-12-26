package android.icu.text;

import java.text.CharacterIterator;
import java.util.Locale;

public class BreakIterator {
    public static final int DONE = java.text.BreakIterator.DONE;
    public static final int WORD_NONE = 0;
    public static final int WORD_NUMBER = 100;
    public static final int WORD_LETTER = 200;

    private final java.text.BreakIterator delegate;
    private final boolean isWord;
    private String textCache = "";
    private int lastPos = 0;

    private BreakIterator(java.text.BreakIterator delegate, boolean isWord) {
        this.delegate = delegate;
        this.isWord = isWord;
    }

    public static BreakIterator getWordInstance() {
        return new BreakIterator(java.text.BreakIterator.getWordInstance(Locale.getDefault()), true);
    }

    public static BreakIterator getWordInstance(Locale locale) {
        return new BreakIterator(java.text.BreakIterator.getWordInstance(locale), true);
    }

    public static BreakIterator getCharacterInstance() {
        return new BreakIterator(java.text.BreakIterator.getCharacterInstance(Locale.getDefault()), false);
    }

    public static BreakIterator getCharacterInstance(Locale locale) {
        return new BreakIterator(java.text.BreakIterator.getCharacterInstance(locale), false);
    }

    public void setText(CharacterIterator newText) {
        delegate.setText(newText);
        if (newText == null) {
            textCache = "";
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = newText.getBeginIndex(); i < newText.getEndIndex(); i++) {
                sb.append(newText.setIndex(i));
            }
            newText.setIndex(newText.getBeginIndex());
            textCache = sb.toString();
        }
        lastPos = delegate.first();
    }

    public void setText(String newText) {
        textCache = newText == null ? "" : newText;
        delegate.setText(textCache);
        lastPos = delegate.first();
    }

    public int first() {
        lastPos = delegate.first();
        return lastPos;
    }

    public int next() {
        int cur = delegate.current();
        int nxt = delegate.next();
        lastPos = cur;
        return nxt;
    }

    public int current() {
        return delegate.current();
    }

    public int getRuleStatus() {
        if (!isWord) return WORD_NONE;
        int cur = delegate.current();
        if (cur <= lastPos || lastPos < 0 || cur > textCache.length()) return WORD_NONE;
        String seg = textCache.substring(lastPos, cur);
        for (int i = 0; i < seg.length(); i++) {
            char c = seg.charAt(i);
            if (Character.isLetter(c)) return WORD_LETTER;
            if (Character.isDigit(c)) return WORD_NUMBER;
        }
        return WORD_NONE;
    }
}
