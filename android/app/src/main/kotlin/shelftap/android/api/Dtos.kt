package shelftap.android.api

import kotlinx.serialization.Serializable

// Field names are exactly server/API.md. Secrets override toString so they cannot reach a log by accident.

@Serializable
data class LoginRequest(val email: String, val password: String, val deviceId: String, val deviceName: String? = null) {
    override fun toString() = "LoginRequest(***)"
}

@Serializable
data class StaffLoginRequest(val username: String, val password: String, val deviceId: String) {
    override fun toString() = "StaffLoginRequest(***)"
}

@Serializable
data class RefreshRequest(val refreshToken: String, val deviceId: String) {
    override fun toString() = "RefreshRequest(***)"
}

@Serializable
data class LogoutRequest(val refreshToken: String) {
    override fun toString() = "LogoutRequest(***)"
}

@Serializable
data class ChallengeResponse(val nonce: String)

@Serializable
data class CardAuthRequest(val nonce: String, val signature: String, val deviceId: String, val deviceName: String? = null)

/** CCCD login (API.md "CCCD login"): EF.SOD, DG1 and DG15 as read from the chip and its signature over [nonce], all Base64. */
@Serializable
data class CccdAuthRequest(
    val nonce: String,
    val sod: String,
    val dg1: String,
    val dg15: String,
    val signature: String,
    val deviceId: String,
    val deviceName: String? = null,
)

/** One signed-in session of the member (API.md `SessionItem`). `method` is PWD, CARD or CCCD. */
@Serializable
data class SessionItem(
    val sessionId: String,
    val deviceName: String? = null,
    val method: String,
    val createdAt: String,
    val lastUsedAt: String,
    val current: Boolean,
)

@Serializable
data class TokenPair(
    val accessToken: String,
    val accessExpiresIn: Long,
    val refreshToken: String,
    val mustChangePassword: Boolean,
    /** The last 6 digits of the member's desk-verified CCCD (password login only), for the trusted-account list. */
    val cccdCan: String? = null,
) {
    override fun toString() = "TokenPair(***)"
}

@Serializable
data class ChangePasswordRequest(val currentPassword: String, val newPassword: String, val code: String) {
    override fun toString() = "ChangePasswordRequest(***)"
}

/** The answer of every "send me a code" call: when the next one may be asked (seconds) and how long this one lives (seconds). */
@Serializable
data class CodeSent(val resendAfter: Int = 60, val expiresIn: Int = 600)

@Serializable
data class RegisterEmailRequest(val email: String)

@Serializable
data class RegisterVerifyRequest(val email: String, val code: String) {
    override fun toString() = "RegisterVerifyRequest(***)"
}

/** Proves the email: single use, 15 minutes, kept in memory only (never saved with the screen or on disk). */
@Serializable
data class RegistrationToken(val registrationToken: String, val expiresIn: Int = 900) {
    override fun toString() = "RegistrationToken(***)"
}

@Serializable
data class RegisterCompleteRequest(val registrationToken: String, val fullName: String, val password: String, val deviceId: String, val deviceName: String? = null) {
    override fun toString() = "RegisterCompleteRequest(***)"
}

@Serializable
data class ForgotPasswordRequest(val email: String)

/** Forgot password: the code mailed to the email proves it, the new password replaces the old one. */
@Serializable
data class ForgotPasswordCompleteRequest(val email: String, val code: String, val newPassword: String) {
    override fun toString() = "ForgotPasswordCompleteRequest(***)"
}

@Serializable
data class PrivacyRequest(val historyEnabled: Boolean)

/** Erasing the account asks for the password again. */
@Serializable
data class ErasureRequest(val password: String) {
    override fun toString() = "ErasureRequest(***)"
}

@Serializable
data class LoanRequest(val tagId: String)

@Serializable
data class ReservationRequest(val titleId: String, val expect: String? = null)

@Serializable
data class Me(
    val memberId: String,
    val fullName: String,
    val email: String,
    val memberType: String,
    val status: String,
    val historyEnabled: Boolean,
    val mustChangePassword: Boolean,
    val balanceVnd: Long = 0,
    val feePaidUntil: String? = null,
    val annualFeeVnd: Long = 0,
    /** False for a self-registered member until the desk has checked their ID: they cannot borrow (403 IDENTITY_NOT_VERIFIED). Absent on an older server = verified. */
    val identityVerified: Boolean = true,
    val passwordChangedAt: String? = null,
    /** When the 10-day rule next lets this member change the password; null = now. */
    val nextPasswordChangeAt: String? = null,
    /** Fee add-ons the desk granted: STUDENT, STAFF. A name this app does not know is not shown. */
    val discounts: List<String> = emptyList(),
)

@Serializable
data class TitleSummary(
    val titleId: String,
    val isbn: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val subjects: List<String> = emptyList(),
    val coverUrl: String? = null,
    val copiesAvailable: Int,
)

@Serializable
data class TitleDetail(
    val titleId: String,
    val isbn: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val subjects: List<String> = emptyList(),
    val coverUrl: String? = null,
    val copiesAvailable: Int,
    val copiesTotal: Int,
)

/** One book of the catalog copy kept for offline search (API.md `CatalogEntry`). */
@Serializable
data class CatalogEntry(
    val titleId: String,
    val isbn: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val subjects: List<String> = emptyList(),
    val coverUrl: String? = null,
)

