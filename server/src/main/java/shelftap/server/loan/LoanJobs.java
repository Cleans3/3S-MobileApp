package shelftap.server.loan;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The clock-driven ticket rules of SPEC.md §6.3: uncollected requests lapse, long-overdue books become lost. */
@Component
class LoanJobs {
    private final LoanService loans;

    LoanJobs(LoanService loans) {
        this.loans = loans;
    }

    @Scheduled(fixedDelayString = "${shelftap.ticket-interval:PT1M}", initialDelayString = "PT1M")
    void run() {
        loans.expirePending();
        loans.markLost();
    }
}
