package shelftap.desktop.card;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Tests for fixed zero-padding (card-spec v2 §5.1) across boundary lengths 0, 15, 16, 17. */
class PaddingTest {
    private static byte[] nonZeroBytes(int len) {
        byte[] b = new byte[len];
        for (int i = 0; i < len; i++) {
            b[i] = (byte) ((i % 250) + 1);
        }
        return b;
    }

    @Test
    void length0PadsTo16ZerosAndUnpadsToEmpty() {
        byte[] padded = Padding.pad(new byte[0]);
        assertEquals(16, padded.length);
        assertArrayEquals(new byte[16], padded);
        assertArrayEquals(new byte[0], Padding.unpad(padded));
    }

    @Test
    void length15PadsWithOneZeroTo16AndRoundTrips() {
        byte[] data = nonZeroBytes(15);
        byte[] padded = Padding.pad(data);
        assertEquals(16, padded.length);
        assertEquals(0, padded[15]);
        assertArrayEquals(data, Padding.unpad(padded));
    }

    @Test
    void length16IsUnchangedAndRoundTrips() {
        byte[] data = nonZeroBytes(16);
        byte[] padded = Padding.pad(data);
        assertEquals(16, padded.length);
        assertArrayEquals(data, padded);
        assertArrayEquals(data, Padding.unpad(padded));
    }

    @Test
    void length17PadsTo32WithFifteenZerosAndRoundTrips() {
        byte[] data = nonZeroBytes(17);
        byte[] padded = Padding.pad(data);
        assertEquals(32, padded.length);
        assertArrayEquals(new byte[15], Arrays.copyOfRange(padded, 17, 32));
        assertArrayEquals(data, Padding.unpad(padded));
    }

    @Test
    void jpegEndingWithFfD9RoundTripsSafely() {
        byte[] jpeg = new byte[35];
        jpeg[0] = (byte) 0xFF;
        jpeg[1] = (byte) 0xD8;
        jpeg[33] = (byte) 0xFF;
        jpeg[34] = (byte) 0xD9;
        byte[] padded = Padding.pad(jpeg);
        assertEquals(48, padded.length);
        assertArrayEquals(jpeg, Padding.unpad(padded));
    }
}
