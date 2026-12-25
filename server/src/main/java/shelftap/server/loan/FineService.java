package shelftap.server.loan;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.wallet.WalletService;
import shelftap.server.wallet.WalletTx;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.util.UUID;

/** Records desk payment of overdue fines. Fines are settled at the desk and recorded on the server (SPEC.md §8). */
@Service
public class FineService {
    private final FineRepository fines;
    private final AuditService audit;
    private final Clock clock;
    private final WalletService wallet;

    FineService(FineRepository fines, AuditService audit, Clock clock, WalletService wallet) {
        this.wallet = wallet;
        this.fines = fines;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Fine pay(UUID fineId) {
        Fine fine = fines.lockById(fineId).orElseThrow(() -> {
            audit.log("FINE_PAY", fineId.toString(), "NOT_FOUND");
            return new ApiException(ErrorCode.NOT_FOUND, "fine not found");
        });
        if (fine.paidAt != null) {
            audit.log("FINE_PAY", fineId.toString(), "ALREADY_PAID");
            throw new ApiException(ErrorCode.CONFLICT, "fine already paid");
        }
        fine.paidAt = clock.instant();
        fines.save(fine);
        audit.log("FINE_PAY", fineId.toString(), "OK");
        return fine;
    }

    /** Member pays own unpaid fine from the wallet. Member row is locked first, then the fine row. */
    @Transactional(noRollbackFor = ApiException.class)
    public Fine payFromBalance(UUID memberId, UUID fineId) {
        wallet.lock(memberId);
        Fine fine = fines.lockById(fineId).filter(f -> memberId.equals(f.memberId)).orElseThrow(() -> {
            audit.log("FINE_PAY", fineId.toString(), "NOT_FOUND");
            return new ApiException(ErrorCode.NOT_FOUND, "fine not found");
        });
        if (fine.paidAt != null) {
            audit.log("FINE_PAY", fineId.toString(), "ALREADY_PAID");
            throw new ApiException(ErrorCode.CONFLICT, "fine already paid");
        }
        try {
            wallet.debit(memberId, fine.amountVnd, WalletTx.Kind.FINE_PAYMENT, fineId);
        } catch (ApiException e) {
            if (e.code == ErrorCode.INSUFFICIENT_BALANCE) {
                audit.log("FINE_PAY", fineId.toString(), "DENIED_INSUFFICIENT_BALANCE");
            }
            throw e;
        }
        fine.paidAt = clock.instant();
        fines.save(fine);
        audit.log("FINE_PAY", fineId.toString(), "OK_BALANCE");
        return fine;
    }
}
