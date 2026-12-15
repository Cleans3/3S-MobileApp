package shelftap.desktop.api;

/** Body of {@code POST /api/titles/{id}/copies} (create: {@code status} is not sent, may be null) and {@code PUT /api/copies/{id}} (all four fields; a null {@code tagId} or {@code shelf} clears it). */
public record CopyInput(String barcode, String tagId, String shelf, String status) {
}
