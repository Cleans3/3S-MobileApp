package shelftap.desktop.ui.flow;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.MemberDetail;
import shelftap.desktop.api.MemberSummary;
import shelftap.desktop.card.CardException;
import shelftap.desktop.card.CardService;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.JcardsimCardService;
import shelftap.desktop.card.PinResult;
import shelftap.desktop.card.Profile;
import shelftap.desktop.util.PhotoResizer;
import shelftap.desktop.util.PinRules;

import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The desktop flows (demo steps 3–8 of the checkpoint-1 plan) on the real applet in jCardSim and the fake server. */
class CardFlowsTest {
    private static final String PIN = "482913";
    private static final String NEW_PIN = "703154";
    private static final String CHANGED_PIN = "581946";
    private static final String WRONG = "111112";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-05T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));

    private JcardsimCardService card;
    private FakeLibraryApi api;
    private CardFlows flows;
    private String memberId;

    @BeforeEach
    void setUp() {
        card = new JcardsimCardService();
        card.setPresent(true);
        api = new FakeLibraryApi(CLOCK);
        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        flows = new CardFlows(card, api, CLOCK);
        List<MemberSummary> hits = api.searchMembers("An");
        memberId = hits.stream().filter(m -> m.fullName().equals("Nguyễn Văn An")).findFirst().orElseThrow().memberId();
    }

    private static byte[] photo() {
        BufferedImage img = new BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 800; y++) {
            for (int x = 0; x < 600; x++) {
                img.setRGB(x, y, (x * 7 + y * 13) & 0xFFFFFF);
            }
        }
        return PhotoResizer.toCardJpeg(img);
    }

    private CardFlows.IssueResult issue() {
        return flows.issue(memberId, PIN, PIN, photo());
    }

    @Test
    void issueWritesProfileAndPhotoAndCreatesTheServerCard() {
        byte[] jpeg = photo();
        CardFlows.IssueResult r = flows.issue(memberId, PIN, PIN, jpeg);

        CardStatus s = card.status();
        assertEquals(CardStatus.State.ACTIVE, s.state());
        assertEquals(r.cardId(), CardFlows.serverCardId(s));
        assertTrue(s.pinOk(), "the new PIN is left validated after ISSUE");

        Profile p = card.readProfile();
        assertEquals(Profile.memberCodeOf(memberId), p.memberCode());
        assertEquals("Nguyễn Văn An", p.fullName());
        assertEquals("079204000101", p.cccd());
        assertEquals(Profile.MemberType.STUDENT, p.memberType());
        assertEquals(LocalDate.of(2030, 12, 5), p.cardExpiry());
        assertArrayEquals(jpeg, card.readPhoto());
        assertTrue(r.publicKeyRegistered(), r.publicKeyProblem());
        assertNull(r.publicKeyProblem());

        MemberDetail d = api.member(memberId);
        assertEquals(1, d.cards().size());
        assertEquals(LibraryApi.CARD_ACTIVE, d.cards().get(0).status());
        assertTrue(d.cards().get(0).keyRegistered());
        assertTrue(api.auditLog().contains("CARD_ISSUE " + r.cardId() + " OK"));
        assertTrue(api.auditLog().contains("CARD_KEY " + r.cardId() + " REGISTERED"));
        api.registerPublicKey(r.cardId(), card.publicKey()); // write-once: the same key again is fine
    }

    @Test
    void aFailedPublicKeyRegistrationIsReportedNotFatal() {
        LibraryApi failingKey = (LibraryApi) Proxy.newProxyInstance(LibraryApi.class.getClassLoader(),
                new Class<?>[] {LibraryApi.class}, (proxy, m, args) -> {
                    if (m.getName().equals("registerPublicKey")) {
                        throw new ApiException(503, ApiException.SERVER_ERROR);
                    }
                    return invoke(m, api, args);
                });
        CardFlows.IssueResult r = new CardFlows(card, failingKey, CLOCK).issue(memberId, PIN, PIN, null);
        assertFalse(r.publicKeyRegistered());
        assertTrue(r.publicKeyProblem().contains(ApiException.messageFor(ApiException.SERVER_ERROR)));
        assertEquals(CardStatus.State.ACTIVE, card.status().state());
    }

    @Test
    void aFailureAfterTheServerCardRowSaysHowToRecover() {
        CardService failingProfile = (CardService) Proxy.newProxyInstance(CardService.class.getClassLoader(),
                new Class<?>[] {CardService.class}, (proxy, m, args) -> {
                    if (m.getName().equals("writeProfile")) {
                        throw new CardException(0x6A84, "Dữ liệu quá lớn");
                    }
                    return invoke(m, card, args);
                });
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> new CardFlows(failingProfile, api, CLOCK).issue(memberId, PIN, PIN, null));
        String orphan = CardFlows.serverCardId(card.status());
        assertTrue(e.getMessage().contains("Máy chủ đã tạo thẻ " + orphan), e.getMessage());
        assertTrue(e.getMessage().contains("Thẻ trắng mới"), e.getMessage());

        // Recovery: a new blank card and issue again; the server revokes the orphan row.
        card.newBlankCard();
        String cardId = flows.issue(memberId, PIN, PIN, null).cardId();
        MemberDetail d = api.member(memberId);
        assertEquals(LibraryApi.CARD_ACTIVE, d.cards().stream().filter(c -> c.cardId().equals(cardId)).findFirst().orElseThrow().status());
        assertEquals(LibraryApi.CARD_REVOKED, d.cards().stream().filter(c -> c.cardId().equals(orphan)).findFirst().orElseThrow().status());
    }

    private static Object invoke(Method m, Object target, Object[] args) throws Throwable {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Test
    void issueRefusesWeakPinsBeforeTouchingServerOrCard() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> flows.issue(memberId, "123456", "123456", null));
        assertEquals(PinRules.STRAIGHT_RUN, e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> flows.issue(memberId, PIN, "482914", null));
        assertEquals(CardStatus.State.BLANK, card.status().state());
        assertTrue(api.member(memberId).cards().isEmpty());
    }

    @Test
    void issueNeedsABlankCard() {
        issue();
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> flows.issue(memberId, PIN, PIN, null));
        assertTrue(e.getMessage().contains("Thẻ trắng mới"));
        assertEquals(1, api.member(memberId).cards().size(), "no second card row");
    }

    @Test
    void threeWrongPinsBlockTheCardAndTheServerCard() {
        String cardId = issue().cardId();
        card.reinsert();

        CardFlows.PinCheck c1 = flows.verifyPin(WRONG);
        assertEquals(PinResult.wrong(2), c1.result());
        assertEquals("Sai PIN, còn 2 lần", c1.result().message());
        assertEquals("Sai PIN, còn 1 lần", flows.verifyPin(WRONG).result().message());
        CardFlows.PinCheck c3 = flows.verifyPin(WRONG);
        assertEquals(PinResult.Outcome.BLOCKED, c3.result().outcome());
        assertNull(c3.serverWarning());

        assertEquals(CardStatus.State.BLOCKED, card.status().state());
        assertEquals(LibraryApi.CARD_BLOCKED, api.member(memberId).cards().get(0).status());
        assertEquals(PinResult.Outcome.BLOCKED, flows.verifyPin(PIN).result().outcome(), "even the right PIN");
        assertTrue(api.auditLog().contains("CARD_STATUS " + cardId + " OK"));
    }

    @Test
    void kioskThreeWrongPinsReportBlockedThroughTheMemberSessionWithoutALibrarian() {
        var session = new shelftap.desktop.api.FakeMemberSession(api);
        String cardId = issue().cardId();
        card.reinsert();
        assertEquals(cardId, flows.checkCard(session));
        api.logout(); // no librarian is logged in at the kiosk

        assertEquals(PinResult.wrong(2), flows.verifyPin(WRONG, session).result());
        assertEquals(PinResult.wrong(1), flows.verifyPin(WRONG, session).result());
        CardFlows.PinCheck third = flows.verifyPin(WRONG, session);
        assertEquals(PinResult.Outcome.BLOCKED, third.result().outcome());
        assertNull(third.serverWarning());
        assertEquals(CardStatus.State.BLOCKED, card.status().state());
        assertFalse(session.isActive());

        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        assertEquals(LibraryApi.CARD_BLOCKED, api.member(memberId).cards().get(0).status());
        assertTrue(api.auditLog().contains("CARD_STATUS " + cardId + " OK_BY_CARD"));
    }

    @Test
    void kioskBlockedReportNeedsNoSessionAndNoCardCheckFirst() {
        var session = new shelftap.desktop.api.FakeMemberSession(api); // never authenticated
        String cardId = issue().cardId();
        card.reinsert();
        flows.verifyPin(WRONG, session);
        flows.verifyPin(WRONG, session);
        CardFlows.PinCheck c = flows.verifyPin(WRONG, session);
        assertEquals(PinResult.Outcome.BLOCKED, c.result().outcome());
        assertNull(c.serverWarning());
        assertEquals(LibraryApi.CARD_BLOCKED, api.member(memberId).cards().get(0).status());
        assertTrue(api.auditLog().contains("CARD_STATUS " + cardId + " OK_BY_CARD"));
    }

    @Test
    void kioskBlockedReportTheServerRefusesIsAWarning() {
        var session = new shelftap.desktop.api.FakeMemberSession(api);
        String cardId = issue().cardId();
        card.reinsert();
        api.setCardStatus(cardId, LibraryApi.CARD_REVOKED); // the server no longer has it ACTIVE
        flows.verifyPin(WRONG, session);
        flows.verifyPin(WRONG, session);
        CardFlows.PinCheck c = flows.verifyPin(WRONG, session);
        assertEquals(PinResult.Outcome.BLOCKED, c.result().outcome());
        assertNotNull(c.serverWarning());
    }

    @Test
    void blockedReportFailureIsAWarningNotACrash() {
        issue();
        card.reinsert();
        flows.verifyPin(WRONG);
        flows.verifyPin(WRONG);
        api.expireSession();
        CardFlows.PinCheck c = flows.verifyPin(WRONG);
        assertEquals(PinResult.Outcome.BLOCKED, c.result().outcome());
        assertNotNull(c.serverWarning());
    }

    @Test
    void unlockResetsPinTriesAndServerStatus() {
        String cardId = issue().cardId();
        card.reinsert();
        for (int i = 0; i < 3; i++) {
            flows.verifyPin(WRONG);
        }

        assertThrows(IllegalArgumentException.class, () -> flows.unlock("000000", "000000"));
        assertEquals(cardId, flows.unlock(NEW_PIN, NEW_PIN));

        CardStatus s = card.status();
        assertEquals(CardStatus.State.ACTIVE, s.state());
        assertEquals(3, s.triesLeft());
        assertEquals(LibraryApi.CARD_ACTIVE, api.member(memberId).cards().get(0).status());
        assertTrue(api.auditLog().contains("CARD_ADMIN_AUTH " + cardId + " OK"));

        card.reinsert();
        assertEquals(PinResult.Outcome.WRONG, flows.verifyPin(PIN).result().outcome(), "old PIN gone");
        assertTrue(flows.verifyPin(NEW_PIN).result().isOk());
        CardFlows.CardContents c = flows.readContents();
        assertEquals("Nguyễn Văn An", c.profile().fullName());
        assertTrue(c.photo().length > 0);
    }

    @Test
    void unlockRefusesABlankCard() {
        assertThrows(IllegalStateException.class, () -> flows.unlock(NEW_PIN, NEW_PIN));
    }

    @Test
    void changePinThenReinsertNeedsTheNewPin() {
        issue();
        card.reinsert();
        assertThrows(IllegalArgumentException.class, () -> flows.changePin(PIN, "999999", "999999"));
        assertEquals(PinResult.wrong(2), flows.changePin(WRONG, CHANGED_PIN, CHANGED_PIN).result());
        assertTrue(flows.changePin(PIN, CHANGED_PIN, CHANGED_PIN).result().isOk());

        card.reinsert();
        assertFalse(card.status().pinOk(), "reinsert ends the PIN session");
        assertThrows(CardException.class, card::readProfile);
        assertEquals(PinResult.Outcome.WRONG, flows.verifyPin(PIN).result().outcome());
        assertTrue(flows.verifyPin(CHANGED_PIN).result().isOk());
    }

    @Test
    void profileCheckFindsTheMemberByCccdAndSpotsDifferences() {
        issue();
        CardFlows.ProfileCheck ok = flows.checkProfile();
        assertNotNull(ok.member());
        assertEquals(memberId, ok.member().memberId());
        assertTrue(ok.allMatch(), () -> ok.diffs().toString());

        Profile tampered = new Profile(ok.onCard().memberCode(), "Nguyen Van An", ok.onCard().dateOfBirth(),
                ok.onCard().cccd(), "0999999999", ok.onCard().memberType(), ok.onCard().cardExpiry());
        card.writeProfile(tampered);
        CardFlows.ProfileCheck bad = flows.checkProfile();
        assertFalse(bad.allMatch());
        assertEquals(List.of("Họ tên", "Số điện thoại"),
                bad.diffs().stream().filter(d -> !d.matches()).map(CardFlows.FieldDiff::field).toList());

        flows.rewriteProfile(bad.expected());
        assertTrue(flows.checkProfile().allMatch());
    }

    @Test
    void profileCheckWithoutAMatchLetsTheLibrarianPick() {
        issue();
        Profile p = card.readProfile();
        card.writeProfile(new Profile(p.memberCode(), p.fullName(), p.dateOfBirth(), "000000000000", p.phone(),
                p.memberType(), p.cardExpiry()));
        CardFlows.ProfileCheck none = flows.checkProfile();
        assertNull(none.member());
        assertFalse(none.allMatch());

        CardFlows.ProfileCheck picked = flows.checkProfile(memberId);
        assertEquals(memberId, picked.member().memberId());
        assertEquals(List.of("CCCD"), picked.diffs().stream().filter(d -> !d.matches()).map(CardFlows.FieldDiff::field).toList());
    }

    @Test
    void memberFormMirrorsServerRules() {
        var ok = new shelftap.desktop.api.NewMember("Đỗ Thị Hoa", "hoa@shelftap.test", LocalDate.of(2001, 2, 3),
                "079301000999", "0912000999", java.util.List.of("STUDENT"), "mat-khau-ban-dau");
        assertTrue(MemberForm.problems(ok, LocalDate.now(CLOCK)).isEmpty());
        String id = api.createMember(ok).memberId();
        assertNotNull(id);

        var bad = new shelftap.desktop.api.NewMember(" ", "x", LocalDate.now(CLOCK), "123", "12", null, "short");
        assertEquals(7, MemberForm.problems(bad, LocalDate.now(CLOCK)).size());

        // The server takes "+" and 15 digits, the card's phone field only 15 characters.
        var longPhone = new shelftap.desktop.api.NewMember("Đỗ Thị Hoa", "hoa2@shelftap.test", LocalDate.of(2001, 2, 3),
                "079301000998", "+849120009981234", java.util.List.of("STUDENT"), "mat-khau-ban-dau");
        assertEquals(1, MemberForm.problems(longPhone, LocalDate.now(CLOCK)).size());
    }

    @Test
    void kioskCardCheckRunsBeforePinOpensNoSessionAndRejectsRevokedCards() {
        var session = new shelftap.desktop.api.FakeMemberSession(api);
        // Blank card rejected before server call.
        assertThrows(IllegalStateException.class, () -> flows.checkCard(session));
        assertFalse(session.isActive());

        // An issued active card passes the server's check, which opens no session (SEC-119 refuses a plain login here).
        String cardId = issue().cardId();
        card.reinsert();
        assertEquals(cardId, flows.checkCard(session));
        assertFalse(session.isActive());

        // Then PIN succeeds, the PIN-bound login opens the session, and the member borrows, renews, returns.
        assertTrue(flows.verifyPin(PIN).result().isOk());
        flows.authenticateWithPin(session);
        assertTrue(session.isActive());
        var loan = session.borrow("00000000000104E0");
        assertEquals("Truyện Kiều", loan.title());
        assertEquals(1, api.memberLoans(memberId).size());
        assertEquals(1, session.renew(loan.loanId()).renewals());
        assertNotNull(session.returnBook("00000000000104E0").loan().returnedAt());
        assertTrue(api.memberLoans(memberId).isEmpty());

        // Revoked card fails at C7 with the exact required Vietnamese message before PIN is ever asked.
        session.logout();
        assertFalse(session.isActive());
        api.setCardStatus(cardId, LibraryApi.CARD_REVOKED);
        IllegalStateException revoked = assertThrows(IllegalStateException.class, () -> flows.checkCard(session));
        assertEquals(CardFlows.CARD_INVALID_MESSAGE, revoked.getMessage());
        assertFalse(session.isActive());
    }
}
