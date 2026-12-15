package shelftap.desktop.api;

/** {@code CopyItem} of the staff catalog endpoints. {@code status} is one of {@link LibraryApi#COPY_STATUSES}; {@code tagId} and {@code shelf} may be null. */
public record CopyItem(String copyId, String titleId, String barcode, String tagId, String shelf, String status,
                       boolean onLoan) {
}
