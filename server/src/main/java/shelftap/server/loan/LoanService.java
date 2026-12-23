package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Circulation. The server decides every loan: the phone only sends a tag ID. Checks run before any write,
 * so a denial (which commits its audit row) leaves nothing else behind.
 */
@Service
public class LoanService {
    private static final Pattern TAG_ID = Pattern.compile("[0-9A-F]{14}|[0-9A-F]{16}");

    private final MemberRepository members;
    private final CopyRepository copies;
    private final LoanRepository loans;
    private final FineRepository fines;
    private final ReservationRepository reservations;
    private final ReservationService reservationService;
    private final Retention retention;
    private final JdbcClient jdbc;
    private final AuditService audit;
    private final Clock clock;
    private final shelftap.server.config.LibraryCalendar calendar;
    private final ShelfTapProperties.Loan policy;
    private final ShelfTapProperties.Fees fees;

    LoanService(MemberRepository members, CopyRepository copies, LoanRepository loans, FineRepository fines,
                ReservationRepository reservations, ReservationService reservationService, Retention retention, JdbcClient jdbc, AuditService audit,
                Clock clock, ShelfTapProperties props, shelftap.server.config.LibraryCalendar calendar) {
        this.calendar = calendar;
        this.members = members;
        this.copies = copies;
        this.loans = loans;
        this.fines = fines;
        this.reservations = reservations;
        this.reservationService = reservationService;
        this.retention = retention;
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
        this.policy = props.loan();
        this.fees = props.fees();
    }

    /**
     * Self-checkout. Locks the member row, then the copy row (always in that order, so no deadlock): the limit
     * check cannot be raced by two taps of one member, and two taps on one tag cannot both win.
     */
    @Transactional(noRollbackFor = ApiException.class) // the call below bypasses the proxy, so this overload needs its own
    public UUID checkout(UUID memberId, String tagId) {
        return checkout(memberId, tagId, null);
    }

