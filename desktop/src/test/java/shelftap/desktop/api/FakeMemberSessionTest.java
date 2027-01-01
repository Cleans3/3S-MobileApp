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
    private static final String TAG_3 = "00000000000304E0";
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
        byte[] nonce = member.cardChallenge(cardId);
        byte[] sig = card.authenticate(nonce);
        member.cardAuth(cardId, nonce, sig);
        assertTrue(member.isActive());
        assertEquals("Nguyễn Văn An", member.me().fullName());

        // Ask at the kiosk -> a pending ticket, visible at the staff desk, which hands the book over.
        staff.cashTopup(memberId, 100_000);
        Loan loan = member.borrow(TAG_1);
        assertTrue(loan.isPending());
        assertEquals("Truyện Kiều", loan.title());
        assertEquals(1, staff.memberLoans(memberId).size());
        assertEquals("COPY_NOT_AVAILABLE", assertThrows(ApiException.class, () -> member.borrow(TAG_1)).code());
        assertEquals("COPY_NOT_AVAILABLE", assertThrows(ApiException.class, () -> member.borrow(TAG_WITHDRAWN)).code());

        assertEquals("RENEWAL_NOT_ALLOWED", assertThrows(ApiException.class, () -> member.renew(loan.loanId())).code());
        staff.confirmTicket(TAG_1);

        // Renew once, second attempt refused.
        Loan renewed = member.renew(loan.loanId());
        assertEquals(1, renewed.renewals());
        assertEquals("RENEWAL_NOT_ALLOWED", assertThrows(ApiException.class, () -> member.renew(loan.loanId())).code());

        // Return on time -> no fine.
        ReturnResult res = staff.deskReturn(TAG_1);
        assertNotNull(res.loan().returnedAt());
        assertNull(res.fine());
        assertTrue(staff.memberLoans(memberId).isEmpty());

        // Logout clears session.
        member.logout();
        assertFalse(member.isActive());
        assertEquals(ApiException.NOT_LOGGED_IN, assertThrows(ApiException.class, member::myLoans).code());
    }

    @Test
    void chargesTheDepositCannotCoverStayUnpaidAndBlockTheNextLoanUntilPaidAtDesk() {
        staff.cashTopup(memberId, 30_000); // 50 000: exactly one deposit
        staff.deskCheckout(memberId, TAG_1);
        assertEquals(0, staff.memberWallet(memberId).balanceVnd());
        now = now.plus(Duration.ofDays(16)); // 2 days overdue -> 2000 VND
        ReturnResult returned = staff.deskReturn(TAG_1, 60_000); // damage; the refunded 50 000 covers only part
        assertNotNull(returned.fine());
        assertEquals(12_000, returned.fine().amountVnd());
        assertTrue(returned.fine().isUnpaid());
        assertEquals(0, staff.memberWallet(memberId).balanceVnd());

        assertEquals("UNPAID_FINE", assertThrows(ApiException.class, () -> staff.deskCheckout(memberId, TAG_2)).code());
        Fine paid = staff.payFine(returned.fine().fineId());
        assertFalse(paid.isUnpaid());
        assertEquals("CONFLICT", assertThrows(ApiException.class, () -> staff.payFine(paid.fineId())).code());

        staff.cashTopup(memberId, 50_000);
        assertEquals("Truyện Kiều", staff.deskCheckout(memberId, TAG_2).title());
    }

    @Test
    void anOverdueFineComesOutOfTheRefundedDeposit() {
        staff.cashTopup(memberId, 30_000);
        staff.deskCheckout(memberId, TAG_1);
        now = now.plus(Duration.ofDays(16));
        assertEquals(2000, staff.returnPreview(TAG_1).fineVnd());
        ReturnResult returned = staff.deskReturn(TAG_1);
        assertFalse(returned.fine().isUnpaid());
        assertEquals(48_000, staff.memberWallet(memberId).balanceVnd());
    }

    @Test
    void aKioskListIsAllOrNothingAndOnlyTheScannedBooksAreHandedOver() {
        staff.cashTopup(memberId, 80_000); // 100 000: two deposits
        loginWithCard();
        assertEquals("INSUFFICIENT_BALANCE",
                assertThrows(ApiException.class, () -> request(TAG_1, TAG_2, TAG_3)).code());
        assertEquals("COPY_NOT_AVAILABLE", assertThrows(ApiException.class, () -> request(TAG_1, TAG_WITHDRAWN)).code());
        assertEquals(100_000, member.wallet().balanceVnd());
        assertTrue(member.myLoans().isEmpty());

        assertEquals(2, request(TAG_1, TAG_2).size());
        assertEquals(0, member.wallet().balanceVnd());
        assertFalse(member.bookMayLeave("gate", TAG_1), "a pending book must raise the alarm");

        staff.confirmTicket(TAG_1);
        assertTrue(member.bookMayLeave("gate", TAG_1));
        assertFalse(member.bookMayLeave("gate", TAG_2));
        assertEquals(1, staff.tickets(Loan.PENDING).size());

        now = now.plus(Duration.ofMinutes(31)); // the other book was never collected
        assertTrue(staff.tickets(Loan.PENDING).isEmpty());
        assertEquals(50_000, staff.memberWallet(memberId).balanceVnd());
        assertNull(staff.tickets("CLOSED").get(0).memberName(), "closed tickets must not show who read what");
    }

    @Test
    void aCancelledTicketRefundsAndABookThirtyDaysOverdueIsLost() {
        staff.cashTopup(memberId, 100_000); // 120 000
        Loan pending = member(TAG_1);
        staff.cancelTicket(pending.loanId());
        assertEquals(120_000, staff.memberWallet(memberId).balanceVnd());
        assertEquals("CONFLICT", assertThrows(ApiException.class, () -> staff.cancelTicket(pending.loanId())).code());

        staff.deskCheckout(memberId, TAG_1); // 70 000 left
        now = now.plus(Duration.ofDays(45));
        assertTrue(staff.tickets(Loan.BORROWED).isEmpty());
        assertTrue(staff.tickets("CLOSED").stream().anyMatch(t -> Loan.LOST.equals(t.status())));
        assertEquals(0, staff.memberWallet(memberId).balanceVnd()); // price 150 000 - deposit 50 000, 70 000 taken
        assertEquals(30_000, staff.memberFines(memberId).get(0).amountVnd());
    }

    /** Card login, then one book asked for; returns the pending ticket. */
    private Loan member(String tag) {
        loginWithCard();
        return member.borrow(tag);
    }

    private List<Loan> request(String... tags) {
        List<String> list = List.of(tags);
        byte[] nonce = member.cardChallenge(cardId);
        String bind = "LOAN|" + String.join(",", list.stream().sorted().toList()) + "|" + 50_000L * list.stream()
                .filter(t -> !t.equals(TAG_WITHDRAWN)).count() + "";
        if (list.contains(TAG_WITHDRAWN)) {
            bind = "LOAN|" + String.join(",", list.stream().sorted().toList()) + "|" + 50_000L * list.size();
        }
        return member.requestLoans(list, nonce, card.authenticate(shelftap.desktop.ui.flow.CardFlows.boundNonce(nonce, bind)));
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

    private void loginWithCard() {
        byte[] nonce = member.cardChallenge(cardId);
        member.cardAuth(cardId, nonce, card.authenticate(nonce));
        assertTrue(member.isActive());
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
        staff.cashTopup(memberId, 50_000);
        loginWithCard();
        member.borrow(TAG_1);
        staff.confirmTicket(TAG_1);
        staff.setFeePaidUntil(memberId, LocalDate.of(2026, 11, 30));
        assertNotNull(staff.deskReturn(TAG_1).loan().returnedAt());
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
    void reportBlockedBlocksTheCardOfTheSessionAndEndsIt() {
        loginWithCard();
        member.reportBlocked();
        assertFalse(member.isActive());
        assertEquals(LibraryApi.CARD_BLOCKED, staff.member(memberId).cards().get(0).status());
        assertTrue(staff.auditLog().contains("CARD_STATUS " + cardId + " OK_MEMBER"));
        assertEquals(ApiException.NOT_LOGGED_IN, assertThrows(ApiException.class, member::reportBlocked).code());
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
        staff.cashTopup(staffMember, 50_000);
        assertEquals("Truyện Kiều", staff.deskCheckout(staffMember, TAG_1).title());
    }

    @Test
    void onlyTheAdminManagesLibrarianAccounts() {
        assertEquals("FORBIDDEN", assertThrows(ApiException.class, () -> staff.staffAccounts()).code());
        staff.logout();
        staff.login(FakeLibraryApi.ADMIN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        StaffAccount desk = staff.createStaff("thuthu2", "mat-khau-dai-1");
        assertEquals("CONFLICT", assertThrows(ApiException.class, () -> staff.createStaff("THUTHU2", "mat-khau-dai-1")).code());
        assertFalse(staff.updateStaff(desk.staffId(), false, null).active());
        assertEquals("FORBIDDEN", assertThrows(ApiException.class,
                () -> staff.updateStaff(FakeLibraryApi.ADMIN_ID, false, null)).code());
        staff.logout();
        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiException.class, () -> staff.login("thuthu2", "mat-khau-dai-1")).code());
    }
}
