package shelftap.desktop.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PhotoResizerTest {

    /** Random noise: the worst case for JPEG, so the resizer has to drop both quality and size. */
    private static BufferedImage noise(int w, int h, int type) {
        BufferedImage img = new BufferedImage(w, h, type);
        Random r = new Random(42);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y, r.nextInt() | 0xFF000000);
            }
        }
        return img;
    }

    @Test
    void largeNoisyImageFitsTheCard() throws IOException {
        byte[] jpeg = PhotoResizer.toCardJpeg(noise(3000, 2000, BufferedImage.TYPE_INT_RGB));
        assertTrue(jpeg.length <= PhotoResizer.MAX_BYTES, "got " + jpeg.length);
        assertTrue(jpeg.length <= 8 * 1024);
        BufferedImage back = ImageIO.read(new ByteArrayInputStream(jpeg));
        assertNotNull(back, "output must be a readable JPEG");
        assertTrue(Math.max(back.getWidth(), back.getHeight()) <= PhotoResizer.START_SIDE);
        // aspect ratio kept (3:2)
        assertTrue(Math.abs((double) back.getWidth() / back.getHeight() - 1.5) < 0.05);
    }

    @Test
    void transparentPngFromFileIsConverted(@TempDir Path dir) throws IOException {
        Path png = dir.resolve("photo.png");
        ImageIO.write(noise(1200, 1600, BufferedImage.TYPE_INT_ARGB), "png", png.toFile());
        assertTrue(Files.size(png) > PhotoResizer.MAX_BYTES);
        byte[] jpeg = PhotoResizer.toCardJpeg(png);
        assertTrue(jpeg.length <= PhotoResizer.MAX_BYTES);
        assertNotNull(ImageIO.read(new ByteArrayInputStream(jpeg)));
    }

    @Test
    void smallImageIsNotEnlarged() throws IOException {
        byte[] jpeg = PhotoResizer.toCardJpeg(noise(100, 80, BufferedImage.TYPE_INT_RGB));
        BufferedImage back = ImageIO.read(new ByteArrayInputStream(jpeg));
        assertTrue(back.getWidth() == 100 && back.getHeight() == 80);
    }

    @Test
    void anImageTooSmallToShowAFaceIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> PhotoResizer.toCardJpeg(noise(40, 30, BufferedImage.TYPE_INT_RGB)));
        assertTrue(e.getMessage().contains("quá nhỏ"));
    }

    @Test
    void aCardJpegMustStartWithSoiAndEndWithEoi() {
        PhotoResizer.requireCardJpeg(PhotoResizer.toCardJpeg(noise(100, 80, BufferedImage.TYPE_INT_RGB)));
        assertThrows(IllegalArgumentException.class, () -> PhotoResizer.requireCardJpeg(new byte[] {1, 2, 3, 4}));
        assertThrows(IllegalArgumentException.class, () -> PhotoResizer.requireCardJpeg(new byte[PhotoResizer.MAX_BYTES + 1]));
    }

    @Test
    void notAnImageFailsClearly(@TempDir Path dir) throws IOException {
        Path txt = dir.resolve("not-a-photo.jpg");
        Files.writeString(txt, "hello");
        IOException e = assertThrows(IOException.class, () -> PhotoResizer.toCardJpeg(txt));
        assertTrue(e.getMessage().contains("không phải ảnh"), e.getMessage());
    }
}
