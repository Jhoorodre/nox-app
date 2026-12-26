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
        byte[] rawBytes;
        try {
            rawBytes = is.readAllBytes();
        } catch (Throwable ignored) {
            return null;
        }
        if (rawBytes.length == 0) return null;
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(rawBytes))) {
            if (iis != null) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
                if (readers.hasNext()) {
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
                        if (img != null) {
                            return toBitmap(img, opts);
                        }
                    } finally {
                        reader.dispose();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // Fallback: decode AVIF/HEIF containers using ffmpeg when system ImageIO lacks a reader.
        if (isAvifOrHeif(rawBytes)) {
            BufferedImage img = decodeViaFfmpeg(rawBytes, "avif");
            if (img != null) {
                if (opts != null) {
                    opts.outWidth = img.getWidth();
                    opts.outHeight = img.getHeight();
                    opts.outMimeType = "image/avif";
                    if (opts.inJustDecodeBounds) return null;
                }
                return toBitmap(img, opts);
            }
        }
        return null;
    }

    private static Bitmap toBitmap(BufferedImage img, Options opts) {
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
    }

    private static boolean isAvifOrHeif(byte[] b) {
        if (b.length < 12) return false;
        if (b[4] != 'f' || b[5] != 't' || b[6] != 'y' || b[7] != 'p') return false;
        String brand = new String(b, 8, 4, java.nio.charset.StandardCharsets.US_ASCII).toLowerCase(java.util.Locale.ROOT);
        return brand.equals("avif") || brand.equals("avis") || brand.equals("mif1") || brand.equals("msf1") || brand.equals("heic");
    }

    private static BufferedImage decodeViaFfmpeg(byte[] rawBytes, String ext) {
        File tmp = null;
        try {
            tmp = File.createTempFile("nox_img_", "." + ext);
            java.nio.file.Files.write(tmp.toPath(), rawBytes);
            ProcessBuilder pb = new ProcessBuilder(
                "ffmpeg", "-hide_banner", "-loglevel", "error",
                "-i", tmp.getAbsolutePath(),
                "-frames:v", "1", "-f", "image2pipe", "-vcodec", "png", "pipe:1"
            );
            Process proc = pb.start();
            byte[] pngBytes = proc.getInputStream().readAllBytes();
            boolean finished = proc.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                return null;
            }
            if (proc.exitValue() == 0 && pngBytes.length > 0) {
                return ImageIO.read(new ByteArrayInputStream(pngBytes));
            }
        } catch (Throwable ignored) {
        } finally {
            if (tmp != null) {
                try { tmp.delete(); } catch (Throwable ignored) {}
            }
        }
        return null;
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
