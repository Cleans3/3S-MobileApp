package shelftap.android.session

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import shelftap.android.api.ApiException
import shelftap.android.api.ApiHarness
import shelftap.android.data.TrustedStoreHarness
import shelftap.android.nfc.CccdFiles
import shelftap.android.nfc.CccdLink

/** When the session ends the trust in an account (its CAN is deleted), and when it must not. */
class TrustedLoginTest {
    private fun test(block: suspend (ApiHarness, TrustedStoreHarness) -> Unit) = TrustedStoreHarness().use { t ->
        ApiHarness(trusted = t.store).use { h -> runBlocking { block(h, t) } }
    }

    private fun tokens(can: String?, mustChange: Boolean = false) =
        """{"accessToken":"at","accessExpiresIn":900,"refreshToken":"rt","mustChangePassword":$mustChange,"cccdCan":${can?.let { "\"$it\"" }}}"""

    private suspend fun ApiHarness.passwordLogin(can: String? = "123456") {
        enqueue(200, tokens(can))
        if (can != null) enqueue(200, ApiHarness.ME_JSON)
        session.login("an@x.vn", "password-1")
    }

    private suspend fun TrustedStoreHarness.ids() = store.list().map { it.memberId }

    @Test
    fun aPasswordLoginWithACanTrustsTheAccount() = test { h, t ->
        h.passwordLogin()
        val account = t.store.list().single()
        assertEquals(listOf("m1", "An Nguyen", "an@x.vn", "123456"), listOf(account.memberId, account.fullName, account.email, account.can))
        assertEquals("/api/auth/login", h.server.takeRequest().url.encodedPath)
        val me = h.server.takeRequest()
        assertEquals("/api/me" to "Bearer at", me.url.encodedPath to me.headers["Authorization"])
        assertEquals(SessionState.Active, h.session.state.value)
    }

    @Test
    fun aPasswordLoginWithNoCccdOnFileForgetsTheAccount() = test { h, t ->
        h.passwordLogin()
        h.passwordLogin(can = null)
        assertEquals(emptyList(), t.ids())
    }

    @Test
    fun signingOutKeepsTheAccountAndItsCan() = test { h, t ->
        h.passwordLogin()
        h.enqueue(204)
        h.session.logout()
        assertEquals(listOf("m1" to "123456"), t.store.list().map { it.memberId to it.can })
    }

    @Test
    fun threeAccountsStayThroughSignOuts() = test { h, t ->
        t.store.trust("m2", "Binh Tran", "binh@x.vn", "654321")
        t.store.trust("m3", "Chi Le", "chi@x.vn", "111222")
        h.passwordLogin()
        h.enqueue(204)
        h.session.logout()
        assertEquals(setOf("m1", "m2", "m3"), t.ids().toSet())
    }

    @Test
    fun removingAnAccountFromTheListForgetsThatOneOnly() = test { h, t ->
        h.passwordLogin()
        t.store.trust("m2", "Binh Tran", "binh@x.vn", "654321")
        h.session.forgetTrusted("m1")
        assertEquals(listOf("m2"), t.ids())
    }

    @Test
    fun erasingTheAccountForgetsIt() = test { h, t ->
        h.passwordLogin()
        h.enqueue(204)
        h.session.accountErased()
        assertEquals(emptyList(), t.ids())
    }

    @Test
    fun anIdleLogoutKeepsIt() = test { h, t ->
        h.passwordLogin()
        h.enqueue(204)
        h.session.logout(LogoutReason.INACTIVITY)
        assertEquals(listOf("m1"), t.ids())
    }

    @Test
    fun aRefreshRefusedByTheServerForgetsIt() {
        for (code in listOf("TOKEN_INVALID", "TOKEN_REUSED")) test { h, t ->
            h.passwordLogin()
            h.enqueueProblem(401, code)
            h.session.restore()
            assertEquals(emptyList(), t.ids(), code)
        }
    }

    @Test
    fun aRefreshThatOnlyFailsKeepsIt() = test { h, t ->
        h.passwordLogin()
        h.enqueueProblem(503, "UNKNOWN")
        h.session.restore()
        assertEquals(listOf("m1"), t.ids())
    }

    @Test
    fun aLockKeyInvalidatedByANewFingerprintForgetsEveryAccount() = test { h, t ->
        h.passwordLogin()
        t.store.trust("m2", "Binh Tran", "binh@x.vn", "654321")
        h.vault.lockEnabled = true
        h.vault.unlocked = false
        h.session.restore() // -> Locked
        h.vault.invalidated = true
        h.session.unlock { it }
        assertEquals(emptyList(), t.ids())
        assertEquals(SessionState.LoggedOut(LogoutReason.LOCK_KEY_INVALIDATED), h.session.state.value)
    }

    @Test
    fun changingThePasswordForgetsIt() = test { h, t ->
        h.passwordLogin()
        h.session.passwordChanged()
        assertEquals(emptyList(), t.ids())
    }

    @Test
    fun recoveringThePasswordForgetsIt() = test { h, t ->
        h.passwordLogin()
        h.enqueue(204)
        h.session.completeRecovery("AN@x.vn", "123456", "password-2")
        assertEquals(emptyList(), t.ids())
    }

    @Test
    fun aCccdLoginTheServerNoLongerTrustsForgetsThePickedAccount() = test { h, t ->
        h.passwordLogin()
        h.enqueue(200, """{"nonce":"${Base64.getEncoder().encodeToString(ByteArray(8))}"}""")
        h.enqueueProblem(403, "DEVICE_NOT_TRUSTED")
        val chip = object : CccdLink {
            override fun readFiles() = CccdFiles(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3))
            override fun sign(nonce: ByteArray) = byteArrayOf(4)
        }
        assertFailsWith<ApiException.Http> { h.session.cccdLogin(chip, "m1") }
        assertEquals(emptyList(), t.ids())
    }
}
