package shelftap.desktop.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import shelftap.desktop.api.StubServer.Response;

import javax.net.ssl.SSLContext;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpLibraryApiTest {
    private static final String STAFF_ID = "11111111-2222-4333-8444-555555555555";
    private static final String MEMBER_ID = "5eed0000-0000-4000-8000-000000000001";
    private static final String CARD_ID = "0123456789ABCDEF";
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    static Path tlsDir;
    static TestTls trusted;
    static TestTls untrusted;
    static TestTls wrongHost;

    private StubServer server;
    private MutableClock clock;
    private UUID deviceId;
    private HttpLibraryApi api;

    @BeforeAll
    static void makeCertificates() throws Exception {
        trusted = TestTls.generate(tlsDir, "trusted", "dns:localhost,ip:127.0.0.1");
        untrusted = TestTls.generate(tlsDir, "untrusted", "dns:localhost,ip:127.0.0.1");
        wrongHost = TestTls.generate(tlsDir, "wronghost", "dns:not-this-host.invalid");
    }

    @BeforeEach
    void start() throws Exception {
        server = new StubServer(trusted.serverContext());
        clock = new MutableClock(Instant.parse("2026-11-29T08:00:00Z"));
        deviceId = UUID.randomUUID();
        api = new HttpLibraryApi(server.uri(), client(DevTrust.withExtraCertificate(trusted.certPem)), clock, deviceId);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    // ---- login / tokens ----

    @Test
    void loginSendsTheContractJsonAndRemembersTheSession() throws Exception {
        server.on("POST /api/staff/login", r -> tokens("A1", "R1", 900));
        assertTrue(api.currentStaff().isEmpty());

        api.login("  librarian ", "s3cret-pass");

        StubServer.Request req = server.requests("POST /api/staff/login").get(0);
        JsonNode body = JSON.readTree(req.body());
        assertEquals("librarian", body.get("username").asText());
        assertEquals("s3cret-pass", body.get("password").asText());
        assertEquals(deviceId.toString(), body.get("deviceId").asText());
        assertEquals(3, body.size());
        assertTrue(req.header("Content-Type").startsWith("application/json"));
        assertEquals(null, req.header("X-Device-Integrity"), "the desktop has no integrity checks to report");
        assertEquals(new StaffSession("librarian", STAFF_ID, "LIBRARIAN"), api.currentStaff().orElseThrow());
    }

    @Test
    void callsCarryTheBearerTokenAndTheQuery() {
        loggedIn("A1", "R1", 900);
        server.on("GET /api/members", r -> Response.json(200, """
                {"items":[{"memberId":"%s","fullName":"Nguyễn Văn An","email":"an@x.test","memberType":"STUDENT",
                 "status":"ACTIVE","cccdMasked":"********0101","identityVerified":true,"discounts":["STUDENT"],"extra":"ignored"}],"page":0,"size":20,"total":1}"""
                .formatted(MEMBER_ID)));

        List<MemberSummary> found = api.searchMembers("Văn An");

        StubServer.Request req = server.requests("GET /api/members").get(0);
        assertEquals("A1", marker(req));
        assertTrue(req.header("Authorization").startsWith("Bearer ey"));
        assertEquals("q=V%C4%83n+An&page=0&size=20", req.query());
        assertEquals(List.of(new MemberSummary(MEMBER_ID, "Nguyễn Văn An", "an@x.test", "STUDENT", "ACTIVE", "********0101", true, List.of("STUDENT"))), found);
    }

    @Test
    void a401RefreshesOnceAndRetriesWithTheNewToken() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/auth/refresh", r -> tokens("A2", "R2", 900));
        server.on("GET /api/members/" + MEMBER_ID, r -> "A2".equals(marker(r))
                ? Response.json(200, memberDetailJson())
                : Response.problem(401, "TOKEN_INVALID"));

        MemberDetail d = api.member(MEMBER_ID);

        assertEquals("Nguyễn Văn An", d.fullName());
        assertEquals(LocalDate.of(2004, 5, 17), d.dateOfBirth());
        assertEquals(Instant.parse("2026-11-20T10:00:00Z"), d.createdAt());
        assertEquals(new MemberCard(CARD_ID, "BLOCKED", Instant.parse("2026-11-21T09:30:00Z"), true), d.cards().get(0));
        List<StubServer.Request> refreshes = server.requests("POST /api/auth/refresh");
        assertEquals(1, refreshes.size());
        JsonNode body = JSON.readTree(refreshes.get(0).body());
        assertEquals("R1", body.get("refreshToken").asText());
        assertEquals(deviceId.toString(), body.get("deviceId").asText());
        assertEquals(2, server.requests("GET /api/members/" + MEMBER_ID).size());
    }

    @Test
    void aSecond401IsSurfacedWithoutAnotherRefresh() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/auth/refresh", r -> tokens("A2", "R2", 900));
        server.on("GET /api/members/" + MEMBER_ID, r -> Response.problem(401, "TOKEN_INVALID"));

        ApiException e = assertThrows(ApiException.class, () -> api.member(MEMBER_ID));

        assertEquals("TOKEN_INVALID", e.code());
        assertEquals(401, e.status());
        assertEquals(1, server.requests("POST /api/auth/refresh").size());
        assertEquals(2, server.requests("GET /api/members/" + MEMBER_ID).size());
    }

    @Test
    void aRefusedRefreshEndsTheSession() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/auth/refresh", r -> Response.problem(401, "TOKEN_REUSED"));
        server.on("GET /api/members/" + MEMBER_ID, r -> Response.problem(401, "TOKEN_INVALID"));

        ApiException e = assertThrows(ApiException.class, () -> api.member(MEMBER_ID));

        assertEquals("TOKEN_REUSED", e.code());
        assertTrue(api.currentStaff().isEmpty());
        assertEquals(ApiException.NOT_LOGGED_IN, assertThrows(ApiException.class, () -> api.member(MEMBER_ID)).code());
    }

    @Test
    void anAccessTokenAboutToExpireIsRefreshedBeforeTheCall() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/auth/refresh", r -> tokens("A2", "R2", 900));
        server.on("GET /api/members/" + MEMBER_ID, r -> Response.json(200, memberDetailJson()));

        clock.advance(Duration.ofSeconds(100));
        api.member(MEMBER_ID);
        assertEquals(0, server.requests("POST /api/auth/refresh").size());

        clock.advance(Duration.ofSeconds(780)); // 880 s in, inside the 30 s margin
        api.member(MEMBER_ID);
        assertEquals(1, server.requests("POST /api/auth/refresh").size());
        List<StubServer.Request> calls = server.requests("GET /api/members/" + MEMBER_ID);
        assertEquals("A1", marker(calls.get(0)));
        assertEquals("A2", marker(calls.get(1)));
    }

    @Test
    void aFailedEarlyRefreshKeepsUsingTheStillValidToken() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/auth/refresh", r -> Response.problem(503, "INTERNAL_ERROR"));
        server.on("GET /api/members/" + MEMBER_ID, r -> Response.json(200, memberDetailJson()));

        clock.advance(Duration.ofSeconds(880)); // inside the margin, not yet expired
        api.member(MEMBER_ID);
        assertEquals("A1", marker(server.requests("GET /api/members/" + MEMBER_ID).get(0)));
        assertTrue(api.currentStaff().isPresent());

        clock.advance(Duration.ofSeconds(30)); // now expired: the refresh failure surfaces
        assertEquals(ApiException.SERVER_ERROR, assertThrows(ApiException.class, () -> api.member(MEMBER_ID)).code());
        assertTrue(api.currentStaff().isPresent(), "a server fault does not end the session");
    }

    @Test
    void concurrent401sShareOneRefresh() throws Exception {
        loggedIn("A1", "R1", 900);
        AtomicInteger refreshes = new AtomicInteger();
        server.on("POST /api/auth/refresh", r -> {
            refreshes.incrementAndGet();
            sleep(200); // let the other threads pile up on their 401
            return tokens("A2", "R2", 900);
        });
        server.on("GET /api/members/" + MEMBER_ID, r -> "A2".equals(marker(r))
                ? Response.json(200, memberDetailJson())
                : Response.problem(401, "TOKEN_INVALID"));

        int n = 6;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(n);
        try {
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            List<java.util.concurrent.Future<MemberDetail>> results = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return api.member(MEMBER_ID);
                }));
            }
            go.countDown();
            for (java.util.concurrent.Future<MemberDetail> f : results) {
                assertEquals(MEMBER_ID, f.get(30, java.util.concurrent.TimeUnit.SECONDS).memberId());
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, refreshes.get(), "a single-use refresh token must be spent exactly once");
    }

    @Test
    void callsBeforeLoginFailLocally() {
        assertEquals(ApiException.NOT_LOGGED_IN, assertThrows(ApiException.class, () -> api.searchMembers("")).code());
        assertTrue(server.requests.isEmpty());
    }

    @Test
    void logoutRevokesTheRefreshTokenAndForgetsTheSession() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/auth/logout", r -> Response.empty(204));

        api.logout();

        JsonNode body = JSON.readTree(server.requests("POST /api/auth/logout").get(0).body());
        assertEquals("R1", body.get("refreshToken").asText());
        assertTrue(api.currentStaff().isEmpty());
        assertEquals(ApiException.NOT_LOGGED_IN, assertThrows(ApiException.class, () -> api.searchMembers("")).code());
    }

    // ---- errors ----

    @Test
    void wrongCredentialsGiveTheGenericMessage() {
        server.on("POST /api/staff/login", r -> Response.problem(401, "INVALID_CREDENTIALS"));

        ApiException e = assertThrows(ApiException.class, () -> api.login("librarian", "wrong-pass"));

        assertEquals("INVALID_CREDENTIALS", e.code());
        assertEquals(401, e.status());
        assertEquals("Tên đăng nhập hoặc mật khẩu không đúng.", e.getMessage());
        assertFalse(e.getMessage().contains("server detail"));
        assertEquals(0, server.requests("POST /api/auth/refresh").size());
        assertTrue(api.currentStaff().isEmpty());
    }

    @Test
    void rejectedLoginInputGivesTheSameGenericMessage() {
        server.on("POST /api/staff/login", r -> Response.problem(400, "VALIDATION_FAILED"));
        String generic = ApiException.messageFor("INVALID_CREDENTIALS");

        assertEquals(generic, assertThrows(ApiException.class, () -> api.login("x".repeat(60), "pass-word-1")).getMessage());
        assertEquals(1, server.requests("POST /api/staff/login").size());
        assertEquals(generic, assertThrows(ApiException.class, () -> api.login(" ", "pass-word-1")).getMessage());
        assertEquals(generic, assertThrows(ApiException.class, () -> api.login("librarian", "")).getMessage());
        assertEquals(1, server.requests("POST /api/staff/login").size());
    }

    @Test
    void problemJsonMapsToItsCode() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/members", r -> Response.problem(400, "VALIDATION_FAILED"));
        server.on("POST /api/cards/" + CARD_ID + "/admin-response", r -> Response.problem(403, "CARD_NOT_ACTIVE"));
        server.on("PUT /api/cards/" + CARD_ID + "/status", r -> Response.problem(429, "RATE_LIMITED"));
        server.on("POST /api/cards", r -> new Response(500, "text/html", "<html>oops</html>"));
        server.on("GET /api/members/" + MEMBER_ID, r -> Response.problem(500, "INTERNAL_ERROR"));

        NewMember m = new NewMember("A", "a@x.test", LocalDate.of(2000, 1, 1), "079204000101", "0912000101", java.util.List.of("STUDENT"), "initial-password-15");
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> api.createMember(m)).code());
        ApiException blocked = assertThrows(ApiException.class, () -> api.adminResponse(CARD_ID, new byte[16]));
        assertEquals("CARD_NOT_ACTIVE", blocked.code());
        assertEquals(403, blocked.status());
        assertEquals(ApiException.messageFor("CARD_NOT_ACTIVE"), blocked.getMessage());
        assertEquals("RATE_LIMITED", assertThrows(ApiException.class, () -> api.setCardStatus(CARD_ID, "BLOCKED")).code());
        ApiException crash = assertThrows(ApiException.class, () -> api.createCard(MEMBER_ID));
        assertEquals(ApiException.SERVER_ERROR, crash.code());
        assertEquals(500, crash.status());
        ApiException internal = assertThrows(ApiException.class, () -> api.member(MEMBER_ID));
        assertEquals(ApiException.SERVER_ERROR, internal.code(), "the real server's 500 body says INTERNAL_ERROR");
        assertEquals(ApiException.messageFor(ApiException.SERVER_ERROR), internal.getMessage());
    }

    @Test
    void malformedIdsNeverReachTheServer() {
        loggedIn("A1", "R1", 900);
        int before = server.requests.size();
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> api.member("../cards")).code());
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> api.adminResponse("12/../34", new byte[16])).code());
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> api.adminResponse(CARD_ID, new byte[15])).code());
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> api.setCardStatus(CARD_ID, "GONE")).code());
        assertEquals(before, server.requests.size());
    }

    // ---- staff calls ----

    @Test
    void createMemberSendsTheContractFields() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/members", r -> Response.json(201, "{\"memberId\":\"" + MEMBER_ID + "\",\"emailSent\":true}"));

        CreatedMember created = api.createMember(new NewMember("Nguyễn Văn An", "an@x.test", LocalDate.of(2004, 5, 17),
                "079204000101", "0912000101", java.util.List.of("STUDENT"), "initial-password-15"));

        assertEquals(MEMBER_ID, created.memberId());
        assertTrue(created.emailSent());
        JsonNode body = JSON.readTree(server.requests("POST /api/members").get(0).body());
        assertEquals("2004-05-17", body.get("dateOfBirth").asText());
        assertEquals("initial-password-15", body.get("initialPassword").asText());
        assertEquals("Nguyễn Văn An", body.get("fullName").asText());
        assertEquals("STUDENT", body.get("discounts").get(0).asText());
        assertEquals(7, body.size());
    }

    @Test
    void createStaffSendsTheEmailAndReadsTheMailOutcome() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/staff", r -> Response.json(201, "{\"staffId\":\"" + STAFF_ID
                + "\",\"username\":\"new.one\",\"email\":\"new.one@x.test\",\"role\":\"LIBRARIAN\","
                + "\"active\":true,\"createdAt\":\"2026-12-16T01:00:00Z\",\"emailSent\":false}"));

        StaffItem created = api.createStaff("new.one", "new.one@x.test", "a-long-enough-password", "LIBRARIAN");

        assertEquals("new.one@x.test", created.email());
        assertFalse(created.emailSent());
        JsonNode body = JSON.readTree(server.requests("POST /api/staff").get(0).body());
        assertEquals("new.one@x.test", body.get("email").asText());
        assertEquals(4, body.size());
    }

    @Test
    void memberDetailWithNullIdentityFieldsParses() {
        loggedIn("A1", "R1", 900);
        server.on("GET /api/members/" + MEMBER_ID, r -> Response.json(200, "{\"memberId\":\"" + MEMBER_ID
                + "\",\"fullName\":\"Bạn Đọc\",\"email\":\"b@x.test\",\"dateOfBirth\":null,\"cccd\":null,"
                + "\"phone\":null,\"memberType\":\"PUBLIC\",\"status\":\"ACTIVE\",\"mustChangePassword\":false,"
                + "\"identityVerified\":false,\"createdAt\":\"2026-12-16T01:00:00Z\",\"cards\":[]}"));

        MemberDetail d = api.member(MEMBER_ID);

        assertEquals(null, d.dateOfBirth());
        assertEquals(null, d.cccd());
        assertEquals(null, d.phone());
        assertFalse(d.identityVerified());
    }

    @Test
    void cardKeysAreDecodedFromBase64() throws Exception {
        loggedIn("A1", "R1", 900);
        byte[] key = new byte[16];
        for (int i = 0; i < 16; i++) {
            key[i] = (byte) (0xF0 + i);
        }
        String b64 = Base64.getEncoder().encodeToString(key);
        server.on("POST /api/cards", r -> Response.json(201, "{\"cardId\":\"" + CARD_ID + "\",\"adminKey\":\"" + b64 + "\"}"));
        byte[] challenge = new byte[16];
        challenge[15] = 9;
        server.on("POST /api/cards/" + CARD_ID + "/admin-response", r -> Response.json(200, "{\"response\":\"" + b64 + "\"}"));
        server.on("PUT /api/cards/" + CARD_ID + "/status", r -> Response.empty(204));

        IssuedCard issued = api.createCard(MEMBER_ID);
        assertEquals(CARD_ID, issued.cardId());
        assertArrayEquals(key, issued.adminKey());
        assertFalse(issued.toString().contains(b64));
        assertEquals(MEMBER_ID, JSON.readTree(server.requests("POST /api/cards").get(0).body()).get("memberId").asText());

        assertArrayEquals(key, api.adminResponse(CARD_ID.toLowerCase(), challenge));
        assertEquals("{\"challenge\":\"" + Base64.getEncoder().encodeToString(challenge) + "\"}",
                server.requests("POST /api/cards/" + CARD_ID + "/admin-response").get(0).body(), "only the challenge is sent");
        api.setCardStatus(CARD_ID, LibraryApi.CARD_ACTIVE);
        assertEquals("{\"status\":\"ACTIVE\"}", server.requests("PUT /api/cards/" + CARD_ID + "/status").get(0).body());
    }

    @Test
    void publicKeyIsSentAsTheServerParsesIt() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("PUT /api/cards/" + CARD_ID + "/public-key", r -> Response.empty(204));
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        RSAPublicKey key = (RSAPublicKey) g.generateKeyPair().getPublic();

        api.registerPublicKey(CARD_ID.toLowerCase(), key);

        JsonNode body = JSON.readTree(server.requests("PUT /api/cards/" + CARD_ID + "/public-key").get(0).body());
        assertEquals(2, body.size());
        byte[] modulus = Base64.getDecoder().decode(body.get("modulus").asText());
        byte[] exponent = Base64.getDecoder().decode(body.get("exponent").asText());
        // The server's CardService.registerKey: exactly 256 bytes, top bit set, odd, exponent 65537.
        assertEquals(256, modulus.length);
        assertTrue((modulus[0] & 0x80) != 0 && (modulus[255] & 1) == 1);
        assertEquals(key.getModulus(), new BigInteger(1, modulus));
        assertArrayEquals(new byte[] {1, 0, 1}, exponent);
    }

    @Test
    void publicKeyErrorsMapToTheirCodes() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("PUT /api/cards/" + CARD_ID + "/public-key", r -> Response.problem(409, "KEY_ALREADY_REGISTERED"));
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        RSAPublicKey key = (RSAPublicKey) g.generateKeyPair().getPublic();
        assertEquals("KEY_ALREADY_REGISTERED",
                assertThrows(ApiException.class, () -> api.registerPublicKey(CARD_ID, key)).code());

        g.initialize(1024);
        RSAPublicKey small = (RSAPublicKey) g.generateKeyPair().getPublic();
        int before = server.requests.size();
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> api.registerPublicKey(CARD_ID, small)).code());
        assertEquals(before, server.requests.size(), "a key the server would refuse is not sent");
    }

    @Test
    void anAdminResponseOfTheWrongLengthIsRejected() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/cards/" + CARD_ID + "/admin-response",
                r -> Response.json(200, "{\"response\":\"" + Base64.getEncoder().encodeToString(new byte[15]) + "\"}"));
        assertEquals(ApiException.UNEXPECTED_RESPONSE, assertThrows(ApiException.class, () -> api.adminResponse(CARD_ID, new byte[16])).code());
    }

    // ---- TLS ----

    @Test
    void aServerWithAnotherSelfSignedCertificateIsRejected() throws Exception {
        try (StubServer impostor = new StubServer(untrusted.serverContext())) {
            impostor.on("POST /api/staff/login", r -> tokens("A1", "R1", 900));
            HttpLibraryApi client = new HttpLibraryApi(impostor.uri(), DevTrust.withExtraCertificate(trusted.certPem));
            ApiException e = assertThrows(ApiException.class, () -> client.login("librarian", "pass-word-1"));
            assertEquals(ApiException.TLS_ERROR, e.code());
            assertTrue(impostor.requests.isEmpty());
        }
    }

    @Test
    void theTrustedCertificateOnTheWrongHostIsRejected() throws Exception {
        try (StubServer misnamed = new StubServer(wrongHost.serverContext())) {
            misnamed.on("POST /api/staff/login", r -> tokens("A1", "R1", 900));
            HttpLibraryApi client = new HttpLibraryApi(misnamed.uri(), DevTrust.withExtraCertificate(wrongHost.certPem));
            assertEquals(ApiException.TLS_ERROR,
                    assertThrows(ApiException.class, () -> client.login("librarian", "pass-word-1")).code());
            assertTrue(misnamed.requests.isEmpty());
        }
    }

    @Test
    void jdkDefaultsAloneRejectTheDevCertificate() {
        server.on("POST /api/staff/login", r -> tokens("A1", "R1", 900));
        HttpLibraryApi client = new HttpLibraryApi(server.uri(), DevTrust.defaultsOnly());
        assertEquals(ApiException.TLS_ERROR, assertThrows(ApiException.class, () -> client.login("librarian", "pass-word-1")).code());
    }

    @Test
    void theConfiguredCertificateIsTrustedThroughThePublicConstructor() throws Exception {
        server.on("POST /api/staff/login", r -> tokens("A1", "R1", 900));
        HttpLibraryApi client = new HttpLibraryApi(server.uri(), DevTrust.withExtraCertificate(trusted.certPem));
        client.login("librarian", "pass-word-1");
        assertTrue(client.currentStaff().isPresent());
    }

    @Test
    void aCertificateFileWithTwoCertificatesIsRefused() throws Exception {
        Path both = tlsDir.resolve("both.crt");
        Files.writeString(both, Files.readString(trusted.certPem) + Files.readString(untrusted.certPem));
        assertThrows(java.io.IOException.class, () -> DevTrust.withExtraCertificate(both));
    }

    /**
     * What dev-tls.sh makes: the file clients trust is the dev CA, the server presents a localhost leaf signed by it. The
     * desktop trusts the CA, so the leaf chains to it (chain and host-name checks stay on); the CA is never a server name.
     */
    @Test
    void aCertificateAuthorityGivenAsTheExtraCertificateTrustsItsLeaf() throws Exception {
        TestTls dev = TestTls.generateCaSigned(tlsDir, "devca", "dns:localhost,ip:127.0.0.1");
        try (StubServer s = new StubServer(dev.serverContext())) {
            s.on("POST /api/staff/login", r -> tokens("A1", "R1", 900));
            HttpLibraryApi client = new HttpLibraryApi(s.uri(), DevTrust.withExtraCertificate(dev.certPem));
            client.login("librarian", "pass-word-1");
            assertTrue(client.currentStaff().isPresent());
        }
        try (StubServer s = new StubServer(dev.serverContext())) {
            // a CA the client was not given trusts nothing: the other self-signed identity's certificate is not this CA
            HttpLibraryApi stranger = new HttpLibraryApi(s.uri(), DevTrust.withExtraCertificate(untrusted.certPem));
            assertEquals(ApiException.TLS_ERROR, assertThrows(ApiException.class, () -> stranger.login("librarian", "pass-word-1")).code());
        }
    }

    /** The generated dev certificate, when this machine ran dev-tls.sh: exactly one certificate, the dev CA (or an older self-signed leaf). */
    @Test
    void theRepoDevCertificateLoadsAsExactlyOneCertificate() throws Exception {
        Path dev = Path.of("..", LibraryApis.DEFAULT_CERT);
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isRegularFile(dev), "dev cert not generated on this machine");
        String subject = DevTrust.readSingleCertificate(dev).getSubjectX500Principal().getName();
        assertTrue(subject.contains("CN=ShelfTap Dev CA") || subject.contains("CN=localhost"), subject);
        DevTrust.withExtraCertificate(dev);
    }

    @Test
    void plainHttpIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new HttpLibraryApi(URI.create("http://localhost:8080"), DevTrust.defaultsOnly()));
    }

    @Test
    void theDevCertificateIsOnlyPickedUpForALoopbackServer() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("shelftap.api.cert") == null
                && System.getenv("SHELFTAP_API_CERT") == null, "an explicit certificate setting overrides the lookup");
        assertEquals(null, LibraryApis.certPath(URI.create("https://library.example:8443")));
        assertTrue(LibraryApis.isLoopback("localhost"));
        assertTrue(LibraryApis.isLoopback("127.0.0.1"));
        assertFalse(LibraryApis.isLoopback("10.0.0.5"));
    }

    // ---- staff identity, catalog, fines, reports, staff accounts ----

    private static final String TITLE_ID = "10000000-0000-0000-0000-000000000001";
    private static final String COPY_ID = "20000000-0000-0000-0000-000000000001";
    private static final String TITLE_JSON = """
            {"titleId":"%s","isbn":"9786040000011","title":"Truyện Kiều","authors":["Nguyễn Du"],"subjects":["Văn học"],
             "coverUrl":null,"copiesAvailable":1,"copiesTotal":2}""".formatted(TITLE_ID);
    private static final String COPY_JSON = """
            {"copyId":"%s","titleId":"%s","barcode":"SHELF-0001","tagId":"00000000000104E0","shelf":"K1-A",
             "status":"LENDABLE","onLoan":false}""".formatted(COPY_ID, TITLE_ID);

    @Test
    void staffMeReadsTheRoleFromTheServer() {
        loggedIn("A1", "R1", 900);
        server.on("GET /api/staff/me", r -> Response.json(200, "{\"staffId\":\"" + STAFF_ID
                + "\",\"username\":\"admin\",\"role\":\"ADMIN\"}"));

        StaffMe me = api.staffMe();

        assertEquals(new StaffMe(STAFF_ID, "admin", null, "ADMIN", false), me);
        assertTrue(me.isAdmin());
    }

    @Test
    void titleSearchAndWritesUseTheContractShapes() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("GET /api/titles", r -> Response.json(200, "{\"items\":[{\"titleId\":\"" + TITLE_ID
                + "\",\"isbn\":\"9786040000011\",\"title\":\"Truyện Kiều\",\"authors\":[\"Nguyễn Du\"],"
                + "\"subjects\":[],\"coverUrl\":null,\"copiesAvailable\":1}],\"page\":0,\"size\":50,\"total\":1}"));
        server.on("POST /api/titles", r -> Response.json(201, TITLE_JSON));
        server.on("PUT /api/titles/" + TITLE_ID, r -> Response.json(200, TITLE_JSON));
        server.on("DELETE /api/titles/" + TITLE_ID, r -> Response.empty(204));

        Page<TitleSummary> found = api.searchTitles("kiều", 0, 99);
        assertEquals("q=ki%E1%BB%81u&page=0&size=50", server.requests("GET /api/titles").get(0).query());
        assertEquals("Truyện Kiều", found.items().get(0).title());

        TitleInput in = new TitleInput("9786040000011", "Truyện Kiều", List.of("Nguyễn Du"), List.of("Văn học"), null);
        assertEquals(2, api.createTitle(in).copiesTotal());
        JsonNode body = JSON.readTree(server.requests("POST /api/titles").get(0).body());
        assertEquals("9786040000011", body.get("isbn").asText());
        assertEquals("Nguyễn Du", body.get("authors").get(0).asText());
        assertTrue(body.get("coverUrl").isNull());

        api.updateTitle(TITLE_ID, in);
        JsonNode put = JSON.readTree(server.requests("PUT /api/titles/" + TITLE_ID).get(0).body());
        assertFalse(put.has("replacementPriceVnd"), "an absent price keeps the stored one; null would reset it");
        api.deleteTitle(TITLE_ID);
        assertEquals(1, server.requests("PUT /api/titles/" + TITLE_ID).size());
        assertEquals(1, server.requests("DELETE /api/titles/" + TITLE_ID).size());

        server.on("DELETE /api/titles/" + TITLE_ID, r -> Response.problem(409, "CONFLICT"));
        assertEquals("CONFLICT", assertThrows(ApiException.class, () -> api.deleteTitle(TITLE_ID)).code());
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> api.deleteTitle("../x")).code());
    }

    @Test
    void copiesCreateOmitsUnsetFieldsAndUpdateClearsWithNull() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("GET /api/titles/" + TITLE_ID + "/copies", r -> Response.json(200, "[" + COPY_JSON + "]"));
        server.on("POST /api/titles/" + TITLE_ID + "/copies", r -> Response.json(201, COPY_JSON));
        server.on("PUT /api/copies/" + COPY_ID, r -> Response.json(200, COPY_JSON.replace("LENDABLE", "WITHDRAWN")));

        assertEquals("SHELF-0001", api.titleCopies(TITLE_ID).get(0).barcode());

        api.createCopy(TITLE_ID, new CopyInput("SHELF-0001", null, null, null));
        JsonNode create = JSON.readTree(server.requests("POST /api/titles/" + TITLE_ID + "/copies").get(0).body());
        assertEquals(1, create.size(), "no tagId/shelf/status keys when unset");

        CopyItem saved = api.updateCopy(COPY_ID, new CopyInput("SHELF-0001", null, null, "WITHDRAWN"));
        JsonNode edit = JSON.readTree(server.requests("PUT /api/copies/" + COPY_ID).get(0).body());
        assertTrue(edit.has("tagId") && edit.get("tagId").isNull(), "null clears the tag");
        assertTrue(edit.has("shelf") && edit.get("shelf").isNull());
        assertEquals("WITHDRAWN", edit.get("status").asText());
        assertEquals("WITHDRAWN", saved.status());

        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class,
                () -> api.createCopy(TITLE_ID, new CopyInput("B", "nothex", null, null))).code());
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class,
                () -> api.updateCopy(COPY_ID, new CopyInput("B", null, null, "BROKEN"))).code());
    }

    @Test
    void memberEditSendsTheProfileFieldsAndMapsDuplicates() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("PUT /api/members/" + MEMBER_ID, r -> Response.json(200, memberDetailJson()));

        MemberDetail d = api.updateMember(MEMBER_ID, new MemberEdit("Nguyễn Văn An", "an@x.test",
                LocalDate.of(2004, 5, 17), "079204000101", "0912000101", java.util.List.of("STUDENT")));

        JsonNode body = JSON.readTree(server.requests("PUT /api/members/" + MEMBER_ID).get(0).body());
        assertEquals("2004-05-17", body.get("dateOfBirth").asText());
        assertEquals("STUDENT", body.get("discounts").get(0).asText());
        assertEquals(6, body.size());
        assertEquals("STUDENT", d.memberType());

        server.on("PUT /api/members/" + MEMBER_ID, r -> Response.problem(409, "CONFLICT"));
        assertEquals("CONFLICT", assertThrows(ApiException.class, () -> api.updateMember(MEMBER_ID,
                new MemberEdit("A", "a@x.test", LocalDate.of(2000, 1, 1), "079204000101", "0912000101", java.util.List.of("STUDENT")))).code());
    }

    @Test
    void memberStatusPutsTheStatusAndExpects204() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("PUT /api/members/" + MEMBER_ID + "/status", r -> Response.empty(204));

        api.setMemberStatus(MEMBER_ID, "SUSPENDED");

        StubServer.Request req = server.requests("PUT /api/members/" + MEMBER_ID + "/status").get(0);
        JsonNode body = JSON.readTree(req.body());
        assertEquals("SUSPENDED", body.get("status").asText());
        assertEquals(1, body.size());
        assertTrue(req.header("Authorization").startsWith("Bearer "));
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> api.setMemberStatus(MEMBER_ID, "GONE")).code());
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> api.setMemberStatus("../x", "ACTIVE")).code());

        server.on("PUT /api/members/" + MEMBER_ID + "/status", r -> Response.problem(404, "NOT_FOUND"));
        assertEquals("NOT_FOUND", assertThrows(ApiException.class, () -> api.setMemberStatus(MEMBER_ID, "ACTIVE")).code());
    }

    @Test
    void finesAndReportsPassTheirQuery() {
        loggedIn("A1", "R1", 900);
        server.on("GET /api/fines", r -> Response.json(200, "{\"items\":[{\"fineId\":\"" + MEMBER_ID
                + "\",\"loanId\":null,\"memberId\":null,\"fullName\":null,\"title\":null,\"amountVnd\":5000,"
                + "\"paidAt\":null}],\"page\":1,\"size\":20,\"total\":21}"));
        server.on("GET /api/reports/overdue", r -> Response.json(200, "[{\"loanId\":\"" + MEMBER_ID + "\",\"memberId\":\""
                + MEMBER_ID + "\",\"fullName\":\"An\",\"title\":\"T\",\"barcode\":\"B\","
                + "\"dueAt\":\"2026-11-20T00:00:00Z\",\"daysOverdue\":9}]"));
        server.on("GET /api/reports/popular", r -> Response.json(200, "[{\"titleId\":\"" + TITLE_ID
                + "\",\"title\":\"T\",\"loans\":7}]"));
        server.on("GET /api/reports/active-members", r -> Response.json(200, "[{\"memberId\":\"" + MEMBER_ID
                + "\",\"fullName\":\"An\",\"loans\":3}]"));

        Page<FineEntry> fines = api.fines("UNPAID", 1, 20);
        assertEquals("status=UNPAID&page=1&size=20", server.requests("GET /api/fines").get(0).query());
        assertEquals(21, fines.total());
        assertTrue(fines.items().get(0).isUnpaid());
        assertEquals(null, fines.items().get(0).fullName(), "erased member stays null");
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> api.fines("EVERYTHING", 0, 20)).code());

        assertEquals(9, api.overdueReport().get(0).daysOverdue());
        assertEquals(7, api.popularReport(30, 10).get(0).loans());
        assertEquals("days=30&limit=10", server.requests("GET /api/reports/popular").get(0).query());
        assertEquals(3, api.activeMembersReport(7, 20).get(0).loans());
        assertEquals("days=7&limit=20", server.requests("GET /api/reports/active-members").get(0).query());
    }

    @Test
    void policyAndStaffAdminEndpoints() throws Exception {
        loggedIn("A1", "R1", 900);
        String staff = "{\"staffId\":\"" + STAFF_ID + "\",\"username\":\"lib2\",\"role\":\"LIBRARIAN\","
                + "\"active\":true,\"createdAt\":\"2026-12-01T00:00:00Z\"}";
        server.on("GET /api/policy", r -> Response.json(200, "{\"loanDays\":14,\"maxLoans\":5,\"maxRenewals\":1,"
                + "\"finePerDayVnd\":1000,\"annualFeeBaseVnd\":100000,\"discountPercent\":{\"STUDENT\":50,\"STAFF\":100},"
                + "\"annualFeeVnd\":{\"STUDENT\":50000,\"STAFF\":0,\"PUBLIC\":100000}}"));
        server.on("GET /api/staff", r -> Response.json(200, "[" + staff + "]"));
        server.on("POST /api/staff", r -> Response.json(201, staff));
        server.on("PUT /api/staff/" + STAFF_ID, r -> Response.json(200, staff.replace("true", "false")));
        server.on("POST /api/staff/" + STAFF_ID + "/password", r -> Response.empty(204));

        Policy p = api.policy();
        assertEquals(14, p.loanDays());
        assertEquals(100_000L, p.annualFeeVnd().get("PUBLIC"));
        assertEquals(100_000L, p.annualFeeBaseVnd());
        assertEquals(50, p.discountPercent().get("STUDENT"));

        assertEquals("lib2", api.staff().get(0).username());
        api.createStaff("lib2", "x@x.test", "a-long-enough-password", "LIBRARIAN");
        JsonNode created = JSON.readTree(server.requests("POST /api/staff").get(0).body());
        assertEquals("LIBRARIAN", created.get("role").asText());
        assertEquals("a-long-enough-password", created.get("password").asText());

        assertFalse(api.updateStaff(STAFF_ID, "LIBRARIAN", false).active());
        JsonNode edit = JSON.readTree(server.requests("PUT /api/staff/" + STAFF_ID).get(0).body());
        assertEquals(false, edit.get("active").asBoolean());

        api.resetStaffPassword(STAFF_ID, "another-long-password");
        assertEquals("another-long-password",
                JSON.readTree(server.requests("POST /api/staff/" + STAFF_ID + "/password").get(0).body()).get("password").asText());

        server.on("GET /api/staff", r -> Response.problem(403, "FORBIDDEN"));
        ApiException forbidden = assertThrows(ApiException.class, () -> api.staff());
        assertEquals("FORBIDDEN", forbidden.code());
        assertEquals(403, forbidden.status());
    }

    // ---- step-up, own password, forced change ----

    @Test
    void stepUpRequiredAsksThePasswordReauthsAndRepeatsTheCallOnceWithTheFreshToken() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/staff/reauth", r -> Response.json(200, freshAccess("A2", 900)));
        server.on("POST /api/staff", r -> "A2".equals(marker(r))
                ? Response.json(201, "{\"staffId\":\"" + STAFF_ID + "\",\"username\":\"new.one\",\"role\":\"LIBRARIAN\","
                        + "\"active\":true,\"createdAt\":\"2026-11-29T08:00:00Z\"}")
                : Response.problem(403, "STEP_UP_REQUIRED"));
        List<String> asked = new java.util.ArrayList<>();
        api.setStepUpPrompt(err -> {
            asked.add(String.valueOf(err));
            return java.util.Optional.of("my-password-15-chars");
        });

        StaffItem created = api.createStaff("new.one", "x@x.test", "a-long-enough-password", "LIBRARIAN");

        assertEquals("new.one", created.username());
        assertEquals(List.of("null"), asked, "asked once, with no earlier error");
        List<StubServer.Request> posts = server.requests("POST /api/staff");
        assertEquals(2, posts.size(), "the original call, then exactly one repeat");
        assertEquals("A1", marker(posts.get(0)));
        assertEquals("A2", marker(posts.get(1)));
        JsonNode reauth = JSON.readTree(server.requests("POST /api/staff/reauth").get(0).body());
        assertEquals("my-password-15-chars", reauth.get("password").asText());
        assertEquals(1, reauth.size());
        assertEquals(0, server.requests("POST /api/auth/refresh").size(), "re-auth keeps the session, no refresh");
        // the fresh token is what later calls carry
        server.on("GET /api/staff", r -> Response.json(200, "[]"));
        api.staff();
        assertEquals("A2", marker(server.requests("GET /api/staff").get(0)));
    }

    @Test
    void aCancelledStepUpLeavesTheServersAnswerAndDoesNotRepeatTheCall() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/staff", r -> Response.problem(403, "STEP_UP_REQUIRED"));
        api.setStepUpPrompt(err -> java.util.Optional.empty());

        ApiException e = assertThrows(ApiException.class, () -> api.createStaff("new.one", "x@x.test", "a-long-enough-password", "LIBRARIAN"));

        assertEquals("STEP_UP_REQUIRED", e.code());
        assertEquals(403, e.status());
        assertEquals(1, server.requests("POST /api/staff").size());
        assertEquals(0, server.requests("POST /api/staff/reauth").size());
    }

    @Test
    void withoutAPromptStepUpRequiredIsJustTheError() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/staff", r -> Response.problem(403, "STEP_UP_REQUIRED"));

        assertEquals("STEP_UP_REQUIRED", assertThrows(ApiException.class,
                () -> api.createStaff("new.one", "x@x.test", "a-long-enough-password", "LIBRARIAN")).code());
        assertEquals(1, server.requests("POST /api/staff").size());
    }

    @Test
    void aWrongStepUpPasswordIsAskedAgainWithTheErrorAndIsNeverRetriedBehindTheUsersBack() {
        loggedIn("A1", "R1", 900);
        AtomicInteger tries = new AtomicInteger();
        server.on("POST /api/staff/reauth", r -> tries.incrementAndGet() < 2
                ? Response.problem(401, "INVALID_CREDENTIALS")
                : Response.json(200, freshAccess("A2", 900)));
        server.on("POST /api/staff", r -> "A2".equals(marker(r))
                ? Response.json(201, "{\"staffId\":\"" + STAFF_ID + "\",\"username\":\"n\",\"role\":\"LIBRARIAN\",\"active\":true,"
                        + "\"createdAt\":\"2026-11-29T08:00:00Z\"}")
                : Response.problem(403, "STEP_UP_REQUIRED"));
        List<String> errors = new java.util.ArrayList<>();
        api.setStepUpPrompt(err -> {
            errors.add(err);
            return java.util.Optional.of("pw-" + errors.size());
        });

        api.createStaff("new.one", "x@x.test", "a-long-enough-password", "LIBRARIAN");

        assertEquals(2, errors.size());
        assertEquals(null, errors.get(0));
        assertEquals(ApiException.messageFor("INVALID_CREDENTIALS"), errors.get(1));
        // each wrong password hit the server once: a 401 for it must not trigger a token refresh and a second try
        assertEquals(2, server.requests("POST /api/staff/reauth").size());
        assertEquals(0, server.requests("POST /api/auth/refresh").size());
    }

    @Test
    void threeWrongStepUpPasswordsGiveUpWithTheLastError() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/staff/reauth", r -> Response.problem(401, "INVALID_CREDENTIALS"));
        server.on("POST /api/staff", r -> Response.problem(403, "STEP_UP_REQUIRED"));
        api.setStepUpPrompt(err -> java.util.Optional.of("nope"));

        ApiException e = assertThrows(ApiException.class, () -> api.createStaff("n.n", "x@x.test", "a-long-enough-password", "LIBRARIAN"));

        assertEquals("INVALID_CREDENTIALS", e.code());
        assertEquals(StepUpPrompt.MAX_ATTEMPTS, server.requests("POST /api/staff/reauth").size());
        assertEquals(1, server.requests("POST /api/staff").size());
    }

    @Test
    void reauthCarriesTheBearerAndLockoutIsSurfaced() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/staff/reauth", r -> Response.problem(403, "ACCOUNT_LOCKED"));

        assertEquals("ACCOUNT_LOCKED", assertThrows(ApiException.class, () -> api.reauth("whatever-password")).code());
        assertEquals("A1", marker(server.requests("POST /api/staff/reauth").get(0)));
        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiException.class, () -> api.reauth("")).code());
    }

    @Test
    void staffMeCarriesTheForcedChangeFlagAndTheOwnPasswordChangeUsesTheContractBody() throws Exception {
        loggedIn("A1", "R1", 900);
        server.on("GET /api/staff/me", r -> Response.json(200, "{\"staffId\":\"" + STAFF_ID
                + "\",\"username\":\"new.one\",\"role\":\"LIBRARIAN\",\"mustChangePassword\":true}"));
        server.on("POST /api/staff/me/password", r -> Response.empty(204));

        assertTrue(api.staffMe().mustChangePassword());
        api.changeOwnPassword("old-password-15-chars", "new-password-15-chars");

        StubServer.Request req = server.requests("POST /api/staff/me/password").get(0);
        JsonNode body = JSON.readTree(req.body());
        assertEquals("old-password-15-chars", body.get("currentPassword").asText());
        assertEquals("new-password-15-chars", body.get("newPassword").asText());
        assertEquals(2, body.size());
        assertEquals("A1", marker(req));
    }

    @Test
    void aWrongCurrentPasswordIsNotMistakenForAnExpiredToken() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/staff/me/password", r -> Response.problem(401, "INVALID_CREDENTIALS"));

        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiException.class,
                () -> api.changeOwnPassword("wrong", "new-password-15-chars")).code());
        assertEquals(1, server.requests("POST /api/staff/me/password").size());
        assertEquals(0, server.requests("POST /api/auth/refresh").size());
    }

    @Test
    void passwordChangeRequiredAnswersMapToTheirMessage() {
        loggedIn("A1", "R1", 900);
        server.on("GET /api/members", r -> Response.problem(403, "PASSWORD_CHANGE_REQUIRED"));

        ApiException e = assertThrows(ApiException.class, () -> api.searchMembers("x"));
        assertEquals("PASSWORD_CHANGE_REQUIRED", e.code());
        assertEquals(ApiException.messageFor("PASSWORD_CHANGE_REQUIRED"), e.getMessage());
    }

    private static String freshAccess(String marker, long ttl) {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String payload = b64.encodeToString(("{\"sub\":\"" + STAFF_ID + "\",\"role\":\"LIBRARIAN\",\"m\":\"" + marker + "\"}")
                .getBytes(StandardCharsets.UTF_8));
        String jwt = b64.encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8)) + "." + payload + ".sig";
        TOKEN_BY_MARKER.put(jwt, marker);
        return "{\"accessToken\":\"" + jwt + "\",\"expiresIn\":" + ttl + "}";
    }

    // ---- helpers ----

    @Test
    void aDeskReturnSaysWhoTheCopyIsHeldForAndTheHoldsShelfIsRead() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/desk/returns", r -> Response.json(200, """
                {"loan":{"loanId":"L1","copyId":"C1","titleId":"T1","title":"Dế Mèn","barcode":"B1","outAt":"2026-12-01T00:00:00Z",
                 "dueAt":"2026-12-15T00:00:00Z","returnedAt":"2026-12-16T00:00:00Z","renewals":0,"renewable":false},"fine":null,
                 "held":true,"heldFor":{"reservationId":"R9","memberId":"%s","fullName":"Trần Thị B","holdUntil":"2026-12-19T00:00:00Z"}}"""
                .formatted(MEMBER_ID)));
        server.on("GET /api/desk/holds", r -> Response.json(200, """
                [{"reservationId":"R9","titleId":"T1","title":"Dế Mèn","copyId":"C1","barcode":"B1","shelf":null,"memberId":"%1$s",
                  "fullName":"Trần Thị B","readyAt":"2026-12-16T00:00:00Z","holdUntil":"2026-12-19T00:00:00Z","fromShelf":false},
                 {"reservationId":"R8","titleId":"T2","title":"Lão Hạc","copyId":"C2","barcode":"B2","shelf":"F02","memberId":"%1$s",
                  "fullName":"Trần Thị B","readyAt":"2026-12-16T00:00:00Z","holdUntil":"2026-12-18T00:00:00Z","fromShelf":true}]"""
                .formatted(MEMBER_ID)));

        ReturnResult returned = api.deskReturn("0000000000AA04E0");
        assertTrue(returned.held());
        assertEquals(new HeldFor("R9", MEMBER_ID, "Trần Thị B", Instant.parse("2026-12-19T00:00:00Z")), returned.heldFor());

        List<HoldRow> holds = api.deskHolds();
        assertEquals(2, holds.size());
        assertEquals("Trần Thị B", holds.get(0).fullName());
        assertEquals(null, holds.get(0).shelf());
        assertFalse(holds.get(0).fromShelf());
        assertTrue(holds.get(1).fromShelf(), "a shelf hold: the copy is still on the open shelf");
        assertEquals("F02", holds.get(1).shelf());
        assertEquals("A1", marker(server.requests("GET /api/desk/holds").get(0)));
    }

    @Test
    void aReturnFromAnOlderServerIsNotHeld() {
        loggedIn("A1", "R1", 900);
        server.on("POST /api/desk/returns", r -> Response.json(200, """
                {"loan":{"loanId":"L1","copyId":"C1","titleId":"T1","title":"Dế Mèn","barcode":"B1","outAt":"2026-12-01T00:00:00Z",
                 "dueAt":"2026-12-15T00:00:00Z","returnedAt":"2026-12-16T00:00:00Z","renewals":0,"renewable":false},"fine":null}"""));
        ReturnResult returned = api.deskReturn("0000000000AA04E0");
        assertFalse(returned.held());
        assertEquals(null, returned.heldFor());
    }

    private void loggedIn(String access, String refresh, long ttl) {
        AtomicInteger logins = new AtomicInteger();
        server.on("POST /api/staff/login", r -> {
            logins.incrementAndGet();
            return tokens(access, refresh, ttl);
        });
        api.login("librarian", "pass-word-1");
        assertEquals(1, logins.get());
    }

    /** A TokenPair whose access token is a JWT-shaped string with the claims the client reads. */
    private static Response tokens(String accessMarker, String refresh, long ttl) {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String header = b64.encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8));
        String payload = b64.encodeToString(("{\"sub\":\"" + STAFF_ID + "\",\"role\":\"LIBRARIAN\",\"amr\":[\"pwd\"],\"m\":\""
                + accessMarker + "\"}").getBytes(StandardCharsets.UTF_8));
        String jwt = header + "." + payload + ".sig";
        TOKEN_BY_MARKER.put(jwt, accessMarker);
        return Response.json(200, "{\"accessToken\":\"" + jwt + "\",\"accessExpiresIn\":" + ttl
                + ",\"refreshToken\":\"" + refresh + "\",\"mustChangePassword\":false}");
    }

    /** Which test token ("A1", "A2") a request's Bearer header carries, or null. */
    private static String marker(StubServer.Request r) {
        String h = r.header("Authorization");
        return h == null || !h.startsWith("Bearer ") ? null : TOKEN_BY_MARKER.get(h.substring(7));
    }

    private static final java.util.Map<String, String> TOKEN_BY_MARKER = new java.util.concurrent.ConcurrentHashMap<>();

    private static String memberDetailJson() {
        return """
                {"memberId":"%s","fullName":"Nguyễn Văn An","email":"an@x.test","dateOfBirth":"2004-05-17",
                 "cccd":"079204000101","phone":"0912000101","memberType":"STUDENT","status":"ACTIVE",
                 "mustChangePassword":true,"createdAt":"2026-11-20T10:00:00Z",
                 "cards":[{"cardId":"%s","status":"BLOCKED","issuedAt":"2026-11-21T09:30:00Z","keyRegistered":true}]}"""
                .formatted(MEMBER_ID, CARD_ID);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static HttpClient client(SSLContext tls) {
        return HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(5)).build();
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
    @Test
    void ticketsHandOverAndTheDecisionUseTheContractShapes() throws Exception {
        loggedIn("A1", "R1", 900);
        String ticketId = "60000000-0000-4000-8000-000000000001";
        String ticket = """
                {"report":{"kind":"DAMAGED","source":"MEMBER","reportedAt":"2026-12-01T10:00:00Z"},
                 "charges":{"lostVnd":150000,"majorVnd":150000,"minorVnd":45000},"ticketId":"%s","code":"PM-000123",
                 "status":"BORROWED","source":"DESK","loanId":"30000000-0000-4000-8000-000000000001","title":"Truyện Kiều"}"""
                .formatted(ticketId);
        server.on("GET /api/desk/tickets", r -> Response.json(200, "{\"items\":[" + ticket + "],\"page\":0,\"size\":50,\"total\":1}"));
        server.on("POST /api/desk/tickets/" + ticketId + "/hand-over", r -> Response.json(200, ticket));
        server.on("POST /api/desk/tickets/" + ticketId + "/resolve", r -> Response.json(200, "{\"ticket\":" + ticket
                + ",\"charge\":{\"fineId\":\"f\",\"loanId\":\"l\",\"amountVnd\":45000,\"paidAt\":null,\"kind\":\"DAMAGED\"},"
                + "\"overdueFine\":null,\"held\":true,\"heldFor\":{\"reservationId\":\"r\",\"memberId\":\"m\","
                + "\"fullName\":\"Trần Thị Bình\",\"holdUntil\":\"2026-12-04T10:00:00Z\"}}"));

        Ticket found = api.deskTickets(MEMBER_ID, "BORROWED").get(0);
        assertEquals("status=BORROWED&memberId=" + MEMBER_ID + "&size=50",
                server.requests("GET /api/desk/tickets").get(0).query());
        assertEquals(45_000, found.charges().minorVnd());
        assertEquals("PM-000123", api.handOver(ticketId).code());

        ResolveResult r = api.resolveTicket(ticketId, "DAMAGED_MINOR", null);
        api.resolveTicket(ticketId, "DAMAGED_MINOR", 0L);
        assertEquals("DAMAGED", r.charge().kind());
        assertEquals("Trần Thị Bình", r.heldFor().fullName());
        var posts = server.requests("POST /api/desk/tickets/" + ticketId + "/resolve");
        JsonNode suggested = JSON.readTree(posts.get(0).body());
        assertEquals(1, suggested.size(), "the suggested amount is not sent back");
        assertEquals("DAMAGED_MINOR", suggested.get("outcome").asText());
        assertEquals(0, JSON.readTree(posts.get(1).body()).get("chargeVnd").asLong(), "0 = no charge is sent");
    }

}
