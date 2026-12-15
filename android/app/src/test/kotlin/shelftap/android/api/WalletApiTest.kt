package shelftap.android.api

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Wallet, top-up, and fine payment endpoints against MockWebServer. */
class WalletApiTest {
    private fun harness(block: suspend ApiHarness.() -> Unit) = ApiHarness().use { h -> runBlocking { h.block() } }

    @Test
    fun walletParsesBalanceFeeAndTransactions() = harness {
        enqueue(
            200,
            """{
                "balanceVnd": 150000,
                "feePaidUntil": "2027-05-01",
                "annualFeeVnd": 50000,
                "transactions": [
                    {"txId":"tx1","amountVnd":200000,"kind":"TOPUP_QR","refId":"tp1","balanceAfter":200000,"at":"2026-12-10T01:00:00Z"},
                    {"txId":"tx2","amountVnd":-50000,"kind":"ANNUAL_FEE","refId":null,"balanceAfter":150000,"at":"2026-12-10T01:00:01Z"}
                ]
            }""",
        )
        val w = repo.wallet()
        assertEquals(150_000L, w.balanceVnd)
        assertEquals("2027-05-01", w.feePaidUntil)
        assertEquals(50_000L, w.annualFeeVnd)
        assertEquals(2, w.transactions.size)
        assertEquals(WalletTxKind.TOPUP_QR, w.transactions[0].kind)
        assertEquals(WalletTxKind.ANNUAL_FEE, w.transactions[1].kind)
        assertEquals("/api/me/wallet", server.takeRequest().url.encodedPath)
    }

    @Test
    fun createTopupSendsAmountAndParsesQrPayload() = harness {
        enqueue(
            201,
            """{"topupId":"tp-1","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp-1|100000","status":"PENDING","expiresAt":"2026-12-10T01:10:00Z","paidAt":null}""",
        )
        val t = repo.createTopup(100_000L)
        assertEquals("tp-1", t.topupId)
        assertEquals("SHELFTAP-TOPUP|tp-1|100000", t.qrPayload)
        assertEquals(TopupStatus.PENDING, t.status)
        val req = server.takeRequest()
        assertEquals("/api/me/topups", req.url.encodedPath)
        assertEquals("""{"amountVnd":100000}""", req.body!!.utf8())
    }

    @Test
    fun payFineFromBalanceMapsSuccessAnd409Codes() = harness {
        enqueue(200, """{"fineId":"f1","loanId":"l1","amountVnd":12000,"paidAt":"2026-12-10T02:00:00Z"}""")
        val paid = repo.payFineFromBalance("f1")
        assertEquals("2026-12-10T02:00:00Z", paid.paidAt)
        assertEquals("/api/me/fines/f1/pay-from-balance", server.takeRequest().url.encodedPath)

        enqueueProblem(409, "INSUFFICIENT_BALANCE")
        val low = assertFailsWith<ApiException.Http> { repo.payFineFromBalance("f2") }
        assertEquals(ErrorCode.INSUFFICIENT_BALANCE, low.code)

        enqueueProblem(409, "CONFLICT")
        val conflict = assertFailsWith<ApiException.Http> { repo.payFineFromBalance("f3") }
        assertEquals(ErrorCode.CONFLICT, conflict.code)
    }

    private suspend fun ApiHarness.loggedIn() {
        enqueueTokens("at1", "rt1")
        session.login("an@x.vn", "pw")
        server.takeRequest()
    }

    private val walletJson = """{"balanceVnd":20000,"feePaidUntil":"2027-01-31","annualFeeVnd":50000,"transactions":[
        {"txId":"t2","amountVnd":-50000,"kind":"ANNUAL_FEE","refId":null,"balanceAfter":20000,"at":"2026-12-10T02:00:00Z"},
        {"txId":"t1","amountVnd":70000,"kind":"TOPUP_QR","refId":"8d1f6c1e-1111-4222-8333-944455556666","balanceAfter":70000,"at":"2026-12-09T01:00:00Z"}]}"""

    @Test
    fun theWalletIsAGetWithTheBearerTokenAndADebitIsNegative() = harness {
        loggedIn()
        enqueue(200, walletJson)
        val wallet = repo.wallet()
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("Bearer at1", request.headers["Authorization"])
        val (fee, topup) = wallet.transactions
        assertEquals(-50_000L, fee.amountVnd)
        assertNull(fee.refId)
        assertEquals(70_000L, topup.amountVnd)
    }

    @Test
    fun unknownFieldsAndKindsFromANewerServerDoNotBreakTheScreen() = harness {
        loggedIn()
        enqueue(200, """{"balanceVnd":1000,"feePaidUntil":"2027-01-31","annualFeeVnd":100000,"currency":"VND","transactions":[
            {"txId":"t9","amountVnd":1000,"kind":"REFUND","refId":null,"balanceAfter":1000,"at":"2026-12-11T00:00:00Z","note":"x"}]}""")
        assertEquals(WalletTxKind.OTHER, repo.wallet().transactions.single().kind)
    }

    @Test
    fun anExpiredAccessTokenIsRefreshedOnceAndTheWalletAskedAgain() = harness {
        loggedIn()
        enqueueProblem(401, "TOKEN_INVALID")
        enqueueTokens("at2", "rt2")
        enqueue(200, walletJson)
        assertEquals(20_000L, repo.wallet().balanceVnd)
        assertEquals("Bearer at1", server.takeRequest().headers["Authorization"])
        assertEquals("/api/auth/refresh", server.takeRequest().url.encodedPath)
        assertEquals("Bearer at2", server.takeRequest().headers["Authorization"])
        assertEquals(4, server.requestCount) // login, wallet, refresh, wallet
    }

    @Test
    fun aSecond401IsFinalAndDoesNotLoop() = harness {
        loggedIn()
        enqueueProblem(401, "TOKEN_INVALID")
        enqueueTokens("at2", "rt2")
        enqueueProblem(401, "TOKEN_INVALID")
        val e = assertFailsWith<ApiException.Http> { repo.wallet() }
        assertEquals(ErrorCode.TOKEN_INVALID, e.code)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun theWalletNeverPrintsTheBalance() {
        val wallet = Wallet(123_456, "2027-01-31", 50_000, listOf(WalletTx("t", 123_456, WalletTxKind.TOPUP_CASH, null, 123_456, "2026-12-09T01:00:00Z")))
        assertFalse(wallet.toString().contains("123"))
        assertFalse(wallet.transactions.single().toString().contains("123"))
    }
}
