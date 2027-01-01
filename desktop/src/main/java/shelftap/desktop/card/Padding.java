package shelftap.desktop.card;

import java.util.Arrays;

/** Fixed zero padding as card-spec v2 §5.1 uses it for profile and photo: 00 bytes up to a multiple of 16. */
public final class Padding {
    public static final int BLOCK = 16;

    private Padding() {
    }

    /** Zero-pads {@code data} to the next multiple of 16 (minimum 16); multiples of 16 are unchanged. */
    public static byte[] pad(byte[] data) {
        int len = data.length == 0 ? BLOCK : ((data.length + BLOCK - 1) / BLOCK) * BLOCK;
        return Arrays.copyOf(data, len);
    }

    /** Strips trailing 0x00 bytes (safe for profile TLV tags 01..07 and JPEGs ending with FF D9). */
    public static byte[] unpad(byte[] padded) {
        int i = padded.length;
        while (i > 0 && padded[i - 1] == 0) {
            i--;
        }
        return Arrays.copyOf(padded, i);
    }
}
