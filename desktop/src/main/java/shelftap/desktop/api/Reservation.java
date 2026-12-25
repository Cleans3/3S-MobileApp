package shelftap.desktop.api;

import java.time.Instant;

/** {@code Reservation} of server/API.md. A card session gets only the WAITING and READY ones. */
public record Reservation(String reservationId, String titleId, String title, String status, Instant holdUntil,
                          String ticketCode) {
}
