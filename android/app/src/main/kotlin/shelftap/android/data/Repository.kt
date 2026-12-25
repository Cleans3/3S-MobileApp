package shelftap.android.data

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import shelftap.android.api.ApiException
import shelftap.android.api.Bills
import shelftap.android.api.ChangePasswordRequest
import shelftap.android.api.CodeSent
import shelftap.android.api.ErasureRequest
import shelftap.android.api.ErrorCode
import shelftap.android.api.Fine
import shelftap.android.api.HistoryItem
import shelftap.android.api.Loan
import shelftap.android.api.LoanRequest
import shelftap.android.api.Me
import shelftap.android.api.Page
import shelftap.android.api.PrivacyRequest
import shelftap.android.api.Reservation
import shelftap.android.api.ReportKind
import shelftap.android.api.ReportRequest
import shelftap.android.api.ReservationRequest
import shelftap.android.api.SessionItem
import shelftap.android.api.ShelfTapApi
import shelftap.android.api.TitleDetail
import shelftap.android.api.TitleSummary
import shelftap.android.api.Topup
import shelftap.android.api.TopupRequest
import shelftap.android.api.Wallet
import shelftap.android.api.apiCall
import shelftap.android.session.SessionManager
import shelftap.android.session.SessionState

/** Member and catalog calls. Every failure is an [ApiException]; the one cross-cutting reaction lives here. */
class Repository(private val api: ShelfTapApi, private val session: SessionManager) {

    private suspend fun <T> call(block: suspend () -> T): T =
        try {
            apiCall(block)
        } catch (e: ApiException.Http) {
            if (e.code == ErrorCode.PASSWORD_CHANGE_REQUIRED) session.requirePasswordChange()
            throw e
        }

