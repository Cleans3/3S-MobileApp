package shelftap.desktop.util;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Iterator;

/**
 * Turns any image ImageIO can read into a JPEG small enough for the card: at most {@link #MAX_BYTES} (8 KB, and
 * within the card's 8191-byte photo limit). Starts at {@link #START_SIDE} px on the longer side and lowers the JPEG
 * quality step by step; if the lowest quality is still too big, shrinks the picture and tries again, down to
 * {@link #MIN_SIDE} px. Transparency is flattened onto white.
 */
public final class PhotoResizer {
    /** 8 KB, minus one byte: the card's photo store takes at most 8191 bytes (ApduCardService.MAX_PHOTO). */
    public static final int MAX_BYTES = 8191;
    public static final int START_SIDE = 320;
    public static final int MIN_SIDE = 48;

    private static final float[] QUALITIES = {0.85f, 0.75f, 0.65f, 0.55f, 0.45f, 0.35f, 0.25f};

    private PhotoResizer() {
    }

    /** Reads {@code file} and returns a JPEG of at most {@link #MAX_BYTES}. */
    public static byte[] toCardJpeg(Path file) throws IOException {
        BufferedImage img;
        try {
            img = ImageIO.read(file.toFile());
        } catch (IOException e) {
            throw new IOException("Không đọc được ảnh " + file.getFileName() + ": " + e.getMessage(), e);
        }
        if (img == null) {
            throw new IOException("Không đọc được ảnh " + file.getFileName() + ": định dạng không được hỗ trợ (dùng JPEG, PNG, BMP hoặc GIF).");
        }
        return toCardJpeg(img);
    }

    /** Reads encoded image bytes (JPEG, PNG...) and returns a JPEG of at most {@link #MAX_BYTES}. */
    public static byte[] toCardJpeg(byte[] encoded) throws IOException {
        BufferedImage img = ImageIO.read(new java.io.ByteArrayInputStream(encoded));
        if (img == null) {
            throw new IOException("Không đọc được ảnh: định dạng không được hỗ trợ.");
        }
        return toCardJpeg(img);
    }

    /** Scales and compresses {@code img} into a JPEG of at most {@link #MAX_BYTES}. */
    public static byte[] toCardJpeg(BufferedImage img) {
        if (img.getWidth() <= 0 || img.getHeight() <= 0) {
            throw new IllegalArgumentException("Ảnh rỗng.");
        }
        int longer = Math.max(img.getWidth(), img.getHeight());
        int side = Math.min(START_SIDE, longer);
        while (true) {
            BufferedImage scaled = scale(img, side);
            for (float q : QUALITIES) {
                byte[] jpeg = encode(scaled, q);
                if (jpeg.length <= MAX_BYTES) {
                    return jpeg;
                }
            }
            if (side <= MIN_SIDE) {
                throw new IllegalArgumentException("Không thể nén ảnh xuống dưới " + MAX_BYTES
                        + " byte, kể cả ở kích thước " + MIN_SIDE + " px. Hãy chọn ảnh khác.");
            }
            side = Math.max(MIN_SIDE, (int) (side * 0.8));
        }
    }

    /** RGB copy whose longer side is {@code side} px (never enlarges), on a white background. */
    static BufferedImage scale(BufferedImage src, int side) {
        int w = src.getWidth();
        int h = src.getHeight();
        double f = Math.min(1.0, (double) side / Math.max(w, h));
        int nw = Math.max(1, (int) Math.round(w * f));
        int nh = Math.max(1, (int) Math.round(h * f));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, nw, nh);
            g.drawImage(src, 0, 0, nw, nh, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    static byte[] encode(BufferedImage img, float quality) {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new IllegalStateException("Máy không có bộ ghi JPEG.");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            ImageWriteParam p = writer.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(quality);
            writer.write(null, new IIOImage(img, null, null), p);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }
}
