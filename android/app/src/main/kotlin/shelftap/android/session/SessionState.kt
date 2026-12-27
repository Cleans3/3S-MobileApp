package shelftap.android.session

/** Why the app dropped the session by itself (shown once on the login screen). */
enum class LogoutReason { SESSION_EXPIRED, TOKEN_REUSED, INACTIVITY, LOCK_KEY_INVALIDATED }

sealed interface SessionState {
    /** App start, before the stored refresh token has been looked at. */
    data object Loading : SessionState
    data class LoggedOut(val reason: LogoutReason? = null) : SessionState

    /** A refresh token is stored but the server could not be reached; retry is safe. */
    data object Offline : SessionState

    /** Biometric lock on and not yet unlocked in this process. */
    data object Locked : SessionState
    data object PasswordChangeRequired : SessionState
    data object Active : SessionState

    /** A librarian or admin. Never [Active], so nothing written for members (workers, alarms, `/api/me`) starts for staff. */
    data class StaffActive(val role: StaffRole) : SessionState
    data object StaffPasswordChangeRequired : SessionState
}

enum class StaffRole { LIBRARIAN, ADMIN }

/** A session with working tokens: the idle limit and the biometric lock apply to it. */
val SessionState.signedIn: Boolean
    get() = this is SessionState.Active || this is SessionState.PasswordChangeRequired ||
        this is SessionState.StaffActive || this is SessionState.StaffPasswordChangeRequired
