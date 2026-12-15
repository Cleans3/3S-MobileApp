package shelftap.android.api

import kotlin.test.assertEquals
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
}