    /**
     * `idempotencyKey` (may be null): a retry with the same key and tag by the same member returns the loan the first call made.
     * The member row is locked first, so two concurrent calls with one key run one after the other.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public UUID checkout(UUID memberId, String tagId, String idempotencyKey) {
        if (!TAG_ID.matcher(tagId).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "tagId must be 14 or 16 uppercase hex characters");
        }
        Member member = members.lockById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        if (idempotencyKey != null) {
            var earlier = jdbc.sql("select tag_id, loan_id from idempotency_key where member_id = :m and key = :k")
                    .param("m", memberId).param("k", idempotencyKey).query((rs, n) -> new String[]{rs.getString("tag_id"), rs.getString("loan_id")}).optional();
            if (earlier.isPresent()) {
                if (!earlier.get()[0].equals(tagId)) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Idempotency-Key was used for another tag");
                }
                return UUID.fromString(earlier.get()[1]);
            }
        }
        Copy copy = copies.lockByTagId(tagId).orElseThrow(() -> deny("LOAN_OUT", tagId, ErrorCode.NOT_FOUND, "no book with this tag"));
        Loan open = loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id).orElse(null);
        if (open != null && memberId.equals(open.memberId)) {
            throw deny("LOAN_OUT", tagId, ErrorCode.ALREADY_BORROWED_BY_YOU, "this copy is already on loan to you");
        }
        if (copy.status != Copy.Status.LENDABLE || open != null) {
            throw deny("LOAN_OUT", tagId, ErrorCode.COPY_NOT_AVAILABLE, "this copy is not available");
        }
        if (member.status != Member.Status.ACTIVE) {
            throw deny("LOAN_OUT", tagId, ErrorCode.FORBIDDEN, "membership suspended");
        }
        if (!member.identityVerified) {
            throw deny("LOAN_OUT", tagId, ErrorCode.IDENTITY_NOT_VERIFIED, "the library desk must verify your identity first");
        }
        if (member.feePaidUntil != null && member.feePaidUntil.isBefore(calendar.today())
                && fees.annualFor(member.memberType) > 0) {
            throw deny("LOAN_OUT", tagId, ErrorCode.MEMBERSHIP_FEE_DUE, "annual fee is due; top up your wallet");
        }
        if (fines.existsByMemberIdAndPaidAtIsNull(memberId)) {
            throw deny("LOAN_OUT", tagId, ErrorCode.UNPAID_FINE, "pay your fine at the desk first");
        }
        // The fine of an overdue book is only recorded when it comes back, so the unpaid-fine check above does not see it yet.
        if (loans.existsByMemberIdAndReturnedAtIsNullAndDueAtBefore(memberId, clock.instant())) {
            throw deny("LOAN_OUT", tagId, ErrorCode.OVERDUE_LOAN, "return your overdue book first");
        }
        if (loans.countByMemberIdAndReturnedAtIsNull(memberId) >= policy.maxLoans()) {
            throw deny("LOAN_OUT", tagId, ErrorCode.LOAN_LIMIT_REACHED, "you have reached the loan limit");
        }
        // A copy held from the shelf for someone else, taken off the shelf by this member: the hold moves to another free copy if there is one.
        reservationService.swapShelfHold(copy, memberId);
        Reservation held = reservations.findByHeldCopyIdAndStatus(copy.id, Reservation.Status.READY).orElse(null);
        if (held != null && !held.memberId.equals(memberId)) {
            throw deny("LOAN_OUT", tagId, ErrorCode.RESERVED_BY_OTHER, "this copy is held for another member");
        }

        Instant now = clock.instant();
        Loan loan = new Loan();
        loan.copyId = copy.id;
        loan.memberId = memberId;
        loan.outAt = now;
        loan.dueAt = now.plus(Duration.ofDays(policy.days()));
        loans.save(loan);

        Reservation own = held != null ? held
                : reservations.findFirstByTitleIdAndMemberIdAndStatus(copy.titleId, memberId, Reservation.Status.WAITING).orElse(null);
        if (own == null) {
            // Borrowing another copy of a title whose copy is being held for this member: the reservation is served, and the held copy goes on.
            own = reservations.findFirstByTitleIdAndMemberIdAndStatus(copy.titleId, memberId, Reservation.Status.READY).orElse(null);
        }
        if (own != null) {
            UUID freedCopy = own.heldCopyId != null && !own.heldCopyId.equals(copy.id) ? own.heldCopyId : null;
            own.status = Reservation.Status.FULFILLED;
            own.heldCopyId = null;
            reservations.save(own);
            if (freedCopy != null) {
                copies.findById(freedCopy).ifPresent(reservationService::promoteNext);
            }
        }
        if (idempotencyKey != null) {
            loans.flush(); // the key row points at the loan: it has to be in the database first
            jdbc.sql("insert into idempotency_key (member_id, key, tag_id, loan_id, created_at) values (:m, :k, :t, :l, :at)")
                    .param("m", memberId).param("k", idempotencyKey).param("t", tagId).param("l", loan.id)
                    .param("at", LoanViews.odt(now)).update();
        }
        audit.log("LOAN_OUT", loan.id.toString(), "OK");
        return loan.id;
    }

    /** Whole days from `dueAt` to `at`, a started day counting as one; 0 when `at` is not past `dueAt`. The return's fine and the estimate (LoanViews) use it. */
    static long overdueDays(Instant dueAt, Instant at) {
        return at.isAfter(dueAt) ? (Duration.between(dueAt, at).toSeconds() + 86_399) / 86_400 : 0;
    }

