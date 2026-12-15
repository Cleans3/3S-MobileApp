package shelftap.android.api

import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.CertificatePinner
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Test

/**
 * The pins given to Net.baseClient really pin the API host, over a real TLS handshake. The server's certificate is trusted
 * by the client here (so trust passes and only the pin decides). The build refuses a release with fewer than two pins; see
 * app/build.gradle.kts.
 */
class PinningTest {
    private val server = MockWebServer()
    private val serverKey = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
    private val otherKey = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
    private val backupKey = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
    private val clientTrust = HandshakeCertificates.Builder().addTrustedCertificate(serverKey.certificate).build()

    init {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(serverKey).build().sslSocketFactory())
        server.start()
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())
    }

    @After
    fun tearDown() = server.close()

    /** A client built the way the app builds it, trusting the test server's certificate. */
    private fun client(vararg pinned: HeldCertificate) =
        Net.baseClient(server.url("/"), pinned.map { CertificatePinner.pin(it.certificate) })
            .newBuilder().sslSocketFactory(clientTrust.sslSocketFactory(), clientTrust.trustManager).build()

    private fun get(c: okhttp3.OkHttpClient) = c.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.code }

    @Test
    fun theCurrentKeyAsOnePinOfTwoIsAccepted() {
        assertEquals(200, get(client(serverKey, backupKey)))
    }

    @Test
    fun whenOnlyOtherKeysArePinnedTheConnectionIsRefusedEvenThoughTheCertificateIsTrusted() {
        val c = client(otherKey, backupKey)
        assertFailsWith<IOException> { get(c) }
        assertEquals(0, server.requestCount, "no request reached the server")
    }

    @Test
    fun withoutPinsNothingIsPinned() {
        // A debug build, or a release built with -Pshelftap.allowUnpinnedRelease=true.
        assertEquals(200, get(client()))
    }
}
