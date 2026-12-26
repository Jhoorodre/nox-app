package android.graphics;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

public class Bitmap {
    public enum Config {
        ALPHA_8,
        RGB_565,
        ARGB_4444,
        ARGB_8888,
        RGBA_F16,
        HARDWARE
    }

    public enum CompressFormat {
        JPEG,
        PNG,
        WEBP,
        WEBP_LOSSY,
        WEBP_LOSSLESS
    }

    private BufferedImage image;
    private final Config config;
    private final boolean mutable;
    private boolean recycled = false;

    public Bitmap(int w, int h) {
        this(createBuffered(Math.max(1, w), Math.max(1, h), Config.ARGB_8888), Config.ARGB_8888, true);
    }

    Bitmap(BufferedImage image, Config config, boolean mutable) {
        this.image = image != null ? image : createBuffered(1, 1, Config.ARGB_8888);
        this.config = config != null ? config : Config.ARGB_8888;
        this.mutable = mutable;
    }

    private static int imageTypeFor(Config config) {
        if (config == Config.RGB_565) return BufferedImage.TYPE_USHORT_565_RGB;
        if (config == Config.ALPHA_8) return BufferedImage.TYPE_BYTE_GRAY;
        return BufferedImage.TYPE_INT_ARGB;
    }

    private static BufferedImage createBuffered(int w, int h, Config config) {
        return new BufferedImage(Math.max(1, w), Math.max(1, h), imageTypeFor(config));
    }

