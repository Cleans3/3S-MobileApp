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
    /** Input checks before decoding (validation, teacher's requirement 1): file size and source resolution. */
    public static final long MAX_INPUT_BYTES = 10L * 1024 * 1024;
    public static final int MIN_SOURCE_SIDE = 64;
    public static final long MAX_SOURCE_PIXELS = 40_000_000L;

    private static final float[] QUALITIES = {0.85f, 0.75f, 0.65f, 0.55f, 0.45f, 0.35f, 0.25f};

    private PhotoResizer() {
    }

    /** Reads {@code file} and returns a JPEG of at most {@link #MAX_BYTES}. */
    public static byte[] toCardJpeg(Path file) throws IOException {
        long size = java.nio.file.Files.size(file);
        if (size == 0) {
            throw new IOException("Tệp ảnh " + file.getFileName() + " rỗng.");
        }
        if (size > MAX_INPUT_BYTES) {
            throw new IOException("Tệp ảnh " + file.getFileName() + " quá lớn (" + (size / 1024) + " KB), tối đa "
                    + (MAX_INPUT_BYTES / 1024 / 1024) + " MB.");
        }
        byte[] head = new byte[12];
        try (java.io.InputStream in = java.nio.file.Files.newInputStream(file)) {
            int n = in.readNBytes(head, 0, head.length);
            if (!isKnownImage(head, n)) {
                throw new IOException("Tệp " + file.getFileName() + " không phải ảnh JPEG, PNG, BMP hoặc GIF (kiểm tra theo nội dung, không theo đuôi tệp).");
            }
        }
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
        if (Math.min(img.getWidth(), img.getHeight()) < MIN_SOURCE_SIDE) {
            throw new IllegalArgumentException("Ảnh quá nhỏ (" + img.getWidth() + "×" + img.getHeight()
                    + " px): cạnh ngắn phải từ " + MIN_SOURCE_SIDE + " px để nhận diện được khuôn mặt.");
        }
        if ((long) img.getWidth() * img.getHeight() > MAX_SOURCE_PIXELS) {
            throw new IllegalArgumentException("Ảnh quá lớn (" + img.getWidth() + "×" + img.getHeight() + " px).");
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

    /** True if the first bytes are a JPEG, PNG, BMP or GIF signature. */
    static boolean isKnownImage(byte[] h, int n) {
        boolean jpeg = n >= 3 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF;
        boolean png = n >= 8 && (h[0] & 0xFF) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G';
        boolean bmp = n >= 2 && h[0] == 'B' && h[1] == 'M';
        boolean gif = n >= 4 && h[0] == 'G' && h[1] == 'I' && h[2] == 'F' && h[3] == '8';
        return jpeg || png || bmp || gif;
    }

    /**
     * Checks a JPEG right before it is written to the card (validation): not empty, at most {@link #MAX_BYTES}, starts
     * with SOI {@code FF D8} and ends with EOI {@code FF D9} (zero-padding on the card relies on the non-zero EOI).
     */
    public static void requireCardJpeg(byte[] jpeg) {
        if (jpeg.length == 0) {
            throw new IllegalArgumentException("Ảnh rỗng.");
        }
        if (jpeg.length > MAX_BYTES) {
            throw new IllegalArgumentException("Ảnh quá lớn cho thẻ: " + jpeg.length + " byte, tối đa " + MAX_BYTES + ".");
        }
        int n = jpeg.length;
        if (n < 4 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8 || (jpeg[n - 2] & 0xFF) != 0xFF
                || (jpeg[n - 1] & 0xFF) != 0xD9) {
            throw new IllegalArgumentException("Dữ liệu ảnh không phải JPEG hợp lệ (thiếu SOI/EOI).");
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
