package shelftap.android.catalog

import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ErrorCode
import shelftap.android.api.LookupResponse
import shelftap.android.ui.uiText

class BarcodeLookupTest {
    @Test
    fun normalizeStripsHyphensAndSpacesForIsbnAndRejectsInvalidLengths() {
        assertEquals("9786041123456", normalizeLookupCode("978-604-1-12345-6"))
        assertEquals("030640615X", normalizeLookupCode("0-306-40615-x"))
        assertEquals("SHELF-000123", normalizeLookupCode("  SHELF-000123  "))
        assertNull(normalizeLookupCode("   "))
        assertNull(normalizeLookupCode("A".repeat(41)))
        assertTrue(isIsbnCode("9786041123456"))
        assertTrue(isIsbnCode("030640615X"))
        assertTrue(!isIsbnCode("SHELF-000123"))
    }

    @Test
    fun isbnUsesOfflineCatalogFirstWithoutCallingServer(): Unit = runBlocking {
        var remoteCalls = 0
        var offlineSeen: String? = null
        val lookup = BarcodeLookup(
            offlineIsbnLookup = { offlineSeen = it; "t-local" },
            remoteLookup = { remoteCalls++; LookupResponse("t-remote") },
        )

        val result = lookup.lookup("978-604-1-12345-6")
        assertEquals(LookupResult.Found("t-local", fromOffline = true), result)
        assertEquals("9786041123456", offlineSeen)
        assertEquals(0, remoteCalls)
    }

    @Test
    fun isbnMissFallsBackToServer(): Unit = runBlocking {
        var remoteCode: String? = null
        val lookup = BarcodeLookup(
            offlineIsbnLookup = { null },
            remoteLookup = { remoteCode = it; LookupResponse("t-remote") },
        )

        val result = lookup.lookup("978-0-13-468599-1")
        assertEquals(LookupResult.Found("t-remote", fromOffline = false), result)
        assertEquals("9780134685991", remoteCode)
    }

    @Test
    fun copyBarcodeAlwaysQueriesServer(): Unit = runBlocking {
        var offlineCalls = 0
        var remoteCode: String? = null
        val lookup = BarcodeLookup(
            offlineIsbnLookup = { offlineCalls++; "wrong" },
            remoteLookup = { remoteCode = it; LookupResponse("t-copy") },
        )

        val result = lookup.lookup("SHELF-0042")
        assertEquals(LookupResult.Found("t-copy", fromOffline = false), result)
        assertEquals(0, offlineCalls)
        assertEquals("SHELF-0042", remoteCode)
    }

    @Test
    fun notFoundAndValidationAndNetworkErrorsMapClearly(): Unit = runBlocking {
        val notFound = BarcodeLookup(
            offlineIsbnLookup = { null },
            remoteLookup = { throw ApiException.Http(404, ErrorCode.NOT_FOUND, null) },
        ).lookup("SHELF-9999")
        assertEquals(LookupResult.NotFound("SHELF-9999"), notFound)

        val tooLong = BarcodeLookup(
            offlineIsbnLookup = { null },
            remoteLookup = { error("should not call server") },
        ).lookup("X".repeat(41))
        assertIs<LookupResult.Failed>(tooLong)
        assertEquals(uiText(R.string.scanner_invalid_code), tooLong.message)

        val offline = BarcodeLookup(
            offlineIsbnLookup = { null },
            remoteLookup = { throw ApiException.Network(java.io.IOException("down")) },
        ).lookup("SHELF-0001")
        assertIs<LookupResult.Failed>(offline)
        assertTrue(offline.offline)
    }
}
