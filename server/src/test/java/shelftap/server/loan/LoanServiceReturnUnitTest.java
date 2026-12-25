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
        when(props.loan()).thenReturn(new ShelfTapProperties.Loan(14, 5, 1, 1000, Duration.ofDays(3), Duration.ofDays(2), 5, 150_000, 30, Duration.ofDays(30)));
        service = new LoanService(members, copies, loans, fines, reservations, reservationService, mock(Retention.class),
                mock(org.springframework.jdbc.core.simple.JdbcClient.class), audit,
                Clock.fixed(NOW, ZoneOffset.UTC), props,
                new shelftap.server.config.LibraryCalendar(Clock.fixed(NOW, ZoneOffset.UTC), java.time.ZoneId.of("Asia/Ho_Chi_Minh")), mock(TicketStore.class), mock(LossStore.class));
    }

    @Test
    void rejectsMalformedTagId() {
        ApiException ex = assertThrows(ApiException.class, () -> service.returnByTag("not-a-tag", null));
        assertEquals(ErrorCode.VALIDATION_FAILED, ex.code);
    }

    @Test
    void rejectsUnknownTagOrCopyWithoutOpenLoan() {
        when(copies.lockByTagId(TAG)).thenReturn(Optional.empty());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ApiException.class, () -> service.returnByTag(TAG, null)).code);

        Copy copy = new Copy();
        copy.id = UUID.randomUUID();
        when(copies.lockByTagId(TAG)).thenReturn(Optional.of(copy));
        when(loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id)).thenReturn(Optional.empty());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ApiException.class, () -> service.returnByTag(TAG, null)).code);
    }

    @Test
    void memberCannotReturnAnotherMembersLoan() {
        UUID owner = UUID.randomUUID();
        UUID intruder = UUID.randomUUID();
        Copy copy = new Copy();
        copy.id = UUID.randomUUID();
        Loan open = new Loan();
        open.id = UUID.randomUUID();
        open.copyId = copy.id;
        open.memberId = owner;

        when(copies.lockByTagId(TAG)).thenReturn(Optional.of(copy));
        when(loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id)).thenReturn(Optional.of(open));

        ApiException ex = assertThrows(ApiException.class, () -> service.returnByTag(TAG, intruder));
        assertEquals(ErrorCode.NOT_FOUND, ex.code);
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
        when(fines.findByLoanIdAndKind(open.id, Fine.Kind.OVERDUE)).thenReturn(Optional.empty());

        LoanService.ReturnedLoan result = service.returnByTag(TAG, null);

        assertEquals(open.id, result.loanId());
        assertNull(result.fine());
        assertEquals(NOW, open.returnedAt);
        verify(reservationService).promoteNext(copy);
        verify(audit).logOrSystem("LOAN_RETURN", open.id.toString(), "OK");
    }

    @Test
    void memberSelfReturnOfOverdueBookAccruesAndReturnsFine() {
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
        when(fines.findByLoanIdAndKind(open.id, Fine.Kind.OVERDUE)).thenReturn(Optional.of(accrued));

        LoanService.ReturnedLoan result = service.returnByTag(TAG, memberId);

        assertEquals(open.id, result.loanId());
        assertNotNull(result.fine());
        assertEquals(3000, result.fine().amountVnd);
        verify(fines).save(any(Fine.class));
        verify(audit).logOrSystem("LOAN_RETURN", open.id.toString(), "OK_FINED");
    }
}
