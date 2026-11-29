package shelftap.desktop.card;

import java.util.Arrays;

/** ISO/IEC 7816-4 padding as card-spec §5.1 uses it for profile and photo: 80, then 00 up to a multiple of 16. */
public final class Padding {
    public static final int BLOCK = 16;

    private Padding() {
    }

    /** Always adds at least one byte (80), so a 16-byte input becomes 32 bytes. */
    public static byte[] pad(byte[] data) {
        byte[] out = Arrays.copyOf(data, (data.length / BLOCK + 1) * BLOCK);
        out[data.length] = (byte) 0x80;
        return out;
    }

    public static byte[] unpad(byte[] padded) {
        int i = padded.length - 1;
        while (i >= 0 && padded[i] == 0) {
            i--;
        }
        if (i < 0 || padded[i] != (byte) 0x80 || padded.length - i > BLOCK) {
            throw new CardException(CardException.NO_SW, "Dữ liệu trên thẻ có phần đệm (padding) không hợp lệ");
        }
        return Arrays.copyOf(padded, i);
    }
}
