package android.graphics;

import java.awt.geom.AffineTransform;

public class Matrix {
    private final AffineTransform transform = new AffineTransform();

    public Matrix() {}

    public Matrix(Matrix src) {
        if (src != null) transform.setTransform(src.transform);
    }

    public void reset() {
        transform.setToIdentity();
    }

    public boolean isIdentity() {
        return transform.isIdentity();
    }

    public void set(Matrix src) {
        if (src == null) reset();
        else transform.setTransform(src.transform);
    }

    public void setTranslate(float dx, float dy) {
        transform.setToTranslation(dx, dy);
    }

    public void setScale(float sx, float sy) {
        transform.setToScale(sx, sy);
    }

    public void setScale(float sx, float sy, float px, float py) {
        transform.setToTranslation(px, py);
        transform.scale(sx, sy);
        transform.translate(-px, -py);
    }

    public void setRotate(float degrees) {
        transform.setToRotation(Math.toRadians(degrees));
    }

    public void setRotate(float degrees, float px, float py) {
        transform.setToRotation(Math.toRadians(degrees), px, py);
    }

    public boolean preTranslate(float dx, float dy) {
        transform.translate(dx, dy);
        return true;
    }

    public boolean preScale(float sx, float sy) {
        transform.scale(sx, sy);
        return true;
    }

    public boolean preRotate(float degrees) {
        transform.rotate(Math.toRadians(degrees));
        return true;
    }

    public boolean postTranslate(float dx, float dy) {
        AffineTransform next = AffineTransform.getTranslateInstance(dx, dy);
        next.concatenate(transform);
        transform.setTransform(next);
        return true;
    }

    public boolean postScale(float sx, float sy) {
        AffineTransform next = AffineTransform.getScaleInstance(sx, sy);
        next.concatenate(transform);
        transform.setTransform(next);
        return true;
    }

    public boolean postScale(float sx, float sy, float px, float py) {
        AffineTransform next = AffineTransform.getTranslateInstance(px, py);
        next.scale(sx, sy);
        next.translate(-px, -py);
        next.concatenate(transform);
        transform.setTransform(next);
        return true;
    }

    public boolean postRotate(float degrees) {
        AffineTransform next = AffineTransform.getRotateInstance(Math.toRadians(degrees));
        next.concatenate(transform);
        transform.setTransform(next);
        return true;
    }

    public boolean postRotate(float degrees, float px, float py) {
        AffineTransform next = AffineTransform.getRotateInstance(Math.toRadians(degrees), px, py);
        next.concatenate(transform);
        transform.setTransform(next);
        return true;
    }

    public boolean postConcat(Matrix other) {
        if (other != null) {
            AffineTransform next = new AffineTransform(other.transform);
            next.concatenate(transform);
            transform.setTransform(next);
        }
        return true;
    }

    public boolean preConcat(Matrix other) {
        if (other != null) transform.concatenate(other.transform);
        return true;
    }

    AffineTransform getAffineTransform() {
        return new AffineTransform(transform);
    }
}
