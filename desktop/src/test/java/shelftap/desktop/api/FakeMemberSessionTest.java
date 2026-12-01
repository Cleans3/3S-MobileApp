package shelftap.desktop.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.desktop.card.JcardsimCardService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests FakeLibraryApi circulation + FakeMemberSession with real jCardSim RSA C7 card auth. */
class FakeMemberSessionTest {
    private static final String TAG_1 = "00000000000104E0";
    private static final String TAG_2 = "00000000000204E0";
    private static final String TAG_WITHDRAWN = "00000000000B04E0";

    private Instant now;
    private FakeLibraryApi staff;
    private FakeMemberSession member;
    private JcardsimCardService card;
    private String memberId;
    private String cardId;

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-12-01T10:00:00Z");
        Clock mutableClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now;
            }
        };
        staff = new FakeLibraryApi(mutableClock);
        staff.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        member = (FakeMemberSession) LibraryApis.createMemberSession(staff);
        card = new JcardsimCardService();

        memberId = staff.searchMembers("Nguyễn Văn An").get(0).memberId();
        IssuedCard issued = staff.createCard(memberId);
        cardId = issued.cardId();
        card.issue(HexFormat.of().parseHex(cardId), "482913", issued.adminKey());
        staff.registerPublicKey(cardId, card.publicKey());
    }

    @Test
    void cardAuthAndBorrowRenewReturnShareStateWithStaffApi() {
        byte[] nonce = member.cardChallenge(cardId);
        byte[] sig = card.authenticate(nonce);
        member.cardAuth(cardId, nonce, sig);
        assertTrue(member.isActive());
        assertEquals("Nguyễn Văn An", member.me().fullName());

        // Borrow at kiosk -> visible at staff desk.
        Loan loan = member.borrow(TAG_1);
        assertEquals("Truyện Kiều", loan.title());
        assertEquals(1, staff.memberLoans(memberId).size());
        assertEquals("COPY_NOT_AVAILABLE", assertThrows(ApiException.class, () -> member.borrow(TAG_1)).code());
        assertEquals("COPY_NOT_AVAILABLE", assertThrows(ApiException.class, () -> member.borrow(TAG_WITHDRAWN)).code());

        // Renew once, second attempt refused.
        Loan renewed = member.renew(loan.loanId());
        assertEquals(1, renewed.renewals());
        assertEquals("RENEWAL_NOT_ALLOWED", assertThrows(ApiException.class, () -> member.renew(loan.loanId())).code());

        // Return on time -> no fine.
        ReturnResult res = member.returnBook(TAG_1);
        assertNotNull(res.loan().returnedAt());
        assertNull(res.fine());
        assertTrue(staff.memberLoans(memberId).isEmpty());

        // Logout clears session.
        member.logout();
        assertFalse(member.isActive());
        assertEquals(ApiException.NOT_LOGGED_IN, assertThrows(ApiException.class, member::myLoans).code());
    }

    @Test
    void overdueReturnAccruesFineThatBlocksNextLoanUntilPaidAtDesk() {
        staff.deskCheckout(memberId, TAG_1);
        now = now.plus(Duration.ofDays(16)); // 2 days overdue -> 2000 VND
        ReturnResult returned = staff.deskReturn(TAG_1);
        assertNotNull(returned.fine());
        assertEquals(2000, returned.fine().amountVnd());

        assertEquals("UNPAID_FINE", assertThrows(ApiException.class, () -> staff.deskCheckout(memberId, TAG_2)).code());
        List<Fine> fines = staff.memberFines(memberId);
        assertEquals(1, fines.size());
        assertTrue(fines.get(0).isUnpaid());

        Fine paid = staff.payFine(fines.get(0).fineId());
        assertFalse(paid.isUnpaid());
        assertEquals("CONFLICT", assertThrows(ApiException.class, () -> staff.payFine(paid.fineId())).code());

        assertEquals("Truyện Kiều", staff.deskCheckout(memberId, TAG_2).title());
    }

    @Test
    void revokedOrBadSignatureCardFailsAuth() {
        byte[] nonce = member.cardChallenge(cardId);
        byte[] badSig = card.authenticate(nonce);
        badSig[0] ^= 0x01;
        assertEquals("CARD_AUTH_FAILED", assertThrows(ApiException.class, () -> member.cardAuth(cardId, nonce, badSig)).code());
        assertFalse(member.isActive());

        staff.setCardStatus(cardId, LibraryApi.CARD_REVOKED);
        assertEquals("CARD_NOT_ACTIVE", assertThrows(ApiException.class, () -> member.cardChallenge(cardId)).code());
    }
}