    public static Bitmap createBitmap(int width, int height, Config config) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("width and height must be > 0");
        }
        Config cfg = config != null ? config : Config.ARGB_8888;
        return new Bitmap(createBuffered(width, height, cfg), cfg, true);
    }

    public static Bitmap createBitmap(Bitmap src) {
        return createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), null, false);
    }

    public static Bitmap createBitmap(Bitmap src, int x, int y, int width, int height) {
        return createBitmap(src, x, y, width, height, null, false);
    }

    public static Bitmap createBitmap(Bitmap src, int x, int y, int width, int height, Matrix m, boolean filter) {
        if (src == null || src.image == null) throw new NullPointerException("src bitmap is null");
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("width and height must be > 0");
        int sx = Math.max(0, Math.min(x, src.getWidth() - 1));
        int sy = Math.max(0, Math.min(y, src.getHeight() - 1));
        int sw = Math.max(1, Math.min(width, src.getWidth() - sx));
        int sh = Math.max(1, Math.min(height, src.getHeight() - sy));
        BufferedImage sub = src.image.getSubimage(sx, sy, sw, sh);
        if (m == null || m.isIdentity()) {
            BufferedImage copy = createBuffered(sw, sh, src.config);
            Graphics2D g = copy.createGraphics();
            g.drawImage(sub, 0, 0, null);
            g.dispose();
            return new Bitmap(copy, src.config, false);
        }
        AffineTransform at = m.getAffineTransform();
        Rectangle2D bounds = at.createTransformedShape(new Rectangle2D.Double(0, 0, sw, sh)).getBounds2D();
        int outW = Math.max(1, (int) Math.round(bounds.getWidth()));
        int outH = Math.max(1, (int) Math.round(bounds.getHeight()));
        BufferedImage dst = createBuffered(outW, outH, Config.ARGB_8888);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION,
            filter ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
        );
        AffineTransform drawTx = AffineTransform.getTranslateInstance(-bounds.getX(), -bounds.getY());
        drawTx.concatenate(at);
        g.drawImage(sub, drawTx, null);
        g.dispose();
        return new Bitmap(dst, Config.ARGB_8888, false);
    }

    public static Bitmap createBitmap(int[] colors, int width, int height, Config config) {
        return createBitmap(colors, 0, width, width, height, config);
    }

    public static Bitmap createBitmap(int[] colors, int offset, int stride, int width, int height, Config config) {
        Bitmap b = createBitmap(width, height, config);
        b.setPixels(colors, offset, stride, 0, 0, width, height);
        return b;
    }

    public static Bitmap createScaledBitmap(Bitmap src, int dstWidth, int dstHeight, boolean filter) {
        if (src == null || src.image == null) throw new NullPointerException("src bitmap is null");
        if (dstWidth <= 0 || dstHeight <= 0) throw new IllegalArgumentException("dstWidth and dstHeight must be > 0");
        BufferedImage dst = createBuffered(dstWidth, dstHeight, src.config);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION,
            filter ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
        );
        g.drawImage(src.image, 0, 0, dstWidth, dstHeight, null);
        g.dispose();
        return new Bitmap(dst, src.config, false);
    }

    public Bitmap copy(Config config, boolean isMutable) {
        Config target = config != null ? config : Config.ARGB_8888;
        BufferedImage dst = createBuffered(getWidth(), getHeight(), target);
        Graphics2D g = dst.createGraphics();
        g.drawImage(image, 0, 0, null);
        g.dispose();
        return new Bitmap(dst, target, isMutable);
    }

    public int getWidth() { return image != null ? image.getWidth() : 0; }
    public int getHeight() { return image != null ? image.getHeight() : 0; }
    public Config getConfig() { return config; }
    public boolean isMutable() { return mutable; }
    public boolean isRecycled() { return recycled; }
    public int getByteCount() { return getWidth() * getHeight() * 4; }
    public int getAllocationByteCount() { return getByteCount(); }

    public int getPixel(int x, int y) {
        if (recycled || image == null) throw new IllegalStateException("Bitmap is recycled");
        return image.getRGB(x, y);
    }

    public void setPixel(int x, int y, int color) {
        if (recycled || image == null) throw new IllegalStateException("Bitmap is recycled");
        image.setRGB(x, y, color);
    }

    public void getPixels(int[] pixels, int offset, int stride, int x, int y, int width, int height) {
        if (recycled || image == null) throw new IllegalStateException("Bitmap is recycled");
        image.getRGB(x, y, width, height, pixels, offset, stride);
    }

    public void setPixels(int[] pixels, int offset, int stride, int x, int y, int width, int height) {
        if (recycled || image == null) throw new IllegalStateException("Bitmap is recycled");
        image.setRGB(x, y, width, height, pixels, offset, stride);
    }

    public void eraseColor(int color) {
        if (recycled || image == null) return;
        Graphics2D g = image.createGraphics();
        g.setColor(new java.awt.Color(color, true));
        g.fillRect(0, 0, getWidth(), getHeight());
        g.dispose();
    }

    public BufferedImage getBufferedImage() {
        return image;
    }

    private BufferedImage toRgbImage() {
        BufferedImage rgb = new BufferedImage(getWidth(), getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, getWidth(), getHeight());
        g.drawImage(image, 0, 0, null);
        g.dispose();
        return rgb;
    }

    public boolean compress(CompressFormat format, int quality, OutputStream stream) {
        if (recycled || image == null || stream == null) return false;
        CompressFormat fmt = format != null ? format : CompressFormat.PNG;
        float q = Math.max(0f, Math.min(1f, quality / 100f));
        try {
            if (fmt == CompressFormat.JPEG) {
                BufferedImage rgb = toRgbImage();
                Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
                if (!writers.hasNext()) return ImageIO.write(rgb, "jpg", stream);
                ImageWriter writer = writers.next();
                try (ImageOutputStream ios = ImageIO.createImageOutputStream(stream)) {
                    writer.setOutput(ios);
                    ImageWriteParam param = writer.getDefaultWriteParam();
                    if (param.canWriteCompressed()) {
                        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                        param.setCompressionQuality(q);
                    }
                    writer.write(null, new IIOImage(rgb, null, null), param);
                    ios.flush();
                } finally {
                    writer.dispose();
                }
                return true;
            }
            if (fmt == CompressFormat.WEBP || fmt == CompressFormat.WEBP_LOSSY || fmt == CompressFormat.WEBP_LOSSLESS) {
                Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("webp");
                if (writers.hasNext()) {
                    ImageWriter writer = writers.next();
                    try (ImageOutputStream ios = ImageIO.createImageOutputStream(stream)) {
                        writer.setOutput(ios);
                        ImageWriteParam param = writer.getDefaultWriteParam();
                        if (param.canWriteCompressed()) {
                            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                            if (fmt == CompressFormat.WEBP_LOSSLESS) {
                                String[] types = param.getCompressionTypes();
                                if (types != null) {
                                    for (String t : types) {
                                        if (t != null && t.toLowerCase().contains("lossless")) {
                                            param.setCompressionType(t);
                                            break;
                                        }
                                    }
                                }
                            } else {
                                param.setCompressionQuality(q);
                            }
                        }
                        writer.write(null, new IIOImage(image, null, null), param);
                        ios.flush();
                        return true;
                    } catch (Throwable ignored) {
                        // Fall through to PNG bytes; browsers and Rust image sniffers detect magic bytes.
                    } finally {
                        writer.dispose();
                    }
                }
                return ImageIO.write(image, "png", stream);
            }
            return ImageIO.write(image, "png", stream);
        } catch (IOException e) {
            return false;
        }
    }

    public void recycle() {
        this.recycled = true;
        this.image = null;
    }
}
