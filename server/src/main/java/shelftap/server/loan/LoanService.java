package shelftap.server.loan;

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
import java.util.ArrayList;
import java.util.List;
import shelftap.server.catalog.Catalog;
import shelftap.server.wallet.WalletService;
import shelftap.server.wallet.WalletTx;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Circulation. The server decides every loan: the phone only sends a tag ID. Checks run before any write,
 * so a denial (which commits its audit row) leaves nothing else behind.
 */
@Service
public class LoanService {
    private static final Pattern TAG_ID = Pattern.compile("[0-9A-F]{16}");

    private final MemberRepository members;
    private final CopyRepository copies;
    private final LoanRepository loans;
    private final FineRepository fines;
    private final ReservationRepository reservations;
    private final ReservationService reservationService;
    private final AuditService audit;
    private final Clock clock;
    private final shelftap.server.config.LibraryCalendar calendar;
    private final ShelfTapProperties.Loan policy;
    private final ShelfTapProperties.Fees fees;
    private final WalletService wallet;
    private final Catalog catalog;
    private final PolicyService terms;

    LoanService(MemberRepository members, CopyRepository copies, LoanRepository loans, FineRepository fines,
                ReservationRepository reservations, ReservationService reservationService, AuditService audit,
                Clock clock, ShelfTapProperties props, shelftap.server.config.LibraryCalendar calendar,
                WalletService wallet, Catalog catalog, PolicyService terms) {
        this.terms = terms;
        this.wallet = wallet;
        this.catalog = catalog;
        this.calendar = calendar;
        this.members = members;
        this.copies = copies;
        this.loans = loans;
        this.fines = fines;
        this.reservations = reservations;
        this.reservationService = reservationService;
        this.audit = audit;
        this.clock = clock;
        this.policy = props.loan();
        this.fees = props.fees();
    }

    /** What a scan shows before the member confirms; {@code reason} is null when the copy can be asked for. */
    public record Offer(String tagId, String title, String barcode, long depositVnd, boolean available, ErrorCode reason) {
    }

    private record Picked(Copy copy, long depositVnd, Reservation held) {
    }

    /** Desk loan without a kiosk request: the librarian hands the book over now; the deposit is still held. */
    @Transactional(noRollbackFor = ApiException.class)
    public UUID checkout(UUID memberId, String tagId) {
        Picked picked = pick(memberId, List.of(tagId)).getFirst();
        Instant now = clock.instant();
        Loan loan = open(memberId, picked, now);
        handOver(loan, picked.copy(), now);
        return loan.id;
    }

    /**
     * Kiosk request (SPEC.md §6.3): every copy becomes a PENDING ticket and its deposit leaves the wallet. All or nothing:
     * every check runs before the first write. Locks the member row, then the copy rows in tag order (no deadlock).
     */
    @Transactional(noRollbackFor = ApiException.class)
    public List<UUID> request(UUID memberId, List<String> tagIds) {
        List<Picked> picked = pick(memberId, tagIds);
        Instant now = clock.instant();
        List<UUID> ids = new ArrayList<>();
        for (Picked p : picked) {
            Loan loan = open(memberId, p, now);
            loan.status = Loan.Status.PENDING;
            loan.expiresAt = now.plus(policy.pickupWindow());
            loans.save(loan);
            audit.log("LOAN_REQUEST", loan.id.toString(), "OK");
            ids.add(loan.id);
        }
        return ids;
    }

    /** The deposits of these copies added up, for the text the card signs. Unknown tags count nothing; {@link #request} refuses them. */
    @Transactional(readOnly = true)
    public long depositTotal(List<String> tagIds) {
        return tagIds.stream().map(copies::findByTagId).flatMap(java.util.Optional::stream)
                .mapToLong(c -> catalog.price(c.titleId).depositVnd()).sum();
    }

