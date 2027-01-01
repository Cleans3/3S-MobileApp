package shelftap.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import shelftap.server.member.Member;
import shelftap.server.member.Staff;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The desk's member search and detail, the C4 admin response for unlocking, and the audit rows of every card action. */
class StaffMemberTest extends IntegrationTest {
    Account librarianAccount;
    Session librarian;

    @BeforeEach
    void librarianSession() throws Exception {
        librarianAccount = newStaff(Staff.Role.LIBRARIAN);
        librarian = staffLogin(librarianAccount);
    }

    /** A member with a name tag no other test uses, so search results are exact on the shared database. */
    Member namedMember(String fullName, String cccd, String phone) {
        Member m = new Member();
        m.fullName = fullName;
        m.email = "s-" + randomHex(6).toLowerCase() + "@test.example";
        m.dateOfBirth = LocalDate.of(2001, 2, 3);
        m.cccd = cccd;
        m.phone = phone;
        m.memberType = Member.Type.STUDENT;
        m.status = Member.Status.ACTIVE;
        m.passwordHash = passwords.hash(PASSWORD);
        m.mustChangePassword = false;
        m.historyEnabled = true;
        m.createdAt = clock.instant();
        m.feePaidUntil = java.time.LocalDate.now(clock).plusYears(1);
        return members.save(m);
    }

    /** 12 digits starting with 9: no fixture phone or CCCD elsewhere shares an 8-digit prefix with it. */
    static String uniqueCccd() {
        return "9" + String.format("%011d", Math.abs(RANDOM.nextLong() % 100_000_000_000L));
    }

    long auditRows(String action, String target, String outcome) {
        return jdbc.sql("select count(*) from audit_log where action = :a and target = :t and outcome = :o and actor_type = 'STAFF' and actor_id = :s")
                .param("a", action).param("t", target).param("o", outcome).param("s", librarianAccount.id().toString())
                .query(Long.class).single();
    }

    JsonNode issue(UUID memberId) throws Exception {
        Res issued = post("/api/cards", Map.of("memberId", memberId.toString()), librarian.access());
        assertEquals(201, issued.status());
        return issued.body();
    }

    @Test
    void memberEndpointsNeedAStaffToken() throws Exception {
        Account member = newMember();
        Session asMember = login(member);
        for (String path : new String[]{"/api/members", "/api/members?q=x", "/api/members/" + member.id()}) {
            Res anonymous = get(path, null);
            assertEquals(401, anonymous.status(), path);
            assertEquals("TOKEN_INVALID", anonymous.code(), path);
            Res wrongRole = get(path, asMember.access());
            assertEquals(403, wrongRole.status(), path);
            assertEquals("FORBIDDEN", wrongRole.code(), path);
        }
        Session admin = staffLogin(newStaff(Staff.Role.ADMIN));
        assertEquals(200, get("/api/members/" + member.id(), admin.access()).status(), "ADMIN may read as well");
    }

    @Test
    void searchMatchesNamePartsEmailAndOnlyAWholePhoneOrCccd() throws Exception {
        String tag = "Zq" + randomHex(4);
        String cccd = uniqueCccd();
        Member first = namedMember("An " + tag + " Nguyễn", cccd, "0987" + randomHex(3).replaceAll("[A-F]", "1"));
        Member second = namedMember("Bình " + tag + " Trần", uniqueCccd(), "0900000000");

        Res byName = get("/api/members?q=" + tag.toLowerCase(), librarian.access());
        assertEquals(200, byName.status());
        assertEquals(2, byName.body().get("total").asLong(), "case-insensitive name match");
        JsonNode item = byName.body().get("items").get(0);
        assertEquals(first.id.toString(), item.get("memberId").asString(), "ordered by name");
        assertEquals("********" + cccd.substring(8), item.get("cccdMasked").asString());
        for (String hidden : new String[]{"cccd", "passwordHash", "phone", "dateOfBirth"}) {
            assertFalse(item.has(hidden), hidden + " is not in a summary");
        }
        assertEquals(second.id.toString(), byName.body().get("items").get(1).get("memberId").asString());

        Res paged = get("/api/members?q=" + tag + "&page=1&size=1", librarian.access());
        assertEquals(1, paged.body().get("items").size());
        assertEquals(2, paged.body().get("total").asLong());
        assertEquals(second.id.toString(), paged.body().get("items").get(0).get("memberId").asString());

        Res byEmail = get("/api/members?q=" + first.email.toUpperCase(), librarian.access());
        assertEquals(1, byEmail.body().get("total").asLong());
        Res byPhone = get("/api/members?q=" + first.phone, librarian.access());
        assertEquals(first.id.toString(), byPhone.body().get("items").get(0).get("memberId").asString());
        assertEquals(0, get("/api/members?q=" + first.phone.substring(0, 7), librarian.access()).body().get("total").asLong(),
                "a partial phone number finds nothing");

        Res byCccd = get("/api/members?q=" + cccd, librarian.access());
        assertEquals(1, byCccd.body().get("total").asLong());
        assertEquals(first.id.toString(), byCccd.body().get("items").get(0).get("memberId").asString());
        assertEquals(0, get("/api/members?q=" + cccd.substring(0, 8), librarian.access()).body().get("total").asLong(),
                "a partial national ID finds nothing");

        Res wildcard = call(withToken(MockMvcRequestBuilders.get("/api/members").param("q", tag.substring(0, 3) + "%"), librarian.access()));
        assertEquals(200, wildcard.status());
        assertEquals(0, wildcard.body().get("total").asLong(), "% is a literal character, not a wildcard");
        assertTrue(get("/api/members", librarian.access()).body().get("total").asLong() >= 2, "empty q lists everyone");
    }

