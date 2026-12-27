package shelftap.android.session

import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.util.Base64
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import shelftap.android.api.ApiException
import shelftap.android.api.AuthApi
import shelftap.android.api.CardAuthRequest
import shelftap.android.api.CccdAuthRequest
import shelftap.android.api.ErrorCode
import shelftap.android.api.LoginRequest
import shelftap.android.api.LogoutRequest
import shelftap.android.api.Me
import shelftap.android.api.Net
import shelftap.android.api.ForgotPasswordCompleteRequest
import shelftap.android.api.ForgotPasswordRequest
import shelftap.android.api.CodeSent
import shelftap.android.api.RegisterCompleteRequest
import shelftap.android.api.RegisterEmailRequest
import shelftap.android.api.RegisterVerifyRequest
import shelftap.android.api.RefreshRequest
import shelftap.android.api.StaffLoginRequest
import shelftap.android.api.TokenPair
import shelftap.android.api.TokenSource
import shelftap.android.api.apiCall
import shelftap.android.data.TrustedAccountStore
import shelftap.android.nfc.CardClient
import shelftap.android.nfc.CardLink
import shelftap.android.nfc.CccdLink
import shelftap.android.security.IntegritySource
import shelftap.android.security.RefreshTokenVault
import shelftap.android.security.VaultKeyInvalidatedException
import shelftap.android.security.VaultLockedException
import shelftap.android.security.VaultStatus

/** The random UUID of this install; a refresh token is bound to it server-side. */
fun interface DeviceIdProvider {
    suspend fun get(): String
}

/**
 * Owns the tokens. The access token lives in memory only; the refresh token goes through the [RefreshTokenVault] and is
 * re-stored on every rotation before the new access token is used. One refresh at a time ([refreshLock]).
 */
