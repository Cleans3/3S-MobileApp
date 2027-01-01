package shelftap.desktop.ui;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;

import java.util.Map;

/** Draws a text as a QR code (zxing-core encoder) into a JavaFX {@link WritableImage}. */
public final class QrImage {
    /** Empty modules around the code (the QR standard asks for 4). */
    public static final int QUIET_ZONE = 4;

    private QrImage() {
    }

    /** The QR modules of {@code text}, {@code [row][column]}, true = dark, without the quiet zone. */
    public static boolean[][] modules(String text) {
        if (text == null || text.isEmpty()) {
            throw new IllegalArgumentException("Không có nội dung để tạo mã QR.");
        }
        try {
            BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
                    Map.of(EncodeHintType.MARGIN, 0, EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M));
            boolean[][] out = new boolean[m.getHeight()][m.getWidth()];
            for (int y = 0; y < m.getHeight(); y++) {
                for (int x = 0; x < m.getWidth(); x++) {
                    out[y][x] = m.get(x, y);
                }
            }
            return out;
        } catch (WriterException e) {
            throw new IllegalArgumentException("Không tạo được mã QR: " + e.getMessage(), e);
        }
    }

    /** A black-on-white image with {@code scale} pixels per module and the quiet zone around it. */
    public static WritableImage render(String text, int scale) {
        boolean[][] modules = modules(text);
        int n = modules.length + 2 * QUIET_ZONE;
        int size = n * scale;
        WritableImage img = new WritableImage(size, size);
        PixelWriter w = img.getPixelWriter();
        int black = argb(Color.BLACK);
        int white = argb(Color.WHITE);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int my = y / scale - QUIET_ZONE;
                int mx = x / scale - QUIET_ZONE;
                boolean dark = my >= 0 && mx >= 0 && my < modules.length && mx < modules.length && modules[my][mx];
                w.setArgb(x, y, dark ? black : white);
            }
        }
        return img;
    }

    private static int argb(Color c) {
        return 0xFF000000 | ((int) Math.round(c.getRed() * 255) << 16) | ((int) Math.round(c.getGreen() * 255) << 8)
                | (int) Math.round(c.getBlue() * 255);
    }
}
