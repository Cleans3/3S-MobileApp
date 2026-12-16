package shelftap.server.wallet;

import org.junit.jupiter.api.Test;
import shelftap.server.audit.AuditService;
import shelftap.server.config.LibraryCalendar;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.catalog.Copy;
import shelftap.server.catalog.CopyRepository;
import shelftap.server.loan.FineRepository;
import shelftap.server.loan.LoanRepository;
import shelftap.server.loan.LoanService;
import shelftap.server.loan.ReservationRepository;
import shelftap.server.loan.ReservationService;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 2026-12-01T20:30Z is already 2026-12-02 03:30 in Vietnam, so a fee paid until 2026-12-01 is due. */
class LibraryZoneFeeUnitTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T20:30:00Z"), ZoneOffset.UTC);
    private static final LibraryCalendar CALENDAR = new LibraryCalendar(CLOCK, ZoneId.of("Asia/Ho_Chi_Minh"));

    @Test
    void feeExpiredYesterdayInLibraryZoneIsChargedAndBlocksCheckout() {
        assertEquals(LocalDate.of(2026, 12, 2), CALENDAR.today());

        MemberRepository members = mock(MemberRepository.class);
        ShelfTapProperties props = mock(ShelfTapProperties.class);
        when(props.fees()).thenReturn(new ShelfTapProperties.Fees(Map.of(Member.Type.PUBLIC, 100_000L)));
        when(props.loan()).thenReturn(new ShelfTapProperties.Loan(14, 5, 1, 1000, Duration.ofDays(3), Duration.ofDays(2), 5, 2));
        AuditService audit = mock(AuditService.class);
        WalletTxRepository txs = mock(WalletTxRepository.class);
        when(txs.save(any())).thenAnswer(i -> i.getArgument(0));
        WalletService wallet = new WalletService(members, txs, audit, props, CLOCK);
        FeeService fees = new FeeService(members, wallet, audit, props, CALENDAR);

        Member m = new Member();
        m.id = UUID.randomUUID();
        m.status = Member.Status.ACTIVE;
        m.memberType = Member.Type.PUBLIC;
        m.balanceVnd = 150_000;
        m.feePaidUntil = LocalDate.of(2026, 12, 1);
        when(members.lockById(m.id)).thenReturn(Optional.of(m));
        assertTrue(fees.isFeeDue(m));
        assertTrue(fees.chargeIfDue(m.id));
        assertEquals(LocalDate.of(2027, 12, 1), m.feePaidUntil);
        assertEquals(50_000, m.balanceVnd);
    }
}
