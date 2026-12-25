package shelftap.server.wallet;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Server-side wallet ledger. Every balance change locks the member row (PESSIMISTIC_WRITE), enforces balance >= 0,
 * and inserts an append-only {@link WalletTx} row in the same transaction.
 */
@Service
public class WalletService {
    public record WalletTxDto(UUID txId, long amountVnd, String kind, UUID refId, long balanceAfter, Instant at) {
        public static WalletTxDto of(WalletTx tx) {
            return new WalletTxDto(tx.id, tx.amountVnd, tx.kind.name(), tx.refId, tx.balanceAfter, tx.at);
        }
    }

    public record WalletDto(long balanceVnd, LocalDate feePaidUntil, long annualFeeVnd, List<WalletTxDto> transactions) {
    }

    private final MemberRepository members;
    private final WalletTxRepository txs;
    private final AuditService audit;
    private final ShelfTapProperties.Fees fees;
    private final Clock clock;

    WalletService(MemberRepository members, WalletTxRepository txs, AuditService audit,
                  ShelfTapProperties props, Clock clock) {
        this.members = members;
        this.txs = txs;
        this.audit = audit;
        this.fees = props.fees();
        this.clock = clock;
    }

    /** Credits {@code amountVnd} (> 0) to the member's balance under a row lock and records a wallet_tx. */
    @Transactional(noRollbackFor = ApiException.class) // throws only before any write; must not doom a caller's tx
    public WalletTx credit(UUID memberId, long amountVnd, WalletTx.Kind kind, UUID refId) {
        if (amountVnd <= 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "amountVnd must be positive");
        }
        Member m = members.lockById(memberId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        long next = Math.addExact(m.balanceVnd, amountVnd);
        m.balanceVnd = next;
        members.save(m);

        WalletTx tx = new WalletTx();
        tx.memberId = m.id;
        tx.amountVnd = amountVnd;
        tx.kind = kind;
        tx.refId = refId;
        tx.balanceAfter = next;
        tx.at = clock.instant();
        return txs.save(tx);
    }

    /** Debits {@code amountVnd} (> 0) from the member's balance under a row lock; never lets balance go negative. */
    @Transactional(noRollbackFor = ApiException.class) // INSUFFICIENT_BALANCE is thrown before any write
    public WalletTx debit(UUID memberId, long amountVnd, WalletTx.Kind kind, UUID refId) {
        if (amountVnd <= 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "amountVnd must be positive");
        }
        Member m = members.lockById(memberId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        if (m.balanceVnd < amountVnd) {
            throw new ApiException(ErrorCode.INSUFFICIENT_BALANCE, "insufficient wallet balance");
        }
        long next = m.balanceVnd - amountVnd;
        m.balanceVnd = next;
        members.save(m);

        WalletTx tx = new WalletTx();
        tx.memberId = m.id;
        tx.amountVnd = -amountVnd;
        tx.kind = kind;
        tx.refId = refId;
        tx.balanceAfter = next;
        tx.at = clock.instant();
        return txs.save(tx);
    }

    /** Locks the member row. Whatever touches a member's money and fines takes this first, then the fine. */
    public void lock(UUID memberId) {
        members.lockById(memberId);
    }

    /** Staff pay part or all of the balance back in cash. */
    @Transactional(noRollbackFor = ApiException.class)
    public WalletDto refundCash(UUID memberId, long amountVnd) {
        debit(memberId, amountVnd, WalletTx.Kind.REFUND_CASH, null);
        audit.log("WALLET_REFUND", memberId.toString(), "OK");
        return walletFor(memberId);
    }

    public WalletDto walletFor(UUID memberId) {
        Member m = members.findById(memberId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        List<WalletTxDto> recent = txs.findTop20ByMemberIdOrderByAtDescIdDesc(memberId).stream()
                .map(WalletTxDto::of).toList();
        return new WalletDto(m.balanceVnd, m.feePaidUntil, fees.annualFor(m), recent);
    }

    @Transactional
    public WalletDto staffWalletFor(UUID memberId) {
        WalletDto dto = walletFor(memberId);
        audit.log("MEMBER_WALLET_VIEW", memberId.toString(), "OK");
        return dto;
    }

    public long annualFeeFor(Member member) {
        return fees.annualFor(member);
    }
}
