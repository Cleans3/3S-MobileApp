package shelftap.android.nfc

/** Book-tag ID for `POST /api/loans`: the bytes of `Tag.getId()`, as Android returns them. */
object TagId {
    private const val ISO14443A_LENGTH = 7
    private const val ISO15693_LENGTH = 8

    /** 14 or 16 uppercase hex chars, no byte reversal, or null when the UID is not 7 bytes (ISO 14443-A) or 8 bytes (ISO 15693). */
    @OptIn(ExperimentalStdlibApi::class)
    fun format(id: ByteArray): String? =
        if (id.size == ISO14443A_LENGTH || id.size == ISO15693_LENGTH) {
            id.toHexString(HexFormat { upperCase = true })
        } else {
            null
        }
}
