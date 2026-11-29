package shelftap.desktop.api;

import java.time.Instant;

/** {@code MemberCard} of API.md. {@code cardId} is 16 uppercase hex chars; {@code status} one of {@link LibraryApi#CARD_STATUSES}. */
public record MemberCard(String cardId, String status, Instant issuedAt, boolean keyRegistered) {
}
