package android.graphics;

public class ColorMatrixColorFilter extends ColorFilter {
    private final ColorMatrix matrix;
    public ColorMatrixColorFilter(ColorMatrix matrix) { this.matrix = matrix; }
    public ColorMatrixColorFilter(float[] array) { this.matrix = new ColorMatrix(array); }
    public void getColorMatrix(ColorMatrix colorMatrix) {
        if (colorMatrix != null && matrix != null) colorMatrix.set(matrix);
    }
}
