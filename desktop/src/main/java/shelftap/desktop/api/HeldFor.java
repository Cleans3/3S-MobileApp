package shelftap.desktop.api;

import java.time.Instant;

/** {@code HeldFor} of {@code server/API.md}: the reservation a just-returned copy is now held for. */
public record HeldFor(String reservationId, String memberId, String fullName, Instant holdUntil) {
}
