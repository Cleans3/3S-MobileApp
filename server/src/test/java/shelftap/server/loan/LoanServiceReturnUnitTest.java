package shelftap.server.loan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.server.audit.AuditService;
import shelftap.server.catalog.Copy;
import shelftap.server.catalog.CopyRepository;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for LoanService.returnByTag; runs without Docker. */
class LoanServiceReturnUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final String TAG = "00000000000104E0";

    private MemberRepository members;
    private CopyRepository copies;
    private LoanRepository loans;
    private FineRepository fines;
    private ReservationRepository reservations;
    private ReservationService reservationService;
    private AuditService audit;
    private shelftap.server.wallet.WalletService wallet;
    private shelftap.server.catalog.Catalog catalog;
    private LoanService service;

    @BeforeEach
    void setUp() {
        members = mock(MemberRepository.class);
        copies = mock(CopyRepository.class);
        loans = mock(LoanRepository.class);
        fines = mock(FineRepository.class);
        reservations = mock(ReservationRepository.class);
        reservationService = mock(ReservationService.class);
        audit = mock(AuditService.class);
        ShelfTapProperties props = mock(ShelfTapProperties.class);
        when(props.loan()).thenReturn(new ShelfTapProperties.Loan(14, 5, 1, 1000, Duration.ofDays(3)));
        wallet = mock(shelftap.server.wallet.WalletService.class);
        catalog = mock(shelftap.server.catalog.Catalog.class);
        service = new LoanService(members, copies, loans, fines, reservations, reservationService, audit,
                Clock.fixed(NOW, ZoneOffset.UTC), props,
                new shelftap.server.config.LibraryCalendar(Clock.fixed(NOW, ZoneOffset.UTC), java.time.ZoneId.of("Asia/Ho_Chi_Minh")), wallet, catalog, PolicyService.fixed(props.loan()));
    }

    @Test
    void rejectsMalformedTagId() {
        ApiException ex = assertThrows(ApiException.class, () -> service.returnByTag("not-a-tag", 0));
        assertEquals(ErrorCode.VALIDATION_FAILED, ex.code);
    }

    @Test
    void rejectsUnknownTagOrCopyWithoutOpenLoan() {
        when(copies.lockByTagId(TAG)).thenReturn(Optional.empty());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ApiException.class, () -> service.returnByTag(TAG, 0)).code);

        Copy copy = new Copy();
        copy.id = UUID.randomUUID();
        when(copies.lockByTagId(TAG)).thenReturn(Optional.of(copy));
        when(loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id)).thenReturn(Optional.empty());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ApiException.class, () -> service.returnByTag(TAG, 0)).code);
    }

    @Test
    void deskReturnDelegatesToCheckInAndReturnsLoanWithoutFineWhenOnTime() {
        UUID memberId = UUID.randomUUID();
        Copy copy = new Copy();
        copy.id = UUID.randomUUID();
        Loan open = new Loan();
        open.id = UUID.randomUUID();
        open.copyId = copy.id;
        open.memberId = memberId;
        open.outAt = NOW.minus(Duration.ofDays(2));
        open.dueAt = NOW.plus(Duration.ofDays(12));
        Member member = new Member();
        member.id = memberId;
        member.historyEnabled = true;

        when(copies.lockByTagId(TAG)).thenReturn(Optional.of(copy));
        when(copies.findById(copy.id)).thenReturn(Optional.of(copy));
        when(loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id)).thenReturn(Optional.of(open));
        when(loans.lockById(open.id)).thenReturn(Optional.of(open));
        when(members.findById(memberId)).thenReturn(Optional.of(member));
        when(fines.findByLoanId(open.id)).thenReturn(Optional.empty());

        LoanService.ReturnedLoan result = service.returnByTag(TAG, 0);

        assertEquals(open.id, result.loanId());
        assertNull(result.fine());
        assertEquals(NOW, open.returnedAt);
        verify(reservationService).promoteNext(copy);
        verify(audit).logOrSystem("LOAN_RETURN", open.id.toString(), "OK");
    }

    @Test
    void overdueReturnAccruesAndReturnsFine() {
        UUID memberId = UUID.randomUUID();
        Copy copy = new Copy();
        copy.id = UUID.randomUUID();
        Loan open = new Loan();
        open.id = UUID.randomUUID();
        open.copyId = copy.id;
        open.memberId = memberId;
        open.outAt = NOW.minus(Duration.ofDays(17));
        open.dueAt = NOW.minus(Duration.ofDays(3));
        Member member = new Member();
        member.id = memberId;
        member.historyEnabled = true;
        Fine accrued = new Fine();
        accrued.id = UUID.randomUUID();
        accrued.loanId = open.id;
        accrued.memberId = memberId;
        accrued.amountVnd = 3000;

        when(copies.lockByTagId(TAG)).thenReturn(Optional.of(copy));
        when(copies.findById(copy.id)).thenReturn(Optional.of(copy));
        when(loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id)).thenReturn(Optional.of(open));
        when(loans.lockById(open.id)).thenReturn(Optional.of(open));
        when(members.findById(memberId)).thenReturn(Optional.of(member));
        when(fines.findByLoanId(open.id)).thenReturn(Optional.of(accrued));

        LoanService.ReturnedLoan result = service.returnByTag(TAG, 0);

        assertEquals(open.id, result.loanId());
        assertNotNull(result.fine());
        assertEquals(3000, result.fine().amountVnd);
        verify(fines).save(any(Fine.class));
        verify(audit).logOrSystem("LOAN_RETURN", open.id.toString(), "OK_FINED");
    }

    @Test
    void returnRefundsTheDepositThenTakesFineAndDamageFromTheWallet() {
        Loan open = borrowed(NOW.minus(Duration.ofDays(2)), 10_000);

        service.returnByTag(TAG, 20_000);

        var order = org.mockito.Mockito.inOrder(wallet);
        order.verify(wallet).credit(open.memberId, 50_000, shelftap.server.wallet.WalletTx.Kind.DEPOSIT_REFUND, open.id);
        // 2 days x 1000 + 20 000 damage = 22 000, but the wallet (mocked) holds only 10 000.
        order.verify(wallet).debit(open.memberId, 10_000, shelftap.server.wallet.WalletTx.Kind.FINE_PAYMENT, open.id);
        var fine = org.mockito.ArgumentCaptor.forClass(Fine.class);
        verify(fines).save(fine.capture());
        assertEquals(12_000, fine.getValue().amountVnd);
        assertNull(fine.getValue().paidAt);
        assertEquals(Loan.Status.RETURNED, open.status);
    }

    @Test
    void aBookThirtyDaysOverdueIsLostKeepsTheDepositAndChargesTheRestOfThePrice() {
        Loan open = borrowed(NOW.minus(Duration.ofDays(31)), 500_000);
        when(loans.findByStatusAndDueAtBefore(Loan.Status.BORROWED, NOW.minus(Duration.ofDays(30))))
                .thenReturn(java.util.List.of(open));
        when(catalog.price(any())).thenReturn(new shelftap.server.catalog.Catalog.Price("x", 50_000, 150_000));

        assertEquals(1, service.markLost());

        assertEquals(Loan.Status.LOST, open.status);
        verify(wallet).debit(open.memberId, 100_000, shelftap.server.wallet.WalletTx.Kind.FINE_PAYMENT, open.id);
        verify(wallet, org.mockito.Mockito.never()).credit(any(), org.mockito.ArgumentMatchers.anyLong(), any(), any());
    }

    /** A handed-over loan of one copy with a 50 000 deposit, and its member's wallet balance. */
    private Loan borrowed(Instant dueAt, long balanceVnd) {
        Copy copy = new Copy();
        copy.id = UUID.randomUUID();
        Member member = new Member();
        member.id = UUID.randomUUID();
        member.historyEnabled = true;
        member.balanceVnd = balanceVnd;
        Loan open = new Loan();
        open.id = UUID.randomUUID();
        open.copyId = copy.id;
        open.memberId = member.id;
        open.dueAt = dueAt;
        open.depositVnd = 50_000;
        when(copies.lockByTagId(TAG)).thenReturn(Optional.of(copy));
        when(copies.findById(copy.id)).thenReturn(Optional.of(copy));
        when(loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id)).thenReturn(Optional.of(open));
        when(loans.lockById(open.id)).thenReturn(Optional.of(open));
        when(members.findById(member.id)).thenReturn(Optional.of(member));
        when(fines.findByLoanId(open.id)).thenReturn(Optional.empty());
        return open;
    }
}
