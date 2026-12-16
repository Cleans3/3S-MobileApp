package shelftap.android.api

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ErrorMappingTest {
    private fun harness(block: suspend ApiHarness.() -> Unit) = ApiHarness().use { h -> runBlocking { h.block() } }

    @Test
    fun everyDocumentedCodeMapsAndNothingElseDoes() {
        val documented = """VALIDATION_FAILED PASSWORD_TOO_WEAK INVALID_CREDENTIALS ACCOUNT_LOCKED TOKEN_INVALID TOKEN_REUSED PASSWORD_CHANGE_REQUIRED
            FORBIDDEN NOT_FOUND CARD_NOT_ACTIVE CARD_AUTH_FAILED DEVICE_NOT_TRUSTED CHALLENGE_EXPIRED COPY_NOT_AVAILABLE ALREADY_BORROWED_BY_YOU LOAN_LIMIT_REACHED UNPAID_FINE
            RENEWAL_NOT_ALLOWED RESERVED_BY_OTHER ALREADY_RESERVED ACCOUNT_HAS_OPEN_ITEMS MEMBERSHIP_FEE_DUE INSUFFICIENT_BALANCE CONFLICT
            RATE_LIMITED STEP_UP_REQUIRED KEY_ALREADY_REGISTERED
            CODE_INVALID CODE_EXPIRED REGISTRATION_EXPIRED RECOVERY_INVALID PASSWORD_CHANGE_TOO_SOON IDENTITY_NOT_VERIFIED MAIL_UNAVAILABLE""".split(Regex("\\s+"))
        documented.forEach { assertEquals(it, ErrorCode.parse(it).name) }
        assertEquals(ErrorCode.UNKNOWN, ErrorCode.parse("SOMETHING_NEW"))
        assertEquals(ErrorCode.UNKNOWN, ErrorCode.parse(null))
        assertEquals(documented.size + 1, ErrorCode.entries.size)
    }

    @Test
    fun selfCheckoutShowsTheServersAnswerByCodeAndNeverByDetail() = harness {
        enqueueProblem(409, "COPY_NOT_AVAILABLE")
        val e = assertFailsWith<ApiException.Http> { repo.checkout("E004010000000001") }
        assertEquals(409, e.status)
        assertEquals(ErrorCode.COPY_NOT_AVAILABLE, e.code)
        assertFalse(e.message!!.contains("secret detail"))
        assertEquals("""{"tagId":"E004010000000001"}""", server.takeRequest().body!!.utf8())
    }

    @Test
    fun rateLimitedCarriesRetryAfter() = harness {
        enqueueProblem(429, "RATE_LIMITED", "Retry-After" to "30")
        val e = assertFailsWith<ApiException.Http> { repo.titles("dune", 0) }
        assertEquals(ErrorCode.RATE_LIMITED, e.code)
        assertEquals(30L, e.retryAfterSeconds)
    }

    @Test
    fun codeInvalidCarriesAttemptsLeftAndTooSoonCarriesTheDate() = harness {
        enqueue(400, """{"status":400,"code":"CODE_INVALID","attemptsLeft":3,"detail":"x"}""")
        val invalid = assertFailsWith<ApiException.Http> { repo.sendPasswordCode() }
        assertEquals(ErrorCode.CODE_INVALID, invalid.code)
        assertEquals(3, invalid.attemptsLeft)

        enqueue(409, """{"status":409,"code":"PASSWORD_CHANGE_TOO_SOON","nextAllowedAt":"2026-12-20T03:00:00Z"}""")
        val soon = assertFailsWith<ApiException.Http> { repo.sendPasswordCode() }
        assertEquals(ErrorCode.PASSWORD_CHANGE_TOO_SOON, soon.code)
        assertEquals("2026-12-20T03:00:00Z", soon.nextAllowedAt)
    }

    @Test
    fun attemptsLeftInTheDetailTextIsReadToo() {
        assertEquals(2, parseProblem("""{"code":"CODE_INVALID","detail":"Wrong code, attemptsLeft: 2"}""").attemptsLeft)
        assertEquals(null, parseProblem("""{"code":"CODE_INVALID","detail":"Wrong code"}""").attemptsLeft)
    }

    @Test
    fun aBodyThatIsNotProblemJsonIsUnknown() = harness {
        enqueue(502, "<html>bad gateway</html>")
        assertEquals(ErrorCode.UNKNOWN, assertFailsWith<ApiException.Http> { repo.loans() }.code)
    }

    @Test
    fun catalogCallsUseTheDocumentedQueryAndParseThePage() = harness {
        enqueue(
            200,
            """{"items":[{"titleId":"t1","isbn":"978","title":"Dune","authors":["Herbert"],"subjects":[],"coverUrl":null,"copiesAvailable":2}],"page":0,"size":20,"total":1,"extra":"ignored"}""",
        )
        val page = repo.titles("dune", 0)
        assertEquals("Dune", page.items.single().title)
        assertEquals(1L, page.total)
        val url = server.takeRequest().url
        assertEquals("/api/titles", url.encodedPath)
        assertEquals("q=dune&page=0&size=20", url.encodedQuery)
    }

    @Test
    fun anUnreachableServerIsANetworkError() {
        val h = ApiHarness()
        h.server.close()
        runBlocking { assertFailsWith<ApiException.Network> { h.repo.loans() } }
    }
}
