package shelftap.server.loan;

import org.junit.jupiter.api.Test;
import shelftap.server.audit.AuditService;
import shelftap.server.catalog.Copy;
import shelftap.server.catalog.CopyRepository;
import shelftap.server.config.LibraryCalendar;
import shelftap.server.config.ShelfTapProperties;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 2026-12-01T20:30Z is already 2026-12-02 03:30 in Vietnam, so a fee paid until 2026-12-01 blocks checkout. */
class LibraryZoneCheckoutUnitTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T20:30:00Z"), ZoneOffset.UTC);

    @Test
    void feeExpiredYesterdayInLibraryZoneBlocksCheckout() {
        MemberRepository members = mock(MemberRepository.class);
        CopyRepository copies = mock(CopyRepository.class);
        ShelfTapProperties props = mock(ShelfTapProperties.class);
        when(props.loan()).thenReturn(new ShelfTapProperties.Loan(14, 5, 1, 1000, Duration.ofDays(3)));
        when(props.fees()).thenReturn(new ShelfTapProperties.Fees(Map.of()));
        shelftap.server.catalog.Catalog catalog = mock(shelftap.server.catalog.Catalog.class);
        when(catalog.price(org.mockito.ArgumentMatchers.any())).thenReturn(new shelftap.server.catalog.Catalog.Price("x", 50_000, 150_000));
        LoanService loans = new LoanService(members, copies, mock(LoanRepository.class), mock(FineRepository.class),
                mock(ReservationRepository.class), mock(ReservationService.class), mock(AuditService.class), CLOCK, props,
                new LibraryCalendar(CLOCK, ZoneId.of("Asia/Ho_Chi_Minh")), mock(shelftap.server.wallet.WalletService.class), catalog, PolicyService.fixed(props.loan()));
        Member m = new Member();
        m.id = UUID.randomUUID();
        m.status = Member.Status.ACTIVE;
        m.memberType = Member.Type.PUBLIC;
        m.feePaidUntil = LocalDate.of(2026, 12, 1);
        Copy copy = new Copy();
        copy.id = UUID.randomUUID();
        copy.status = Copy.Status.LENDABLE;
        when(members.lockById(m.id)).thenReturn(Optional.of(m));
        when(copies.lockByTagId("00000000000104E0")).thenReturn(Optional.of(copy));
        ApiException ex = assertThrows(ApiException.class, () -> loans.checkout(m.id, "00000000000104E0"));
        assertEquals(ErrorCode.MEMBERSHIP_FEE_DUE, ex.code);
    }
}
