package shelftap.desktop.api;

/** {@code BookOffer} of {@code server/API.md}: a scanned book in the kiosk list; {@code reason} is null when it can be asked for. */
public record BookOffer(String tagId, String title, String barcode, long depositVnd, boolean available, String reason) {
}