class SessionManager(
    private val authApi: AuthApi,
    private val vault: RefreshTokenVault,
    private val deviceIds: DeviceIdProvider,
    private val integrity: IntegritySource,
    /** Called when the member has just proved who they are (password, card, biometric), so the app can count it as activity. Not called on a token renewal. */
    private val onSignedIn: () -> Unit = {},
    /** What this phone is called in the member's list of devices (the model). A label only. */
    private val deviceName: () -> String? = { null },
    /** The accounts the CCCD login offers; null keeps none (tests, the UI audit). */
    private val trusted: TrustedAccountStore? = null,
) : TokenSource {
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    @Volatile
    private var access: String? = null
    private val refreshLock = Mutex()

    override fun accessToken(): String? = access

    /**
     * Looks at the vault and either logs in with the stored refresh token or says why it cannot. Safe to call again to retry.
     * [idleExpired]: the app was idle for longer than the limit before this process started (see ActivityStore). An open
     * session then ends here, as it would have in the running app, instead of being renewed without a prompt. A vault that is
     * locked by the biometric stays locked: the biometric is the prompt.
     */
    suspend fun restore(idleExpired: Boolean = false) {
        refreshLock.withLock {
            try {
                when (vault.status()) {
                    VaultStatus.EMPTY -> _state.value = SessionState.LoggedOut()
                    VaultStatus.LOCKED -> _state.value = SessionState.Locked
                    VaultStatus.UNLOCKED -> if (idleExpired) endIdleSession() else doRefresh()
                }
            } catch (_: VaultKeyInvalidatedException) {
                wipe(LogoutReason.LOCK_KEY_INVALIDATED)
            }
        }
    }

    /**
     * Locked -> biometric -> refresh. [authenticate] shows BiometricPrompt on the cipher and returns it authenticated,
     * or null when the user cancelled (the app stays locked).
     */
    suspend fun unlock(authenticate: suspend (Cipher) -> Cipher?) {
        if (_state.value !is SessionState.Locked) return
        try {
            vault.finishUnlock(authenticate(vault.beginUnlock()) ?: return)
        } catch (_: VaultKeyInvalidatedException) {
            refreshLock.withLock { wipe(LogoutReason.LOCK_KEY_INVALIDATED) }
            return
        }
        restore()
        if (_state.value.signedIn) onSignedIn()
    }

    suspend fun login(email: String, password: String) {
        val pair = apiCall { authApi.login(LoginRequest(email, password, deviceIds.get(), deviceName()), integrity.header()) }
        trustAfterPassword(email, pair) // before [adopt]: the new state takes the sign-in screen, and this call's scope, away
        adopt(pair)
        onSignedIn()
    }

    /**
     * Librarian login (API.md "Staff"). The role in the server's access token picks the screens; a token without a staff role is
     * not taken as a session. Trusts no account and collects nothing about the member who used the phone before.
     */
    suspend fun staffLogin(username: String, password: String) {
        val pair = apiCall { authApi.staffLogin(StaffLoginRequest(username, password, deviceIds.get()), integrity.header()) }
        if (staffRole(pair.accessToken) == null) throw ApiException.Http(403, ErrorCode.FORBIDDEN, null)
        quietly { signedIn(null) } // so that a revoked staff session deletes no member's trusted account
        adopt(pair)
        onSignedIn()
    }

    /** Forgot password step 1: mails a code to [email] when it belongs to a member (the answer is the same either way). */
    suspend fun requestRecoveryCode(email: String): CodeSent = apiCall { authApi.forgotPassword(ForgotPasswordRequest(email)) }

    /** Step 2: sets the new password. Signs nobody in: the member logs in with it afterwards. */
    suspend fun completeRecovery(email: String, code: String, newPassword: String) {
        apiCall { authApi.forgotPasswordComplete(ForgotPasswordCompleteRequest(email, code, newPassword)) }
        quietly { forgetEmail(email) } // a password change ends the trust
    }

    /** Self-registration step 1: mails a code to [email]. Always accepted for a well-formed email (the server does not say whether it is a member). */
    suspend fun requestRegistrationCode(email: String): CodeSent = apiCall { authApi.registerEmail(RegisterEmailRequest(email)) }

    /** Step 2: the code proves the email; the answer is a single-use registration token the caller keeps in memory only. */
    suspend fun verifyRegistrationCode(email: String, code: String): String =
        apiCall { authApi.registerVerify(RegisterVerifyRequest(email, code)) }.registrationToken

    /** Step 3: the account is created only now; the member is signed in on this phone exactly as after a password login (trusted device). */
    suspend fun completeRegistration(registrationToken: String, fullName: String, password: String) {
        val request = RegisterCompleteRequest(registrationToken, fullName, password, deviceIds.get(), deviceName())
        val pair = apiCall { authApi.registerComplete(request, integrity.header()) }
        quietly { signedIn(null) } // a new account has no CCCD on file, so nothing to trust yet
        adopt(pair)
        onSignedIn()
    }

    /**
     * Card session -> password session, after a 403 STEP_UP_REQUIRED (history and privacy need a password login).
     * A wrong password leaves the card session as it was; on success the card session's refresh token is revoked.
     */
    suspend fun stepUpLogin(email: String, password: String) {
        val cardSessionToken = try { vault.load() } catch (_: VaultLockedException) { null } catch (_: VaultKeyInvalidatedException) { null }
        login(email, password)
        if (cardSessionToken != null) {
            try {
                apiCall { authApi.logout(LogoutRequest(cardSessionToken)) }
            } catch (_: ApiException) {
                // Offline: the old token simply expires; the new password session is already in place.
            }
        }
    }

    /** SELECT + GET STATUS, server challenge, two AUTHENTICATE APDUs, server verifies. The card stays in the field throughout. */
    suspend fun cardLogin(link: CardLink) {
        val card = CardClient(link)
        val cardId = withContext(Dispatchers.IO) { card.readCardId() }
        val nonce = Base64.getDecoder().decode(apiCall { authApi.challenge(cardId) }.nonce)
        val signature = withContext(Dispatchers.IO) { card.sign(nonce) }
        val request = CardAuthRequest(
            nonce = Base64.getEncoder().encodeToString(nonce),
            signature = Base64.getEncoder().encodeToString(signature),
            deviceId = deviceIds.get(),
            deviceName = deviceName(),
        )
        val pair = apiCall { authApi.cardAuth(cardId, request, integrity.header()) }
        noteSignIn(pair, picked = null)
        adopt(pair)
        onSignedIn()
    }

    /**
     * CCCD login (API.md "CCCD login"): read EF.SOD, DG1 and DG15, get the server's nonce, have the chip sign it, send all four.
     * The server checks the government signature and the chip's signature; the phone decides nothing. The card stays in the field.
     */
    suspend fun cccdLogin(chip: CccdLink, memberId: String? = null) {
        val files = withContext(Dispatchers.IO) { chip.readFiles() }
        val nonce = Base64.getDecoder().decode(apiCall { authApi.cccdChallenge() }.nonce)
        val signature = withContext(Dispatchers.IO) { chip.sign(nonce) }
        val b64 = Base64.getEncoder()
        val request = CccdAuthRequest(
            nonce = b64.encodeToString(nonce),
            sod = b64.encodeToString(files.sod),
            dg1 = b64.encodeToString(files.dg1),
            dg15 = b64.encodeToString(files.dg15),
            signature = b64.encodeToString(signature),
            deviceId = deviceIds.get(),
            deviceName = deviceName(),
        )
        val pair = try {
            apiCall { authApi.cccdAuth(request, integrity.header()) }
        } catch (e: ApiException.Http) {
            // The server no longer trusts this phone for the member the list offered.
            if (e.code == ErrorCode.DEVICE_NOT_TRUSTED && memberId != null) quietly { forget(memberId) }
            throw e
        }
        noteSignIn(pair, picked = memberId)
        adopt(pair)
        onSignedIn()
    }

    /** Server-side revoke when the vault is readable (best effort), then wipe everything local. */
    suspend fun logout(reason: LogoutReason? = null) {
        // Signing out keeps the account trusted (with its CAN): that is how the next CCCD login finds it. The member removes it from the list there.
        val token = try { vault.load() } catch (_: VaultLockedException) { null } catch (_: VaultKeyInvalidatedException) { null }
        if (token != null) {
            try {
                apiCall { authApi.logout(LogoutRequest(token)) }
            } catch (_: ApiException) {
                // Offline or already revoked: the local wipe below is what matters.
            }
        }
        wipe(reason)
    }

    /** The member took this account off the CCCD login list: its stored CAN goes. */
    suspend fun forgetTrusted(memberId: String) = quietly { forget(memberId) }

    /** The member erased their account: nothing of it stays on the phone. */
    suspend fun accountErased() {
        quietly { forgetSession() }
        logout()
    }

    /** Drops the access token and the unlock secret; with a biometric lock the next use needs the biometric. No-op without a lock. */
    suspend fun lockIfEnabled() {
        if (_state.value.signedIn && vault.isLockEnabled()) {
            access = null
            vault.lock()
            _state.value = SessionState.Locked
        }
    }

    fun requirePasswordChange() {
        _state.value = when (_state.value) {
            SessionState.Active -> SessionState.PasswordChangeRequired
            is SessionState.StaffActive -> SessionState.StaffPasswordChangeRequired
            else -> return
        }
    }

    suspend fun passwordChanged() {
        quietly { forgetSession() }
        _state.value = when (_state.value) {
            SessionState.PasswordChangeRequired -> SessionState.Active
            SessionState.StaffPasswordChangeRequired -> SessionState.StaffActive(staffRole(access) ?: return)
            else -> return
        }
    }

    /** 401 TOKEN_INVALID path, on an OkHttp thread. Skips the refresh when another call already renewed the token. */
    override fun refreshAfterUnauthorized(failedToken: String): String? = runBlocking {
        refreshLock.withLock {
            val current = access
            if (current != null && current != failedToken) current else if (doRefresh()) access else null
        }
    }

    private suspend fun trustAfterPassword(email: String, pair: TokenPair) {
        if (trusted == null) return
        quietly { signedIn(null) }
        val can = pair.cccdCan
        // No CCCD on file: nothing to keep. A forced change means the password was just reset, which ends the trust.
        if (can == null || pair.mustChangePassword) return quietly { forgetEmail(email) }
        val me = whoIs(pair)
        quietly { if (me != null) trust(me.memberId, me.fullName, me.email, can) else renew(email, can) }
    }

    /** A card or CCCD login: which account this session is, so that a password change or a revoked session deletes it. Asks the server only when there is one to delete. */
    private suspend fun noteSignIn(pair: TokenPair, picked: String?) = quietly {
        val memberId = if (list().isEmpty()) null else whoIs(pair)?.memberId ?: picked
        signedIn(memberId)
    }

    private suspend fun whoIs(pair: TokenPair): Me? = try {
        apiCall { authApi.me("Bearer ${pair.accessToken}") }
    } catch (_: ApiException) {
        null
    }

    /** The trusted list is a convenience: a phone that cannot write it still signs in and out. */
    private suspend inline fun quietly(block: TrustedAccountStore.() -> Unit) {
        try {
            trusted?.block()
        } catch (_: IOException) {
        } catch (_: GeneralSecurityException) {
        } catch (_: ProviderException) {
        }
    }

    private suspend fun adopt(pair: TokenPair) {
        vault.save(pair.refreshToken)
        access = pair.accessToken
        val role = staffRole(pair.accessToken)
        _state.value = when {
            role == null -> if (pair.mustChangePassword) SessionState.PasswordChangeRequired else SessionState.Active
            pair.mustChangePassword -> SessionState.StaffPasswordChangeRequired
            else -> SessionState.StaffActive(role)
        }
    }

    /**
     * The staff role of the server's access token (JWT claim "role"), or null for a member. Read, not verified: it only picks
     * screens, and the server checks the token on every request.
     */
    private fun staffRole(accessToken: String?): StaffRole? {
        val payload = accessToken?.split('.')?.getOrNull(1) ?: return null
        val role = try {
            val json = Net.json.parseToJsonElement(Base64.getUrlDecoder().decode(payload).decodeToString())
            ((json as? JsonObject)?.get("role") as? JsonPrimitive)?.content
        } catch (_: IllegalArgumentException) { // not Base64, or not JSON (SerializationException)
            return null
        }
        return StaffRole.entries.firstOrNull { it.name == role }
    }

    /** Caller holds [refreshLock]. True when a fresh access token is in place. */
    private suspend fun doRefresh(): Boolean {
        val token = try {
            vault.load()
        } catch (_: VaultLockedException) {
            access = null
            _state.value = SessionState.Locked
            return false
        } catch (_: VaultKeyInvalidatedException) {
            wipe(LogoutReason.LOCK_KEY_INVALIDATED)
            return false
        }
        if (token == null) {
            // Several requests can queue behind one refresh. The first that fails wipes with its reason; the ones behind it find the
            // vault empty and must not replace that reason with none.
            if (_state.value !is SessionState.LoggedOut) wipe(null)
            return false
        }
        try {
            adopt(apiCall { authApi.refresh(RefreshRequest(token, deviceIds.get()), integrity.header()) })
            return true
        } catch (e: ApiException.Http) {
            // Refused: the session was revoked (ended from another device, password change) or ran out.
            if (e.code == ErrorCode.TOKEN_REUSED || e.code == ErrorCode.TOKEN_INVALID) quietly { forgetSession() }
            when (e.code) {
                ErrorCode.TOKEN_REUSED -> wipe(LogoutReason.TOKEN_REUSED)
                ErrorCode.TOKEN_INVALID -> wipe(LogoutReason.SESSION_EXPIRED)
                else -> markOfflineIfStarting()
            }
        } catch (_: ApiException.Network) {
            markOfflineIfStarting()
        }
        return false
    }

    /** Caller holds [refreshLock]. Wipes at once, then tells the server (best effort) so the screen is not held up by the network. */
    private suspend fun endIdleSession() {
        val token = try { vault.load() } catch (_: VaultLockedException) { null } catch (_: VaultKeyInvalidatedException) { null }
        wipe(LogoutReason.INACTIVITY)
        if (token != null) {
            try {
                apiCall { authApi.logout(LogoutRequest(token)) }
            } catch (_: ApiException) {
                // Offline or already revoked: the local wipe is what matters.
            }
        }
    }

    private fun markOfflineIfStarting() {
        val s = _state.value
        if (s is SessionState.Loading || s is SessionState.Locked || s is SessionState.Offline) _state.value = SessionState.Offline
    }

    private suspend fun wipe(reason: LogoutReason?) {
        access = null
        vault.clear()
        // A new fingerprint on the phone may be someone else's: no account stays trusted. Before the state changes, so the login offers none.
        if (reason == LogoutReason.LOCK_KEY_INVALIDATED) quietly { clear() }
        _state.value = SessionState.LoggedOut(reason)
    }
}
