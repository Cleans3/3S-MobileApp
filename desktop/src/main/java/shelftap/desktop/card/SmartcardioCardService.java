package shelftap.desktop.card;

import javax.smartcardio.Card;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardTerminal;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.TerminalFactory;
import java.util.List;

/**
 * A real card in a PC/SC contact reader via javax.smartcardio. Connects lazily on the first command, so the app can
 * start before a card is inserted. Not tested yet: no physical card exists (CLAUDE.md, "Current state").
 */
public final class SmartcardioCardService extends ApduCardService {
    private final String readerName;
    private Card card;
    private CardChannel channel;

    /** @param readerName a reader name substring, or null for the first reader with a card present */
    public SmartcardioCardService(String readerName) {
        this.readerName = readerName;
    }

    /** True when a reader (the one matching the name filter, if any) has a card in it. */
    @Override
    public boolean isPresent() {
        try {
            for (CardTerminal t : TerminalFactory.getDefault().terminals().list()) {
                if ((readerName == null || t.getName().contains(readerName)) && t.isCardPresent()) {
                    return true;
                }
            }
            return false;
        } catch (javax.smartcardio.CardException | RuntimeException e) {
            return false; // no PC/SC service or reader unplugged: treated as "no card"
        }
    }

    @Override
    protected byte[] transmit(byte[] command) {
        if (channel == null) {
            connect();
        }
        try {
            return channel.transmit(new CommandAPDU(command)).getBytes();
        } catch (javax.smartcardio.CardException | IllegalStateException e) {
            disconnect();
            throw new CardException("Mất kết nối với thẻ, hãy cắm lại thẻ", e);
        }
    }

    @Override
    protected void select() {
        disconnect();
        connect();
    }

    private void connect() {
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
                throw new CardException(CardException.NO_SW, terminals.isEmpty()
                        ? "Không tìm thấy đầu đọc thẻ" : "Chưa cắm thẻ vào đầu đọc");
            }
            card = chosen.connect("*");
            channel = card.getBasicChannel();
            byte[] raw = channel.transmit(new CommandAPDU(Apdu.select())).getBytes();
            Apdu.Response r = Apdu.Response.parse(raw);
            if (!r.ok()) {
                disconnect();
                throw new CardException(r.sw(), "Thẻ không có ứng dụng ShelfTap (SELECT trả về "
                        + String.format("%04X", r.sw()) + ")");
            }
        } catch (javax.smartcardio.CardException e) {
            disconnect();
            throw new CardException("Không kết nối được với đầu đọc thẻ", e);
        }
    }

    private void disconnect() {
        if (card != null) {
            try {
                card.disconnect(true);
            } catch (javax.smartcardio.CardException ignored) {
                // already gone
            }
        }
        card = null;
        channel = null;
    }
}
