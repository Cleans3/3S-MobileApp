package shelftap.server.wallet;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SmartTransactionObject;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import shelftap.server.audit.AuditService;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The wallet services behind a real Spring transaction proxy (no database): an ApiException thrown by the wallet inside
 * a caller's transaction must reach the caller as itself, not as an UnexpectedRollbackException (HTTP 500), and the
 * nightly fee job must run each charge inside a transaction.
 */
class WalletTransactionUnitTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);

    /** In-memory transaction manager: records commits and whether a transaction was active. */
    static final class RecordingTxManager extends AbstractPlatformTransactionManager {
        /** Like a JPA transaction object: reports rollback-only, so a doomed transaction fails its commit. */
        static final class Tx implements SmartTransactionObject {
            boolean active;
            boolean rollbackOnly;

            @Override
            public boolean isRollbackOnly() {
                return rollbackOnly;
            }

            @Override
            public void flush() {
            }
        }

        private final ThreadLocal<Tx> current = new ThreadLocal<>();
        int commits;
        int rollbacks;

        @Override
        protected Object doGetTransaction() {
            Tx tx = current.get();
            return tx != null ? tx : new Tx();
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return ((Tx) transaction).active;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            Tx tx = (Tx) transaction;
            tx.active = true;
            current.set(tx);
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rollbacks++;
        }

        @Override
        protected void doSetRollbackOnly(DefaultTransactionStatus status) {
            ((Tx) status.getTransaction()).rollbackOnly = true;
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            current.remove();
        }
    }

    /** A caller shaped like FineService.payFromBalance: commits its audit rows on ApiException. */
    static class Payer {
        private final WalletService wallet;

        Payer(WalletService wallet) {
            this.wallet = wallet;
        }

        @Transactional(noRollbackFor = ApiException.class)
        public void pay(UUID memberId, long amount) {
            wallet.debit(memberId, amount, WalletTx.Kind.FINE_PAYMENT, null);
        }
    }

    private final RecordingTxManager txManager = new RecordingTxManager();
    private MemberRepository members;
    private WalletService wallet;
    private FeeService fees;
    private Member member;

    @SuppressWarnings("unchecked")
    private <T> T proxied(T target) {
        ProxyFactory pf = new ProxyFactory(target);
        pf.setProxyTargetClass(true);
        pf.addAdvice(new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource()));
        return (T) pf.getProxy();
    }

    @BeforeEach
    void setUp() {
        members = mock(MemberRepository.class);
        WalletTxRepository txs = mock(WalletTxRepository.class);
        AuditService audit = mock(AuditService.class);
        ShelfTapProperties props = mock(ShelfTapProperties.class);
        when(props.fees()).thenReturn(new ShelfTapProperties.Fees(Map.of()));
        when(txs.save(any())).thenAnswer(i -> i.getArgument(0));
        wallet = proxied(new WalletService(members, txs, audit, props, CLOCK));
        fees = proxied(new FeeService(members, wallet, audit, props, new shelftap.server.config.LibraryCalendar(CLOCK, java.time.ZoneId.of("Asia/Ho_Chi_Minh"))));

        member = new Member();
        member.id = UUID.randomUUID();
        member.memberType = Member.Type.PUBLIC;
        member.balanceVnd = 1_000;
        member.feePaidUntil = LocalDate.of(2026, 11, 1);
        when(members.lockById(member.id)).thenAnswer(i -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive() || txManager.current.get() != null,
                    "lockById must run inside a transaction");
            return Optional.of(member);
        });
    }

    @Test
    void insufficientBalanceReachesTheCallerAsItselfAndItsTransactionCommits() {
        Payer payer = proxied(new Payer(wallet));
        ApiException ex = assertThrows(ApiException.class, () -> payer.pay(member.id, 5_000));
        assertEquals(ErrorCode.INSUFFICIENT_BALANCE, ex.code);
        assertEquals(1, txManager.commits); // the caller's audit row is kept
        assertEquals(1_000, member.balanceVnd);
    }

    @Test
    void nightlyJobChargesEachMemberInATransaction() {
        member.balanceVnd = 200_000;
        when(members.findIdsWithFeeDue(LocalDate.of(2026, 12, 1))).thenReturn(List.of(member.id));
        new AnnualFeeJob(fees).chargeAllDue();
        assertEquals(100_000, member.balanceVnd);
        assertEquals(LocalDate.of(2027, 11, 1), member.feePaidUntil);
        assertEquals(1, txManager.commits);
    }
}