    @Test
    void searchValidatesItsParameters() throws Exception {
        assertEquals("VALIDATION_FAILED", get("/api/members?size=0", librarian.access()).code());
        assertEquals("VALIDATION_FAILED", get("/api/members?page=-1", librarian.access()).code());
        assertEquals("VALIDATION_FAILED", get("/api/members?q=" + "a".repeat(101), librarian.access()).code());
        assertEquals(50, get("/api/members?size=500", librarian.access()).body().get("size").asInt(), "size is capped");
    }

    @Test
    void detailHasTheFullRecordAndEveryCardNewestFirstAndIsAudited() throws Exception {
        String cccd = uniqueCccd();
        Member member = namedMember("Lê Hoàng " + randomHex(3), cccd, "0912345678");
        String firstCard = issue(member.id).get("cardId").asString();
        clock.advance(Duration.ofSeconds(1));
        String secondCard = issue(member.id).get("cardId").asString();

        Res detail = get("/api/members/" + member.id, librarian.access());
        assertEquals(200, detail.status());
        JsonNode body = detail.body();
        assertEquals(member.id.toString(), body.get("memberId").asString());
        assertEquals(member.fullName, body.get("fullName").asString());
        assertEquals(cccd, body.get("cccd").asString(), "the desk writes the full CCCD into the card profile");
        assertEquals("2001-02-03", body.get("dateOfBirth").asString());
        assertEquals("0912345678", body.get("phone").asString());
        assertEquals("STUDENT", body.get("memberType").asString());
        assertEquals("ACTIVE", body.get("status").asString());
        assertFalse(body.has("passwordHash"));
        assertFalse(body.has("historyEnabled"));

        JsonNode cards = body.get("cards");
        assertEquals(2, cards.size());
        assertEquals(secondCard, cards.get(0).get("cardId").asString());
        assertEquals("ACTIVE", cards.get(0).get("status").asString());
        assertEquals(firstCard, cards.get(1).get("cardId").asString());
        assertEquals("REVOKED", cards.get(1).get("status").asString(), "the new card revoked the old one");
        assertFalse(cards.get(0).get("keyRegistered").asBoolean());
        assertTrue(cards.get(0).has("issuedAt"));

        assertEquals(1, auditRows("MEMBER_VIEW", member.id.toString(), "OK"));
        assertEquals(1, auditRows("CARD_ISSUE", firstCard, "OK"));
        assertEquals(1, auditRows("CARD_ISSUE", secondCard, "OK"));
        assertEquals(1, auditRows("CARD_STATUS", firstCard, "REVOKED_BY_REISSUE"));
    }

    @Test
    void detailOfAnUnknownMemberIsNotFound() throws Exception {
        Res unknown = get("/api/members/" + UUID.randomUUID(), librarian.access());
        assertEquals(404, unknown.status());
        assertEquals("NOT_FOUND", unknown.code());
        assertEquals("VALIDATION_FAILED", get("/api/members/not-a-uuid", librarian.access()).code());
    }

