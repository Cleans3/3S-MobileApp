package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.catalog.Copy;
import shelftap.server.catalog.CopyRepository;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.PageDto;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

/** What the librarian does with tickets. The lending itself is {@link LoanService}: nothing here has a policy of its own. */
@Service
public class TicketDesk {
    public record CheckResult(boolean ok, List<LoanService.Problem> member, List<LoanService.Problem> copy, List<LoanService.Problem> date) {
    }

    /** The reservation behind a ticket that is still waiting to be handed over. */
    private record Held(UUID titleId, UUID reservationId, UUID memberId, String status, UUID heldCopyId) {
    }

    private final JdbcClient jdbc;
    private final MemberRepository members;
    private final CopyRepository copies;
    private final LoanService loans;
    private final LoanViews loanViews;
    private final ReservationService reservations;
    private final TicketViews views;
    private final AuditService audit;

    TicketDesk(JdbcClient jdbc, MemberRepository members, CopyRepository copies, LoanService loans, LoanViews loanViews,
               ReservationService reservations, TicketViews views, AuditService audit) {
        this.jdbc = jdbc;
        this.members = members;
        this.copies = copies;
        this.loans = loans;
        this.loanViews = loanViews;
        this.reservations = reservations;
        this.views = views;
        this.audit = audit;
    }

    /** The audit target is the filter, never the search text. */
    @Transactional
    public PageDto<TicketViews.Ticket> search(String q, TicketViews.Filter filter, UUID memberId, UUID titleId, int page, int size) {
        PageDto<TicketViews.Ticket> result = views.search(q, filter, memberId, titleId, page, size);
        audit.log("TICKETS_VIEW", memberId != null ? memberId.toString() : titleId != null ? titleId.toString() : "tickets", "OK");
        return result;
    }

    @Transactional
    public TicketViews.Ticket get(UUID ticketId) {
        TicketViews.Ticket ticket = views.get(ticketId);
        audit.log("TICKETS_VIEW", ticketId.toString(), "OK");
        return ticket;
    }

    /** Every reason a loan would be refused, from the same methods the checkout uses. Writes nothing but the audit row. */
    @Transactional
    public CheckResult check(UUID memberId, UUID copyId, UUID ticketId, LocalDate dueDate) {
        if (ticketId != null) {
            Held held = held(ticketId);
            if (memberId != null && !memberId.equals(held.memberId())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "memberId is not the member of this ticket");
            }
            memberId = held.memberId();
            if (copyId == null) {
                copyId = held.heldCopyId();
            } else {
                requireCopyOfTitle(copyId, held.titleId());
            }
        }
        Member member = memberId == null ? null : members.findById(memberId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        Copy copy = copyId == null ? null : copies.findById(copyId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "copy not found"));
        List<LoanService.Problem> memberProblems = member == null ? List.of() : loans.memberProblems(member);
        UUID taker = memberId;
        List<LoanService.Problem> copyProblems = copy == null ? List.of() : loans.copyProblem(copy, taker)
                .or(() -> loans.heldProblem(copy, taker)).stream().toList();
        List<LoanService.Problem> dateProblems = loans.dueDateProblem(dueDate).stream().toList();
        Object target = Stream.of(ticketId, memberId, copyId).filter(Objects::nonNull).findFirst().map(Object::toString).orElse("check");
        audit.log("TICKETS_VIEW", target.toString(), "OK");
        return new CheckResult(memberProblems.isEmpty() && copyProblems.isEmpty() && dateProblems.isEmpty(),
                memberProblems, copyProblems, dateProblems);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TicketViews.Ticket create(UUID memberId, UUID copyId, LocalDate dueDate) {
        TicketViews.Ticket ticket = views.ofLoan(loans.checkoutAtDesk(memberId, copyId, dueDate, null));
        audit.log("TICKET_CREATE", ticket.ticketId().toString(), "OK");
        return ticket;
    }

    /**
     * The member row is locked and the ticket read again, so of two desks handing over the same ticket (or a hand-over racing the
     * member's cancel) the second sees what the first did and gets CONFLICT.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public TicketViews.Ticket handOver(UUID ticketId, UUID copyId, LocalDate dueDate) {
        Held held = lockedHeld(ticketId);
        UUID copy = copyId != null ? copyId : held.heldCopyId();
        if (copy == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "copyId is required: no copy is held for this ticket yet");
        }
        requireCopyOfTitle(copy, held.titleId());
        TicketViews.Ticket ticket = views.ofLoan(loans.checkoutAtDesk(held.memberId(), copy, dueDate, held.reservationId()));
        audit.log("TICKET_HANDOVER", ticket.ticketId().toString(), "OK");
        return ticket;
    }

    @Transactional
    public LoanViews.ReturnResultDto checkIn(UUID ticketId) {
        UUID loanId = jdbc.sql("select loan_id from ticket where id = :id").param("id", ticketId)
                .query((rs, n) -> java.util.Optional.ofNullable(rs.getObject("loan_id", UUID.class))).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "ticket not found"))
                .orElseThrow(() -> new ApiException(ErrorCode.CONFLICT, "this ticket has no book out"));
        return loanViews.deskReturn(loans.returnLoan(loanId));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public void cancel(UUID ticketId) {
        Held held = lockedHeld(ticketId);
        reservations.cancel(held.memberId(), held.reservationId());
        audit.log("TICKET_CANCEL", ticketId.toString(), "OK");
    }

    private Held lockedHeld(UUID ticketId) {
        members.lockById(held(ticketId).memberId());
        return held(ticketId);
    }

    /** 404 for an unknown ticket, 409 for one that is not WAITING or READY. Plain SQL, so a second call reads the rows again. */
    private Held held(UUID ticketId) {
        Held held = jdbc.sql("""
                        select k.title_id, r.id, r.member_id, r.status, r.held_copy_id
                        from ticket k left join reservation r on r.id = k.reservation_id where k.id = :id""")
                .param("id", ticketId)
                .query((rs, n) -> new Held(rs.getObject("title_id", UUID.class), rs.getObject("id", UUID.class),
                        rs.getObject("member_id", UUID.class), rs.getString("status"), rs.getObject("held_copy_id", UUID.class)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "ticket not found"));
        if (!"WAITING".equals(held.status()) && !"READY".equals(held.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "this ticket is not waiting to be handed over");
        }
        return held;
    }

    private void requireCopyOfTitle(UUID copyId, UUID titleId) {
        UUID title = jdbc.sql("select title_id from copy where id = :id").param("id", copyId).query(UUID.class).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "copy not found"));
        if (!title.equals(titleId)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "copyId is a copy of another book");
        }
    }
}
