package shelftap.server.loan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.server.audit.AuditService;
import shelftap.server.catalog.Copy;
import shelftap.server.catalog.CopyRepository;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.wallet.WalletService;
import shelftap.server.wallet.WalletTx;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for FineService.payFromBalance and the MEMBERSHIP_FEE_DUE checkout gate; run without Docker. */
class FineAndFeeCheckoutUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String TAG = "00000000000104E0";

    private FineRepository fines;
    private WalletService wallet;
    private FineService fineService;
    private UUID memberId;
    private Fine fine;

    @BeforeEach
    void setUp() {
        fines = mock(FineRepository.class);
        wallet = mock(WalletService.class);
        fineService = new FineService(fines, mock(AuditService.class), CLOCK, wallet);
        memberId = UUID.randomUUID();
        fine = new Fine();
        fine.id = UUID.randomUUID();
        fine.memberId = memberId;
        fine.amountVnd = 3000;
        when(fines.lockById(fine.id)).thenReturn(Optional.of(fine));
    }

    @Test
    void paysOwnFineFromBalance() {
        Fine paid = fineService.payFromBalance(memberId, fine.id);
        assertNotNull(paid.paidAt);
        verify(wallet).debit(memberId, 3000, WalletTx.Kind.FINE_PAYMENT, fine.id);
    }

    @Test
    void rejectsAnotherMembersFine() {
        ApiException ex = assertThrows(ApiException.class, () -> fineService.payFromBalance(UUID.randomUUID(), fine.id));
        assertEquals(ErrorCode.NOT_FOUND, ex.code);
        verify(wallet, never()).debit(any(), anyLong(), any(), any());
    }

    @Test
    void rejectsAlreadyPaidFine() {
        fine.paidAt = NOW;
        ApiException ex = assertThrows(ApiException.class, () -> fineService.payFromBalance(memberId, fine.id));
        assertEquals(ErrorCode.CONFLICT, ex.code);
        verify(wallet, never()).debit(any(), anyLong(), any(), any());
    }

    @Test
    void insufficientBalanceLeavesFineUnpaid() {
        doThrow(new ApiException(ErrorCode.INSUFFICIENT_BALANCE, "x")).when(wallet).debit(any(), anyLong(), any(), any());
        ApiException ex = assertThrows(ApiException.class, () -> fineService.payFromBalance(memberId, fine.id));
        assertEquals(ErrorCode.INSUFFICIENT_BALANCE, ex.code);
        assertEquals(null, fine.paidAt);
        verify(fines, never()).save(any());
    }

    @Test
    void checkoutIsBlockedWhenAnnualFeeIsDue() {
        MemberRepository members = mock(MemberRepository.class);
        CopyRepository copies = mock(CopyRepository.class);
        LoanRepository loans = mock(LoanRepository.class);
        ShelfTapProperties props = mock(ShelfTapProperties.class);
        when(props.loan()).thenReturn(new ShelfTapProperties.Loan(14, 5, 1, 1000, Duration.ofDays(3)));
        when(props.fees()).thenReturn(new ShelfTapProperties.Fees(Map.of()));
        shelftap.server.catalog.Catalog catalog = mock(shelftap.server.catalog.Catalog.class);
        when(catalog.price(any())).thenReturn(new shelftap.server.catalog.Catalog.Price("x", 50_000, 150_000));
        LoanService loanService = new LoanService(members, copies, loans, fines, mock(ReservationRepository.class),
                mock(ReservationService.class), mock(AuditService.class), CLOCK, props, new shelftap.server.config.LibraryCalendar(CLOCK, java.time.ZoneId.of("Asia/Ho_Chi_Minh")), mock(shelftap.server.wallet.WalletService.class), catalog, PolicyService.fixed(props.loan()));

        Member m = new Member();
        m.id = memberId;
        m.status = Member.Status.ACTIVE;
        m.memberType = Member.Type.PUBLIC;
        m.feePaidUntil = LocalDate.of(2026, 11, 30);
        Copy copy = new Copy();
        copy.id = UUID.randomUUID();
        copy.status = Copy.Status.LENDABLE;
        when(members.lockById(memberId)).thenReturn(Optional.of(m));
        when(copies.lockByTagId(TAG)).thenReturn(Optional.of(copy));

        ApiException ex = assertThrows(ApiException.class, () -> loanService.checkout(memberId, TAG));
        assertEquals(ErrorCode.MEMBERSHIP_FEE_DUE, ex.code);
        verify(loans, never()).save(any());
    }
}
