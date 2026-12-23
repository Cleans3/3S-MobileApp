package shelftap.desktop.tag;

import javax.smartcardio.Card;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CardTerminal;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;
import javax.smartcardio.TerminalFactory;
import java.util.HexFormat;
import java.util.List;

/**
 * Hardware contactless book-tag reader via {@code javax.smartcardio}: sends PC/SC {@code GET DATA}
 * ({@code FF CA 00 00 00}) to read the tag UID and preserves the exact byte order required by {@code server/API.md}
 * (no byte reversal, formatted as 14 or 16 uppercase hex characters).
 */
public final class PcscTagReader implements TagReader {
    /** PC/SC pseudo-APDU GET DATA (UID): CLA=FF INS=CA P1=00 P2=00 Le=00. */
    static final byte[] GET_UID_APDU = new byte[] {(byte) 0xFF, (byte) 0xCA, 0x00, 0x00, 0x00};

    private static final HexFormat UPPER_HEX = HexFormat.of().withUpperCase();

    private final String readerName;

    /** @param readerName optional reader name substring, or null for the first terminal with a tag present */
    public PcscTagReader(String readerName) {
        this.readerName = readerName;
    }

    @Override
    public String readTagId() {
        Card card = null;
        try {
            List<CardTerminal> terminals = TerminalFactory.getDefault().terminals().list();
            CardTerminal chosen = null;
            for (CardTerminal t : terminals) {
                boolean nameOk = readerName == null || t.getName().contains(readerName);
                if (nameOk && t.isCardPresent()) {
                    chosen = t;
                    break;
                }
            }
            if (chosen == null) {
                throw new IllegalStateException(terminals.isEmpty()
                        ? "Không tìm thấy đầu đọc tag sách PC/SC."
                        : "Chưa đặt tag sách lên đầu đọc.");
            }
            card = chosen.connect("*");
            CardChannel channel = card.getBasicChannel();
            ResponseAPDU res = channel.transmit(new CommandAPDU(GET_UID_APDU));
            if (res.getSW() != 0x9000) {
                throw new IllegalStateException(String.format(
                        "Đọc UID tag sách thất bại (SW=%04X).", res.getSW()));
            }
            return formatUid(res.getData());
        } catch (CardException e) {
            throw new IllegalStateException("Lỗi đầu đọc tag sách PC/SC: " + e.getMessage(), e);
        } finally {
            if (card != null) {
                try {
                    card.disconnect(false);
                } catch (CardException ignored) {
                    // best effort
                }
            }
        }
    }

    /** Formats raw 7- or 8-byte UID in the exact order returned by the reader (no reversal), per server/API.md. */
    static String formatUid(byte[] uid) {
        if (uid == null || (uid.length != 7 && uid.length != 8)) {
            throw new IllegalStateException("Tag sách không phải chuẩn 7 hoặc 8 byte UID (nhận "
                    + (uid == null ? 0 : uid.length) + " byte).");
        }
        return UPPER_HEX.formatHex(uid);
    }
}