@Serializable
data class CatalogChunk(val version: String, val items: List<CatalogEntry>, val next: String? = null)

@Serializable
data class LookupResponse(val titleId: String)

@Serializable
data class Page<T>(val items: List<T>, val page: Int, val size: Int, val total: Long)

@Serializable
data class Loan(
    val loanId: String,
    val copyId: String,
    val titleId: String,
    val title: String,
    val barcode: String,
    val outAt: String,
    val dueAt: String,
    val returnedAt: String? = null,
    val renewals: Int,
    val renewable: Boolean,
    /** Days past [dueAt] while the book is out (a started day counts); 0 when not overdue. */
    val overdueDays: Int = 0,
    /** The fine a return now would charge: an estimate from the server, recorded as a [Fine] only when the book comes back. */
    val fineDueVnd: Long = 0,
    /** The borrowing ticket ("PM-000123") the member shows the librarian; null from an older server. */
    val ticketCode: String? = null,
    /** A lost or damaged report a librarian has not decided yet. */
    val report: LoanReport? = null,
    /** What losing this book costs; 0 from an older server, which also has no report route. */
    val replacementVnd: Long = 0,
)

@Serializable
enum class ReportKind { LOST, DAMAGED }

/** SYSTEM is the server's own report on a long overdue loan; the member cannot withdraw it. */
@Serializable
enum class ReportSource { MEMBER, SYSTEM }

@Serializable
data class LoanReport(val kind: ReportKind = ReportKind.LOST, val source: ReportSource = ReportSource.SYSTEM, val reportedAt: String? = null)

@Serializable
data class ReportRequest(val kind: ReportKind)

@Serializable
enum class FineKind { OVERDUE, LOST, DAMAGED }

/** A charge on a loan (late, lost or damaged); `paidAt` is null while it is unpaid. Payable from wallet balance or at the desk. */
@Serializable
data class Fine(val fineId: String, val loanId: String, val amountVnd: Long, val paidAt: String? = null, val kind: FineKind = FineKind.OVERDUE) {
    override fun toString() = "Fine($fineId, $kind)"
}

@Serializable
enum class BillKind { ANNUAL_FEE, FINE, OTHER }

/** One thing the member owes now. The discount fields are set only on a discounted annual fee. */
@Serializable
data class Bill(
    val kind: BillKind = BillKind.OTHER,
    val refId: String? = null,
    val title: String? = null,
    val amountVnd: Long,
    val listPriceVnd: Long? = null,
    val discountPercent: Int? = null,
    val since: String? = null,
    val fineKind: FineKind? = null,
) {
    override fun toString() = "Bill($kind)"
}

@Serializable
data class Bills(val items: List<Bill> = emptyList(), val totalVnd: Long = 0, val balanceVnd: Long = 0, val shortfallVnd: Long = 0) {
    override fun toString() = "Bills(***)"
}

/** OTHER stands for a kind this app does not know yet (a newer server): the row still shows, with a neutral name. */
@Serializable
enum class WalletTxKind { TOPUP_QR, TOPUP_CASH, ANNUAL_FEE, FINE_PAYMENT, REFUND_CASH, CHARGE_REFUND, OTHER }

@Serializable
data class WalletTx(
    val txId: String,
    val amountVnd: Long,
    // An unknown value is coerced to this default (Net.json has coerceInputValues), so it never fails the whole wallet.
    val kind: WalletTxKind = WalletTxKind.OTHER,
    val refId: String? = null,
    val balanceAfter: Long,
    val at: String,
) {
    // Amounts and balances are personal data: keep them out of logs and crash reports.
    override fun toString() = "WalletTx($txId, $kind)"
}

@Serializable
data class Wallet(
    val balanceVnd: Long,
    val feePaidUntil: String,
    val annualFeeVnd: Long,
    val transactions: List<WalletTx> = emptyList(),
) {
    override fun toString() = "Wallet(***)"
}

@Serializable
data class TopupRequest(val amountVnd: Long? = null, val settle: Boolean? = null)

@Serializable
enum class TopupStatus { PENDING, PAID, EXPIRED }

@Serializable
data class Topup(
    val topupId: String,
    val amountVnd: Long,
    val qrPayload: String,
    val status: TopupStatus,
    val expiresAt: String,
    val paidAt: String? = null,
    /** Pays the bills: the server collects them when the top-up is paid. */
    val settle: Boolean = false,
)

@Serializable
data class HistoryItem(val titleId: String, val title: String, val outAt: String, val returnedAt: String? = null)

@Serializable
enum class ReservationStatus { WAITING, READY, FULFILLED, CANCELLED, EXPIRED }

@Serializable
data class Reservation(
    val reservationId: String,
    val titleId: String,
    val title: String,
    val placedAt: String,
    val readyAt: String? = null,
    val status: ReservationStatus = ReservationStatus.WAITING,
    /** A shelf hold (SPEC.md §6.3): placed with copies on the shelf, held at once for a short pickup window. */
    val fromShelf: Boolean = false,
    /** While READY: collect the copy before this instant. */
    val holdUntil: String? = null,
    /** The borrowing ticket the member gives the librarian; null once served, or from an older server. */
    val ticketCode: String? = null,
    /** While READY: the librarian has put the copy on the holds shelf. */
    val onHoldsShelf: Boolean = false,
    /** While READY: which copy is held, and (until it is on the holds shelf) where it stands. */
    val barcode: String? = null,
    val shelf: String? = null,
)
