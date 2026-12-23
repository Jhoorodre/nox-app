package android.text;

import android.graphics.Canvas;

public class StaticLayout extends Layout {
    public StaticLayout(CharSequence source, TextPaint paint, int width, Alignment align, float spacingmult, float spacingadd, boolean includepad) {}
    public static final class Builder {
        public static Builder obtain(CharSequence source, int start, int end, TextPaint paint, int width) { return new Builder(); }
        public Builder setAlignment(Alignment alignment) { return this; }
        public Builder setLineSpacing(float spacingAdd, float spacingMult) { return this; }
        public Builder setIncludePad(boolean includePad) { return this; }
        public StaticLayout build() { return new StaticLayout("", new TextPaint(), 0, Alignment.ALIGN_NORMAL, 1f, 0f, false); }
    }
    @Override public void draw(Canvas canvas) {}
}
