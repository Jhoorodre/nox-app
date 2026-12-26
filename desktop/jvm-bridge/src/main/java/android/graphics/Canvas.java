package android.graphics;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.Deque;

public class Canvas {
    private static final class SavedState {
        final AffineTransform transform;
        final Shape clip;
        SavedState(AffineTransform transform, Shape clip) {
            this.transform = transform;
            this.clip = clip;
        }
    }

    private Bitmap targetBitmap;
    private Graphics2D g2d;
    private final Deque<SavedState> states = new ArrayDeque<>();

    public Canvas() {}

    public Canvas(Bitmap bitmap) {
        setBitmap(bitmap);
    }

    public void setBitmap(Bitmap bitmap) {
        if (this.g2d != null) {
            this.g2d.dispose();
            this.g2d = null;
        }
        this.targetBitmap = bitmap;
        this.states.clear();
        if (bitmap != null && bitmap.getBufferedImage() != null) {
            Graphics2D g = bitmap.getBufferedImage().createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            this.g2d = g;
        }
    }

    public int getWidth() { return targetBitmap != null ? targetBitmap.getWidth() : 0; }
    public int getHeight() { return targetBitmap != null ? targetBitmap.getHeight() : 0; }

    public int save() {
        if (g2d == null) return 0;
        states.push(new SavedState(new AffineTransform(g2d.getTransform()), g2d.getClip()));
        return states.size();
    }

    public void restore() {
        if (g2d == null || states.isEmpty()) return;
        SavedState st = states.pop();
        g2d.setTransform(st.transform);
        g2d.setClip(st.clip);
    }

    public void restoreToCount(int saveCount) {
        while (states.size() > saveCount && !states.isEmpty()) {
            restore();
        }
    }

    public void translate(float dx, float dy) {
        if (g2d != null) g2d.translate(dx, dy);
    }

    public void scale(float sx, float sy) {
        if (g2d != null) g2d.scale(sx, sy);
    }

    public void scale(float sx, float sy, float px, float py) {
        if (g2d != null) {
            g2d.translate(px, py);
            g2d.scale(sx, sy);
            g2d.translate(-px, -py);
        }
    }

    public void rotate(float degrees) {
        if (g2d != null) g2d.rotate(Math.toRadians(degrees));
    }

    public void rotate(float degrees, float px, float py) {
        if (g2d != null) g2d.rotate(Math.toRadians(degrees), px, py);
    }

    public boolean clipRect(int left, int top, int right, int bottom) {
        if (g2d == null) return false;
        g2d.clipRect(left, top, Math.max(0, right - left), Math.max(0, bottom - top));
        return true;
    }

    public boolean clipRect(float left, float top, float right, float bottom) {
        if (g2d == null) return false;
        g2d.clip(new java.awt.geom.Rectangle2D.Float(left, top, Math.max(0f, right - left), Math.max(0f, bottom - top)));
        return true;
    }

    public boolean clipRect(Rect rect) {
        return rect != null && clipRect(rect.left, rect.top, rect.right, rect.bottom);
    }

    public void drawColor(int color) {
        if (g2d == null || targetBitmap == null) return;
        Color prev = g2d.getColor();
        g2d.setColor(new Color(color, true));
        g2d.fillRect(0, 0, targetBitmap.getWidth(), targetBitmap.getHeight());
        g2d.setColor(prev);
    }

    public void drawRect(float left, float top, float right, float bottom, Paint paint) {
        if (g2d == null) return;
        Color prev = g2d.getColor();
        if (paint != null) g2d.setColor(new Color(paint.getColor(), true));
        g2d.fill(new java.awt.geom.Rectangle2D.Float(left, top, Math.max(0f, right - left), Math.max(0f, bottom - top)));
        g2d.setColor(prev);
    }

    public void drawRect(Rect r, Paint paint) {
        if (r != null) drawRect(r.left, r.top, r.right, r.bottom, paint);
    }

    public void drawBitmap(Bitmap bitmap, float left, float top, Paint paint) {
        if (g2d == null || bitmap == null || bitmap.getBufferedImage() == null) return;
        g2d.drawImage(bitmap.getBufferedImage(), Math.round(left), Math.round(top), null);
    }

    public void drawBitmap(Bitmap bitmap, Rect src, Rect dst, Paint paint) {
        if (g2d == null || bitmap == null || bitmap.getBufferedImage() == null || dst == null) return;
        BufferedImage img = bitmap.getBufferedImage();
        int sx1 = src != null ? src.left : 0;
        int sy1 = src != null ? src.top : 0;
        int sx2 = src != null ? src.right : img.getWidth();
        int sy2 = src != null ? src.bottom : img.getHeight();
        g2d.drawImage(img, dst.left, dst.top, dst.right, dst.bottom, sx1, sy1, sx2, sy2, null);
    }

    public void drawBitmap(Bitmap bitmap, Rect src, RectF dst, Paint paint) {
        if (g2d == null || bitmap == null || bitmap.getBufferedImage() == null || dst == null) return;
        drawBitmap(
            bitmap,
            src,
            new Rect(Math.round(dst.left), Math.round(dst.top), Math.round(dst.right), Math.round(dst.bottom)),
            paint
        );
    }

    public void drawBitmap(Bitmap bitmap, Matrix matrix, Paint paint) {
        if (g2d == null || bitmap == null || bitmap.getBufferedImage() == null) return;
        if (matrix == null || matrix.isIdentity()) {
            g2d.drawImage(bitmap.getBufferedImage(), 0, 0, null);
        } else {
            g2d.drawImage(bitmap.getBufferedImage(), matrix.getAffineTransform(), null);
        }
    }

    public void drawText(String text, float x, float y, Paint paint) {
        if (g2d == null || text == null) return;
        Color prev = g2d.getColor();
        if (paint != null) {
            g2d.setColor(new Color(paint.getColor(), true));
            g2d.setFont(g2d.getFont().deriveFont(paint.getTextSize()));
        }
        g2d.drawString(text, x, y);
        g2d.setColor(prev);
    }
}
