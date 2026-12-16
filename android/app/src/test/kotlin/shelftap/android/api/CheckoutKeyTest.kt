package shelftap.android.api

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.util.UUID

/** Self-checkout sends one Idempotency-Key per tap, and ALREADY_BORROWED_BY_YOU is told apart from COPY_NOT_AVAILABLE. */
class CheckoutKeyTest {
    private val loan = """{"loanId":"l1","copyId":"c1","titleId":"t1","title":"Dế Mèn","barcode":"B1","outAt":"2026-12-01T00:00:00Z","dueAt":"2026-12-15T00:00:00Z","returnedAt":null,"renewals":0,"renewable":true}"""

    @Test
    fun everyTapCarriesItsOwnKey(): Unit = ApiHarness().use { h ->
        runBlocking {
            h.enqueue(201, loan)
            h.enqueue(201, loan)
            h.repo.checkout("E004010000000001")
            h.repo.checkout("E004010000000001")
            val first = assertNotNull(h.server.takeRequest().headers["Idempotency-Key"])
            val second = assertNotNull(h.server.takeRequest().headers["Idempotency-Key"])
            UUID.fromString(first)
            assertNotEquals(first, second, "two taps are two requests, not a retry")
        }
    }

    @Test
    fun aGivenKeyIsSentAsIs(): Unit = ApiHarness().use { h ->
        runBlocking {
            h.enqueue(201, loan)
            h.repo.checkout("E004010000000001", "tap-123")
            assertEquals("tap-123", h.server.takeRequest().headers["Idempotency-Key"])
        }
    }

    @Test
    fun alreadyBorrowedByYouIsItsOwnCode(): Unit = ApiHarness().use { h ->
        runBlocking {
            h.enqueueProblem(409, "ALREADY_BORROWED_BY_YOU")
            val e = assertFailsWith<ApiException.Http> { h.repo.checkout("E004010000000001") }
            assertEquals(ErrorCode.ALREADY_BORROWED_BY_YOU, e.code)
        }
    }

    @Test
    fun anOverdueBookIsItsOwnCodeAndItsFineSoFarIsRead(): Unit = ApiHarness().use { h ->
        runBlocking {
            h.enqueueProblem(409, "OVERDUE_LOAN")
            val e = assertFailsWith<ApiException.Http> { h.repo.checkout("E004010000000001") }
            assertEquals(ErrorCode.OVERDUE_LOAN, e.code)

            h.enqueue(200, "[" + loan.replace("\"renewable\":true}", "\"renewable\":false,\"overdueDays\":16,\"fineDueVnd\":16000}") + "]")
            val out = h.repo.loans().single()
            assertEquals(16, out.overdueDays)
            assertEquals(16000L, out.fineDueVnd)

            h.enqueue(200, "[$loan]") // a server without the fields: nothing due
            assertEquals(0L, h.repo.loans().single().fineDueVnd)
        }
    }
}
