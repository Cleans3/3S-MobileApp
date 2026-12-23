package shelftap.android.data

import androidx.datastore.preferences.core.stringPreferencesKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import shelftap.android.security.AesGcm

class TrustedAccountStoreTest {
    private suspend fun TrustedStoreHarness.signInWithPassword(id: String, can: String = "123456") {
        wall += 1_000
        store.trust(id, "Member $id", "$id@x.vn", can)
    }

    private suspend fun TrustedStoreHarness.ids() = store.list().map { it.memberId }

    @Test
    fun keepsAtMostTheMaximumAndDropsTheLeastRecentlyUsed() = TrustedStoreHarness(max = 3).use { h ->
        runBlocking {
            h.signInWithPassword("a")
            h.signInWithPassword("b")
            h.signInWithPassword("c")
            h.wall += 1_000
            h.store.signedIn("a") // used again (a CCCD login), so b is now the oldest
            h.signInWithPassword("d")
            assertEquals(listOf("d", "a", "c"), h.ids())
        }
    }

    @Test
    fun theListTheScreensWatchHoldsOnlyWhatIsStillTrusted() = TrustedStoreHarness().use { h ->
        runBlocking {
            h.signInWithPassword("a")
            assertEquals(listOf("a"), h.store.accounts.first().map { it.memberId })
            h.wall += TrustedAccountStore.TRUST_MS
            assertEquals(emptyList(), h.store.accounts.first())
        }
    }

    @Test
    fun aSecondPasswordLoginReplacesTheCanAndAddsNoEntry() = TrustedStoreHarness().use { h ->
        runBlocking {
            h.signInWithPassword("a", can = "111111")
            h.signInWithPassword("a", can = "222222")
            assertEquals(listOf("222222"), h.store.list().map { it.can })
        }
    }

    @Test
    fun ninetyDaysWithoutAPasswordLoginDeletesTheCanWhenItIsRead() = TrustedStoreHarness().use { h ->
        runBlocking {
            h.signInWithPassword("a")
            h.wall += TrustedAccountStore.TRUST_MS - 1
            h.store.signedIn("a") // a CCCD login does not extend the 90 days
            assertEquals(listOf("a"), h.ids())
            h.wall += 1
            assertEquals(emptyList(), h.ids())
            h.wall -= TrustedAccountStore.TRUST_MS // the clock set back brings nothing back: the entry is gone from disk
            assertEquals(emptyList(), h.ids())
        }
    }

    @Test
    fun endingTheSessionsTrustDeletesThatAccountOnly() = TrustedStoreHarness().use { h ->
        runBlocking {
            h.signInWithPassword("a")
            h.signInWithPassword("b")
            h.store.forgetSession()
            assertEquals(listOf("a"), h.ids())
            h.store.forgetSession() // no session left: nothing more goes
            assertEquals(listOf("a"), h.ids())
        }
    }

    @Test
    fun theFileHoldsNoCanNameOrEmailInTheClear() = TrustedStoreHarness().use { h ->
        runBlocking {
            h.signInWithPassword("a", can = "987654")
            val stored = h.dataStore.data.first()[stringPreferencesKey("trusted_accounts_blob")]!!
            val bytes = String(java.util.Base64.getDecoder().decode(stored), Charsets.ISO_8859_1)
            assertFalse("987654" in bytes || "a@x.vn" in bytes || "Member" in bytes)
        }
    }

    @Test
    fun aBlobThatCannotBeOpenedIsNoTrust() = TrustedStoreHarness().use { h ->
        runBlocking {
            h.signInWithPassword("a")
            val otherKey = AesGcm.key(AesGcm.newKeyBytes())
            val reinstalled = TrustedAccountStore(h.dataStore, { otherKey }, 3) { h.wall }
            assertTrue(reinstalled.list().isEmpty())
        }
    }
}
