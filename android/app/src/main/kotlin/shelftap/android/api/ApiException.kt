package shelftap.android.api

import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import retrofit2.HttpException

/** The `code` values of server/API.md. Clients branch on these, never on `detail`. */
enum class ErrorCode {
    VALIDATION_FAILED, PASSWORD_TOO_WEAK, INVALID_CREDENTIALS, ACCOUNT_LOCKED, TOKEN_INVALID, TOKEN_REUSED,
    PASSWORD_CHANGE_REQUIRED, FORBIDDEN, NOT_FOUND, CARD_NOT_ACTIVE, CARD_AUTH_FAILED, DEVICE_NOT_TRUSTED,
    CHALLENGE_EXPIRED, COPY_NOT_AVAILABLE, ALREADY_BORROWED_BY_YOU, LOAN_LIMIT_REACHED, UNPAID_FINE, RENEWAL_NOT_ALLOWED,
    RESERVED_BY_OTHER, ALREADY_RESERVED, ACCOUNT_HAS_OPEN_ITEMS, MEMBERSHIP_FEE_DUE, INSUFFICIENT_BALANCE, CONFLICT,
    RATE_LIMITED, STEP_UP_REQUIRED, KEY_ALREADY_REGISTERED,
    CODE_INVALID, CODE_EXPIRED, REGISTRATION_EXPIRED, RECOVERY_INVALID, PASSWORD_CHANGE_TOO_SOON, IDENTITY_NOT_VERIFIED, MAIL_UNAVAILABLE, UNKNOWN;

    companion object {
        fun parse(code: String?): ErrorCode = entries.firstOrNull { it.name == code } ?: UNKNOWN
    }
}

@Serializable
private data class Problem(val code: String? = null, val attemptsLeft: Int? = null, val nextAllowedAt: String? = null, val detail: String? = null)

/** What a problem+json body carries for the client: the `code`, and the two numbers some codes add (CODE_INVALID, PASSWORD_CHANGE_TOO_SOON). */
data class ProblemInfo(val code: ErrorCode, val attemptsLeft: Int? = null, val nextAllowedAt: String? = null)

private val ATTEMPTS_IN_DETAIL = Regex("attemptsLeft\\D{0,3}(\\d{1,2})")

/** Reads an application/problem+json body; anything else is UNKNOWN. Only the code and the two documented fields are read, never the text. */
fun parseProblem(body: String?): ProblemInfo =
    try {
        val p = body?.let { Net.json.decodeFromString<Problem>(it) }
        ProblemInfo(
            ErrorCode.parse(p?.code),
            // The server puts attemptsLeft in the body; a detail that spells it out is read the same way.
            p?.attemptsLeft ?: p?.detail?.let { ATTEMPTS_IN_DETAIL.find(it)?.groupValues?.get(1)?.toIntOrNull() },
            p?.nextAllowedAt,
        )
    } catch (_: SerializationException) {
        ProblemInfo(ErrorCode.UNKNOWN)
    }

/** Reads the `code` out of an application/problem+json body; anything else is UNKNOWN. */
fun problemCode(body: String?): ErrorCode = parseProblem(body).code

/** Messages carry status and code only: never the server's `detail`, a URL or a token. */
sealed class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Http(val status: Int, val code: ErrorCode, val retryAfterSeconds: Long?, val attemptsLeft: Int? = null, val nextAllowedAt: String? = null) :
        ApiException("HTTP $status $code")

    class Network(cause: Throwable) : ApiException("network error", cause)
}

/** Runs a Retrofit call and maps every failure to [ApiException]. */
suspend fun <T> apiCall(block: suspend () -> T): T =
    try {
        block()
    } catch (e: HttpException) {
        val body = try { e.response()?.errorBody()?.string() } catch (_: IOException) { null }
        val problem = parseProblem(body)
        throw ApiException.Http(
            status = e.code(),
            code = problem.code,
            retryAfterSeconds = e.response()?.headers()?.get("Retry-After")?.toLongOrNull(),
            attemptsLeft = problem.attemptsLeft,
            nextAllowedAt = problem.nextAllowedAt,
        )
    } catch (e: IOException) {
        throw ApiException.Network(e)
    } catch (e: SerializationException) {
        throw ApiException.Network(e)
    }
