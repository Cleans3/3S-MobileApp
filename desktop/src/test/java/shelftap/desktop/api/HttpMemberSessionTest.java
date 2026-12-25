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
    private static final String TOPUP_ID = "50000000-0000-4000-8000-000000000001";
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
    void pinBoundCardAuthSendsModeCardPinAndThePlainOneSaysNothing() throws Exception {
        server.on("POST /api/cards/" + CARD_ID + "/auth", r -> tokenResponse("M1", "MR1"));
        byte[] nonce = new byte[32];
        byte[] signature = new byte[256];

        member.cardAuth(CARD_ID, nonce, signature);
        member.cardAuth(CARD_ID, nonce, signature, true);

        var posts = server.requests("POST /api/cards/" + CARD_ID + "/auth");
        JsonNode plain = JSON.readTree(posts.get(0).body());
        JsonNode pin = JSON.readTree(posts.get(1).body());
        assertFalse(plain.has("mode"), "the default is CARD, so the plain login stays as before");
        assertEquals("CARD_PIN", pin.get("mode").asText());
        assertEquals(4, pin.size()); // nonce, signature, deviceId, mode
    }

    @Test
    void devConfirmWithoutALoginNeverReachesTheServerAndAPossessionOnlyTokenIsRefused() {
        server.on("POST /api/cards/" + CARD_ID + "/auth", r -> tokenResponse("M1", "MR1"));
        server.on("POST /api/dev/topups/" + TOPUP_ID + "/confirm", r -> Response.problem(403, "STEP_UP_REQUIRED"));

        assertEquals(ApiException.NOT_LOGGED_IN,
                assertThrows(ApiException.class, () -> member.devConfirmTopup(TOPUP_ID)).code());
        assertEquals(0, server.requests("POST /api/dev/topups/" + TOPUP_ID + "/confirm").size());

        member.cardAuth(CARD_ID, new byte[32], new byte[256]);
        assertEquals("STEP_UP_REQUIRED", assertThrows(ApiException.class, () -> member.devConfirmTopup(TOPUP_ID)).code());
        assertNotNull(server.requests("POST /api/dev/topups/" + TOPUP_ID + "/confirm").get(0).header("Authorization"));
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
    void walletTopupFinePaymentAndBlockedRequestsFollowTheContract() throws Exception {
        server.on("POST /api/cards/" + CARD_ID + "/auth", r -> tokenResponse("M1", "MR1"));
        member.cardAuth(CARD_ID, new byte[32], new byte[256]);

        String walletJson = """
                {"balanceVnd":70000,"feePaidUntil":"2027-11-30","annualFeeVnd":50000,"transactions":[
                 {"txId":"60000000-0000-4000-8000-000000000001","amountVnd":-50000,"kind":"ANNUAL_FEE","refId":null,
                  "balanceAfter":70000,"at":"2026-12-01T10:00:00Z"},
                 {"txId":"60000000-0000-4000-8000-000000000002","amountVnd":100000,"kind":"TOPUP_QR","refId":"%s",
                  "balanceAfter":120000,"at":"2026-12-01T09:59:00Z"}]}""".formatted(TOPUP_ID);
        String topupJson = """
                {"topupId":"%s","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|%s|100000","status":"%s",
                 "expiresAt":"2026-12-01T10:10:00Z","paidAt":%s}""";
        server.on("GET /api/me", r -> Response.json(200, """
                {"memberId":"%s","fullName":"Nguyễn Văn An","email":"an@x.test","memberType":"STUDENT",
                 "status":"ACTIVE","historyEnabled":true,"mustChangePassword":false,
                 "balanceVnd":70000,"feePaidUntil":"2027-11-30","annualFeeVnd":50000}""".formatted(MEMBER_ID)));
        server.on("GET /api/me/wallet", r -> Response.json(200, walletJson));
        server.on("POST /api/me/topups", r -> Response.json(201, topupJson.formatted(TOPUP_ID, TOPUP_ID, "PENDING", "null")));
        server.on("GET /api/me/topups/" + TOPUP_ID, r ->
                Response.json(200, topupJson.formatted(TOPUP_ID, TOPUP_ID, "PAID", "\"2026-12-01T10:01:00Z\"")));
        server.on("POST /api/dev/topups/" + TOPUP_ID + "/confirm", r ->
                Response.json(200, topupJson.formatted(TOPUP_ID, TOPUP_ID, "PAID", "\"2026-12-01T10:01:00Z\"")));
        server.on("POST /api/me/fines/" + FINE_ID + "/pay-from-balance", r -> Response.json(200, fineJson("2026-12-01T10:02:00Z")));
        server.on("POST /api/cards/" + CARD_ID + "/blocked", r -> Response.empty(204));

        Me me = member.me();
        assertEquals(70_000, me.balanceVnd());
        assertEquals(java.time.LocalDate.of(2027, 11, 30), me.feePaidUntil());
        assertEquals(50_000, me.annualFeeVnd());

        Wallet w = member.wallet();
        assertEquals(70_000, w.balanceVnd());
        assertEquals(2, w.transactions().size());
        assertEquals(WalletTx.ANNUAL_FEE, w.transactions().get(0).kind());
        assertEquals(-50_000, w.transactions().get(0).amountVnd());
        assertNull(w.transactions().get(0).refId());
        assertEquals(TOPUP_ID, w.transactions().get(1).refId());
        assertFalse(w.feeDue(java.time.LocalDate.of(2026, 12, 1)));

        Topup created = member.createTopup(100_000);
        assertEquals(Topup.PENDING, created.status());
        assertEquals("SHELFTAP-TOPUP|" + TOPUP_ID + "|100000", created.qrPayload());
        assertEquals(100_000, JSON.readTree(server.requests("POST /api/me/topups").get(0).body()).get("amountVnd").asLong());
        assertTrue(member.topupStatus(TOPUP_ID).isPaid());

        // Since server B4 the dev confirm is a member call: it carries the member's bearer token.
        assertTrue(member.devConfirmTopup(TOPUP_ID).isPaid());
        String confirmAuth = server.requests("POST /api/dev/topups/" + TOPUP_ID + "/confirm").get(0).header("Authorization");
        assertNotNull(confirmAuth);
        assertEquals(server.requests("GET /api/me/wallet").get(0).header("Authorization"), confirmAuth);
        assertNotNull(server.requests("GET /api/me/wallet").get(0).header("Authorization"));

        assertFalse(member.payFineFromBalance(FINE_ID).isUnpaid());

        member.reportBlocked(CARD_ID, new byte[32], new byte[256]);
        StubServer.Request blocked = server.requests("POST /api/cards/" + CARD_ID + "/blocked").get(0);
        JsonNode sent = JSON.readTree(blocked.body());
        assertTrue(sent.has("nonce") && sent.has("signature") && sent.size() == 2);
        assertNull(blocked.header("Authorization"), "the card's signature is the proof, there is no session to send");
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> member.reportBlocked(CARD_ID, new byte[5], new byte[256])).code());

        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> member.topupStatus("../x")).code());
    }

    @Test
    void walletErrorCodesCarryTheirVietnameseMessages() throws Exception {
        server.on("POST /api/cards/" + CARD_ID + "/auth", r -> tokenResponse("M1", "MR1"));
        member.cardAuth(CARD_ID, new byte[32], new byte[256]);
        server.on("POST /api/loans", r -> Response.problem(409, "MEMBERSHIP_FEE_DUE"));
        server.on("POST /api/me/fines/" + FINE_ID + "/pay-from-balance", r -> Response.problem(409, "INSUFFICIENT_BALANCE"));
        server.on("POST /api/me/topups", r -> Response.problem(400, "VALIDATION_FAILED"));

        ApiException fee = assertThrows(ApiException.class, () -> member.borrow(TAG_ID));
        assertEquals("MEMBERSHIP_FEE_DUE", fee.code());
        assertEquals(409, fee.status());
        assertEquals("Phí thường niên đã đến hạn, vui lòng nạp tiền để tiếp tục mượn sách", fee.getMessage());
        ApiException low = assertThrows(ApiException.class, () -> member.payFineFromBalance(FINE_ID));
        assertEquals("INSUFFICIENT_BALANCE", low.code());
        assertEquals("Số dư không đủ", low.getMessage());
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> member.createTopup(5)).code());
    }

    @Test
    void staffWalletEndpointsSendContractRequests() throws Exception {
        server.on("POST /api/staff/login", r -> tokenResponse("S1", "SR1"));
        staffApi.login("librarian", "pass");
        String walletJson = """
                {"balanceVnd":120000,"feePaidUntil":"2027-11-30","annualFeeVnd":50000,"transactions":[]}""";
        server.on("GET /api/members/" + MEMBER_ID + "/wallet", r -> Response.json(200, walletJson));
        server.on("POST /api/members/" + MEMBER_ID + "/wallet/cash-topup", r -> Response.json(200, walletJson));

        Wallet w = staffApi.memberWallet(MEMBER_ID);
        assertEquals(120_000, w.balanceVnd());
        assertTrue(w.transactions().isEmpty());
        assertEquals(120_000, staffApi.cashTopup(MEMBER_ID, 100_000).balanceVnd());
        assertEquals(100_000, JSON.readTree(server.requests("POST /api/members/" + MEMBER_ID + "/wallet/cash-topup")
                .get(0).body()).get("amountVnd").asLong());
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> staffApi.memberWallet("nope")).code());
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
    @Test
    void billsAndTheSettleTopupUseTheContractShapes() throws Exception {
        server.on("POST /api/cards/" + CARD_ID + "/auth", r -> tokenResponse("M1", "MR1"));
        member.cardAuth(CARD_ID, new byte[32], new byte[256], true);
        String bills = """
                {"items":[{"kind":"FINE","fineKind":"LOST","refId":"%s","title":"Truyện Kiều","amountVnd":150000,
                 "listPriceVnd":null,"discountPercent":null,"since":"2026-12-01"}],"totalVnd":150000,"balanceVnd":20000,
                 "shortfallVnd":130000}""".formatted(FINE_ID);
        server.on("GET /api/me/bills", r -> Response.json(200, bills));
        server.on("POST /api/me/bills/pay", r -> Response.problem(409, "INSUFFICIENT_BALANCE"));
        server.on("POST /api/me/topups", r -> Response.json(201, "{\"topupId\":\"" + TOPUP_ID + "\",\"amountVnd\":130000,"
                + "\"qrPayload\":\"q\",\"status\":\"PENDING\",\"expiresAt\":\"2026-12-01T10:10:00Z\",\"paidAt\":null,\"settle\":true}"));
        server.on("GET /api/me/reservations", r -> Response.json(200, """
                [{"reservationId":"%s","titleId":"%s","title":"Số đỏ","placedAt":"2026-12-01T09:00:00Z","readyAt":null,
                 "status":"WAITING","fromShelf":false,"holdUntil":null,"ticketCode":"PM-000007"}]"""
                .formatted(LOAN_ID, TITLE_ID)));

        Bills due = member.bills();
        assertEquals("LOST", due.items().get(0).fineKind());
        assertEquals(130_000, due.shortfallVnd());
        assertEquals("INSUFFICIENT_BALANCE", assertThrows(ApiException.class, member::payBills).code());
        assertEquals(130_000, member.createSettleTopup().amountVnd());
        JsonNode body = JSON.readTree(server.requests("POST /api/me/topups").get(0).body());
        assertEquals(1, body.size(), "settle instead of an amount");
        assertTrue(body.get("settle").asBoolean());
        assertEquals("PM-000007", member.myReservations().get(0).ticketCode());
    }

}
