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
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for HttpMemberSession and the circulation methods of HttpLibraryApi against StubServer over HTTPS. */
class HttpMemberSessionTest {
    private static final String MEMBER_ID = "5eed0000-0000-4000-8000-000000000001";
    private static final String LOAN_ID = "30000000-0000-4000-8000-000000000001";
    private static final String COPY_ID = "20000000-0000-0000-0000-000000000001";
    private static final String TITLE_ID = "10000000-0000-0000-0000-000000000001";
    private static final String FINE_ID = "40000000-0000-4000-8000-000000000001";
    private static final String CARD_ID = "0123456789ABCDEF";
    private static final String TAG_ID = "00000000000104E0";
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    static Path tlsDir;
    static TestTls trusted;
    static TestTls untrusted;

    private StubServer server;
    private HttpLibraryApi staffApi;
    private HttpMemberSession member;
    private UUID memberDeviceId;

    @BeforeAll
    static void makeCertificates() throws Exception {
        trusted = TestTls.generate(tlsDir, "trusted", "dns:localhost,ip:127.0.0.1");
        untrusted = TestTls.generate(tlsDir, "untrusted", "dns:localhost,ip:127.0.0.1");
    }

    @BeforeEach
    void start() throws Exception {
        server = new StubServer(trusted.serverContext());
        Clock clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);
        SSLContext tls = DevTrust.withExtraCertificate(trusted.certPem);
        HttpClient http = HttpLibraryApi.buildHttpClient(tls);
        staffApi = new HttpLibraryApi(server.uri(), http, clock, UUID.randomUUID());
        memberDeviceId = UUID.randomUUID();
        member = new HttpMemberSession(server.uri(), http, clock, memberDeviceId);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void cardAuthAndMemberCirculationLifecycleAndLogout() throws Exception {
        byte[] nonce = new byte[32];
        for (int i = 0; i < 32; i++) {
            nonce[i] = (byte) (i + 1);
        }
        byte[] signature = new byte[256];
        signature[0] = 0x42;

        server.on("POST /api/cards/" + CARD_ID + "/challenge", r ->
                Response.json(200, "{\"nonce\":\"" + Base64.getEncoder().encodeToString(nonce) + "\"}"));
        server.on("POST /api/cards/" + CARD_ID + "/auth", r -> tokenResponse("M1", "MR1"));
        server.on("GET /api/me", r -> Response.json(200, """
                {"memberId":"%s","fullName":"Nguyễn Văn An","email":"an@x.test","memberType":"STUDENT",
                 "status":"ACTIVE","historyEnabled":true,"mustChangePassword":true}""".formatted(MEMBER_ID)));
        server.on("GET /api/me/loans", r -> Response.json(200, "[" + loanJson(null, 0, true) + "]"));
        server.on("GET /api/me/fines", r -> Response.json(200, "[" + fineJson(null) + "]"));
        server.on("POST /api/loans", r -> Response.json(201, loanJson(null, 0, true)));
        server.on("POST /api/loans/" + LOAN_ID + "/renew", r -> Response.json(200, loanJson(null, 1, false)));
        server.on("POST /api/me/returns", r -> Response.json(200,
                "{\"loan\":" + loanJson("2026-12-10T10:00:00Z", 1, false) + ",\"fine\":null}"));
        server.on("POST /api/auth/logout", r -> Response.empty(204));

        assertFalse(member.isActive());
        assertArrayEquals(nonce, member.cardChallenge(CARD_ID));

        member.cardAuth(CARD_ID, nonce, signature);
        assertTrue(member.isActive());
        JsonNode authBody = JSON.readTree(server.requests("POST /api/cards/" + CARD_ID + "/auth").get(0).body());
        assertEquals(Base64.getEncoder().encodeToString(nonce), authBody.get("nonce").asText());
        assertEquals(Base64.getEncoder().encodeToString(signature), authBody.get("signature").asText());
        assertEquals(memberDeviceId.toString(), authBody.get("deviceId").asText());

        Me me = member.me();
        assertEquals("Nguyễn Văn An", me.fullName());
        assertTrue(me.mustChangePassword());

        List<Loan> loans = member.myLoans();
        assertEquals(1, loans.size());
        assertEquals("Truyện Kiều", loans.get(0).title());
        assertEquals("SHELF-0001", loans.get(0).barcode());

        List<Fine> fines = member.myFines();
        assertEquals(1, fines.size());
        assertEquals(3000, fines.get(0).amountVnd());
        assertTrue(fines.get(0).isUnpaid());

        Loan borrowed = member.borrow(TAG_ID);
        assertEquals(LOAN_ID, borrowed.loanId());
        assertEquals(TAG_ID, JSON.readTree(server.requests("POST /api/loans").get(0).body()).get("tagId").asText());

        Loan renewed = member.renew(LOAN_ID);
        assertEquals(1, renewed.renewals());
        assertFalse(renewed.renewable());

        ReturnResult returned = member.returnBook(TAG_ID);
        assertNotNull(returned.loan().returnedAt());
        assertNull(returned.fine());

        member.logout();
        assertFalse(member.isActive());
        JsonNode logoutBody = JSON.readTree(server.requests("POST /api/auth/logout").get(0).body());
        assertEquals("MR1", logoutBody.get("refreshToken").asText());
        assertEquals(ApiException.NOT_LOGGED_IN, assertThrows(ApiException.class, member::myLoans).code());
    }

