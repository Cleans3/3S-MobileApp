package shelftap.server.wallet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Nightly annual fee collection (00:05 library time). A separate bean so every {@link FeeService#chargeIfDue} call goes through
 * the transactional proxy: called on {@code this} inside FeeService it ran without a transaction, and the row lock
 * ({@code lockById}) failed for every member.
 */
@Component
class AnnualFeeJob {
    private static final Logger log = LoggerFactory.getLogger(AnnualFeeJob.class);

    private final FeeService fees;

    AnnualFeeJob(FeeService fees) {
        this.fees = fees;
    }

    @Scheduled(cron = "0 5 0 * * *", zone = "${shelftap.library-zone:Asia/Ho_Chi_Minh}")
    void chargeAllDue() {
        for (UUID memberId : fees.idsWithFeeDue()) {
            try {
                fees.chargeIfDue(memberId); // one transaction per member
            } catch (RuntimeException e) {
                log.warn("Failed nightly annual fee check for member {}: {}", memberId, e.getMessage());
            }
        }
    }
}
