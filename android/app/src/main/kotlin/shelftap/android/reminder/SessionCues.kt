package shelftap.android.reminder

import shelftap.android.session.LogoutReason
import shelftap.android.session.SessionState

/**
 * What a session means for the member's alarms and notifications. Signed out by the member, by the server (token reused) or by a
 * lock key that no longer works: nothing may outlive it. A timeout or an expired session is the same member on the same phone, so
 * their alarms stay. A librarian signing in on the phone ends them too: what was set belongs to a member.
 */
fun sessionCue(state: SessionState): SessionCue = when (state) {
    SessionState.Active -> SessionCue.ACTIVE
    is SessionState.StaffActive, SessionState.StaffPasswordChangeRequired -> SessionCue.ENDED
    is SessionState.LoggedOut ->
        if (state.reason == null || state.reason == LogoutReason.TOKEN_REUSED || state.reason == LogoutReason.LOCK_KEY_INVALIDATED) {
            SessionCue.ENDED
        } else {
            SessionCue.PAUSED
        }
    else -> SessionCue.PAUSED
}
