package shelftap.server.wallet;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.server.audit.AuditService;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for the wallet ledger, annual fee and QR top-up rules; run without Docker. */
class WalletUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private MemberRepository members;
    private WalletTxRepository txs;
    private TopupRepository topupRepo;
    private WalletService wallet;
    private FeeService fees;
    private TopupService topups;
    private Member member;

    @BeforeEach
    void setUp() {
        members = mock(MemberRepository.class);
        txs = mock(WalletTxRepository.class);
        topupRepo = mock(TopupRepository.class);
        AuditService audit = mock(AuditService.class);
        ShelfTapProperties props = mock(ShelfTapProperties.class);
        when(props.fees()).thenReturn(new ShelfTapProperties.Fees(Map.of(Member.Type.PUBLIC, 100_000L)));
        when(props.wallet()).thenReturn(new ShelfTapProperties.Wallet(5_000_000L));
        when(props.libraryZone()).thenReturn(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        wallet = new WalletService(members, txs, audit, props, CLOCK);
        fees = new FeeService(members, wallet, audit, props, new shelftap.server.config.LibraryCalendar(CLOCK, java.time.ZoneId.of("Asia/Ho_Chi_Minh")));
        topups = new TopupService(topupRepo, members, wallet, fees, audit, CLOCK, props);

        member = new Member();
        member.id = UUID.randomUUID();
        member.memberType = Member.Type.PUBLIC;
        member.balanceVnd = 0;
        member.feePaidUntil = LocalDate.of(2027, 6, 1);
        when(members.lockById(member.id)).thenReturn(Optional.of(member));
        when(members.findById(member.id)).thenReturn(Optional.of(member));
        when(members.existsById(member.id)).thenReturn(true);
        when(txs.save(any())).thenAnswer(i -> i.getArgument(0));
        when(topupRepo.save(any())).thenAnswer(i -> {
            Topup t = i.getArgument(0);
            if (t.id == null) {
                t.id = UUID.randomUUID();
            }
            return t;
        });
    }

    private Topup pendingTopup(long amount, Instant expiresAt) {
        Topup t = new Topup();
        t.id = UUID.randomUUID();
        t.memberId = member.id;
        t.amountVnd = amount;
        t.status = Topup.Status.PENDING;
        t.createdAt = NOW;
        t.expiresAt = expiresAt;
        when(topupRepo.lockById(t.id)).thenReturn(Optional.of(t));
        return t;
    }

    @Test
    void debitNeverMakesBalanceNegativeAndWritesNoTransaction() {
        member.balanceVnd = 5_000;
        ApiException ex = assertThrows(ApiException.class,
                () -> wallet.debit(member.id, 5_001, WalletTx.Kind.FINE_PAYMENT, null));
        assertEquals(ErrorCode.INSUFFICIENT_BALANCE, ex.code);
        assertEquals(5_000, member.balanceVnd);
        verify(txs, never()).save(any());
    }

    @Test
    void debitOfExactBalanceLeavesZeroAndOneLedgerRow() {
        member.balanceVnd = 5_000;
        WalletTx tx = wallet.debit(member.id, 5_000, WalletTx.Kind.FINE_PAYMENT, UUID.randomUUID());
        assertEquals(0, member.balanceVnd);
        assertEquals(-5_000, tx.amountVnd);
        assertEquals(0, tx.balanceAfter);
        verify(txs, times(1)).save(any());
    }

    @Test
    void creditRejectsNonPositiveAmounts() {
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(ApiException.class,
                () -> wallet.credit(member.id, 0, WalletTx.Kind.TOPUP_CASH, null)).code);
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(ApiException.class,
                () -> wallet.credit(member.id, -1, WalletTx.Kind.TOPUP_CASH, null)).code);
    }

    @Test
    void confirmingATopupTwiceCreditsOnce() {
        Topup t = pendingTopup(100_000, NOW.plusSeconds(300));
        topups.confirm(member.id, t.id);
        TopupService.TopupDto second = topups.confirm(member.id, t.id);
        assertEquals("PAID", second.status());
        verify(txs, times(1)).save(any());
        assertEquals(100_000, member.balanceVnd);
    }

    @Test
    void expiredTopupCannotBeConfirmed() {
        Topup t = pendingTopup(100_000, NOW.minusSeconds(1));
        ApiException ex = assertThrows(ApiException.class, () -> topups.confirm(member.id, t.id));
        assertEquals(ErrorCode.CONFLICT, ex.code);
        assertEquals(Topup.Status.EXPIRED, t.status);
        assertEquals(0, member.balanceVnd);
        verify(txs, never()).save(any());
    }

    @Test
    void createRejectsAmountsOutsideTheRangeAndExpiresInTenMinutes() {
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(ApiException.class, () -> topups.create(member.id, 9_999)).code);
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(ApiException.class, () -> topups.create(member.id, 2_000_001)).code);
        assertEquals(10, Duration.between(NOW, topups.create(member.id, 10_000).expiresAt()).toMinutes());
    }

    @Test
    void chargeIfDueChargesExactlyOneYearWhenDueAndFunded() {
        member.feePaidUntil = LocalDate.of(2026, 11, 30);
        member.balanceVnd = 150_000;
        assertTrue(fees.chargeIfDue(member.id));
        assertEquals(LocalDate.of(2027, 11, 30), member.feePaidUntil);
        assertEquals(50_000, member.balanceVnd);
        assertFalse(fees.chargeIfDue(member.id), "no second charge once paid");
        assertEquals(50_000, member.balanceVnd);
    }

    @Test
    void chargeIfDueDoesNothingWhenNotDueOrNotFunded() {
        assertFalse(fees.chargeIfDue(member.id));
        member.feePaidUntil = LocalDate.of(2026, 11, 30);
        member.balanceVnd = 99_999;
        assertFalse(fees.chargeIfDue(member.id));
        assertEquals(LocalDate.of(2026, 11, 30), member.feePaidUntil);
        assertEquals(99_999, member.balanceVnd);
        verify(txs, never()).save(any());
    }
}