    /** The C4 response the card expects: AES-128-ECB(K_admin, challenge), K_admin as the server derives it. */
    static byte[] expectedAdminResponse(String cardId, byte[] challenge) throws Exception {
        javax.crypto.Cipher aes = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding");
        aes.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(CardLoginTest.expectedAdminKey(cardId), "AES"));
        return aes.doFinal(challenge);
    }

    static Map<String, String> challengeBody(byte[] challenge) {
        return Map.of("challenge", Base64.getEncoder().encodeToString(challenge));
    }

    @Test
    void theAdminResponseAnswersTheCardsChallengeAndEveryRequestIsAudited() throws Exception {
        Member member = namedMember("Phạm Thu " + randomHex(3), uniqueCccd(), "0912000000");
        String cardId = issue(member.id).get("cardId").asString();
        String path = "/api/cards/" + cardId + "/admin-response";
        byte[] challenge = new byte[16];
        RANDOM.nextBytes(challenge);
        challenge[0] = 0x00; // purpose: staff maintenance (card-spec v3 §5.1)

        Res ok = post(path, challengeBody(challenge), librarian.access());
        assertEquals(200, ok.status());
        assertArrayEquals(expectedAdminResponse(cardId, challenge), Base64.getDecoder().decode(ok.body().get("response").asString()));
        assertFalse(ok.body().has("adminKey"), "K_admin itself never leaves the server after issue");
        assertEquals(1, auditRows("CARD_ADMIN_AUTH", cardId, "OK"));

        // The unlock flow: the kiosk reported BLOCKED, the desk asks for a response to a new challenge.
        assertEquals(204, put("/api/cards/" + cardId + "/status", Map.of("status", "BLOCKED"), librarian.access()).status());
        assertEquals(200, post(path, challengeBody(challenge), librarian.access()).status());
        assertEquals(2, auditRows("CARD_ADMIN_AUTH", cardId, "OK"), "one row per request");

        assertEquals(204, put("/api/cards/" + cardId + "/status", Map.of("status", "LOST"), librarian.access()).status());
        Res lost = post(path, challengeBody(challenge), librarian.access());
        assertEquals(403, lost.status());
        assertEquals("CARD_NOT_ACTIVE", lost.code());
        assertFalse(lost.body().has("response"));
        assertEquals(1, auditRows("CARD_ADMIN_AUTH", cardId, "CARD_LOST"), "a denial is audited too");

        String unknown = randomHex(8);
        Res missing = post("/api/cards/" + unknown + "/admin-response", challengeBody(challenge), librarian.access());
        assertEquals(404, missing.status());
        assertEquals("NOT_FOUND", missing.code());
        assertEquals(1, auditRows("CARD_ADMIN_AUTH", unknown, "NOT_FOUND"));

        assertEquals("VALIDATION_FAILED", post("/api/cards/" + cardId.toLowerCase() + "/admin-response", challengeBody(challenge),
                librarian.access()).code());
        assertEquals("VALIDATION_FAILED", post(path, challengeBody(new byte[15]), librarian.access()).code(), "a challenge is 16 bytes");
        assertEquals("VALIDATION_FAILED", post(path, Map.of("challenge", "not base64!"), librarian.access()).code());
        assertEquals("VALIDATION_FAILED", post(path, Map.of(), librarian.access()).code());
    }

    @Test
    void aPinResetChallengeIsAnsweredOnlyForAnAdmin() throws Exception {
        Member member = namedMember("Lê Thị " + randomHex(3), uniqueCccd(), "0912000001");
        String cardId = issue(member.id).get("cardId").asString();
        String path = "/api/cards/" + cardId + "/admin-response";
        byte[] challenge = new byte[16];
        RANDOM.nextBytes(challenge);
        challenge[0] = 0x01; // purpose: forgotten-PIN reset

        Res asLibrarian = post(path, challengeBody(challenge), librarian.access());
        assertEquals(403, asLibrarian.status());
        assertEquals("FORBIDDEN", asLibrarian.code());
        assertEquals(1, auditRows("CARD_ADMIN_AUTH_PIN_RESET", cardId, "DENIED_ROLE_LIBRARIAN"));

        Session admin = staffLogin(newStaff(Staff.Role.ADMIN));
        Res asAdmin = post(path, challengeBody(challenge), admin.access());
        assertEquals(200, asAdmin.status());
        assertArrayEquals(expectedAdminResponse(cardId, challenge), Base64.getDecoder().decode(asAdmin.body().get("response").asString()));
    }

    @Test
    void theAuditLogIsForAdminsOnly() throws Exception {
        assertEquals(403, get("/api/admin/audit", librarian.access()).status());
        Session admin = staffLogin(newStaff(Staff.Role.ADMIN));
        Res rows = get("/api/admin/audit?limit=5", admin.access());
        assertEquals(200, rows.status());
        assertTrue(rows.body().size() <= 5);
        assertEquals("VALIDATION_FAILED", get("/api/admin/audit?limit=0", admin.access()).code());
    }

    @Test
    void theAdminResponseNeedsAStaffToken() throws Exception {
        Account member = newMember();
        String cardId = issue(member.id()).get("cardId").asString();
        String path = "/api/cards/" + cardId + "/admin-response";
        Map<String, String> body = challengeBody(new byte[16]);
        assertEquals(401, post(path, body, null).status());
        Res asMember = post(path, body, login(member).access());
        assertEquals(403, asMember.status());
        assertEquals("FORBIDDEN", asMember.code());
        assertEquals(0, jdbc.sql("select count(*) from audit_log where action = 'CARD_ADMIN_AUTH' and target = :c")
                .param("c", cardId).query(Long.class).single(), "refused before the service runs");
    }

    @Test
    void everyStatusChangeIsAuditedWithTheStaffActor() throws Exception {
        Member member = namedMember("Võ Minh " + randomHex(3), uniqueCccd(), "0912000001");
        String cardId = issue(member.id).get("cardId").asString();
        for (String status : new String[]{"BLOCKED", "ACTIVE", "LOST"}) {
            assertEquals(204, put("/api/cards/" + cardId + "/status", Map.of("status", status), librarian.access()).status());
            assertEquals(1, auditRows("CARD_STATUS", cardId, status), status);
        }
    }

    @Test
    void noColumnAnywhereHoldsAPin() {
        assertEquals(0, jdbc.sql("select count(*) from information_schema.columns where table_schema = 'public' and column_name ilike '%pin%'")
                .query(Long.class).single(), "the PIN lives only on the card");
    }
}
