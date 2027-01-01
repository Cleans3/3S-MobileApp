package shelftap.desktop.api;

import java.util.Arrays;

/**
 * Result of {@code POST /api/cards}: the new {@code cardId} (16 uppercase hex chars) and its 16-byte admin key, decoded
 * from Base64. Write the key into the card at ISSUE and then forget it ({@link #wipe()}).
 */
public record IssuedCard(String cardId, byte[] adminKey) {
    public IssuedCard {
        adminKey = adminKey.clone();
    }

    @Override
    public byte[] adminKey() {
        return adminKey.clone();
    }

    /** Zeroes this record's copy of the key. */
    public void wipe() {
        Arrays.fill(adminKey, (byte) 0);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof IssuedCard other && cardId.equals(other.cardId) && Arrays.equals(adminKey, other.adminKey);
    }

    @Override
    public int hashCode() {
        return cardId.hashCode();
    }

    /** Never prints the key. */
    @Override
    public String toString() {
        return "IssuedCard[cardId=" + cardId + ", adminKey=***]";
    }
}
