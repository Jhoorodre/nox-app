package android.icu.text;

import java.text.CharacterIterator;

public abstract class SearchIterator {
    public static final int DONE = -1;

    protected CharacterIterator targetText;
    protected int matchLength = 0;
    private int matchStart = DONE;
    private boolean overlapping = false;

    protected SearchIterator(CharacterIterator target) {
        this.targetText = target;
    }

    public void setOverlapping(boolean allowOverlap) {
        this.overlapping = allowOverlap;
    }

    public boolean isOverlapping() {
        return this.overlapping;
    }

    public void setTarget(CharacterIterator text) {
        this.targetText = text;
        reset();
    }

    public CharacterIterator getTarget() {
        return this.targetText;
    }

    public int getMatchStart() {
        return this.matchStart;
    }

    protected void setMatchStart(int position) {
        this.matchStart = position;
    }

    public int getMatchLength() {
        return this.matchLength;
    }

    protected void setMatchLength(int length) {
        this.matchLength = length;
    }

    public String getMatchedText() {
        if (matchStart == DONE || matchLength <= 0 || targetText == null) return "";
        StringBuilder sb = new StringBuilder(matchLength);
        char saved = targetText.current();
        int savedIdx = targetText.getIndex();
        for (int i = 0; i < matchLength; i++) {
            char c = targetText.setIndex(matchStart + i);
            if (c == CharacterIterator.DONE) break;
            sb.append(c);
        }
        targetText.setIndex(savedIdx);
        return sb.toString();
    }

    public void reset() {
        matchStart = DONE;
        matchLength = 0;
    }

    public int first() {
        setMatchStart(DONE);
        setMatchLength(0);
        return handleNext(targetText == null ? 0 : targetText.getBeginIndex());
    }

    public int next() {
        int start = getMatchStart();
        if (start == DONE) return first();
        int step = overlapping ? start + 1 : start + Math.max(1, getMatchLength());
        return handleNext(step);
    }

    public abstract int getIndex();
    protected abstract int handleNext(int start);
}
