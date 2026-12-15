package shelftap.desktop.card;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Short command APDUs (CLA 80, card-spec §5) and response/status-word handling. */
public final class Apdu {
    public static final int CLA = 0x80;
    public static final byte[] AID = {(byte) 0xF0, 0x53, 0x48, 0x45, 0x4C, 0x46, 0x54, 0x41, 0x50, 0x01};

    public static final int INS_ISSUE = 0x10;
    public static final int INS_VERIFY_PIN = 0x20;
    public static final int INS_CHANGE_PIN = 0x22;
    public static final int INS_GET_CHALLENGE = 0x24;
    public static final int INS_ADMIN_AUTH = 0x26;
    public static final int INS_RESET_PIN = 0x28;
    public static final int INS_READ_PROFILE = 0x30;
    public static final int INS_UPDATE_PROFILE = 0x32;
    public static final int INS_PHOTO_BEGIN = 0x40;
    public static final int INS_PHOTO_WRITE = 0x42;
    public static final int INS_PHOTO_READ = 0x44;
    public static final int INS_GET_STATUS = 0x50;
    public static final int INS_AUTHENTICATE = 0x60;
    /** AUTHENTICATE_PIN (contract B3): C7's signature over {@code "PIN1" ‖ cardId ‖ nonce}, only after VERIFY PIN, contact only. */
    public static final int INS_AUTHENTICATE_PIN = 0x64;
    public static final int INS_GET_PUBLIC_KEY = 0x62;

    public static final int SW_OK = 0x9000;
    public static final int SW_PIN_BLOCKED = 0x6983;

    private Apdu() {
    }

    /** SELECT by AID: 00 A4 04 00 Lc AID. */
    public static byte[] select() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{0x00, (byte) 0xA4, 0x04, 0x00, (byte) AID.length});
        out.writeBytes(AID);
        return out.toByteArray();
    }

    /**
     * A short APDU: CLA 80 ‖ INS ‖ P1 ‖ P2 [‖ Lc ‖ data] [‖ Le]. {@code le} is 1–256 or -1 for none
     * (256 is encoded as 00).
     */
    public static byte[] command(int ins, int p1, int p2, byte[] data, int le) {
        if (data != null && data.length > 255) {
            throw new IllegalArgumentException("short APDU data over 255 bytes");
        }
        if (le > 256 || le == 0 || le < -1) {
            throw new IllegalArgumentException("bad Le " + le);
        }
        // Built in one exact-size array (no growable buffer), so a PIN or K_admin in the data leaves exactly one copy
        // that the caller can wipe after sending.
        int lc = data == null ? 0 : data.length;
        byte[] out = new byte[4 + (lc > 0 ? 1 + lc : 0) + (le > 0 ? 1 : 0)];
        out[0] = (byte) CLA;
        out[1] = (byte) ins;
        out[2] = (byte) p1;
        out[3] = (byte) p2;
        int i = 4;
        if (lc > 0) {
            out[i++] = (byte) lc;
            System.arraycopy(data, 0, out, i, lc);
            i += lc;
        }
        if (le > 0) {
            out[i] = (byte) (le == 256 ? 0 : le);
        }
        return out;
    }

    public static byte[] command(int ins, int p1, int p2, byte[] data) {
        return command(ins, p1, p2, data, -1);
    }

    public static byte[] command(int ins, int p1, int p2, int le) {
        return command(ins, p1, p2, null, le);
    }

    /** A card response: data and the trailing two-byte status word. */
    public record Response(byte[] data, int sw) {

        public static Response parse(byte[] raw) {
            if (raw == null || raw.length < 2) {
                throw new CardException(CardException.NO_SW, "Phản hồi từ thẻ quá ngắn");
            }
            int sw = ((raw[raw.length - 2] & 0xFF) << 8) | (raw[raw.length - 1] & 0xFF);
            return new Response(java.util.Arrays.copyOf(raw, raw.length - 2), sw);
        }

        public boolean ok() {
            return sw == SW_OK;
        }

        /** Returns the data on 9000, throws {@link CardException} otherwise. */
        public byte[] require() {
            if (sw != SW_OK) {
                throw new CardException(sw);
            }
            return data;
        }
    }

    /** 9000 → OK, 63Cx → WRONG(x) (or BLOCKED when x is 0), 6983 → BLOCKED; anything else throws. */
    public static PinResult pinResult(int sw) {
        if (sw == SW_OK) {
            return PinResult.ok();
        }
        if ((sw & 0xFFF0) == 0x63C0) {
            int left = sw & 0x0F;
            return left == 0 ? PinResult.blocked() : PinResult.wrong(left);
        }
        if (sw == SW_PIN_BLOCKED) {
            return PinResult.blocked();
        }
        throw new CardException(sw);
    }

    /**
     * The PIN format the card itself enforces (card-spec §3): exactly 6 ASCII digits. Checked before sending so a
     * malformed PIN never reaches the card. Weak-PIN policy (000000, 123456, runs) is not the card's rule and lives
     * in the UI layer.
     */
    public static byte[] pinBytes(String pin) {
        if (pin == null || pin.length() != 6 || !pin.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw new CardException(0x6A80, "PIN phải gồm đúng 6 chữ số");
        }
        return pin.getBytes(StandardCharsets.US_ASCII);
    }
}
