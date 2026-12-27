package shelftap.server.loan;

import com.fasterxml.jackson.annotation.JsonIgnore;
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
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
    private final TicketStore tickets;
    private final LossStore losses;
    private final Clock clock;
    private final shelftap.server.config.LibraryCalendar calendar;
    private final ShelfTapProperties.Loan policy;
    private final ShelfTapProperties.Fees fees;

    LoanService(MemberRepository members, CopyRepository copies, LoanRepository loans, FineRepository fines,
                ReservationRepository reservations, ReservationService reservationService, Retention retention, JdbcClient jdbc, AuditService audit,
                Clock clock, ShelfTapProperties props, shelftap.server.config.LibraryCalendar calendar, TicketStore tickets, LossStore losses) {
        this.tickets = tickets;
        this.losses = losses;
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

    /** One reason a loan is refused (`Problem` of API.md). {@code detail} is the text of the refusal, not part of the answer. */
    public record Problem(ErrorCode code, Long amountVnd, Integer count, Integer limit, LocalDate until, @JsonIgnore String detail) {
        static Problem of(ErrorCode code, String detail) {
            return new Problem(code, null, null, null, null, detail);
        }
    }

    /** Desk checkout by tag. */
    @Transactional(noRollbackFor = ApiException.class) // a denial commits its audit row
    public UUID checkout(UUID memberId, String tagId) {
        return checkoutByTag(memberId, tagId, null, "DESK");
    }

    /**
     * Self-checkout (phone, kiosk). `idempotencyKey` (may be null): a retry with the same key and tag by the same member returns the
     * loan the first call made. The member row is locked first, so two concurrent calls with one key run one after the other.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public UUID checkout(UUID memberId, String tagId, String idempotencyKey) {
        return checkoutByTag(memberId, tagId, idempotencyKey, "SELF");
    }

    /**
     * Desk checkout of a copy picked from the catalog, with or without a tag. `dueDate` null = the normal loan period;
     * `reservationId` (may be null) is the reservation the staff is handing over.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public UUID checkoutAtDesk(UUID memberId, UUID copyId, LocalDate dueDate, UUID reservationId) {
        dueDateProblem(dueDate).ifPresent(p -> {
            throw new ApiException(p.code(), p.detail());
        });
        Member member = lockMember(memberId);
        Copy copy = copies.lockById(copyId)
                .orElseThrow(() -> deny("LOAN_OUT", copyId.toString(), ErrorCode.NOT_FOUND, "copy not found"));
        return lend(member, copy, copyId.toString(), "DESK", dueDate, reservationId);
    }

    /**
     * Locks the member row, then the copy row (always in that order, so no deadlock): the limit check cannot be raced by two taps
     * of one member, and two taps on one tag cannot both win.
     */
    private UUID checkoutByTag(UUID memberId, String tagId, String idempotencyKey, String source) {
        if (!TAG_ID.matcher(tagId).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "tagId must be 14 or 16 uppercase hex characters");
        }
        Member member = lockMember(memberId);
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
        UUID loanId = lend(member, copy, tagId, source, null, null);
        if (idempotencyKey != null) {
            loans.flush(); // the key row points at the loan: it has to be in the database first
            jdbc.sql("insert into idempotency_key (member_id, key, tag_id, loan_id, created_at) values (:m, :k, :t, :l, :at)")
                    .param("m", memberId).param("k", idempotencyKey).param("t", tagId).param("l", loanId)
                    .param("at", LoanViews.odt(clock.instant())).update();
        }
        return loanId;
    }

    private Member lockMember(UUID memberId) {
        return members.lockById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
    }

    /** The copy's own reason against lending it to this member ({@code memberId} null: to anybody). */
    Optional<Problem> copyProblem(Copy copy, UUID memberId) {
        Loan open = loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id).orElse(null);
        if (open != null && memberId != null && memberId.equals(open.memberId)) {
            return Optional.of(Problem.of(ErrorCode.ALREADY_BORROWED_BY_YOU, "this copy is already on loan to you"));
        }
        if (copy.status != Copy.Status.LENDABLE || open != null) {
            return Optional.of(Problem.of(ErrorCode.COPY_NOT_AVAILABLE, "this copy is not available"));
        }
        return Optional.empty();
    }

    /** Every reason against lending anything to this member, in the order a checkout names them. */
    List<Problem> memberProblems(Member member) {
        List<Problem> problems = new ArrayList<>();
        if (member.status != Member.Status.ACTIVE) {
            problems.add(Problem.of(ErrorCode.FORBIDDEN, "membership suspended"));
        }
        if (!member.identityVerified) {
            problems.add(Problem.of(ErrorCode.IDENTITY_NOT_VERIFIED, "the library desk must verify your identity first"));
        }
        long fee = fees.annualFor(member);
        if (member.feePaidUntil != null && member.feePaidUntil.isBefore(calendar.today()) && fee > 0) {
            problems.add(new Problem(ErrorCode.MEMBERSHIP_FEE_DUE, fee, null, null, member.feePaidUntil,
                    "annual fee is due; top up your wallet"));
        }
        if (fines.existsByMemberIdAndPaidAtIsNull(member.id)) {
            long owed = fines.findByMemberIdOrderByAssessedAtDesc(member.id).stream().filter(f -> f.paidAt == null).mapToLong(f -> f.amountVnd).sum();
            problems.add(new Problem(ErrorCode.UNPAID_FINE, owed, null, null, null, "pay your fine at the desk first"));
        }
        // The fine of an overdue book is only recorded when it comes back, so the unpaid-fine check above does not see it yet.
        if (loans.existsByMemberIdAndReturnedAtIsNullAndDueAtBefore(member.id, clock.instant())) {
            List<Loan> late = loans.findByMemberIdAndReturnedAtIsNullAndDueAtBeforeOrderByDueAt(member.id, clock.instant());
            problems.add(new Problem(ErrorCode.OVERDUE_LOAN, null, late.size(), null,
                    late.isEmpty() ? null : calendar.dateOf(late.getFirst().dueAt), "return your overdue book first"));
        }
        long out = loans.countByMemberIdAndReturnedAtIsNull(member.id);
        if (out >= policy.maxLoans()) {
            problems.add(new Problem(ErrorCode.LOAN_LIMIT_REACHED, null, Math.toIntExact(out), policy.maxLoans(), null,
                    "you have reached the loan limit"));
        }
        return problems;
    }

    /** A copy held for someone else that cannot be swapped away (hold swap, SPEC.md §6.3). */
    Optional<Problem> heldProblem(Copy copy, UUID memberId) {
        return reservationService.blockingHold(copy, memberId).map(until ->
                new Problem(ErrorCode.RESERVED_BY_OTHER, null, null, null, calendar.dateOf(until), "this copy is held for another member"));
    }

    /** A chosen due date runs from tomorrow to today + the loan period, in the library's calendar. */
    Optional<Problem> dueDateProblem(LocalDate dueDate) {
        if (dueDate == null) {
            return Optional.empty();
        }
        LocalDate today = calendar.today();
        LocalDate latest = today.plusDays(policy.days());
        if (dueDate.isAfter(today) && !dueDate.isAfter(latest)) {
            return Optional.empty();
        }
        return Optional.of(new Problem(ErrorCode.VALIDATION_FAILED, null, null, policy.days(), latest,
                "dueDate must be after today and at most " + latest));
    }

    /** The one checkout: every caller has locked the member and the copy. */
    private UUID lend(Member member, Copy copy, String auditTarget, String source, LocalDate dueDate, UUID reservationId) {
        UUID memberId = member.id;
        copyProblem(copy, memberId)
                .or(() -> memberProblems(member).stream().findFirst())
                .or(() -> heldProblem(copy, memberId))
                .ifPresent(p -> {
                    throw deny("LOAN_OUT", auditTarget, p.code(), p.detail());
                });
        // A copy held from the shelf for someone else, taken off the shelf by this member: the hold moves to another free copy.
        reservationService.swapShelfHold(copy, memberId);
        Reservation held = reservations.findByHeldCopyIdAndStatus(copy.id, Reservation.Status.READY).orElse(null);
        if (held != null && !held.memberId.equals(memberId)) { // the last free copy went while this ran
            throw deny("LOAN_OUT", auditTarget, ErrorCode.RESERVED_BY_OTHER, "this copy is held for another member");
        }

        Instant now = clock.instant();
        if (copy.holdsShelfAt != null) {
            copy.holdsShelfAt = null;
            copies.save(copy);
        }
        Loan loan = new Loan();
        loan.copyId = copy.id;
        loan.memberId = memberId;
        loan.outAt = now;
        loan.dueAt = now.plus(Duration.ofDays(dueDate == null ? policy.days() : ChronoUnit.DAYS.between(calendar.today(), dueDate)));
        loans.save(loan);

        Reservation own = held;
        if (own == null && reservationId != null) {
            own = reservations.lockById(reservationId).filter(r -> r.isOpen() && r.memberId.equals(memberId)).orElse(null);
        }
        if (own == null) {
            own = reservations.findFirstByTitleIdAndMemberIdAndStatus(copy.titleId, memberId, Reservation.Status.WAITING)
                    // Borrowing another copy of a title whose copy is held for this member: the reservation is served, the held copy goes on.
                    .or(() -> reservations.findFirstByTitleIdAndMemberIdAndStatus(copy.titleId, memberId, Reservation.Status.READY))
                    .orElse(null);
        }
        if (own != null) {
            UUID freedCopy = own.heldCopyId != null && !own.heldCopyId.equals(copy.id) ? own.heldCopyId : null;
            own.status = Reservation.Status.FULFILLED;
            own.heldCopyId = null;
            // Flush release before promoteNext so the partial unique index never sees two READY rows for the same copy.
            reservations.saveAndFlush(own);
            if (freedCopy != null) {
                copies.findById(freedCopy).ifPresent(reservationService::promoteNext);
            }
        }
        loans.flush(); // the ticket row is SQL and points at the loan
        if (own == null || !tickets.serve(own.id, loan.id)) {
            tickets.open(source, copy.titleId, null, loan.id, now);
        }
        if (own != null) {
            reservationService.forgetIfHistoryOff(own); // after its ticket moved to the loan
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
        } else if (losses.open(loanId).isPresent()) {
            refusal = "this book is reported lost or damaged";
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
        close(loan, clock.instant(), null, 0);
    }

    /** The fines a closing loan leaves; either may be null. */
    record Closed(Fine overdue, Fine charge) {
    }

    /**
     * The one way a loan ends, a return or the desk's lost or damaged decision. The caller has locked the loan (and set the copy's
     * new status, if any). Overdue days count up to {@code overdueUntil}; {@code chargeVnd} above 0 records a fine of
     * {@code chargeKind}. A loan with a fine keeps its member.
     */
    Closed close(Loan loan, Instant overdueUntil, Fine.Kind chargeKind, long chargeVnd) {
        Instant now = clock.instant();
        loan.returnedAt = now;
        Fine overdue = overdueUntil.isAfter(loan.dueAt)
                ? fine(loan, Fine.Kind.OVERDUE, overdueDays(loan.dueAt, overdueUntil) * policy.finePerDayVnd(), now) : null;
        Fine charge = chargeVnd > 0 ? fine(loan, chargeKind, chargeVnd, now) : null;
        boolean fined = overdue != null || charge != null;
        UUID memberId = loan.memberId;
        if (!fined && !members.findById(memberId).orElseThrow().historyEnabled) {
            loan.memberId = null;
            retention.scrubAuditOf(loan.id);
            tickets.forgetReservationTime(loan.id);
        }
        loans.save(loan);
        losses.close(loan.id, now);
        reservationService.promoteNext(copies.findById(loan.copyId).orElseThrow());
        audit.logOrSystem("LOAN_RETURN", loan.id.toString(), fined ? "OK_FINED" : "OK");
        return new Closed(overdue, charge);
    }

    private Fine fine(Loan loan, Fine.Kind kind, long amountVnd, Instant at) {
        Fine fine = new Fine();
        fine.loanId = loan.id;
        fine.memberId = loan.memberId;
        fine.kind = kind;
        fine.amountVnd = Math.toIntExact(amountVnd);
        fine.assessedAt = at;
        fines.save(fine);
        return fine;
    }

    public record ReturnedLoan(UUID loanId, Fine fine) {
    }

    /** Check-in of a known loan (a ticket): CONFLICT when it is already back. Same lock order as {@link #returnByTag}. */
    @Transactional
    public ReturnedLoan returnLoan(UUID loanId) {
        UUID copyId = jdbc.sql("select copy_id from loan where id = :id").param("id", loanId).query(UUID.class).single();
        copies.lockById(copyId);
        if (loans.lockById(loanId).orElseThrow().returnedAt != null) {
            throw new ApiException(ErrorCode.CONFLICT, "this loan is already returned");
        }
        checkIn(loanId);
        loans.flush(); // the caller reads the loan and the hold it freed with SQL, in this same transaction
        return new ReturnedLoan(loanId, fines.findByLoanIdAndKind(loanId, Fine.Kind.OVERDUE).orElse(null));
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
        Fine fine = fines.findByLoanIdAndKind(loan.id, Fine.Kind.OVERDUE).orElse(null);
        return new ReturnedLoan(loan.id, fine);
    }

    /** Desk check-in by copy barcode. Never writes the barcode to the audit log. */
    @Transactional(noRollbackFor = ApiException.class)
    public ReturnedLoan returnByBarcode(String barcode) {
        String trimmed = barcode == null ? "" : barcode.strip();
        if (trimmed.isEmpty() || trimmed.length() > 40) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "barcode must be 1 to 40 characters");
        }
        Copy copy = copies.lockByBarcode(trimmed)
                .orElseThrow(() -> deny("LOAN_RETURN", "barcode", ErrorCode.NOT_FOUND, "no open loan for this barcode"));
        Loan loan = loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id)
                .orElseThrow(() -> deny("LOAN_RETURN", copy.id.toString(), ErrorCode.NOT_FOUND, "no open loan for this barcode"));
        checkIn(loan.id);
        Fine fine = fines.findByLoanIdAndKind(loan.id, Fine.Kind.OVERDUE).orElse(null);
        return new ReturnedLoan(loan.id, fine);
    }

    private ApiException deny(String action, String target, ErrorCode code, String detail) {
        audit.log(action, target, "DENIED_" + code);
        return new ApiException(code, detail);
    }
}
