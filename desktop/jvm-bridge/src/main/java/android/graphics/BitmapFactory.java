package android.graphics;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

public class BitmapFactory {
    public static class Options {
        public boolean inJustDecodeBounds;
        public boolean inMutable;
        public int inSampleSize = 1;
        public Bitmap.Config inPreferredConfig = Bitmap.Config.ARGB_8888;
        public int outWidth = -1;
        public int outHeight = -1;
        public String outMimeType;
    }

    static {
        ImageIO.scanForPlugins();
    }

    public static Bitmap decodeByteArray(byte[] data, int offset, int length) {
        return decodeByteArray(data, offset, length, null);
    }

    public static Bitmap decodeByteArray(byte[] data, int offset, int length, Options opts) {
        if (data == null || length <= 0 || offset < 0 || offset + length > data.length) {
            return null;
        }
        return decodeStream(new ByteArrayInputStream(data, offset, length), null, opts);
    }

    public static Bitmap decodeFile(String pathName) {
        return decodeFile(pathName, null);
    }

    public static Bitmap decodeFile(String pathName, Options opts) {
        if (pathName == null || pathName.isEmpty()) return null;
        try (InputStream is = new java.io.FileInputStream(new File(pathName))) {
            return decodeStream(is, null, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Bitmap decodeStream(InputStream is) {
        return decodeStream(is, null, null);
    }

    public static Bitmap decodeStream(InputStream is, Rect outPadding, Options opts) {
        if (is == null) return null;
        try (ImageInputStream iis = ImageIO.createImageInputStream(is)) {
            if (iis == null) return null;
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                String format = reader.getFormatName();
                if (opts != null) {
                    opts.outWidth = w;
                    opts.outHeight = h;
                    opts.outMimeType = mimeFromFormat(format);
                    if (opts.inJustDecodeBounds) {
                        return null;
                    }
                }
                BufferedImage img = reader.read(0);
                if (img == null) return null;
                Bitmap.Config cfg = (opts != null && opts.inPreferredConfig != null)
                    ? opts.inPreferredConfig
                    : Bitmap.Config.ARGB_8888;
                int sample = (opts != null && opts.inSampleSize > 1) ? opts.inSampleSize : 1;
                int outW = Math.max(1, img.getWidth() / sample);
                int outH = Math.max(1, img.getHeight() / sample);
                boolean needsConvert = sample > 1 || (opts != null && opts.inMutable) || img.getType() != BufferedImage.TYPE_INT_ARGB;
                if (needsConvert) {
                    BufferedImage converted = new BufferedImage(outW, outH, BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g = converted.createGraphics();
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(img, 0, 0, outW, outH, null);
                    g.dispose();
                    img = converted;
                }
                return new Bitmap(img, cfg, opts != null && opts.inMutable);
            } finally {
                reader.dispose();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String mimeFromFormat(String format) {
        if (format == null) return null;
        String f = format.toLowerCase(java.util.Locale.ROOT);
        if (f.contains("jpeg") || f.contains("jpg")) return "image/jpeg";
        if (f.contains("png")) return "image/png";
        if (f.contains("webp")) return "image/webp";
        if (f.contains("gif")) return "image/gif";
        if (f.contains("bmp")) return "image/bmp";
        if (f.contains("avif")) return "image/avif";
        return "image/" + f;
    }
}
