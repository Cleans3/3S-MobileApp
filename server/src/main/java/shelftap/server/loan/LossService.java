package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import shelftap.server.account.AccountMails;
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
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Lost and damaged books (API.md). The member or the maintenance run only reports; a librarian decides; the loan closes through
 * {@link LoanService#close}, so a decision is a return with a different end.
 */
@Service
public class LossService {
    public enum Kind { LOST, DAMAGED }

    public enum Outcome { LOST, DAMAGED_MAJOR, DAMAGED_MINOR, DISMISS }

    public static final long MAX_CHARGE_VND = 10_000_000;

    /** `ResolveResult` of API.md. */
    public record ResolveResult(TicketViews.Ticket ticket, LoanViews.FineDto charge, LoanViews.FineDto overdueFine, boolean held,
                                LoanViews.HeldFor heldFor) {
    }

    /** What finding a copy again gave back: the unpaid charge that was deleted, or the paid one put on the balance. */
    public record Settled(long voidedVnd, long refundedVnd) {
    }

    private record LastLoan(UUID id, UUID memberId, boolean lost) {
    }

    private final LoanService loanService;
    private final LossStore losses;
    private final LoanRepository loans;
    private final FineRepository fines;
    private final CopyRepository copies;
    private final MemberRepository members;
    private final TicketViews tickets;
    private final LoanViews views;
    private final WalletService wallet;
    private final Retention retention;
    private final AccountMails mails;
    private final AuditService audit;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final ShelfTapProperties.Loan policy;

    LossService(LoanService loanService, LossStore losses, LoanRepository loans, FineRepository fines, CopyRepository copies,
                MemberRepository members, TicketViews tickets, LoanViews views, WalletService wallet, Retention retention,
                AccountMails mails, AuditService audit, JdbcClient jdbc, Clock clock, ShelfTapProperties props) {
        this.loanService = loanService;
        this.losses = losses;
        this.loans = loans;
        this.fines = fines;
        this.copies = copies;
        this.members = members;
        this.tickets = tickets;
        this.views = views;
        this.wallet = wallet;
        this.retention = retention;
        this.mails = mails;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
        this.policy = props.loan();
    }

    /** The member says their own open loan is lost or damaged. */
    @Transactional(noRollbackFor = ApiException.class) // a denial commits its audit row
    public void report(UUID memberId, UUID loanId, Kind kind) {
        lockOwnOpenLoan(memberId, loanId, "LOAN_REPORT");
        if (losses.open(loanId).isPresent()) {
            throw deny("LOAN_REPORT", loanId, ErrorCode.CONFLICT, "this book is already reported");
        }
        losses.add(loanId, kind.name(), clock.instant());
        audit.log("LOAN_REPORT", loanId.toString(), "OK");
    }

    /** The member found the book. A report the server opened stays for the desk. */
    @Transactional(noRollbackFor = ApiException.class)
    public void withdraw(UUID memberId, UUID loanId) {
        lockOwnOpenLoan(memberId, loanId, "LOAN_REPORT_WITHDRAW");
        LossStore.Report report = losses.open(loanId)
                .orElseThrow(() -> deny("LOAN_REPORT_WITHDRAW", loanId, ErrorCode.NOT_FOUND, "no report on this loan"));
        if (!"MEMBER".equals(report.source())) {
            throw deny("LOAN_REPORT_WITHDRAW", loanId, ErrorCode.CONFLICT, "the library desk has to look at this one");
        }
        losses.close(loanId, clock.instant());
        audit.log("LOAN_REPORT_WITHDRAW", loanId.toString(), "OK");
    }

    private void lockOwnOpenLoan(UUID memberId, UUID loanId, String action) {
        loans.lockById(loanId).filter(l -> memberId.equals(l.memberId) && l.returnedAt == null)
                .orElseThrow(() -> deny(action, loanId, ErrorCode.NOT_FOUND, "loan not found"));
    }

    /**
     * The librarian's decision on a borrowed ticket, reported or not. Same lock order as a return (copy, then loan), so of two
     * desks the second sees the loan closed and gets CONFLICT: one charge, whatever happens.
     */
    @Transactional
    public ResolveResult resolve(UUID ticketId, Outcome outcome, Long chargeVnd) {
        boolean dismiss = outcome == Outcome.DISMISS;
        if (!dismiss && chargeVnd != null && (chargeVnd < 0 || chargeVnd > MAX_CHARGE_VND)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "chargeVnd: 0 to " + MAX_CHARGE_VND);
        }
        UUID loanId = jdbc.sql("select loan_id from ticket where id = :id").param("id", ticketId)
                .query((rs, n) -> Optional.ofNullable(rs.getObject("loan_id", UUID.class))).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "ticket not found"))
                .orElseThrow(() -> new ApiException(ErrorCode.CONFLICT, "this ticket has no book out"));
        UUID copyId = jdbc.sql("select copy_id from loan where id = :id").param("id", loanId).query(UUID.class).single();
        Copy copy = copies.lockById(copyId).orElseThrow();
        Loan loan = loans.lockById(loanId).orElseThrow();
        if (loan.returnedAt != null) {
            throw new ApiException(ErrorCode.CONFLICT, "this loan is already closed");
        }
        Instant now = clock.instant();
        LossStore.Report report = losses.open(loanId).orElse(null);
        Member member = members.findById(loan.memberId).orElseThrow();
        LoanService.Closed closed = new LoanService.Closed(null, null);
        if (dismiss) {
            losses.close(loanId, now);
        } else {
            long price = policy.replacementVnd(jdbc.sql("select t.replacement_price_vnd from title t join copy c on c.title_id = t.id "
                            + "where c.id = :id").param("id", copyId)
                    .query((rs, n) -> Optional.ofNullable(rs.getObject(1, Integer.class))).single().orElse(null));
            long amount = chargeVnd != null ? chargeVnd : outcome == Outcome.DAMAGED_MINOR ? policy.minorDamageVnd(price) : price;
            // The member who said the book is lost stops paying late days from that moment.
            Instant overdueUntil = outcome == Outcome.LOST && report != null && "MEMBER".equals(report.source()) ? report.reportedAt() : now;
            if (outcome == Outcome.LOST) {
                copy.status = Copy.Status.LOST;
                copy.holdsShelfAt = null;
                loan.lost = true;
            } else if (outcome == Outcome.DAMAGED_MAJOR) {
                copy.status = Copy.Status.WITHDRAWN;
                copy.holdsShelfAt = null;
            }
            closed = loanService.close(loan, overdueUntil, outcome == Outcome.LOST ? Fine.Kind.LOST : Fine.Kind.DAMAGED, amount);
        }
        audit.log("TICKET_RESOLVE", ticketId.toString(), outcome.name());
        loans.flush(); // the views below are SQL
        LoanViews.FineDto charge = closed.charge() == null ? null : LoanViews.FineDto.of(closed.charge());
        LoanViews.FineDto overdue = closed.overdue() == null ? null : LoanViews.FineDto.of(closed.overdue());
        if (!dismiss || report != null) {
            mailAfterCommit(member, outcome, charge == null ? 0 : charge.amountVnd(), overdue == null ? 0 : overdue.amountVnd());
        }
        LoanViews.HeldFor heldFor = views.heldFor(copyId).orElse(null);
        return new ResolveResult(tickets.ofLoan(loanId), charge, overdue, heldFor != null, heldFor);
    }

    /** After the commit: no row lock waits for the mail provider, and a mail that fails ({@code Mailer} never throws) undoes nothing. */
    private void mailAfterCommit(Member member, Outcome outcome, long chargeVnd, long overdueVnd) {
        String email = member.email;
        String name = member.fullName;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                mails.lossDecision(email, name, outcome.name(), chargeVnd, overdueVnd);
            }
        });
    }

    /**
     * Locks the member behind the copy's lost loan, if there still is one. Call it before locking the copy: the order of a
     * checkout (member, then copy), and the order every payment keeps (member, then fine).
     */
    @Transactional
    public void lockLostBorrower(UUID copyId) {
        lastLoan(copyId).filter(l -> l.lost() && l.memberId() != null).ifPresent(l -> wallet.lock(l.memberId()));
    }

    /**
     * The copy turned up: an unpaid LOST charge goes away, a paid one goes back to the balance, once. Only while the loan that
     * lost it still names its member; after that nothing leads from the copy to anyone. The caller holds
     * {@link #lockLostBorrower} and the copy's row lock.
     */
    @Transactional
    public Settled settleFound(UUID copyId) {
        audit.log("COPY_FOUND", copyId.toString(), "OK");
        LastLoan loan = lastLoan(copyId).filter(l -> l.lost() && l.memberId() != null).orElse(null);
        if (loan == null) {
            return new Settled(0, 0);
        }
        // The id by SQL, so the locking read is the first load of the row and sees a payment that just committed.
        Fine fine = jdbc.sql("select id from fine where loan_id = :loan and kind = 'LOST'").param("loan", loan.id())
                .query(UUID.class).optional().flatMap(fines::lockById).orElse(null);
        if (fine == null) {
            return new Settled(0, 0);
        }
        Settled settled = new Settled(0, 0);
        if (fine.paidAt == null) {
            fines.delete(fine);
            settled = new Settled(fine.amountVnd, 0);
        } else if (!jdbc.sql("select exists (select 1 from wallet_tx where kind = 'CHARGE_REFUND' and ref_id = :fine)")
                .param("fine", fine.id).query(Boolean.class).single()) {
            wallet.credit(loan.memberId(), fine.amountVnd, WalletTx.Kind.CHARGE_REFUND, fine.id);
            settled = new Settled(0, fine.amountVnd);
        }
        if (!members.findById(loan.memberId()).orElseThrow().historyEnabled) {
            fines.flush();
            retention.anonymise(loan.memberId(), clock.instant()); // nothing is owed on the loan any more: it may lose its member now
        }
        return settled;
    }

    /** The copy's newest loan; only that one can be the reason the copy is lost now. */
    private Optional<LastLoan> lastLoan(UUID copyId) {
        return jdbc.sql("select id, member_id, lost from loan where copy_id = :copy order by out_at desc, returned_at desc nulls first limit 1")
                .param("copy", copyId)
                .query((rs, n) -> new LastLoan(rs.getObject("id", UUID.class), rs.getObject("member_id", UUID.class), rs.getBoolean("lost")))
                .optional();
    }

    private ApiException deny(String action, UUID loanId, ErrorCode code, String detail) {
        audit.log(action, loanId.toString(), "DENIED_" + code);
        return new ApiException(code, detail);
    }
}
