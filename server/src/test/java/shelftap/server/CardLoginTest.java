package shelftap.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.server.member.Staff;
import tools.jackson.databind.JsonNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** C7 end to end: the real applet in jCardSim signs, the server verifies. */
class CardLoginTest extends IntegrationTest {
    Session librarian;

    @BeforeEach
    void librarianSession() throws Exception {
        librarian = staffLogin(newStaff(Staff.Role.LIBRARIAN));
    }

    /** What a desk does at issue: server makes the card, the applet is issued with the server's admin key, the key is registered. */
    record IssuedCard(String cardId, UUID memberId, JCardSimCard applet, String modulus, String exponent) {
    }

    IssuedCard issueCard(UUID memberId, boolean registerKey) throws Exception {
        Res issued = post("/api/cards", Map.of("memberId", memberId.toString()), librarian.access());
        assertEquals(201, issued.status());
        String cardId = issued.body().get("cardId").asString();
        byte[] adminKey = Base64.getDecoder().decode(issued.body().get("adminKey").asString());
        assertArrayEquals(expectedAdminKey(cardId), adminKey);

        JCardSimCard applet = new JCardSimCard(cardId, adminKey);
        byte[][] key = applet.publicKey();
        String modulus = Base64.getEncoder().encodeToString(key[0]);
        String exponent = Base64.getEncoder().encodeToString(key[1]);
        if (registerKey) {
            assertEquals(204, put("/api/cards/" + cardId + "/public-key", Map.of("modulus", modulus, "exponent", exponent), librarian.access()).status());
        }
        return new IssuedCard(cardId, memberId, applet, modulus, exponent);
    }

    UUID registerMember() throws Exception {
        Res res = post("/api/members", Map.of("fullName", "Nguyễn Văn An", "email", "card-" + randomHex(5).toLowerCase() + "@test.example",
                "dateOfBirth", "2004-05-17", "cccd", String.valueOf(200_000_000_000L + Math.abs(RANDOM.nextLong() % 99_999_999_999L)),
                "phone", "0912345678", "memberType", "STUDENT", "initialPassword", "one-time passphrase"), librarian.access());
        assertEquals(201, res.status());
        return UUID.fromString(res.body().get("memberId").asString());
    }

    Res challenge(String cardId) throws Exception {
        return post("/api/cards/" + cardId + "/challenge", null, null);
    }

    Res auth(String cardId, String nonce, byte[] signature, UUID device) throws Exception {
        trustDevice(cardId, device);
        return post("/api/cards/" + cardId + "/auth", Map.of("nonce", nonce, "signature", Base64.getEncoder().encodeToString(signature),
                "deviceId", device.toString()), null);
    }

