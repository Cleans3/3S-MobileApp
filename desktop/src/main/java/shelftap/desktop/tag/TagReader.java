package shelftap.desktop.tag;

/**
 * Reads a book's NFC tag ID (14 or 16 uppercase hex characters, {@code ^[0-9A-F]{14}$|^[0-9A-F]{16}$}, matching the
 * {@code tagId} wire convention of {@code server/API.md}).
 *
 * <p>Returns {@code null} if the user cancels the scan dialog (simulated reader). Throws a runtime exception with a
 * Vietnamese message if a hardware read fails.
 */
public interface TagReader {
    /** Reads one book tag UID as 14 or 16 uppercase hex characters, or {@code null} if cancelled. */
    String readTagId();
}
