package android.icu.text;

import java.text.Normalizer;
import java.util.Locale;

public class Normalizer2 {
    private static final Normalizer2 NFKC_CF = new Normalizer2(Normalizer.Form.NFKC, true);
    private static final Normalizer2 NFC = new Normalizer2(Normalizer.Form.NFC, false);
    private static final Normalizer2 NFD = new Normalizer2(Normalizer.Form.NFD, false);
    private static final Normalizer2 NFKC = new Normalizer2(Normalizer.Form.NFKC, false);

    private final Normalizer.Form form;
    private final boolean caseFold;

    private Normalizer2(Normalizer.Form form, boolean caseFold) {
        this.form = form;
        this.caseFold = caseFold;
    }

    public static Normalizer2 getNFKCCasefoldInstance() { return NFKC_CF; }
    public static Normalizer2 getNFCInstance() { return NFC; }
    public static Normalizer2 getNFDInstance() { return NFD; }
    public static Normalizer2 getNFKCInstance() { return NFKC; }

    public String normalize(CharSequence src) {
        if (src == null) return "";
        String norm = Normalizer.normalize(src, form);
        return caseFold ? norm.toLowerCase(Locale.ROOT) : norm;
    }
}