    @Test
    void realAppletSignatureLogsTheMemberIn() throws Exception {
        UUID memberId = registerMember();
        IssuedCard card = issueCard(memberId, true);
        UUID device = UUID.randomUUID();

        Res challenge = challenge(card.cardId());
        assertEquals(200, challenge.status());
        String nonce = challenge.body().get("nonce").asString();
        assertEquals(32, Base64.getDecoder().decode(nonce).length);

        Res login = auth(card.cardId(), nonce, card.applet().sign(Base64.getDecoder().decode(nonce)), device);
        assertEquals(200, login.status());
        String access = login.body().get("accessToken").asString();
        JsonNode claims = claims(access);
        assertEquals("card", claims.get("amr").get(0).asString());
        assertEquals(memberId.toString(), claims.get("sub").asString());
        assertEquals(true, login.body().get("mustChangePassword").asBoolean(), "member registered by staff still has the one-time password");
        assertEquals(200, get("/api/me", access).status());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'CARD_AUTH' and outcome = 'OK' and target = :c")
                .param("c", card.cardId()).query(Long.class).single());
    }

    Session cardSession(IssuedCard card) throws Exception {
        UUID device = UUID.randomUUID();
        String nonce = challenge(card.cardId()).body().get("nonce").asString();
        Res login = auth(card.cardId(), nonce, card.applet().sign(Base64.getDecoder().decode(nonce)), device);
        assertEquals(200, login.status());
        return new Session(login.body().get("accessToken").asString(), login.body().get("refreshToken").asString(), device, login.body());
    }

    @Test
    void aCardSessionCannotAskForAPasswordChangeCode() throws Exception {
        Account member = newMember();
        Session viaCard = cardSession(issueCard(member.id(), true));
        Res refused = post("/api/me/password/code", null, viaCard.access());
        assertEquals(403, refused.status());
        assertEquals("STEP_UP_REQUIRED", refused.code());
        assertEquals(null, mailer.lastCode(member.email()), "no mail was sent");
    }

    @Test
    void aCardSessionReadsTheBillsButCannotPayThem() throws Exception {
        UUID memberId = registerMember(); // still on the one-time password: a card session passes that gate on the bills routes
        Session viaCard = cardSession(issueCard(memberId, true));
        jdbc.sql("update member set fee_paid_until = :d, balance_vnd = 100000 where id = :id")
                .param("d", java.time.LocalDate.now(clock).minusDays(2)).param("id", memberId).update();

        Res bills = get("/api/me/bills", viaCard.access());
        assertEquals(200, bills.status());
        assertEquals(1, bills.body().get("items").size());
        Res refused = post("/api/me/bills/pay", null, viaCard.access());
        assertEquals(403, refused.status());
        assertEquals("STEP_UP_REQUIRED", refused.code());
        assertEquals(100_000, jdbc.sql("select balance_vnd from member where id = :id").param("id", memberId).query(Long.class).single());
    }

    @Test
    void aCardSessionLendsButCannotReadHistoryOrChangePrivacy() throws Exception {
        Account member = newMember();
        Session viaCard = cardSession(issueCard(member.id(), true));
        Session viaPassword = login(member);

        for (Res refused : new Res[] {get("/api/me/history", viaCard.access()),
                put("/api/me/privacy", Map.of("historyEnabled", false), viaCard.access())}) {
            assertEquals(403, refused.status());
            assertEquals("STEP_UP_REQUIRED", refused.code());
        }
        assertEquals(true, get("/api/me", viaPassword.access()).body().get("historyEnabled").asBoolean(), "the refused PUT changed nothing");

        // A refreshed card session is still a card session.
        Res refreshed = post("/api/auth/refresh", Map.of("refreshToken", viaCard.refresh(), "deviceId", viaCard.device().toString()), null);
        assertEquals(200, refreshed.status());
        assertEquals("STEP_UP_REQUIRED", get("/api/me/history", refreshed.body().get("accessToken").asString()).code());

        // What a tap is for stays allowed: read loans, borrow, renew, reserve.
        String card = refreshed.body().get("accessToken").asString();
        assertEquals(200, get("/api/me/loans", card).status());
        TitleFixture book = newTitle(1);
        Res loan = post("/api/loans", Map.of("tagId", book.tagIds().get(0)), card);
        assertEquals(201, loan.status());
        assertEquals(200, post("/api/loans/" + loan.body().get("loanId").asString() + "/renew", null, card).status());
        TitleFixture taken = newTitle(1);
        assertEquals(201, post("/api/loans", Map.of("tagId", taken.tagIds().get(0)), login(newMember()).access()).status());
        assertEquals(201, post("/api/reservations", Map.of("titleId", taken.titleId().toString()), card).status());

        // The same member with a password session reads and changes both.
        assertEquals(200, get("/api/me/history", viaPassword.access()).status());
        Res off = put("/api/me/privacy", Map.of("historyEnabled", false), viaPassword.access());
        assertEquals(200, off.status());
        assertEquals(false, off.body().get("historyEnabled").asBoolean());
    }

    /** The Android step-up: password login, then log the card session out. Logout must end that one session and no other. */
    @Test
    void logoutEndsOnlyThePresentedSessionNotTheMembersOthers() throws Exception {
        Account member = newMember();
        Session viaCard = cardSession(issueCard(member.id(), true));
        Res sameDevice = post("/api/auth/login", Map.of("email", member.email(), "password", member.password(),
                "deviceId", viaCard.device().toString()), null);
        assertEquals(200, sameDevice.status());
        String passwordRefresh = sameDevice.body().get("refreshToken").asString();
        Session otherDevice = login(member);

        assertEquals(204, post("/api/auth/logout", Map.of("refreshToken", viaCard.refresh()), null).status());

        assertEquals("TOKEN_INVALID", post("/api/auth/refresh", Map.of("refreshToken", viaCard.refresh(), "deviceId", viaCard.device().toString()), null).code(),
                "the card session is gone");
        Res kept = post("/api/auth/refresh", Map.of("refreshToken", passwordRefresh, "deviceId", viaCard.device().toString()), null);
        assertEquals(200, kept.status(), "the password session opened just before survives");
        assertEquals(200, get("/api/me/history", kept.body().get("accessToken").asString()).status());
        assertEquals(200, post("/api/auth/refresh", Map.of("refreshToken", otherDevice.refresh(), "deviceId", otherDevice.device().toString()), null).status());
        assertEquals(2, jdbc.sql("select count(distinct family_id) from refresh_token where subject_id = :id and revoked_at is null")
                .param("id", member.id()).query(Long.class).single(), "exactly the two other families are still live");
    }

    // --- The kiosk's report of a blocked card, with no session (SEC-119 refuses its plain login) ---

    Res reportBlocked(IssuedCard card, String nonce, byte[] signature) throws Exception {
        return post("/api/cards/" + card.cardId() + "/blocked", Map.of("nonce", nonce, "signature", Base64.getEncoder().encodeToString(signature)), null);
    }

    String cardStatus(IssuedCard card) {
        return jdbc.sql("select status from card where card_id = :c").param("c", card.cardId()).query(String.class).single();
    }

    @Test
    void theKioskReportsABlockedCardWithTheCardsSignatureAndNoSession() throws Exception {
        Account member = newMember();
        IssuedCard card = issueCard(member.id(), true);
        Session open = cardSession(card);
        assertEquals("DEVICE_NOT_TRUSTED", tap(card, UUID.randomUUID()).code(), "the kiosk has no plain login");

        String nonce = challenge(card.cardId()).body().get("nonce").asString();
        byte[] signature = card.applet().sign(Base64.getDecoder().decode(nonce));
        Res reported = reportBlocked(card, nonce, signature);
        assertEquals(204, reported.status());

        assertEquals("BLOCKED", cardStatus(card));
        assertEquals("TOKEN_INVALID", post("/api/auth/refresh", Map.of("refreshToken", open.refresh(), "deviceId", open.device().toString()), null).code(),
                "the card's sessions end");
        assertEquals("CARD_NOT_ACTIVE", challenge(card.cardId()).code());
        assertEquals(1L, jdbc.sql("select count(*) from audit_log where action = 'CARD_STATUS' and target = :c and outcome = 'BLOCKED_BY_CARD'")
                .param("c", card.cardId()).query(Long.class).single());
    }

    @Test
    void aBlockedReportNeedsTheCardsOwnFreshSignature() throws Exception {
        Account member = newMember();
        IssuedCard card = issueCard(member.id(), true);
        IssuedCard other = issueCard(newMember().id(), true);

        String nonce = challenge(card.cardId()).body().get("nonce").asString();
        byte[] byOther = other.applet().sign(Base64.getDecoder().decode(nonce));
        assertEquals("CARD_AUTH_FAILED", reportBlocked(card, nonce, byOther).code(), "another card's signature");
        assertEquals("ACTIVE", cardStatus(card));
        assertEquals("CHALLENGE_EXPIRED", reportBlocked(card, nonce, card.applet().sign(Base64.getDecoder().decode(nonce))).code(),
                "the nonce was spent by the failed attempt");

        assertEquals("CHALLENGE_EXPIRED", reportBlocked(card, Base64.getEncoder().encodeToString(new byte[32]), byOther).code(), "a nonce the server never gave");
        assertEquals(400, post("/api/cards/" + card.cardId() + "/blocked", Map.of("nonce", "", "signature", ""), null).status());
        assertEquals("ACTIVE", cardStatus(card));

    }

    // --- CARD_PIN (B3) ---

    Res authMode(IssuedCard card, String mode, boolean pinSignature, UUID device) throws Exception {
        String nonce = challenge(card.cardId()).body().get("nonce").asString();
        byte[] raw = Base64.getDecoder().decode(nonce);
        byte[] signature = pinSignature ? card.applet().signPin(raw) : card.applet().sign(raw);
        Map<String, Object> body = new java.util.HashMap<>(Map.of("nonce", nonce, "signature", Base64.getEncoder().encodeToString(signature),
                "deviceId", device.toString()));
        if (mode != null) {
            body.put("mode", mode);
        }
        if (!"CARD_PIN".equals(mode)) {
            trustDevice(card.cardId(), device);
        }
        return post("/api/cards/" + card.cardId() + "/auth", body, null);
    }

    Session pinSession(IssuedCard card) throws Exception {
        UUID device = UUID.randomUUID();
        Res login = authMode(card, "CARD_PIN", true, device);
        assertEquals(200, login.status(), login.body().toString());
        return new Session(login.body().get("accessToken").asString(), login.body().get("refreshToken").asString(), device, login.body());
    }

    @Test
    void aPinSignatureInModeCardPinGivesCardAndPinAndTheRefreshKeepsIt() throws Exception {
        Account member = newMember();
        Session s = pinSession(issueCard(member.id(), true));
        JsonNode amr = claims(s.access()).get("amr");
        assertEquals(2, amr.size());
        assertEquals("card", amr.get(0).asString());
        assertEquals("pin", amr.get(1).asString());
        Res refreshed = post("/api/auth/refresh", Map.of("refreshToken", s.refresh(), "deviceId", s.device().toString()), null);
        assertEquals(200, refreshed.status());
        assertEquals("pin", claims(refreshed.body().get("accessToken").asString()).get("amr").get(1).asString());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'CARD_AUTH' and outcome = 'OK_PIN' and actor_id = :m")
                .param("m", member.id().toString()).query(Long.class).single());
        // the session list still says CARD (API.md SessionItem), never an unknown value
        assertEquals("CARD", get("/api/me/sessions", refreshed.body().get("accessToken").asString()).body().get(0).get("method").asString());
    }

    @Test
    void theTwoSignatureKindsDoNotCrossOver() throws Exception {
        IssuedCard card = issueCard(newMember().id(), true);
        assertEquals("CARD_AUTH_FAILED", authMode(card, "CARD_PIN", false, UUID.randomUUID()).code(), "a tap signature is not a PIN proof");
        assertEquals("CARD_AUTH_FAILED", authMode(card, "CARD", true, UUID.randomUUID()).code(), "a PIN signature is not read as a plain one");
        assertEquals("CARD_AUTH_FAILED", authMode(card, null, true, UUID.randomUUID()).code(), "no mode means CARD");
        Res plain = authMode(card, null, false, UUID.randomUUID());
        assertEquals(200, plain.status());
        assertEquals(1, claims(plain.body().get("accessToken").asString()).get("amr").size());
        assertEquals("VALIDATION_FAILED", authMode(card, "CARD_PIN_OR_NOT", true, UUID.randomUUID()).code());
    }

    @Test
    void theCardRefusesToSignForThePinUntilThePinWasVerified() throws Exception {
        IssuedCard card = issueCard(newMember().id(), true);
        card.applet().reselect();
        assertEquals(0x6982, card.applet().signPinStatus(new byte[32]), "a tap or a skimmed card cannot produce the PIN signature");
        card.applet().verifyPin();
        card.applet().signPin(new byte[32]);
    }

    @Test
    void moneyRoutesNeedThePinOrThePassword() throws Exception {
        Account member = newMember();
        IssuedCard issued = issueCard(member.id(), true);
        Session tap = cardSession(issued);
        UUID fineId = UUID.randomUUID();
        jdbc.sql("insert into fine (id, member_id, amount_vnd, assessed_at) values (:id, :m, 30000, now())")
                .param("id", fineId).param("m", member.id()).update();

        Res topup = post("/api/me/topups", Map.of("amountVnd", 50_000), tap.access());
        assertEquals(403, topup.status());
        assertEquals("STEP_UP_REQUIRED", topup.code());
        assertEquals("STEP_UP_REQUIRED", post("/api/me/fines/" + fineId + "/pay-from-balance", null, tap.access()).code());
        assertEquals(200, get("/api/me/wallet", tap.access()).status(), "reading the wallet stays open to a tap");

        Session pin = pinSession(issued);
        assertEquals(201, post("/api/me/topups", Map.of("amountVnd", 50_000), pin.access()).status());
        assertEquals("INSUFFICIENT_BALANCE", post("/api/me/fines/" + fineId + "/pay-from-balance", null, pin.access()).code(), "past the gate, the wallet rules apply");
        assertEquals(201, post("/api/me/topups", Map.of("amountVnd", 50_000), login(member).access()).status(), "a password session spends as before");
    }

    @Test
    void theAnnualFeeIsCollectedAtAPinLoginAndNotAtATap() throws Exception {
        Account member = newMember();
        IssuedCard card = issueCard(member.id(), true);
        jdbc.sql("update member set fee_paid_until = :d, balance_vnd = 200000 where id = :id")
                .param("d", java.time.LocalDate.now(clock).minusDays(1)).param("id", member.id()).update();

        cardSession(card);
        assertEquals(200_000, jdbc.sql("select balance_vnd from member where id = :id").param("id", member.id()).query(Long.class).single(),
                "a tap collects nothing");
        pinSession(card);
        assertEquals(100_000, jdbc.sql("select balance_vnd from member where id = :id").param("id", member.id()).query(Long.class).single(),
                "the PIN login pays the 100000 fee");
    }

    @Test
    void aNonceWorksOnceOnly() throws Exception {
        IssuedCard card = issueCard(registerMember(), true);
        String nonce = challenge(card.cardId()).body().get("nonce").asString();
        byte[] signature = card.applet().sign(Base64.getDecoder().decode(nonce));

        assertEquals(200, auth(card.cardId(), nonce, signature, UUID.randomUUID()).status());
        Res replay = auth(card.cardId(), nonce, signature, UUID.randomUUID());
        assertEquals(401, replay.status());
        assertEquals("CHALLENGE_EXPIRED", replay.code());
    }

    @Test
    void aBadSignatureFailsAndBurnsTheNonce() throws Exception {
        IssuedCard card = issueCard(registerMember(), true);
        String nonce = challenge(card.cardId()).body().get("nonce").asString();
        byte[] signature = card.applet().sign(Base64.getDecoder().decode(nonce));
        byte[] bad = Arrays.copyOf(signature, signature.length);
        bad[10] ^= 0x01;

        Res failed = auth(card.cardId(), nonce, bad, UUID.randomUUID());
        assertEquals(401, failed.status());
        assertEquals("CARD_AUTH_FAILED", failed.code());
        assertEquals("CHALLENGE_EXPIRED", auth(card.cardId(), nonce, signature, UUID.randomUUID()).code(), "no second attempt with the same nonce");
    }

    @Test
    void aSignatureOverTheWrongNonceFails() throws Exception {
        IssuedCard card = issueCard(registerMember(), true);
        String issued = challenge(card.cardId()).body().get("nonce").asString();
        byte[] other = new byte[32];
        RANDOM.nextBytes(other);
        assertEquals("CARD_AUTH_FAILED", auth(card.cardId(), issued, card.applet().sign(other), UUID.randomUUID()).code());
    }

    @Test
    void aNonceIsBoundToItsCard() throws Exception {
        UUID member = registerMember();
        IssuedCard a = issueCard(member, true);
        IssuedCard b = issueCard(registerMember(), true);
        String nonceForB = challenge(b.cardId()).body().get("nonce").asString();
        Res crossed = auth(a.cardId(), nonceForB, a.applet().sign(Base64.getDecoder().decode(nonceForB)), UUID.randomUUID());
        assertEquals("CHALLENGE_EXPIRED", crossed.code());
    }

    @Test
    void aNonceExpiresAfterSixtySeconds() throws Exception {
        IssuedCard card = issueCard(registerMember(), true);
        String nonce = challenge(card.cardId()).body().get("nonce").asString();
        byte[] signature = card.applet().sign(Base64.getDecoder().decode(nonce));
        clock.advance(Duration.ofSeconds(61));
        assertEquals("CHALLENGE_EXPIRED", auth(card.cardId(), nonce, signature, UUID.randomUUID()).code());
    }

    @Test
    void aCardWithoutARegisteredKeyCannotLogIn() throws Exception {
        IssuedCard card = issueCard(registerMember(), false);
        String nonce = challenge(card.cardId()).body().get("nonce").asString();
        assertEquals("CARD_AUTH_FAILED", auth(card.cardId(), nonce, card.applet().sign(Base64.getDecoder().decode(nonce)), UUID.randomUUID()).code());
    }

    @Test
    void aBlockedCardIsRefusedAndItsSessionsEnd() throws Exception {
        IssuedCard card = issueCard(registerMember(), true);
        UUID device = UUID.randomUUID();
        String nonce = challenge(card.cardId()).body().get("nonce").asString();
        Res login = auth(card.cardId(), nonce, card.applet().sign(Base64.getDecoder().decode(nonce)), device);
        assertEquals(200, login.status());
        String refresh = login.body().get("refreshToken").asString();

        assertEquals(204, put("/api/cards/" + card.cardId() + "/status", Map.of("status", "BLOCKED"), librarian.access()).status());

        Res refused = challenge(card.cardId());
        assertEquals(403, refused.status());
        assertEquals("CARD_NOT_ACTIVE", refused.code());
        assertEquals("TOKEN_INVALID", post("/api/auth/refresh", Map.of("refreshToken", refresh, "deviceId", device.toString()), null).code());

        assertEquals(204, put("/api/cards/" + card.cardId() + "/status", Map.of("status", "ACTIVE"), librarian.access()).status());
        assertEquals(200, challenge(card.cardId()).status());
    }

    @Test
    void aRevokedCardStaysRevoked() throws Exception {
        IssuedCard card = issueCard(registerMember(), true);
        assertEquals(204, put("/api/cards/" + card.cardId() + "/status", Map.of("status", "REVOKED"), librarian.access()).status());
        Res back = put("/api/cards/" + card.cardId() + "/status", Map.of("status", "ACTIVE"), librarian.access());
        assertEquals("CARD_NOT_ACTIVE", back.code());
        assertEquals("CARD_NOT_ACTIVE", challenge(card.cardId()).code());
    }

    @Test
    void theRegisteredKeyIsWriteOnce() throws Exception {
        UUID member = registerMember();
        IssuedCard card = issueCard(member, true);
        assertEquals(204, put("/api/cards/" + card.cardId() + "/public-key", Map.of("modulus", card.modulus(), "exponent", card.exponent()), librarian.access()).status(),
                "same key again is a no-op");

        IssuedCard other = issueCard(registerMember(), false);
        Res overwrite = put("/api/cards/" + card.cardId() + "/public-key", Map.of("modulus", other.modulus(), "exponent", other.exponent()), librarian.access());
        assertEquals(409, overwrite.status());
        assertEquals("KEY_ALREADY_REGISTERED", overwrite.code());
        assertEquals("VALIDATION_FAILED", put("/api/cards/" + other.cardId() + "/public-key", Map.of("modulus", "AAAA", "exponent", other.exponent()), librarian.access()).code());
    }

    @Test
    void issuingANewCardRevokesTheMembersOldOne() throws Exception {
        UUID member = registerMember();
        IssuedCard first = issueCard(member, true);
        IssuedCard second = issueCard(member, true);
        assertNotEquals(first.cardId(), second.cardId());
        assertEquals("CARD_NOT_ACTIVE", challenge(first.cardId()).code());
        assertEquals(200, challenge(second.cardId()).status());
    }

    @Test
    void issuingRevokesActiveAndBlockedCardsButLeavesALostOneAsRecorded() throws Exception {
        UUID member = registerMember();
        IssuedCard blocked = issueCard(member, true);
        assertEquals(204, put("/api/cards/" + blocked.cardId() + "/status", Map.of("status", "BLOCKED"), librarian.access()).status());
        // A lost card is a recorded fact, not a live card: issuing a replacement leaves it LOST.
        IssuedCard lost = issueCard(registerMember(), true);
        assertEquals(204, put("/api/cards/" + lost.cardId() + "/status", Map.of("status", "LOST"), librarian.access()).status());

        issueCard(member, true);
        assertEquals("REVOKED", cardStatus(blocked.cardId()));
        issueCard(UUID.fromString(jdbc.sql("select member_id::text from card where card_id = :c").param("c", lost.cardId()).query(String.class).single()), true);
        assertEquals("LOST", cardStatus(lost.cardId()));
    }

    String cardStatus(String cardId) {
        return jdbc.sql("select status from card where card_id = :c").param("c", cardId).query(String.class).single();
    }

    @Test
    void cardEndpointsRejectBadAndUnknownIds() throws Exception {
        assertEquals("VALIDATION_FAILED", challenge("not-a-card-id").code());
        assertEquals("VALIDATION_FAILED", challenge("abcdef0123456789").code(), "lowercase hex is not a card id");
        Res unknown = challenge("0123456789ABCDEF");
        assertEquals(404, unknown.status());
        assertEquals("NOT_FOUND", unknown.code());
    }

    @Test
    void staffEndpointsNeedAStaffToken() throws Exception {
        Session member = login(newMember());
        assertEquals(403, post("/api/cards", Map.of("memberId", UUID.randomUUID().toString()), member.access()).status());
        assertEquals(401, post("/api/cards", Map.of("memberId", UUID.randomUUID().toString()), null).status());
        assertEquals(403, put("/api/cards/0123456789ABCDEF/status", Map.of("status", "ACTIVE"), member.access()).status());
    }

    static byte[] expectedAdminKey(String cardId) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(MASTER_KEY), "HmacSHA256"));
        mac.update("ShelfTap-admin".getBytes(StandardCharsets.US_ASCII));
        mac.update(HexFormat.of().parseHex(cardId));
        return Arrays.copyOf(mac.doFinal(), 16);
    }

    // --- A plain tap only on a phone signed in with the password (SEC-119) ---

    /** A plain tap (mode CARD) from this phone, with no trust set up by the test. */
    Res tap(IssuedCard card, UUID device) throws Exception {
        String nonce = challenge(card.cardId()).body().get("nonce").asString();
        byte[] signature = card.applet().sign(Base64.getDecoder().decode(nonce));
        return post("/api/cards/" + card.cardId() + "/auth", Map.of("nonce", nonce, "signature", Base64.getEncoder().encodeToString(signature),
                "deviceId", device.toString()), null);
    }

    @Test
    void aTapOnAPhoneThatNeverSignedInWithThePasswordIsRefused() throws Exception {
        Account member = newMember();
        IssuedCard card = issueCard(member.id(), true);
        UUID finderPhone = UUID.randomUUID();
        Res refused = tap(card, finderPhone);
        assertEquals(403, refused.status());
        assertEquals("DEVICE_NOT_TRUSTED", refused.code());
        assertEquals(0L, jdbc.sql("select count(*) from refresh_token where subject_id = :m").param("m", member.id()).query(Long.class).single(),
                "no session was created");
        assertEquals(1L, jdbc.sql("select count(*) from audit_log where action = 'CARD_AUTH' and target = :c and outcome = 'DENIED_UNTRUSTED_DEVICE'")
                .param("c", card.cardId()).query(Long.class).single());
        // the kiosk's PIN-bound login does not depend on the phone
        assertEquals(200, authMode(card, "CARD_PIN", true, UUID.randomUUID()).status());
    }

    @Test
    void aPasswordLoginOnThePhoneLetsTheTapInThereOnly() throws Exception {
        Account member = newMember();
        IssuedCard card = issueCard(member.id(), true);
        Session own = login(member);
        Res tapped = tap(card, own.device());
        assertEquals(200, tapped.status());
        assertEquals(403, tap(card, UUID.randomUUID()).status(), "another phone is still refused");
    }

    @Test
    void theTrustLapsesNinetyDaysAfterTheLastPasswordLogin() throws Exception {
        Account member = newMember();
        IssuedCard card = issueCard(member.id(), true);
        Session own = login(member);
        clock.advance(Duration.ofDays(89));
        assertEquals(200, tap(card, own.device()).status());
        clock.advance(Duration.ofDays(2));
        Res lapsed = tap(card, own.device());
        assertEquals(403, lapsed.status());
        assertEquals("DEVICE_NOT_TRUSTED", lapsed.code());
    }

    @Test
    void signingOutEverywhereElseForgetsTheOtherPhones() throws Exception {
        Account member = newMember();
        IssuedCard card = issueCard(member.id(), true);
        Session lostPhone = login(member);
        Session newPhone = login(member);
        assertEquals(204, delete("/api/me/sessions", newPhone.access()).status());
        assertEquals(403, tap(card, lostPhone.device()).status(), "the phone signed out from elsewhere is no longer trusted");
        assertEquals(200, tap(card, newPhone.device()).status(), "the phone that signed the others out stays trusted");
    }
}
