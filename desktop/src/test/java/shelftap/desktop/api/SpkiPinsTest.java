package shelftap.desktop.api;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import shelftap.desktop.api.StubServer.Response;

import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** S17: SPKI pins from SHELFTAP_API_PINS, in the Android format, on top of normal trust. */
class SpkiPinsTest {
    private static final String ZEROS_PIN = "sha256/" + Base64.getEncoder().encodeToString(new byte[32]);

    @TempDir
    static Path dir;
    static TestTls server;
    static TestTls other;
    static X509Certificate serverCert;
    static X509Certificate otherCert;

    @BeforeAll
    static void certs() throws Exception {
        server = TestTls.generate(dir, "server", "dns:localhost,ip:127.0.0.1");
        other = TestTls.generate(dir, "other", "dns:localhost,ip:127.0.0.1");
        serverCert = DevTrust.readSingleCertificate(server.certPem);
        otherCert = DevTrust.readSingleCertificate(other.certPem);
    }

    @AfterAll
    static void done() {
        // temp dir removed by JUnit
    }

    @Test
    void parsesTheAndroidCommaListFormat() {
        SpkiPins pins = SpkiPins.parse(" " + ZEROS_PIN + " , " + SpkiPins.pinOf(serverCert) + ",, ");

        assertEquals(2, pins.size());
        assertFalse(pins.isEmpty());
        assertTrue(SpkiPins.parse(null).isEmpty());
        assertTrue(SpkiPins.parse("   ").isEmpty());
        assertTrue(SpkiPins.pinOf(serverCert).matches("sha256/[A-Za-z0-9+/]{43}="));
    }

    @Test
    void aMalformedEntryStopsTheStartUpInsteadOfSwitchingPinningOff() {
        for (String bad : new String[] {"sha1/AAAAAAAAAAAAAAAAAAAAAAAAAAA=", "AAAA", "sha256/not base64!!",
                "sha256/" + Base64.getEncoder().encodeToString(new byte[16]), ZEROS_PIN + ",oops"}) {
            assertThrows(IllegalArgumentException.class, () -> SpkiPins.parse(bad), bad);
        }
    }

    @Test
    void aChainMatchesByAnyOfItsKeysAndByTheAnchorAboveIt() {
        SpkiPins leaf = SpkiPins.parse(SpkiPins.pinOf(serverCert));
        assertDoesNotThrow(() -> leaf.check(new X509Certificate[] {serverCert}, new X509Certificate[0]));
        assertThrows(java.security.cert.CertificateException.class,
                () -> leaf.check(new X509Certificate[] {otherCert}, new X509Certificate[0]));
        // a self-signed certificate is its own anchor: it counts once even when the trust store lists it
        assertDoesNotThrow(() -> leaf.check(new X509Certificate[] {serverCert}, new X509Certificate[] {serverCert}));
        assertDoesNotThrow(() -> SpkiPins.NONE.check(new X509Certificate[] {otherCert}, null));
        assertThrows(java.security.cert.CertificateException.class, () -> leaf.check(new X509Certificate[0], null));
    }

    @Test
    void theConnectionWorksWithTheRightPinAndFailsClosedWithAnother() throws Exception {
        try (StubServer stub = new StubServer(server.serverContext())) {
            stub.on("GET /api/staff/me", r -> Response.json(200, "{\"staffId\":\"s\",\"username\":\"u\",\"role\":\"ADMIN\"}"));
            stub.on("POST /api/staff/login", r -> Response.problem(401, "INVALID_CREDENTIALS"));

            // right pin: the TLS handshake passes, so the server's own answer comes back
            HttpLibraryApi pinned = new HttpLibraryApi(stub.uri(),
                    DevTrust.create(server.certPem, SpkiPins.parse(SpkiPins.pinOf(serverCert))));
            assertEquals("INVALID_CREDENTIALS", assertThrows(ApiException.class, () -> pinned.login("u", "p")).code());

            // pin of another key: chain trust is fine (extra certificate) but the pin is not -> no request at all
            HttpLibraryApi wrongPin = new HttpLibraryApi(stub.uri(),
                    DevTrust.create(server.certPem, SpkiPins.parse(SpkiPins.pinOf(otherCert) + "," + ZEROS_PIN)));
            int before = stub.requests.size();
            assertEquals(ApiException.TLS_ERROR, assertThrows(ApiException.class, () -> wrongPin.login("u", "p")).code());
            assertEquals(before, stub.requests.size(), "nothing was sent to a server that failed the pin");

            // no pins: today's behaviour is unchanged
            HttpLibraryApi unpinned = new HttpLibraryApi(stub.uri(), DevTrust.create(server.certPem, SpkiPins.NONE));
            assertEquals("INVALID_CREDENTIALS", assertThrows(ApiException.class, () -> unpinned.login("u", "p")).code());
        }
    }

    @Test
    void pinsAloneDoNotTrustAnUnknownCertificate() throws Exception {
        try (StubServer stub = new StubServer(server.serverContext())) {
            // the right pin but no trust for the self-signed certificate: the normal check still fails first
            HttpLibraryApi api = new HttpLibraryApi(stub.uri(),
                    DevTrust.create(null, SpkiPins.parse(SpkiPins.pinOf(serverCert))));
            assertEquals(ApiException.TLS_ERROR, assertThrows(ApiException.class, () -> api.login("u", "p")).code());
        }
    }
}
