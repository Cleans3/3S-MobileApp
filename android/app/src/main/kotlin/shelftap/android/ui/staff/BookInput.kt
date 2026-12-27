package shelftap.android.ui.staff

/** What a scan gave: a book tag's id (NFC) or a printed code (camera: a copy barcode or an ISBN). */
data class BookCode(val value: String, val isTag: Boolean)

/**
 * A sticker left on the reader is often found again and again. A repeat of the last tag is ignored until the tag has been gone
 * for [goneAfterMs] (every sighting starts that time anew) or another tag comes.
 */
class TapGate(private val clock: () -> Long, private val goneAfterMs: Long = 1_000) {
    private var last: String? = null
    private var seenAt = 0L

    fun accept(id: String): Boolean {
        val now = clock()
        val repeat = id == last && now - seenAt < goneAfterMs
        last = id
        seenAt = now
        return !repeat
    }
}
