package shelftap.desktop.api;

import java.time.Instant;

/** {@code GET /api/cards/{cardId}} of API.md: who owns the card and its status on the server. */
public record CardOwner(String cardId, String memberId, String fullName, String status, Instant issuedAt) {
}
