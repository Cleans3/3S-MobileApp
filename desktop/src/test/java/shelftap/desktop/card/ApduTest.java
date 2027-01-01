package shelftap.desktop.card;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApduTest {

    @Test
    void commandLayouts() {
        assertArrayEquals(new byte[]{(byte) 0x80, 0x50, 0, 0, 13}, Apdu.command(0x50, 0, 0, 13));
        assertArrayEquals(new byte[]{(byte) 0x80, 0x20, 0, 0, 2, 'a', 'b'}, Apdu.command(0x20, 0, 0, new byte[]{'a', 'b'}));
        assertArrayEquals(new byte[]{(byte) 0x80, 0x60, 0, 0, 1, 7, (byte) 128}, Apdu.command(0x60, 0, 0, new byte[]{7}, 128));
        assertArrayEquals(new byte[]{(byte) 0x80, 0x44, 0x01, (byte) 0xE0, 0}, Apdu.command(0x44, 1, 0xE0, 256));
        assertArrayEquals(new byte[]{0, (byte) 0xA4, 4, 0, 10, (byte) 0xF0, 0x53, 0x48, 0x45, 0x4C, 0x46, 0x54, 0x41, 0x50, 1},
                Apdu.select());
    }

    @Test
    void responseSplitsDataAndSw() {
        Apdu.Response r = Apdu.Response.parse(new byte[]{1, 2, (byte) 0x90, 0});
        assertTrue(r.ok());
        assertArrayEquals(new byte[]{1, 2}, r.require());
        Apdu.Response err = Apdu.Response.parse(new byte[]{0x6A, (byte) 0x88});
        assertEquals(0x6A88, err.sw());
        CardException e = assertThrows(CardException.class, err::require);
        assertEquals(0x6A88, e.sw());
        assertEquals("Thẻ chưa có hồ sơ", e.getMessage());
        assertThrows(CardException.class, () -> Apdu.Response.parse(new byte[]{0x01}));
    }

    @Test
    void pinStatusWords() {
        assertEquals(PinResult.ok(), Apdu.pinResult(0x9000));
        assertEquals(PinResult.wrong(2), Apdu.pinResult(0x63C2));
        assertEquals(PinResult.wrong(1), Apdu.pinResult(0x63C1));
        assertEquals(PinResult.blocked(), Apdu.pinResult(0x63C0));
        assertEquals(PinResult.blocked(), Apdu.pinResult(0x6983));
        assertEquals(0x6985, assertThrows(CardException.class, () -> Apdu.pinResult(0x6985)).sw());
        assertEquals("Sai PIN, còn 2 lần", PinResult.wrong(2).message());
    }

    @Test
    void vietnameseMessages() {
        assertEquals("Sai PIN, còn 1 lần", new CardException(0x63C1).getMessage());
        assertEquals("Thẻ bị khóa, vui lòng gặp thủ thư", new CardException(0x6983).getMessage());
        assertTrue(new CardException(0x6985).getMessage().startsWith("Trạng thái thẻ"));
        assertEquals("Lỗi thẻ không xác định (SW 6F00)", new CardException(0x6F00).getMessage());
    }

    @Test
    void pinFormatIsCheckedBeforeSending() {
        assertArrayEquals("482913".getBytes(), Apdu.pinBytes("482913"));
        for (String bad : new String[]{null, "", "48291", "4829134", "48291a", "４８２９１３"}) {
            assertEquals(0x6A80, assertThrows(CardException.class, () -> Apdu.pinBytes(bad)).sw());
        }
    }

    @Test
    void paddingRoundTrip() {
        for (int n : new int[]{0, 1, 15, 16, 17, 8191}) {
            byte[] data = new byte[n];
            java.util.Arrays.fill(data, (byte) 0x80); // worst case: data ends in 80 bytes and zeros
            byte[] padded = Padding.pad(data);
            assertEquals(0, padded.length % 16);
            assertTrue(padded.length >= n && padded.length >= 16);
            assertArrayEquals(data, Padding.unpad(padded));
        }
    }
}
