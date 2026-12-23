package shelftap.android.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import shelftap.android.security.AesGcm

/** A member who signed in with the password on this phone, so the CCCD login can open their chip without asking for the CAN. */
@Serializable
data class TrustedAccount(
    val memberId: String,
    val fullName: String,
    val email: String,
    val can: String,
    val lastPasswordLoginAt: Long,
    val lastUsedAt: Long,
) {
    override fun toString() = "TrustedAccount(***)"
}

/** The accounts and which of them the current session belongs to (null: none of them, or not known). */
@Serializable
private data class Trusted(val accounts: List<TrustedAccount> = emptyList(), val session: String? = null)

/**
 * The trusted accounts of this phone, at most [max] (the least recently used drops out), sealed as one AES-GCM blob under [key]
 * (a Keystore key in the app). An account is deleted when its trust ends: by the caller on sign-out, a password change or a
 * revoked session, and here when its last password login is older than [TRUST_MS].
 */
class TrustedAccountStore(
    private val store: DataStore<Preferences>,
    private val key: () -> SecretKey,
    private val max: Int,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * Most recently used first. Expired accounts are deleted before the first value. Opened only when the blob changes (the same file
     * holds other settings), and off the main thread (a Keystore call).
     */
    val accounts: Flow<List<TrustedAccount>> = store.data.map { it[BLOB] }.distinctUntilChanged()
        .map { live(open(it)).accounts }.onStart { list() }.flowOn(Dispatchers.IO)

    suspend fun list(): List<TrustedAccount> = change { it }.accounts

    /** A password login that returned a CAN: trusts the account (again) and ties the session to it. */
    suspend fun trust(memberId: String, fullName: String, email: String, can: String) {
        val now = clock()
        val account = TrustedAccount(memberId, fullName, email, can, lastPasswordLoginAt = now, lastUsedAt = now)
        change { t ->
            val others = t.accounts.filterNot { it.memberId == memberId || it.email.equals(email, ignoreCase = true) }
            Trusted((listOf(account) + others).take(max), memberId)
        }
    }

    /** A password login whose profile could not be fetched: an account already trusted under [email] is renewed, a new one is not added. */
    suspend fun renew(email: String, can: String) {
        val known = list().firstOrNull { it.email.equals(email, ignoreCase = true) } ?: return
        trust(known.memberId, known.fullName, known.email, can)
    }

    /** A new session of [memberId] (null when it is not known): a later password change or revoked session deletes that account only. */
    suspend fun signedIn(memberId: String?) {
        val now = clock()
        change { t -> Trusted(t.accounts.map { if (it.memberId == memberId) it.copy(lastUsedAt = now) else it }, memberId) }
    }

    /** The trust of the current session's account ended: password change, revoked session, account erased. */
    suspend fun forgetSession() {
        change { t -> Trusted(t.accounts.filterNot { it.memberId == t.session }, null) }
    }

    suspend fun forget(memberId: String) {
        change { t -> t.copy(accounts = t.accounts.filterNot { it.memberId == memberId }) }
    }

    suspend fun forgetEmail(email: String) {
        change { t -> t.copy(accounts = t.accounts.filterNot { it.email.equals(email, ignoreCase = true) }) }
    }

    /** Deletes every account: the phone's biometric set changed. */
    suspend fun clear() {
        store.edit { it.remove(BLOB) }
    }

    /** Applies [edit] to the unexpired accounts, atomically, and writes only when something changed. */
    private suspend fun change(edit: (Trusted) -> Trusted): Trusted {
        var result = Trusted()
        store.edit { prefs ->
            val before = open(prefs[BLOB])
            val after = edit(live(before)).let { t -> t.copy(accounts = t.accounts.sortedByDescending { it.lastUsedAt }) }
            if (after != before) prefs[BLOB] = seal(after)
            result = after
        }
        return result
    }

    private fun live(t: Trusted): Trusted {
        val now = clock()
        return t.copy(accounts = t.accounts.filter { now - it.lastPasswordLoginAt < TRUST_MS })
    }

    /** A blob that cannot be opened (the key is gone, the bytes changed) is no trust at all. */
    private fun open(blob: String?): Trusted {
        if (blob == null) return Trusted()
        return try {
            Json.decodeFromString<Trusted>(String(AesGcm.open(key(), Base64.getDecoder().decode(blob), AAD), Charsets.UTF_8))
        } catch (_: GeneralSecurityException) {
            Trusted()
        } catch (_: ProviderException) {
            Trusted()
        } catch (_: IllegalArgumentException) { // not Base64, not our blob format, or not our JSON
            Trusted()
        }
    }

    private fun seal(t: Trusted): String {
        // A Keystore key picks its own IV (it refuses one from the caller), so this is not AesGcm.seal.
        val cipher = Cipher.getInstance(AesGcm.TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        cipher.updateAAD(AAD)
        return Base64.getEncoder().encodeToString(AesGcm.pack(cipher.iv, cipher.doFinal(Json.encodeToString(t).toByteArray(Charsets.UTF_8))))
    }

    companion object {
        /** 90 days without a password login ends the trust, as on the server (`trusted-device-age`, SEC-119). */
        const val TRUST_MS = 90L * 24 * 60 * 60 * 1000
        private val AAD = "shelftap.trusted-accounts.v1".toByteArray()
        private val BLOB = stringPreferencesKey("trusted_accounts_blob")
    }
}