    /** One renewal if the loan is still out, not overdue, and nobody else is waiting for the title. */
    @Transactional(noRollbackFor = ApiException.class)
    public UUID renew(UUID memberId, UUID loanId) {
        Loan loan = loans.lockById(loanId).filter(l -> memberId.equals(l.memberId))
                .orElseThrow(() -> deny("LOAN_RENEW", loanId.toString(), ErrorCode.NOT_FOUND, "loan not found"));
        Member member = members.findById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        Instant now = clock.instant();
        String refusal = null;
        if (loan.returnedAt != null) {
            refusal = "this loan is already returned";
        } else if (member.status != Member.Status.ACTIVE) {
            refusal = "membership suspended";
        } else if (loan.renewals >= policy.maxRenewals()) {
            refusal = "no renewals left";
        } else if (now.isAfter(loan.dueAt)) {
            refusal = "overdue loans cannot be renewed";
        } else if (reservations.othersOpen(copies.findById(loan.copyId).orElseThrow().titleId, memberId)) {
            refusal = "another member is waiting for this title";
        }
        if (refusal != null) {
            throw deny("LOAN_RENEW", loanId.toString(), ErrorCode.RENEWAL_NOT_ALLOWED, refusal);
        }
        loan.dueAt = loan.dueAt.plus(Duration.ofDays(policy.days()));
        loan.renewals++;
        loans.save(loan);
        audit.log("LOAN_RENEW", loanId.toString(), "OK");
        return loan.id;
    }

    /**
     * Desk or kiosk check-in. Charges the overdue fine, hands the copy to the oldest waiting reservation,
     * and drops the member link at once if history is off.
     */
    @Transactional
    public void checkIn(UUID loanId) {
        Loan loan = loans.lockById(loanId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "loan not found"));
        if (loan.returnedAt != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "loan already returned");
        }
        Instant now = clock.instant();
        loan.returnedAt = now;
        boolean fined = false;
        if (now.isAfter(loan.dueAt)) {
            long overdueDays = overdueDays(loan.dueAt, now);
            Fine fine = new Fine();
            fine.loanId = loan.id;
            fine.memberId = loan.memberId;
            fine.amountVnd = Math.toIntExact(overdueDays * policy.finePerDayVnd());
            fine.assessedAt = now;
            fines.save(fine);
            fined = true;
        }
        UUID memberId = loan.memberId;
        if (!fined && !members.findById(memberId).orElseThrow().historyEnabled) {
            loan.memberId = null;
            retention.scrubAuditOf(loan.id);
        }
        loans.save(loan);
        reservationService.promoteNext(copies.findById(loan.copyId).orElseThrow());
        audit.logOrSystem("LOAN_RETURN", loanId.toString(), fined ? "OK_FINED" : "OK");
    }

    public record ReturnedLoan(UUID loanId, Fine fine) {
    }

    /**
     * Finds the open loan for a book tag and returns it through {@link #checkIn(UUID)}.
     * When {@code onlyMemberIdOrNull} is non-null, a loan owned by someone else answers 404 (IDOR protection).
     */
    @Transactional(noRollbackFor = ApiException.class)
    public ReturnedLoan returnByTag(String tagId, UUID onlyMemberIdOrNull) {
        if (tagId == null || !TAG_ID.matcher(tagId).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "tagId must be 14 or 16 uppercase hex characters");
        }
        Copy copy = copies.lockByTagId(tagId)
                .orElseThrow(() -> deny("LOAN_RETURN", tagId, ErrorCode.NOT_FOUND, "no open loan for this tag"));
        Loan loan = loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id)
                .filter(l -> onlyMemberIdOrNull == null || onlyMemberIdOrNull.equals(l.memberId))
                .orElseThrow(() -> deny("LOAN_RETURN", tagId, ErrorCode.NOT_FOUND, "no open loan for this tag"));
        checkIn(loan.id);
        Fine fine = fines.findByLoanId(loan.id).orElse(null);
        return new ReturnedLoan(loan.id, fine);
    }

    private ApiException deny(String action, String target, ErrorCode code, String detail) {
        audit.log(action, target, "DENIED_" + code);
        return new ApiException(code, detail);
    }
}
