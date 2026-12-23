package shelftap.android.catalog

import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ErrorCode
import shelftap.android.api.LookupResponse
import shelftap.android.ui.UiText
import shelftap.android.ui.uiText
import shelftap.android.ui.userMessage

private const val MAX_CODE_LEN = 40
private val ISBN_10_OR_13 = Regex("^(?:\\d{9}[0-9X]|\\d{13})$")
private val ISBN_LIKE = Regex("^[0-9Xx\\-\\s]+$")

/**
 * Normalizes scanned barcode or ISBN text according to Contract C3:
 * rejects blank strings or codes longer than 40 characters; strips hyphens/spaces when the text is an ISBN.
 */
fun normalizeLookupCode(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_CODE_LEN) return null
    if (ISBN_LIKE.matches(trimmed)) {
        val compact = trimmed.filter { it.isDigit() || it == 'X' || it == 'x' }.uppercase()
        if (ISBN_10_OR_13.matches(compact)) return compact
    }
    return trimmed
}

/** True when [code] (already normalized) is an ISBN-10 or ISBN-13. */
fun isIsbnCode(code: String): Boolean = ISBN_10_OR_13.matches(code)

sealed interface LookupResult {
    data class Found(val titleId: String, val fromOffline: Boolean) : LookupResult
    data class NotFound(val code: String) : LookupResult
    data class Failed(val code: String, val message: UiText, val offline: Boolean) : LookupResult
}

/**
 * Routes a scanned barcode/ISBN to its titleId.
 * Offline-first for ISBNs when the local catalog snapshot holds it; falls back to `GET /api/catalog/lookup?code=`.
 * Copy barcodes always hit the server. Lookup/reserve only — never borrows by barcode.
 */
class BarcodeLookup(
    private val offlineIsbnLookup: suspend (String) -> String?,
    private val remoteLookup: suspend (String) -> LookupResponse,
) {
    suspend fun lookup(rawCode: String): LookupResult {
        val code = normalizeLookupCode(rawCode)
            ?: return LookupResult.Failed(rawCode.trim(), uiText(R.string.scanner_invalid_code), offline = false)

        if (isIsbnCode(code)) {
            val localTitleId = runCatching { offlineIsbnLookup(code) }.getOrNull()
            if (localTitleId != null) return LookupResult.Found(localTitleId, fromOffline = true)
        }

        return try {
            LookupResult.Found(remoteLookup(code).titleId, fromOffline = false)
        } catch (e: ApiException.Http) {
            when (e.code) {
                ErrorCode.NOT_FOUND -> LookupResult.NotFound(code)
                ErrorCode.VALIDATION_FAILED -> LookupResult.Failed(code, uiText(R.string.scanner_invalid_code), offline = false)
                else -> LookupResult.Failed(code, e.userMessage(), offline = false)
            }
        } catch (e: ApiException.Network) {
            LookupResult.Failed(code, e.userMessage(), offline = true)
        }
    }
}