    /** The last books a list showed (memory only, public catalog data), so a book's page can open with what the list already knows. */
    private val seen = object : LinkedHashMap<String, TitleSummary>(SEEN_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TitleSummary>?) = size > SEEN_MAX
    }

    /** How many books the whole catalog has, once an unfiltered list reported it (the suggestions use it to tell a common subject from a rare one). */
    @Volatile
    var catalogSize: Long? = null
        private set

    suspend fun titles(query: String, page: Int): Page<TitleSummary> =
        call { api.titles(query, page, PAGE_SIZE) }.also { result ->
            synchronized(seen) { result.items.forEach { seen[it.titleId] = it } }
            if (query.isBlank()) catalogSize = result.total
        }

    /** A member is signed in and may ask for their own rows (a guest browsing the catalog may not). */
    val signedIn: Boolean get() = session.state.value is SessionState.Active

    /** What a list showed of this book, or null when it did not (the page then waits for the server). */
    fun seenTitle(titleId: String): TitleSummary? = synchronized(seen) { seen[titleId] }

    /**
     * A book as the server just told it on its own page: the lists that show the same book (the catalog home, all books, a search)
     * replace their row with it, so the copies left and the cover agree everywhere without asking the server again. No subscriber
     * (no list on screen) drops it: a list asks for itself when it loads.
     */
    private val _titleUpdates = MutableSharedFlow<TitleSummary>(extraBufferCapacity = TITLE_UPDATES_BUFFER)
    val titleUpdates: SharedFlow<TitleSummary> = _titleUpdates.asSharedFlow()

    suspend fun title(titleId: String): TitleDetail = call { api.title(titleId) }.also { d ->
        val summary = TitleSummary(d.titleId, d.isbn, d.title, d.authors, d.subjects, d.coverUrl, d.copiesAvailable)
        synchronized(seen) { seen[d.titleId] = summary }
        _titleUpdates.tryEmit(summary)
    }

    suspend fun me(): Me = call { api.me() }

    /** Mails the 6-digit code that a password change needs. 403 STEP_UP_REQUIRED on a card session, 409 PASSWORD_CHANGE_TOO_SOON inside the 10-day rule. */
    suspend fun sendPasswordCode(): CodeSent = call { api.sendPasswordCode() }

    suspend fun changePassword(current: String, new: String, code: String) {
        call { api.changePassword(ChangePasswordRequest(current, new, code)) }
        session.passwordChanged()
    }

    suspend fun setHistoryEnabled(enabled: Boolean): Me = call { api.setPrivacy(PrivacyRequest(enabled)) }

    suspend fun loans(): List<Loan> = call { api.loans() }

    /** The member's data as the server sends it (JSON bytes). Needs a fresh password login (STEP_UP_REQUIRED otherwise). */
    suspend fun exportMyData(): ByteArray = call { api.export().use { it.bytes() } }

    /** Erases the account. The password is asked again; 409 ACCOUNT_HAS_OPEN_ITEMS while a book is out or a fine is unpaid. */
    suspend fun eraseAccount(password: String) = call { api.erase(ErasureRequest(password)) }

    /** The member's signed-in devices. Ending one needs a password login (a card session gets STEP_UP_REQUIRED). */
    suspend fun sessions(): List<SessionItem> = call { api.sessions() }

    suspend fun endSession(sessionId: String) = call { api.endSession(sessionId) }

    suspend fun endOtherSessions() = call { api.endOtherSessions() }

    suspend fun fines(): List<Fine> = call { api.fines() }

    suspend fun history(): List<HistoryItem> = call { api.history() }

    suspend fun reservations(): List<Reservation> = call { api.reservations() }

    /**
     * Set when this phone did something that changes the copies left on a shelf (a loan, a cancelled hold that frees its copy): the
     * catalog list reads its first page again the next time it is shown ([takeCatalogStale]).
     */
    private val catalogStale = java.util.concurrent.atomic.AtomicBoolean(false)

    /** True once after [catalogStale] was set; the caller then asks the server again. */
    fun takeCatalogStale(): Boolean = catalogStale.getAndSet(false)

    /** Self-checkout: the server decides whether this copy may leave; the answer (a loan or an error code) is shown as is. */
    suspend fun checkout(tagId: String, idempotencyKey: String = java.util.UUID.randomUUID().toString()): Loan =
        call { api.checkout(LoanRequest(tagId), idempotencyKey) } // one key per tap, so a request the network repeated cannot become "already on loan"
            .also { catalogStale.set(true) }

    suspend fun renew(loanId: String): Loan = call { api.renew(loanId) }

    suspend fun reserve(titleId: String, expect: String? = null): Reservation = call { api.reserve(ReservationRequest(titleId, expect)) }

    suspend fun cancelReservation(reservationId: String) = call { api.cancelReservation(reservationId) }.also { catalogStale.set(true) }

    suspend fun wallet(): Wallet = call { api.wallet() }

    suspend fun createTopup(amountVnd: Long): Topup = call { api.createTopup(TopupRequest(amountVnd)) }

    /** A top-up of exactly what the balance is short, which pays the bills when it is paid. */
    suspend fun createSettleTopup(): Topup = call { api.createTopup(TopupRequest(settle = true)) }

    /** What the member owes now, or null on a server without bills. */
    suspend fun bills(): Bills? =
        try {
            call { api.bills() }
        } catch (e: ApiException.Http) {
            if (e.status != 404) throw e
            null
        }

    suspend fun payBills(): Bills = call { api.payBills() }

    suspend fun report(loanId: String, kind: ReportKind): Loan = call { api.report(loanId, ReportRequest(kind)) }

    suspend fun withdrawReport(loanId: String) = call { api.withdrawReport(loanId) }

    suspend fun topup(topupId: String): Topup = call { api.topup(topupId) }

    suspend fun payFineFromBalance(fineId: String): Fine = call { api.payFineFromBalance(fineId) }

    companion object {
        const val PAGE_SIZE = 20
        private const val SEEN_MAX = 200
        private const val TITLE_UPDATES_BUFFER = 16
    }
}
