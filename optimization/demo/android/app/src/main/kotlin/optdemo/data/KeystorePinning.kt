package optdemo.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

private const val TOKEN = "demo-refresh-token-1"

// region:e1-token-before
private class PlainTokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("session_before", Context.MODE_PRIVATE)

    fun save(token: String) { prefs.edit().putString("refresh_token", token).commit() }
    fun load(): String? = prefs.getString("refresh_token", null)
}
// endregion:e1-token-before

// region:e1-token-after
private class EncryptedTokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("session_after", Context.MODE_PRIVATE)

    fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("session", null) as SecretKey?)?.let { return it }
        val spec = KeyGenParameterSpec.Builder("session", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    fun save(token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        write(cipher.iv + cipher.doFinal(token.toByteArray())) // 12 byte iv, rồi bản mã, rồi 16 byte nhãn xác thực
    }

    fun load(): String {
        val sealed = read()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12))
        return cipher.doFinal(sealed, 12, sealed.size - 12).decodeToString()
    }

    fun read(): ByteArray = Base64.decode(prefs.getString("refresh_token", null), Base64.NO_WRAP)
    fun write(sealed: ByteArray) {
        prefs.edit().putString("refresh_token", Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()
    }
}
// endregion:e1-token-after

// region:e1-pin-before
private fun clientBefore(trusted: HandshakeCertificates) = OkHttpClient.Builder()
    .sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
    .build()
// endregion:e1-pin-before

// region:e1-pin-after
private fun clientAfter(trusted: HandshakeCertificates, serverPin: String, backupPin: String) = OkHttpClient.Builder()
    .sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
    .certificatePinner(CertificatePinner.Builder().add("localhost", serverPin, backupPin).build())
    .build()
// endregion:e1-pin-after

suspend fun keystoreAndPinning(context: Context, variant: String, log: (String) -> Unit) = withContext(Dispatchers.IO) {
    when (variant) {
        "before" -> PlainTokenStore(context).run {
            save(TOKEN)
            log("saved token=$TOKEN loaded=${load()}")
        }
        "after" -> encryptedToken(context, log)
        else -> pinning(pinned = variant == "pin-after", log)
    }
}

private fun encryptedToken(context: Context, log: (String) -> Unit) {
    val store = EncryptedTokenStore(context)
    store.save(TOKEN)
    val first = store.read()
    store.save(TOKEN)
    val second = store.read()
    log("saved token=$TOKEN token_bytes=${TOKEN.length} loaded=${store.load()}")
    for ((n, sealed) in listOf(first, second).withIndex()) {
        log("write=${n + 1} iv=${sealed.copyOf(12).toHexString()} ciphertext_and_tag=${sealed.drop(12).toByteArray().toHexString()} total_bytes=${sealed.size}")
    }

    val key = store.key()
    val info = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java) as KeyInfo
    val level = when (info.securityLevel) {
        KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TRUSTED_ENVIRONMENT"
        KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
        else -> "UNKNOWN"
    }
    log("key_class=${key.javaClass.name} key.encoded=${key.encoded?.toHexString()} security_level=${info.securityLevel}($level)")

    val softKey = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    log("in_process_key.encoded=${softKey.encoded.toHexString()}")
    for ((name, k) in listOf("in_process" to softKey, "keystore" to key)) {
        val times = List(50) {
            val start = System.nanoTime()
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }.doFinal(TOKEN.toByteArray())
            (System.nanoTime() - start) / 1e6
        }.sorted()
        log("encrypt key=$name runs=50 median_ms=%.3f p90_ms=%.3f".format(times[25], times[45]))
    }

    val flipped = second.clone().also { it[15] = (it[15].toInt() xor 1).toByte() }
    store.write(flipped)
    val outcome = runCatching { store.load() }
    log("flip byte=15 old=%02x new=%02x result=${outcome.exceptionOrNull()?.javaClass?.name ?: outcome.getOrNull()}".format(second[15], flipped[15]))
    store.write(second)
}

private fun pinning(pinned: Boolean, log: (String) -> Unit) {
    // Hai CA đều được máy tin; mỗi CA cấp một chứng chỉ hợp lệ cho cùng tên miền localhost
    fun authority(name: String) = HeldCertificate.Builder().commonName(name).certificateAuthority(0).build()
    fun certificate(name: String, ca: HeldCertificate) =
        HeldCertificate.Builder().commonName(name).addSubjectAlternativeName("localhost").signedBy(ca).build()

    val realCa = authority("CA that")
    val otherCa = authority("CA khac")
    val real = certificate("server that", realCa)
    val fake = certificate("server gia", otherCa)
    val backup = HeldCertificate.Builder().build()
    val trusted = HandshakeCertificates.Builder()
        .addTrustedCertificate(realCa.certificate)
        .addTrustedCertificate(otherCa.certificate)
        .build()
    val client = if (pinned) {
        clientAfter(trusted, CertificatePinner.pin(real.certificate), CertificatePinner.pin(backup.certificate))
    } else {
        clientBefore(trusted)
    }

    for ((name, cert) in listOf("real" to real, "fake" to fake)) {
        val identity = HandshakeCertificates.Builder().heldCertificate(cert).build()
        MockWebServer().use { server ->
            server.useHttps(identity.sslSocketFactory())
            server.enqueue(MockResponse.Builder().body("ok").build())
            server.start()
            log("server=$name issuer='${cert.certificate.issuerX500Principal.name}' spki=${CertificatePinner.pin(cert.certificate)}")
            val request = Request.Builder().url(server.url("/me")).header("Authorization", "Bearer demo-access-token-1").build()
            try {
                client.newCall(request).execute().use { log("server=$name http=${it.code}") }
            } catch (e: javax.net.ssl.SSLException) {
                log("server=$name exception=${e.javaClass.name}")
                e.message.orEmpty().lines().forEach { log("  $it") }
            }
            val seen = if (server.requestCount == 0) null else server.takeRequest().headers["Authorization"]
            log("server=$name requests_received=${server.requestCount} authorization_seen=$seen")
        }
    }
}
