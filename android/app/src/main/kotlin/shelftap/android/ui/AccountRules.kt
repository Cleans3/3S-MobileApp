package shelftap.android.ui

import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ErrorCode

// The client side of the account rules (registration and password change). The server checks every one of them again; these only say so early.

/** The server's policy for a password: 8 to 128 characters (the same for registration and a change). */
internal const val MIN_PASSWORD = 8
internal const val MAX_PASSWORD = 128
internal const val CODE_LENGTH = 6
internal const val MAX_EMAIL = 254
private const val MAX_NAME = 100
private const val MAX_RESEND_WAIT_S = 3600L

private val EMAIL = Regex("^[^@\\s]+@[^@\\s.]+(\\.[^@\\s.]+)+$")

/** Well-formed enough to send a code to (the mail itself is the real check). Surrounding spaces are ignored. */
fun isEmailWellFormed(raw: String): Boolean = raw.trim().let { it.length <= MAX_EMAIL && EMAIL.matches(it) }

/** What a code field keeps: digits only, at most [CODE_LENGTH] (pasted spaces and dashes drop out). */
fun codeDigits(raw: String): String = raw.filter { it in '0'..'9' }.take(CODE_LENGTH)

fun isPasswordLongEnough(password: String) = password.length in MIN_PASSWORD..MAX_PASSWORD

fun passwordsMatch(password: String, again: String) = password.isNotEmpty() && password == again

/** The registration form: a name and a password typed twice. */
fun isRegisterFormValid(fullName: String, password: String, again: String): Boolean =
    fullName.isNotBlank() && fullName.trim().length <= MAX_NAME && isPasswordLongEnough(password) && passwordsMatch(password, again)

/** The change form: all three fields, and a new password that is long enough, typed twice and not the old one. */
fun isPasswordChangeValid(current: String, new: String, again: String): Boolean =
    current.isNotEmpty() && isPasswordLongEnough(new) && new != current && passwordsMatch(new, again)

fun parseInstantOrNull(iso: String?): Instant? =
    try {
        iso?.let(Instant::parse)
    } catch (_: DateTimeParseException) {
        null
    }

/** When the 10-day rule is still closed: the instant it opens, or null when the member may change the password now. */
fun passwordChangeBlockedUntil(nextPasswordChangeAt: String?, now: Instant = Instant.now()): Instant? =
    parseInstantOrNull(nextPasswordChangeAt)?.takeIf { it.isAfter(now) }

private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

fun formatDay(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String = DAY.format(at.atZone(zone))


/**
 * One countdown that tells [onTick] the seconds left, every second, down to 0: how long "send the code again" stays off. Starting
 * again replaces the running one. Lives in the view model's scope, so it ends with the screen.
 */
class ResendTimer(private val scope: CoroutineScope, private val onTick: (Int) -> Unit) {
    private var job: Job? = null

    fun start(seconds: Int) {
        job?.cancel()
        val total = seconds.coerceAtLeast(0)
        onTick(total)
        if (total == 0) return
        job = scope.launch {
            var left = total
            while (left > 0) {
                delay(1_000)
                left--
                onTick(left)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        onTick(0)
    }

    /** A rate limit's Retry-After, in the unit [start] takes (capped: a header is not trusted with an hour-long wait). */
    fun startAfter(retryAfterSeconds: Long) = start(retryAfterSeconds.coerceIn(1, MAX_RESEND_WAIT_S).toInt())
}

/** What a failed registration step means for the screen, apart from the words. */
@Immutable
sealed interface RegisterFailure {
    /** Show [message] and stay on the step. */
    data class Show(val message: UiText) : RegisterFailure

    /** The code is spent or out of time: stay on the code step with "send again" enabled. */
    data class ResendCode(val message: UiText) : RegisterFailure

    /** The registration token is gone: start over from the email. */
    data class Restart(val message: UiText) : RegisterFailure

    /** The email became a member meanwhile: the way on is the login. */
    data class EmailTaken(val message: UiText) : RegisterFailure
}

fun registerFailure(e: Throwable): RegisterFailure {
    val code = (e as? ApiException.Http)?.code
    return when (code) {
        ErrorCode.CODE_EXPIRED -> RegisterFailure.ResendCode(e.userMessage())
        // The last wrong try burns the code: the next one would only say it expired, so say so now.
        ErrorCode.CODE_INVALID -> if ((e as ApiException.Http).attemptsLeft == 0) RegisterFailure.ResendCode(uiText(R.string.err_code_expired)) else RegisterFailure.Show(e.userMessage())
        ErrorCode.REGISTRATION_EXPIRED -> RegisterFailure.Restart(e.userMessage())
        ErrorCode.CONFLICT -> RegisterFailure.EmailTaken(uiText(R.string.err_register_email_taken))
        else -> RegisterFailure.Show(e.userMessage())
    }
}
