package shelftap.android.ui

import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ErrorCode

class AccountRulesTest {
    @Test
    fun emailMustLookLikeAnAddressAndFit254() {
        assertTrue(isEmailWellFormed("an@x.vn"))
        assertTrue(isEmailWellFormed("  an.nguyen+lib@mail.example.com "))
        listOf("", "an", "an@", "@x.vn", "an@x", "an@x.", "an@@x.vn", "a n@x.vn", "an@.vn").forEach { assertFalse(isEmailWellFormed(it), it) }
        assertFalse(isEmailWellFormed("a".repeat(250) + "@x.vn")) // 255 characters
    }

    @Test
    fun theCodeFieldKeepsSixDigitsOnly() {
        assertEquals("123456", codeDigits("123 456"))
        assertEquals("123456", codeDigits("12-34-56-78"))
        assertEquals("12", codeDigits("1a2b"))
        assertEquals("", codeDigits("abc"))
    }

    @Test
    fun passwordPolicyIsEightTo128AndTypedTwice() {
        assertFalse(isPasswordLongEnough("1234567"))
        assertTrue(isPasswordLongEnough("12345678"))
        assertTrue(isPasswordLongEnough("x".repeat(128)))
        assertFalse(isPasswordLongEnough("x".repeat(129)))
        assertFalse(passwordsMatch("", ""))
        assertFalse(passwordsMatch("abcdefgh", "abcdefgH"))
        assertTrue(passwordsMatch("abcdefgh", "abcdefgh"))
    }

    @Test
    fun registerFormNeedsANameAndAMatchingLongPassword() {
        assertTrue(isRegisterFormValid("An Nguyen", "correct horse", "correct horse"))
        assertFalse(isRegisterFormValid("  ", "correct horse", "correct horse"))
        assertFalse(isRegisterFormValid("x".repeat(101), "correct horse", "correct horse"))
        assertFalse(isRegisterFormValid("An", "short", "short"))
        assertFalse(isRegisterFormValid("An", "correct horse", "correct hors"))
    }

    @Test
    fun changeFormNeedsTheCurrentPasswordAndADifferentNewOne() {
        assertTrue(isPasswordChangeValid("old-password", "new-password", "new-password"))
        assertFalse(isPasswordChangeValid("", "new-password", "new-password"))
        assertFalse(isPasswordChangeValid("same-password", "same-password", "same-password"))
        assertFalse(isPasswordChangeValid("old-password", "new-password", "other-password"))
    }

    @Test
    fun theTenDayRuleBlocksOnlyUntilTheDate() {
        val now = Instant.parse("2026-12-16T00:00:00Z")
        assertEquals(Instant.parse("2026-12-20T03:00:00Z"), passwordChangeBlockedUntil("2026-12-20T03:00:00Z", now))
        assertNull(passwordChangeBlockedUntil("2026-12-16T00:00:00Z", now)) // exactly now: open
        assertNull(passwordChangeBlockedUntil("2026-12-01T00:00:00Z", now))
        assertNull(passwordChangeBlockedUntil(null, now))
        assertNull(passwordChangeBlockedUntil("not a date", now))
    }

    @Test
    fun theDateIsShownDayMonthYearInTheGivenZone() {
        assertEquals("20/12/2026", formatDay(Instant.parse("2026-12-20T03:00:00Z"), ZoneOffset.UTC))
        assertEquals("21/12/2026", formatDay(Instant.parse("2026-12-20T20:00:00Z"), ZoneOffset.ofHours(7)))
        assertEquals("garbage", formatDay("garbage"))
    }

    @Test
    fun eachRegistrationFailureMapsToItsScreenReaction() {
        fun http(code: ErrorCode, attemptsLeft: Int? = null) = ApiException.Http(400, code, null, attemptsLeft)
        assertEquals(RegisterFailure.Show(uiText(R.string.err_code_invalid_left, 2)), registerFailure(http(ErrorCode.CODE_INVALID, 2)))
        assertEquals(RegisterFailure.Show(uiText(R.string.err_code_invalid)), registerFailure(http(ErrorCode.CODE_INVALID)))
        assertEquals(RegisterFailure.ResendCode(uiText(R.string.err_code_expired)), registerFailure(http(ErrorCode.CODE_EXPIRED)))
        assertEquals(RegisterFailure.ResendCode(uiText(R.string.err_code_expired)), registerFailure(http(ErrorCode.CODE_INVALID, 0))) // burned by the last wrong try
        assertEquals(RegisterFailure.Restart(uiText(R.string.err_registration_expired)), registerFailure(http(ErrorCode.REGISTRATION_EXPIRED)))
        assertEquals(RegisterFailure.EmailTaken(uiText(R.string.err_register_email_taken)), registerFailure(http(ErrorCode.CONFLICT)))
        assertEquals(RegisterFailure.Show(uiText(R.string.err_rate_limited_retry, 30L)), registerFailure(ApiException.Http(429, ErrorCode.RATE_LIMITED, 30)))
        assertEquals(RegisterFailure.Show(uiText(R.string.err_mail_unavailable)), registerFailure(http(ErrorCode.MAIL_UNAVAILABLE)))
        assertEquals(RegisterFailure.Show(uiText(R.string.err_password_weak)), registerFailure(http(ErrorCode.PASSWORD_TOO_WEAK)))
        assertEquals(RegisterFailure.Show(uiText(R.string.err_network)), registerFailure(ApiException.Network(java.io.IOException())))
    }

    @Test
    fun loanAndPasswordErrorsHaveTheirOwnWords() {
        assertEquals(uiText(R.string.err_identity_not_verified), ApiException.Http(403, ErrorCode.IDENTITY_NOT_VERIFIED, null).userMessage())
        val iso = "2026-12-20T12:00:00Z"
        assertEquals(uiText(R.string.err_password_too_soon, formatDay(iso)), ApiException.Http(409, ErrorCode.PASSWORD_CHANGE_TOO_SOON, null, nextAllowedAt = iso).userMessage())
        assertEquals(uiText(R.string.err_password_too_soon_nodate), ApiException.Http(409, ErrorCode.PASSWORD_CHANGE_TOO_SOON, null).userMessage())
    }
}
