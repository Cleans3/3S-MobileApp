package shelftap.desktop.card;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The APDU framing of CardService against a scripted card, so it is checked without an applet that has the command. */
class ApduCardServiceTest {
    private static final HexFormat HEX = HexFormat.of();

    private static final class Scripted extends ApduCardService {
        final List<byte[]> sent = new ArrayList<>();
        final Function<byte[], byte[]> card;

        Scripted(Function<byte[], byte[]> card) {
            this.card = card;
        }

        @Override
        protected byte[] transmit(byte[] command) {
            sent.add(command.clone());
            return card.apply(command);
        }

        @Override
        protected void select() {
        }

        @Override
        public boolean isPresent() {
            return true;
        }
    }

    private static byte[] withSw(byte[] data, int sw) {
        byte[] out = Arrays.copyOf(data, data.length + 2);
        out[data.length] = (byte) (sw >> 8);
        out[data.length + 1] = (byte) sw;
        return out;
    }

    @Test
    void authenticatePinIsTwoApdusLikeC7WithInsSixtyFour() {
        byte[] nonce = new byte[32];
        for (int i = 0; i < 32; i++) {
            nonce[i] = (byte) (0xA0 + i);
        }
        byte[] part1 = new byte[128];
        byte[] part2 = new byte[128];
        Arrays.fill(part1, (byte) 1);
        Arrays.fill(part2, (byte) 2);
        Scripted card = new Scripted(cmd -> withSw(cmd[2] == 0 ? part1 : part2, 0x9000));

        byte[] sig = card.authenticatePin(nonce);

        assertEquals(2, card.sent.size());
        // 80 64 00 00 20 <nonce> 80   then   80 64 01 00 80
        assertEquals("80640000" + "20" + HEX.formatHex(nonce) + "80", HEX.formatHex(card.sent.get(0)));
        assertEquals("8064010080", HEX.formatHex(card.sent.get(1)));
        assertEquals(256, sig.length);
        assertArrayEquals(part1, Arrays.copyOfRange(sig, 0, 128));
        assertArrayEquals(part2, Arrays.copyOfRange(sig, 128, 256));
        assertEquals(0x64, Apdu.INS_AUTHENTICATE_PIN);
    }

    @Test
    void anAppletWithoutTheCommandGivesAClearErrorAfterOneApdu() {
        Scripted card = new Scripted(cmd -> withSw(new byte[0], 0x6D00));

        CardException e = assertThrows(CardException.class, () -> card.authenticatePin(new byte[32]));

        assertEquals(0x6D00, e.sw());
        assertEquals(ApduCardService.UNSUPPORTED_AUTHENTICATE_PIN, e.getMessage());
        assertTrue(e.getMessage().contains("AUTHENTICATE_PIN"));
        assertEquals(1, card.sent.size(), "no second part is asked for after the refusal");
    }

    @Test
    void theCardsRefusalWithoutPinPassesThroughAs6982() {
        Scripted card = new Scripted(cmd -> withSw(new byte[0], 0x6982));

        assertEquals(0x6982, assertThrows(CardException.class, () -> card.authenticatePin(new byte[32])).sw());
        assertEquals(1, card.sent.size());
    }

    @Test
    void aWrongSizedNonceNeverReachesTheCard() {
        Scripted card = new Scripted(cmd -> withSw(new byte[0], 0x9000));

        assertThrows(IllegalArgumentException.class, () -> card.authenticatePin(new byte[31]));
        assertTrue(card.sent.isEmpty());
    }
}
