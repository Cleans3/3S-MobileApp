package shelftap.desktop.card;

import java.util.HexFormat;

/**
 * The 13-byte C8 GET STATUS response: cardId(8) ‖ state(1) ‖ triesLeft(1) ‖ flags(1) ‖ photoLen(2).
 *
 * @param cardId        8 bytes, all zero on a blank card
 * @param photoLength   padded photo length L as declared by PHOTO BEGIN (0 if none)
 * @param mustChangePin flags b5 (card-spec v3): the PIN is still the default one from ISSUE or RESET PIN
 */
public record CardStatus(byte[] cardId, State state, int triesLeft, boolean pinOk, boolean adminOk,
                         boolean keyPairPresent, boolean photoComplete, boolean locked, int photoLength,
                         boolean mustChangePin) {

    public enum State { BLANK, ACTIVE, BLOCKED }

    public CardStatus {
        cardId = cardId.clone();
    }

    @Override
    public byte[] cardId() {
        return cardId.clone();
    }

    /** cardId as 16 lowercase hex digits, the form the server uses. */
    public String cardIdHex() {
        return HexFormat.of().formatHex(cardId);
    }

    public static CardStatus parse(byte[] data) {
        if (data.length != 13) {
            throw new CardException(CardException.NO_SW, "Phản hồi GET STATUS sai độ dài: " + data.length);
        }
        byte[] id = java.util.Arrays.copyOf(data, 8);
        State state = switch (data[8]) {
            case 0 -> State.BLANK;
            case 1 -> State.ACTIVE;
            case 2 -> State.BLOCKED;
            default -> throw new CardException(CardException.NO_SW, "Trạng thái thẻ không rõ: " + data[8]);
        };
        int flags = data[10];
        int photoLen = ((data[11] & 0xFF) << 8) | (data[12] & 0xFF);
        return new CardStatus(id, state, data[9], (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0,
                (flags & 8) != 0, (flags & 0x10) != 0, photoLen, (flags & 0x20) != 0);
    }

    @Override
    public String toString() {
        return "CardStatus[cardId=" + cardIdHex() + ", state=" + state + ", triesLeft=" + triesLeft + ", pinOk="
                + pinOk + ", adminOk=" + adminOk + ", keyPairPresent=" + keyPairPresent + ", photoComplete="
                + photoComplete + ", locked=" + locked + ", photoLength=" + photoLength + ", mustChangePin="
                + mustChangePin + "]";
    }
}
