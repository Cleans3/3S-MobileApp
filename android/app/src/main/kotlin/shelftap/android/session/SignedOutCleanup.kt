package shelftap.android.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.runningFold

/**
 * Runs [cleanup] each time a session that had been signed in ends, whatever the reason (the member, the server, the idle limit).
 * The covers of the image cache are the reason: the reading history and the loans show covers, and the cache keeps them in memory and in
 * a file cache on the phone, unencrypted, after the member has left. A session found expired when the app starts (signed in by the last
 * process) counts as ended; a start that finds no session at all runs nothing.
 */
class SignedOutCleanup(private val cleanup: suspend () -> Unit) {
    fun bind(scope: CoroutineScope, states: Flow<SessionState>) {
        states
            .runningFold(Step(signedIn = false, ended = false)) { last, state ->
                when (state) {
                    // a reason means the app itself dropped a stored session, also one found expired at start (the last process signed in)
                    is SessionState.LoggedOut -> Step(signedIn = false, ended = last.signedIn || state.reason != null)
                    SessionState.Loading -> Step(signedIn = last.signedIn, ended = false)
                    else -> Step(signedIn = true, ended = false) // a stored session: active, locked, offline or a forced password change
                }
            }
            .onEach { if (it.ended) cleanup() }
            .launchIn(scope)
    }

    private data class Step(val signedIn: Boolean, val ended: Boolean)
}
