package shelftap.desktop.api;

/** {@code ReturnPreview} of {@code server/API.md}: what returning this book now would charge before any damage. */
public record ReturnPreview(Ticket ticket, long fineVnd) {
}