    @Test
    void staffCirculationEndpointsSendContractRequestsAndMapErrors() throws Exception {
        server.on("POST /api/staff/login", r -> tokenResponse("S1", "SR1"));
        staffApi.login("librarian", "pass");

        server.on("GET /api/members/" + MEMBER_ID + "/loans", r -> Response.json(200, "[" + loanJson(null, 0, true) + "]"));
        server.on("GET /api/members/" + MEMBER_ID + "/fines", r -> Response.json(200, "[" + fineJson(null) + "]"));
        server.on("POST /api/desk/loans", r -> Response.json(201, loanJson(null, 0, true)));
        server.on("POST /api/desk/returns", r -> Response.json(200,
                "{\"loan\":" + loanJson("2026-12-20T10:00:00Z", 0, false) + ",\"fine\":" + fineJson(null) + "}"));
        server.on("POST /api/fines/" + FINE_ID + "/pay", r -> Response.json(200, fineJson("2026-12-20T11:00:00Z")));

        assertEquals(1, staffApi.memberLoans(MEMBER_ID).size());
        assertEquals(1, staffApi.memberFines(MEMBER_ID).size());

        Loan deskLoan = staffApi.deskCheckout(MEMBER_ID, TAG_ID);
        assertEquals(LOAN_ID, deskLoan.loanId());
        JsonNode reqBody = JSON.readTree(server.requests("POST /api/desk/loans").get(0).body());
        assertEquals(MEMBER_ID, reqBody.get("memberId").asText());
        assertEquals(TAG_ID, reqBody.get("tagId").asText());

        ReturnResult deskReturn = staffApi.deskReturn(TAG_ID);
        assertNotNull(deskReturn.fine());
        assertEquals(3000, deskReturn.fine().amountVnd());

        Fine paid = staffApi.payFine(FINE_ID);
        assertFalse(paid.isUnpaid());

        server.on("POST /api/fines/" + FINE_ID + "/pay", r -> Response.problem(409, "CONFLICT"));
        assertEquals("CONFLICT", assertThrows(ApiException.class, () -> staffApi.payFine(FINE_ID)).code());
    }

    @Test
    void memberSessionEnforcesHttpsAndTlsTrust() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> new HttpMemberSession(URI.create("http://localhost:8443"), DevTrust.defaultsOnly()));
        try (StubServer rogue = new StubServer(untrusted.serverContext())) {
            HttpMemberSession strict = new HttpMemberSession(rogue.uri(), DevTrust.withExtraCertificate(trusted.certPem));
            assertEquals(ApiException.TLS_ERROR,
                    assertThrows(ApiException.class, () -> strict.cardChallenge(CARD_ID)).code());
        }
    }

    private static Response tokenResponse(String accessMarker, String refresh) {
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"" + MEMBER_ID + "\",\"role\":\"MEMBER\",\"amr\":[\"card\"],\"m\":\"" + accessMarker + "\"}")
                        .getBytes(StandardCharsets.UTF_8));
        return Response.json(200, "{\"accessToken\":\"" + header + "." + payload + ".sig\",\"accessExpiresIn\":900,"
                + "\"refreshToken\":\"" + refresh + "\",\"mustChangePassword\":true}");
    }

    private static String loanJson(String returnedAt, int renewals, boolean renewable) {
        return """
                {"loanId":"%s","copyId":"%s","titleId":"%s","title":"Truyện Kiều","barcode":"SHELF-0001",
                 "outAt":"2026-12-01T10:00:00Z","dueAt":"2026-12-15T10:00:00Z","returnedAt":%s,
                 "renewals":%d,"renewable":%s}"""
                .formatted(LOAN_ID, COPY_ID, TITLE_ID, returnedAt == null ? "null" : "\"" + returnedAt + "\"", renewals, renewable);
    }

    private static String fineJson(String paidAt) {
        return """
                {"fineId":"%s","loanId":"%s","amountVnd":3000,"paidAt":%s}"""
                .formatted(FINE_ID, LOAN_ID, paidAt == null ? "null" : "\"" + paidAt + "\"");
    }
}
