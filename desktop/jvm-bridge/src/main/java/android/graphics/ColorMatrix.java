package android.graphics;

public class ColorMatrix {
    private final float[] array = new float[20];
    public ColorMatrix() { reset(); }
    public ColorMatrix(float[] src) { set(src); }
    public ColorMatrix(ColorMatrix src) { set(src); }
    public final float[] getArray() { return array; }
    public void reset() {
        java.util.Arrays.fill(array, 0f);
        array[0] = array[6] = array[12] = array[18] = 1f;
    }
    public void set(ColorMatrix src) { System.arraycopy(src.array, 0, array, 0, 20); }
    public void set(float[] src) { if (src != null && src.length >= 20) System.arraycopy(src, 0, array, 0, 20); }
    public void setSaturation(float sat) {
        reset();
        float invSat = 1f - sat;
        float R = 0.213f * invSat, G = 0.715f * invSat, B = 0.072f * invSat;
        array[0] = R + sat; array[1] = G;       array[2] = B;
        array[5] = R;       array[6] = G + sat; array[7] = B;
        array[10] = R;      array[11] = G;      array[12] = B + sat;
    }
}
