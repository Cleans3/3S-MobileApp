package shelftap.desktop.ui.flow;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.api.FakeMemberSession;
import shelftap.desktop.api.IssuedCard;
import shelftap.desktop.card.CardException;
import shelftap.desktop.card.CardService;
import shelftap.desktop.card.FakeCardService;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** S2 at the kiosk: the PIN-bound server login that follows the right PIN. */
class PinBoundLoginTest {
    private static final String PIN = "482913";

    private FakeCardService card;
    private FakeLibraryApi api;
    private FakeMemberSession session;
    private String cardId;

    @BeforeEach
    void setUp() {
        card = new FakeCardService();
        card.setPresent(true);
        api = new FakeLibraryApi();
        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        String memberId = api.searchMembers("An").get(0).memberId();
        IssuedCard issued = api.createCard(memberId);
        card.issue(HexFormat.of().parseHex(issued.cardId()), PIN, issued.adminKey());
        api.registerPublicKey(issued.cardId(), card.publicKey());
        api.logout(); // the kiosk has no librarian
        cardId = issued.cardId();
        session = new FakeMemberSession(api);
        card.reinsert();
    }

    @Test
    void theRightPinThenAuthenticatePinUpgradesThePlainLogin() {
        CardFlows flows = new CardFlows(card, api);
        assertEquals(cardId, flows.authenticateCard(session));
        assertTrue(session.isActive());
        assertFalse(session.pinBound(), "before the PIN the session is possession-only");

        assertTrue(flows.verifyPin(PIN, session).result().isOk());
        flows.authenticateWithPin(session);

        assertTrue(session.isActive());
        assertTrue(session.pinBound());
        assertTrue(api.auditLog().stream().filter(l -> l.startsWith("CARD_AUTH " + cardId)).count() >= 2);
    }

    @Test
    void withoutAVerifiedPinTheCardRefusesAndTheSessionEnds() {
        CardFlows flows = new CardFlows(card, api);
        flows.authenticateCard(session);

        CardException e = assertThrows(CardException.class, () -> flows.authenticateWithPin(session));

        assertEquals(0x6982, e.sw());
        assertFalse(session.isActive(), "a half-finished upgrade must not leave the plain login behind");
    }

    @Test
    void anAppletWithoutTheCommandGivesTheClearMessageAndEndsTheSession() {
        CardService old = (CardService) Proxy.newProxyInstance(CardService.class.getClassLoader(),
                new Class<?>[] {CardService.class}, (proxy, method, args) -> {
                    if (method.getName().equals("authenticatePin")) {
                        throw new CardException(0x6D00, "Thẻ này chưa hỗ trợ xác thực gắn với PIN");
                    }
                    try {
                        return method.invoke(card, args);
                    } catch (InvocationTargetException ex) {
                        throw ex.getCause();
                    }
                });
        CardFlows flows = new CardFlows(old, api);
        flows.authenticateCard(session);
        flows.verifyPin(PIN, session);

        CardException e = assertThrows(CardException.class, () -> flows.authenticateWithPin(session));

        assertEquals(0x6D00, e.sw());
        assertTrue(e.getMessage().contains("chưa hỗ trợ"));
        assertFalse(session.isActive());
    }

    @Test
    void thePossessionOnlySignatureIsNotAcceptedAsPinBound() {
        flowsVerifyPinOnly();
        byte[] nonce = session.cardChallenge(cardId);
        byte[] plainSignature = card.authenticate(nonce); // signs cardId || nonce, no "PIN1"

        ApiException e = assertThrows(ApiException.class, () -> session.cardAuth(cardId, nonce, plainSignature, true));

        assertEquals("CARD_AUTH_FAILED", e.code());
        assertFalse(session.isActive());
    }

    @Test
    void thePinBoundSignatureIsNotAcceptedAsThePlainLogin() {
        flowsVerifyPinOnly();
        byte[] nonce = session.cardChallenge(cardId);
        byte[] pinSignature = card.authenticatePin(nonce);

        assertEquals("CARD_AUTH_FAILED", assertThrows(ApiException.class,
                () -> session.cardAuth(cardId, nonce, pinSignature)).code());
    }

    private void flowsVerifyPinOnly() {
        assertTrue(new CardFlows(card, api).verifyPin(PIN, session).result().isOk());
    }
}