    @Transactional(readOnly = true)
    public Offer offer(UUID memberId, String tagId) {
        requireTag(tagId);
        Copy copy = copies.findByTagId(tagId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "no book with this tag"));
        Catalog.Price price = catalog.price(copy.titleId);
        ErrorCode reason = null;
        if (copy.status != Copy.Status.LENDABLE || loans.existsByCopyIdAndReturnedAtIsNull(copy.id)) {
            reason = ErrorCode.COPY_NOT_AVAILABLE;
        } else if (reservations.findByHeldCopyIdAndStatus(copy.id, Reservation.Status.READY)
                .filter(r -> !r.memberId.equals(memberId)).isPresent()) {
            reason = ErrorCode.RESERVED_BY_OTHER;
        }
        return new Offer(tagId, price.title(), copy.barcode, price.depositVnd(), reason == null, reason);
    }

    /** The librarian scanned a requested book: the loan starts now. */
    @Transactional(noRollbackFor = ApiException.class)
    public UUID confirm(String tagId) {
        requireTag(tagId);
        Copy copy = copies.lockByTagId(tagId).orElseThrow(() -> deny("LOAN_OUT", tagId, ErrorCode.NOT_FOUND, "no book with this tag"));
        Loan loan = loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id).filter(l -> l.status == Loan.Status.PENDING)
                .orElseThrow(() -> deny("LOAN_OUT", tagId, ErrorCode.NOT_FOUND, "no pending ticket for this book"));
        Instant now = clock.instant();
        if (loan.expiresAt.isBefore(now)) {
            close(loan, copy, now);
            throw deny("LOAN_OUT", tagId, ErrorCode.TICKET_EXPIRED, "the request has expired; the deposit was refunded");
        }
        handOver(loan, copy, now);
        return loan.id;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public void cancel(UUID loanId) {
        Loan loan = loans.lockById(loanId)
                .orElseThrow(() -> deny("LOAN_CANCEL", loanId.toString(), ErrorCode.NOT_FOUND, "loan not found"));
        if (loan.status != Loan.Status.PENDING) {
            throw deny("LOAN_CANCEL", loanId.toString(), ErrorCode.CONFLICT, "only a pending ticket can be cancelled");
        }
        close(loan, copies.findById(loan.copyId).orElseThrow(), clock.instant());
        audit.log("LOAN_CANCEL", loanId.toString(), "OK");
    }

    /** Cancels requests nobody collected within the pickup window. */
    @Transactional
    public int expirePending() {
        Instant now = clock.instant();
        List<Loan> lapsed = loans.findByStatusAndExpiresAtBefore(Loan.Status.PENDING, now);
        for (Loan loan : lapsed) {
            close(loan, copies.findById(loan.copyId).orElseThrow(), now);
            audit.logOrSystem("LOAN_CANCEL", loan.id.toString(), "EXPIRED");
        }
        return lapsed.size();
    }

    /** A book this long overdue is lost: the deposit is kept and the rest of the price is charged. */
    @Transactional
    public int markLost() {
        Instant now = clock.instant();
        List<Loan> lost = loans.findByStatusAndDueAtBefore(Loan.Status.BORROWED, now.minus(policy.lostAfter()));
        for (Loan loan : lost) {
            Copy copy = copies.findById(loan.copyId).orElseThrow();
            copy.status = Copy.Status.LOST;
            copies.save(copy);
            loan.status = Loan.Status.LOST;
            loan.returnedAt = now;
            loans.save(loan);
            charge(loan, Math.max(0, catalog.price(copy.titleId).priceVnd() - loan.depositVnd), now);
            audit.logOrSystem("LOAN_LOST", loan.id.toString(), "OK");
        }
        return lost.size();
    }

    private void requireTag(String tagId) {
        if (tagId == null || !TAG_ID.matcher(tagId).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "tagId must be 16 uppercase hex characters");
        }
    }

    private List<Picked> pick(UUID memberId, List<String> tagIds) {
        tagIds.forEach(this::requireTag);
        if (tagIds.isEmpty() || tagIds.stream().distinct().count() != tagIds.size()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "scan each book once");
        }
        Member member = members.lockById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        List<Picked> picked = new ArrayList<>();
        long total = 0;
        for (String tagId : tagIds.stream().sorted().toList()) {
            Copy copy = copies.lockByTagId(tagId).orElseThrow(() -> deny("LOAN_OUT", tagId, ErrorCode.NOT_FOUND, "no book with this tag"));
            if (copy.status != Copy.Status.LENDABLE || loans.existsByCopyIdAndReturnedAtIsNull(copy.id)) {
                throw deny("LOAN_OUT", tagId, ErrorCode.COPY_NOT_AVAILABLE, "this copy is not available");
            }
            Reservation held = reservations.findByHeldCopyIdAndStatus(copy.id, Reservation.Status.READY).orElse(null);
            if (held != null && !held.memberId.equals(memberId)) {
                throw deny("LOAN_OUT", tagId, ErrorCode.RESERVED_BY_OTHER, "this copy is held for another member");
            }
            long deposit = catalog.price(copy.titleId).depositVnd();
            total += deposit;
            picked.add(new Picked(copy, deposit, held));
        }
        String first = tagIds.getFirst();
        if (member.status != Member.Status.ACTIVE) {
            throw deny("LOAN_OUT", first, ErrorCode.FORBIDDEN, "membership suspended");
        }
        if (member.feePaidUntil != null && member.feePaidUntil.isBefore(calendar.today())
                && fees.annualFor(member.memberType) > 0) {
            throw deny("LOAN_OUT", first, ErrorCode.MEMBERSHIP_FEE_DUE, "annual fee is due; top up your wallet");
        }
        if (fines.existsByMemberIdAndPaidAtIsNull(memberId)) {
            throw deny("LOAN_OUT", first, ErrorCode.UNPAID_FINE, "pay your fine at the desk first");
        }
        if (loans.countByMemberIdAndReturnedAtIsNull(memberId) + picked.size() > terms.current().maxLoans()) {
            throw deny("LOAN_OUT", first, ErrorCode.LOAN_LIMIT_REACHED, "you have reached the loan limit");
        }
        if (member.balanceVnd < total) {
            throw deny("LOAN_OUT", first, ErrorCode.INSUFFICIENT_BALANCE, "not enough money for the deposit");
        }
        return picked;
    }

    private Loan open(UUID memberId, Picked picked, Instant now) {
        Loan loan = new Loan();
        loan.copyId = picked.copy().id;
        loan.memberId = memberId;
        loan.outAt = now;
        loan.dueAt = now.plus(Duration.ofDays(terms.current().days()));
        loan.depositVnd = picked.depositVnd();
        loans.save(loan);
        if (loan.depositVnd > 0) {
            wallet.debit(memberId, loan.depositVnd, WalletTx.Kind.DEPOSIT_HOLD, loan.id);
        }
        return loan;
    }

    private void handOver(Loan loan, Copy copy, Instant now) {
        loan.status = Loan.Status.BORROWED;
        loan.outAt = now;
        loan.dueAt = now.plus(Duration.ofDays(terms.current().days()));
        loan.expiresAt = null;
        loans.save(loan);
        Reservation own = reservations.findByHeldCopyIdAndStatus(copy.id, Reservation.Status.READY)
                .filter(r -> r.memberId.equals(loan.memberId))
                .or(() -> reservations.findFirstByTitleIdAndMemberIdAndStatus(copy.titleId, loan.memberId, Reservation.Status.WAITING))
                .orElse(null);
        if (own != null) {
            own.status = Reservation.Status.FULFILLED;
            own.heldCopyId = null;
            reservations.save(own);
        }
        audit.log("LOAN_OUT", loan.id.toString(), "OK");
    }

    /** Ends a PENDING ticket: refund, free the copy. */
    private void close(Loan loan, Copy copy, Instant now) {
        loan.status = Loan.Status.CANCELLED;
        loan.returnedAt = now;
        loan.expiresAt = null;
        loans.save(loan);
        refund(loan);
        reservationService.promoteNext(copy);
    }

    private void refund(Loan loan) {
        if (loan.depositVnd > 0 && loan.memberId != null) {
            wallet.credit(loan.memberId, loan.depositVnd, WalletTx.Kind.DEPOSIT_REFUND, loan.id);
        }
    }

    /** Takes {@code amount} from the wallet as far as it goes; what is left stays an unpaid fine. */
    private Fine charge(Loan loan, long amount, Instant now) {
        if (amount <= 0) {
            return null;
        }
        long paid = Math.min(amount, members.findById(loan.memberId).orElseThrow().balanceVnd);
        if (paid > 0) {
            wallet.debit(loan.memberId, paid, WalletTx.Kind.FINE_PAYMENT, loan.id);
        }
        Fine fine = new Fine();
        fine.loanId = loan.id;
        fine.memberId = loan.memberId;
        fine.amountVnd = Math.toIntExact(paid == amount ? amount : amount - paid);
        fine.assessedAt = now;
        fine.paidAt = paid == amount ? now : null;
        fines.save(fine);
        return fine;
    }

    /** The overdue fine of a loan as of {@code now}. */
    public long overdueFine(Loan loan, Instant now) {
        if (!now.isAfter(loan.dueAt)) {
            return 0;
        }
        return (Duration.between(loan.dueAt, now).toSeconds() + 86_399) / 86_400 * terms.current().finePerDayVnd();
    }

    /** The borrowed (handed over) loan of a copy, for the librarian's return preview. */
    @Transactional(readOnly = true)
    public Loan borrowed(String tagId) {
        requireTag(tagId);
        return copies.findByTagId(tagId).flatMap(c -> loans.findFirstByCopyIdAndReturnedAtIsNull(c.id))
                .filter(l -> l.status == Loan.Status.BORROWED)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "no open loan for this tag"));
    }

    /** One renewal if the loan is still out, not overdue, and nobody else is waiting for the title. */
    @Transactional(noRollbackFor = ApiException.class)
    public UUID renew(UUID memberId, UUID loanId) {
        Loan loan = loans.lockById(loanId).filter(l -> memberId.equals(l.memberId))
                .orElseThrow(() -> deny("LOAN_RENEW", loanId.toString(), ErrorCode.NOT_FOUND, "loan not found"));
        Member member = members.findById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        Instant now = clock.instant();
        String refusal = null;
        if (loan.returnedAt != null || loan.status != Loan.Status.BORROWED) {
            refusal = "this loan is not out";
        } else if (member.status != Member.Status.ACTIVE) {
            refusal = "membership suspended";
        } else if (loan.renewals >= terms.current().maxRenewals()) {
            refusal = "no renewals left";
        } else if (now.isAfter(loan.dueAt)) {
            refusal = "overdue loans cannot be renewed";
        } else if (reservations.othersOpen(copies.findById(loan.copyId).orElseThrow().titleId, memberId)) {
            refusal = "another member is waiting for this title";
        }
        if (refusal != null) {
            throw deny("LOAN_RENEW", loanId.toString(), ErrorCode.RENEWAL_NOT_ALLOWED, refusal);
        }
        loan.dueAt = loan.dueAt.plus(Duration.ofDays(terms.current().days()));
        loan.renewals++;
        loans.save(loan);
        audit.log("LOAN_RENEW", loanId.toString(), "OK");
        return loan.id;
    }

    /**
     * Desk check-in. Refunds the deposit, then takes the overdue fine and any damage from the wallet, hands the copy to
     * the oldest waiting reservation, and drops the member link at once if history is off and nothing was charged.
     */
    @Transactional
    public void checkIn(UUID loanId, long damageVnd) {
        Loan loan = loans.lockById(loanId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "loan not found"));
        if (loan.returnedAt != null || loan.status != Loan.Status.BORROWED) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "this loan is not out");
        }
        Instant now = clock.instant();
        loan.returnedAt = now;
        loan.status = Loan.Status.RETURNED;
        refund(loan);
        boolean fined = charge(loan, overdueFine(loan, now) + damageVnd, now) != null;
        if (!fined && !members.findById(loan.memberId).orElseThrow().historyEnabled) {
            loan.memberId = null;
        }
        loans.save(loan);
        reservationService.promoteNext(copies.findById(loan.copyId).orElseThrow());
        audit.logOrSystem("LOAN_RETURN", loanId.toString(), fined ? "OK_FINED" : "OK");
    }

    public record ReturnedLoan(UUID loanId, Fine fine) {
    }

    /** Finds the borrowed loan of a book tag and returns it through {@link #checkIn(UUID, long)}. */
    @Transactional(noRollbackFor = ApiException.class)
    public ReturnedLoan returnByTag(String tagId, long damageVnd) {
        requireTag(tagId);
        Copy copy = copies.lockByTagId(tagId)
                .orElseThrow(() -> deny("LOAN_RETURN", tagId, ErrorCode.NOT_FOUND, "no open loan for this tag"));
        Loan loan = loans.findFirstByCopyIdAndReturnedAtIsNull(copy.id)
                .filter(l -> l.status == Loan.Status.BORROWED)
                .orElseThrow(() -> deny("LOAN_RETURN", tagId, ErrorCode.NOT_FOUND, "no open loan for this tag"));
        checkIn(loan.id, damageVnd);
        Fine fine = fines.findByLoanId(loan.id).orElse(null);
        return new ReturnedLoan(loan.id, fine);
    }

    private ApiException deny(String action, String target, ErrorCode code, String detail) {
        audit.log(action, target, "DENIED_" + code);
        return new ApiException(code, detail);
    }
}
