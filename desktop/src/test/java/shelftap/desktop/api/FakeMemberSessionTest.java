package shelftap.desktop.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.desktop.card.JcardsimCardService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
    /** Copy 24 of the fake seed, on loan to Cường and due 6 days ago. */
    private static final String OVERDUE_TAG = "00000000001804E0";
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
        card.setPresent(true);

        memberId = staff.searchMembers("Nguyễn Văn An").get(0).memberId();
        IssuedCard issued = staff.createCard(memberId);
        cardId = issued.cardId();
        card.issue(HexFormat.of().parseHex(cardId), "482913", issued.adminKey());
        staff.registerPublicKey(cardId, card.publicKey());
    }

    @Test
    void cardAuthAndBorrowRenewReturnShareStateWithStaffApi() {
        loginWithCard();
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

    // ---- Wallet, annual fee, top-up ----

    /** The kiosk login: possession of the card plus the PIN (the applet still has it verified after ISSUE). */
    private void loginWithCard() {
        byte[] nonce = member.cardChallenge(cardId);
        member.cardAuth(cardId, nonce, card.authenticatePin(nonce), true);
        assertTrue(member.isActive());
        assertTrue(member.pinBound());
    }

    @Test
    void devConfirmNeedsThePinBoundLoginAndTheOwner() {
        loginWithCard();
        Topup t = member.createTopup(100_000);

        // a possession-only login is refused here, as the server refuses it from a device with no password login (SEC-119)
        member.logout();
        byte[] nonce = member.cardChallenge(cardId);
        assertEquals("DEVICE_NOT_TRUSTED", assertThrows(ApiException.class,
                () -> member.cardAuth(cardId, nonce, card.authenticate(nonce))).code());
        assertFalse(member.isActive());

        // another member's top-up reads as unknown
        String otherId = staff.searchMembers("Trần Thị Bình").get(0).memberId();
        assertEquals("NOT_FOUND", assertThrows(ApiException.class, () -> staff.confirmTopupFor(otherId, t.topupId())).code());
    }

    private Topup pay(long amount) {
        Topup t = member.createTopup(amount);
        return member.devConfirmTopup(t.topupId());
    }

    @Test
    void topupGoesPendingToPaidAndCreditsOnlyOnce() {
        loginWithCard();
        long before = member.wallet().balanceVnd();
        assertEquals(before, member.me().balanceVnd());

        Topup t = member.createTopup(100_000);
        assertEquals(Topup.PENDING, t.status());
        assertEquals("SHELFTAP-TOPUP|" + t.topupId() + "|100000", t.qrPayload());
        assertEquals(Topup.PENDING, member.topupStatus(t.topupId()).status());

        Topup paid = member.devConfirmTopup(t.topupId());
        assertEquals(Topup.PAID, paid.status());
        assertNotNull(paid.paidAt());
        assertEquals(Topup.PAID, member.devConfirmTopup(t.topupId()).status()); // idempotent
        Wallet w = member.wallet();
        assertEquals(before + 100_000, w.balanceVnd());
        assertEquals(WalletTx.TOPUP_QR, w.transactions().get(0).kind());
        assertEquals(100_000, w.transactions().get(0).amountVnd());
        assertEquals(w.balanceVnd(), w.transactions().get(0).balanceAfter());
        assertEquals(1, w.transactions().stream().filter(x -> x.kind().equals(WalletTx.TOPUP_QR)).count());
        // The librarian sees the same wallet: the fake state is shared.
        assertEquals(w.balanceVnd(), staff.memberWallet(memberId).balanceVnd());
    }

    @Test
    void topupAmountIsValidatedAndUnknownTopupIsNotFound() {
        loginWithCard();
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> member.createTopup(9_999)).code());
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> member.createTopup(2_000_001)).code());
        assertEquals("NOT_FOUND", assertThrows(ApiException.class,
                () -> member.topupStatus("00000000-0000-4000-8000-0000000000aa")).code());
    }

    @Test
    void expiredTopupCannotBeConfirmed() {
        loginWithCard();
        long before = member.wallet().balanceVnd();
        Topup t = member.createTopup(50_000);
        now = now.plus(Duration.ofMinutes(11));
        assertEquals(Topup.EXPIRED, member.topupStatus(t.topupId()).status());
        assertEquals("CONFLICT", assertThrows(ApiException.class, () -> member.devConfirmTopup(t.topupId())).code());
        assertEquals(before, member.wallet().balanceVnd());
    }

    @Test
    void overdueFeeBlocksBorrowingUntilTopupPaysItAutomatically() {
        staff.setFeePaidUntil(memberId, LocalDate.of(2026, 11, 30)); // STUDENT fee 50 000, balance 20 000
        loginWithCard(); // card auth: balance too low, nothing charged
        Wallet before = member.wallet();
        assertEquals(20_000, before.balanceVnd());
        assertEquals(50_000, before.annualFeeVnd());
        assertTrue(before.feeDue(LocalDate.of(2026, 12, 1)));

        ApiException blocked = assertThrows(ApiException.class, () -> member.borrow(TAG_1));
        assertEquals("MEMBERSHIP_FEE_DUE", blocked.code());
        assertEquals("Phí thường niên đã đến hạn, vui lòng nạp tiền để tiếp tục mượn sách", blocked.getMessage());
        assertTrue(staff.auditLog().contains("LOAN_OUT " + TAG_1 + " DENIED_MEMBERSHIP_FEE_DUE"));

        pay(100_000); // 120 000 -> fee 50 000 charged straight away
        Wallet after = member.wallet();
        assertEquals(70_000, after.balanceVnd());
        assertEquals(LocalDate.of(2027, 11, 30), after.feePaidUntil());
        assertEquals(WalletTx.ANNUAL_FEE, after.transactions().get(0).kind());
        assertEquals(-50_000, after.transactions().get(0).amountVnd());
        assertTrue(staff.auditLog().stream().anyMatch(a -> a.startsWith("ANNUAL_FEE ")));
        assertEquals("Truyện Kiều", member.borrow(TAG_1).title());
    }

    @Test
    void returnsStayAllowedWhileTheFeeIsDue() {
        loginWithCard();
        member.borrow(TAG_1);
        staff.setFeePaidUntil(memberId, LocalDate.of(2026, 11, 30));
        assertNotNull(member.returnBook(TAG_1).loan().returnedAt());
    }

    @Test
    void feeIsChargedAfterCardAuthWhenTheBalanceCoversIt() {
        staff.cashTopup(memberId, 100_000); // balance 120 000
        staff.setFeePaidUntil(memberId, LocalDate.of(2026, 12, 1).minusDays(1));
        loginWithCard();
        Wallet w = member.wallet();
        assertEquals(70_000, w.balanceVnd());
        assertEquals(LocalDate.of(2027, 11, 30), w.feePaidUntil());
        // not due any more: a second auth charges nothing
        member.logout();
        loginWithCard();
        assertEquals(70_000, member.wallet().balanceVnd());
    }

    @Test
    void feeOfFarOverdueMemberRestartsFromToday() {
        staff.cashTopup(memberId, 100_000);
        staff.setFeePaidUntil(memberId, LocalDate.of(2024, 1, 1));
        loginWithCard();
        assertEquals(LocalDate.of(2027, 12, 1), member.wallet().feePaidUntil());
    }

    @Test
    void payFineFromBalanceChecksOwnerPaidAndBalance() {
        loginWithCard();
        Fine fine = staff.addUnpaidFine(memberId, 5_000);
        Fine other = staff.addUnpaidFine(staff.searchMembers("Võ Minh Đức").get(0).memberId(), 5_000);
        assertEquals("NOT_FOUND", assertThrows(ApiException.class, () -> member.payFineFromBalance(other.fineId())).code());

        Fine paid = member.payFineFromBalance(fine.fineId());
        assertFalse(paid.isUnpaid());
        Wallet w = member.wallet();
        assertEquals(15_000, w.balanceVnd());
        assertEquals(WalletTx.FINE_PAYMENT, w.transactions().get(0).kind());
        assertEquals(-5_000, w.transactions().get(0).amountVnd());
        assertEquals(fine.fineId(), w.transactions().get(0).refId());
        assertEquals("CONFLICT", assertThrows(ApiException.class, () -> member.payFineFromBalance(fine.fineId())).code());

        Fine big = staff.addUnpaidFine(memberId, 50_000);
        assertEquals("INSUFFICIENT_BALANCE",
                assertThrows(ApiException.class, () -> member.payFineFromBalance(big.fineId())).code());
        assertEquals("Số dư không đủ", ApiException.messageFor("INSUFFICIENT_BALANCE"));
        assertEquals(15_000, member.wallet().balanceVnd()); // never negative, untouched
        assertTrue(member.myFines().stream().anyMatch(f -> f.fineId().equals(big.fineId()) && f.isUnpaid()));
    }

    @Test
    void reportBlockedBlocksTheCardWithItsOwnSignatureAndNeedsNoSession() {
        byte[] nonce = member.cardChallenge(cardId);
        member.reportBlocked(cardId, nonce, card.authenticate(nonce));
        assertEquals(LibraryApi.CARD_BLOCKED, staff.member(memberId).cards().get(0).status());
        assertTrue(staff.auditLog().contains("CARD_STATUS " + cardId + " OK_BY_CARD"));
        assertEquals("CARD_NOT_ACTIVE", assertThrows(ApiException.class, () -> member.cardChallenge(cardId)).code());
    }

    @Test
    void reportBlockedEndsTheCardsOpenSession() {
        loginWithCard();
        byte[] nonce = member.cardChallenge(cardId);
        member.reportBlocked(cardId, nonce, card.authenticate(nonce));
        assertFalse(member.isActive());
    }

    @Test
    void reportBlockedNeedsTheCardsOwnSignature() {
        byte[] nonce = member.cardChallenge(cardId);
        byte[] bad = card.authenticate(nonce);
        bad[0] ^= 0x01;
        assertEquals("CARD_AUTH_FAILED", assertThrows(ApiException.class, () -> member.reportBlocked(cardId, nonce, bad)).code());
        assertEquals(LibraryApi.CARD_ACTIVE, staff.member(memberId).cards().get(0).status());
    }

    @Test
    void librarianCashTopupCreditsAndChargesDueFee() {
        assertEquals("VALIDATION_FAILED", assertThrows(ApiException.class, () -> staff.cashTopup(memberId, 9_999)).code());
        staff.setFeePaidUntil(memberId, LocalDate.of(2026, 11, 1));
        Wallet w = staff.cashTopup(memberId, 100_000);
        assertEquals(70_000, w.balanceVnd()); // 20 000 + 100 000 - 50 000 fee
        assertEquals(WalletTx.ANNUAL_FEE, w.transactions().get(0).kind());
        assertEquals(WalletTx.TOPUP_CASH, w.transactions().get(1).kind());
        assertTrue(staff.auditLog().contains("WALLET_CASH_TOPUP " + memberId + " OK"));
        staff.logout();
        assertEquals(ApiException.NOT_LOGGED_IN, assertThrows(ApiException.class, () -> staff.memberWallet(memberId)).code());
    }

    @Test
    void walletShowsOnlyTheTwentyNewestTransactions() {
        for (int i = 0; i < 25; i++) {
            staff.cashTopup(memberId, 10_000);
        }
        Wallet w = staff.memberWallet(memberId);
        assertEquals(20, w.transactions().size());
        assertEquals(w.balanceVnd(), w.transactions().get(0).balanceAfter());
    }

    @Test
    void staffMembersNeverOweAFee() {
        String staffMember = staff.searchMembers("Lê Hoàng Cường").get(0).memberId();
        assertEquals(0, staff.memberWallet(staffMember).annualFeeVnd());
        staff.setFeePaidUntil(staffMember, LocalDate.of(2020, 1, 1));
        Wallet w = staff.cashTopup(staffMember, 10_000);
        assertEquals(10_000, w.balanceVnd()); // no fee deducted
        assertEquals(LocalDate.of(2027, 12, 1), w.feePaidUntil());
    }

    @Test
    void aZeroFeePastItsDateNeverBlocksALoan() {
        String staffMember = staff.searchMembers("Lê Hoàng Cường").get(0).memberId();
        staff.setFeePaidUntil(staffMember, LocalDate.of(2020, 1, 1)); // like the server: STAFF fee 0 is never "due"
        // The seed gives Cường a book 6 days overdue, which blocks a loan (OVERDUE_LOAN): bring it back and settle its fine first.
        ApiException overdue = assertThrows(ApiException.class, () -> staff.deskCheckout(staffMember, TAG_1));
        assertEquals("OVERDUE_LOAN", overdue.code());
        Fine fine = staff.deskReturn(OVERDUE_TAG).fine();
        assertEquals(6000, fine.amountVnd(), "the fine so far the loan showed");
        staff.payFine(fine.fineId());
        assertEquals("Truyện Kiều", staff.deskCheckout(staffMember, TAG_1).title());
    }

    @Test
    void anOverdueLoanShowsItsFineSoFar() {
        String staffMember = staff.searchMembers("Lê Hoàng Cường").get(0).memberId();
        Loan late = staff.memberLoans(staffMember).get(0);
        assertEquals(6, late.overdueDays());
        assertEquals(6000, late.fineDueVnd());
    }
    @Test
    void aSettleTopupAsksForExactlyWhatIsShortAndPaysTheBills() {
        loginWithCard();
        staff.addUnpaidFine(memberId, 5_000);
        staff.addUnpaidFine(memberId, 45_000); // balance 20 000, short 30 000
        Bills due = member.bills();
        assertEquals(50_000, due.totalVnd());
        assertEquals(30_000, due.shortfallVnd());
        assertEquals("INSUFFICIENT_BALANCE", assertThrows(ApiException.class, member::payBills).code());

        Topup topup = member.createSettleTopup();
        assertEquals(30_000, topup.amountVnd());
        member.devConfirmTopup(topup.topupId());

        assertTrue(member.bills().items().isEmpty());
        assertEquals(0, member.wallet().balanceVnd());
        assertEquals("CONFLICT", assertThrows(ApiException.class, member::createSettleTopup).code());
    }

}
