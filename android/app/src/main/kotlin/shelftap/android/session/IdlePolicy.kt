package shelftap.android.session

/**
 * The rule behind MainActivity.logoutIfIdle: only an open session can be ended for being idle. A locked one waits for the
 * biometric, a logged-out one has nothing to end. Kept here so it can be tested without an Activity.
 */
fun idleLogoutDue(tracker: InactivityTracker, state: SessionState): Boolean =
    tracker.expired() && (state is SessionState.Active || state is SessionState.PasswordChangeRequired)
