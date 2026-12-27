package shelftap.android.session

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import shelftap.android.api.ApiException
import shelftap.android.api.ApiHarness
import shelftap.android.api.ErrorCode
import shelftap.android.reminder.DueReminder
import shelftap.android.reminder.ReminderAlarms
import shelftap.android.reminder.ReminderService
import shelftap.android.reminder.ReminderSettings
import shelftap.android.reminder.ReservationReadyMonitor
import shelftap.android.reminder.ReservationReadyScheduler
import shelftap.android.reminder.ReservationReadyStore
import shelftap.android.reminder.SessionCue
import shelftap.android.reminder.sessionCue

/** An unsigned access token with the server's "role" claim; the app only reads it. */
internal fun jwt(role: String): String {
    fun b64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
    return "${b64("""{"typ":"at+jwt"}""")}.${b64("""{"sub":"s1","role":"$role"}""")}.sig"
}

/** The librarian login: which screens the role picks, and that nothing made for members runs in a staff session. */
class StaffSessionTest {
    @Test
    fun staffLoginSendsUsernameAndDeviceAndTheRolePicksTheState() = runBlocking {
        ApiHarness().use { h ->
            var signedIn = 0
            h.enqueueTokens(jwt("LIBRARIAN"), "r1")
            h.session.staffLogin("lan", "secret pass")

            assertEquals(SessionState.StaffActive(StaffRole.LIBRARIAN), h.session.state.value)
            assertEquals("r1", h.vault.token)
            val sent = h.server.takeRequest()
            assertEquals("/api/staff/login", sent.url.encodedPath)
            assertEquals("""{"username":"lan","password":"secret pass","deviceId":"device-1"}""", sent.body!!.utf8())
        }
    }

    @Test
    fun aForcedPasswordChangeStaysAStaffState() = runBlocking {
        ApiHarness().use { h ->
            h.enqueueTokens(jwt("ADMIN"), "r1", mustChangePassword = true)
            h.session.staffLogin("an", "x")
            assertEquals(SessionState.StaffPasswordChangeRequired, h.session.state.value)

            h.session.passwordChanged()
            assertEquals(SessionState.StaffActive(StaffRole.ADMIN), h.session.state.value)

            h.session.requirePasswordChange() // the server said PASSWORD_CHANGE_REQUIRED on a later call
            assertEquals(SessionState.StaffPasswordChangeRequired, h.session.state.value)
        }
    }

    @Test
    fun aTokenWithoutAStaffRoleIsNotTakenAsAStaffSession() = runBlocking {
        ApiHarness().use { h ->
            h.enqueueTokens(jwt("MEMBER"), "r1")
            val e = assertFailsWith<ApiException.Http> { h.session.staffLogin("an", "x") }

            assertEquals(ErrorCode.FORBIDDEN, e.code)
            assertNull(h.vault.token)
            assertNull(h.session.accessToken())
        }
    }

    @Test
    fun aRestoredSessionIsRoutedByTheRoleOfTheNewAccessToken() = runBlocking {
        for ((access, expected) in listOf(
            jwt("LIBRARIAN") to SessionState.StaffActive(StaffRole.LIBRARIAN),
            jwt("ADMIN") to SessionState.StaffActive(StaffRole.ADMIN),
            jwt("MEMBER") to SessionState.Active,
            "not-a-jwt" to SessionState.Active,
            "a.%%%.c" to SessionState.Active,
        )) {
            ApiHarness(FakeVault(token = "r0")).use { h ->
                h.enqueueTokens(access, "r1")
                h.session.restore()
                assertEquals(expected, h.session.state.value, access)
            }
        }
    }

    @Test
    fun theIdleLimitEndsAStaffSessionToo() {
        val tracker = InactivityTracker(1_000) { 0L }.also { it.restoreIdle(1_000) }
        assertTrue(idleLogoutDue(tracker, SessionState.StaffActive(StaffRole.LIBRARIAN)))
        assertTrue(idleLogoutDue(tracker, SessionState.StaffPasswordChangeRequired))
    }

    private class Ready : ReservationReadyStore {
        override val readyEnabled = MutableStateFlow(true)
        var ids = setOf("res-of-the-member")
        override suspend fun notifiedStagedIds() = emptySet<String>()
        override suspend fun setNotifiedStagedIds(ids: Set<String>) = Unit
        override suspend fun notifiedReadyIds() = ids
        override suspend fun setNotifiedReadyIds(ids: Set<String>) { this.ids = ids }
    }

    private class Alarms : ReminderSettings, ReminderAlarms {
        override val enabled = MutableStateFlow(true)
        var scheduled = setOf(20_000, 20_001)
        val cancelled = mutableListOf<Int>()
        override suspend fun scheduledIds() = scheduled
        override suspend fun setScheduledIds(ids: Set<Int>) { scheduled = ids }
        override fun set(id: Int, reminder: DueReminder) = error("no alarm is set for staff")
        override fun cancel(id: Int) { cancelled += id }
    }

    @Test
    fun aStaffSessionStartsNoMemberWorkerAndEndsTheMembersAlarms() = runBlocking {
        ApiHarness().use { h ->
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val ready = Ready()
            var scheduled = 0
            var cancelled = 0
            val scheduler = object : ReservationReadyScheduler {
                override fun schedule() { scheduled++ }
                override fun cancel() { cancelled++ }
            }
            val alarms = Alarms()
            val cues = h.session.state.map(::sessionCue)
            ReservationReadyMonitor(ready, scheduler, { error("no /api/me for staff") }, { true }) {}.bind(scope, cues)
            ReminderService(alarms, alarms, { error("no /api/me for staff") }, { true }).bind(scope, cues)

            h.enqueueTokens(jwt("LIBRARIAN"), "r1")
            h.session.staffLogin("lan", "x")

            withTimeout(5_000) { h.session.state.first { it is SessionState.StaffActive } }
            assertEquals(SessionCue.ENDED, sessionCue(h.session.state.value))
            assertEquals(0, scheduled)
            assertTrue(cancelled > 0)
            assertTrue(ready.ids.isEmpty())
            assertEquals(listOf(20_000, 20_001), alarms.cancelled)
            assertEquals(1, h.server.requestCount) // only the login itself
            scope.cancel()
        }
    }
}
