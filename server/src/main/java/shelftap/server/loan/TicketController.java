package shelftap.server.loan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.PageDto;

import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

/** Staff-only (role check is in SecurityConfig). */
@RestController
@RequestMapping("/api/desk/tickets")
class TicketController {
    private static final int MAX_SIZE = 50;
    private static final int MAX_QUERY = 100;

    record CheckRequest(UUID memberId, UUID copyId, UUID ticketId, LocalDate dueDate) {
    }

    record CreateRequest(@NotNull UUID memberId, @NotNull UUID copyId, LocalDate dueDate) {
    }

    record HandOverRequest(UUID copyId, LocalDate dueDate) {
    }

    record ResolveRequest(@NotNull LossService.Outcome outcome, Long chargeVnd) {
    }

    private final TicketDesk desk;
    private final LossService losses;

    TicketController(TicketDesk desk, LossService losses) {
        this.desk = desk;
        this.losses = losses;
    }

    @GetMapping
    PageDto<TicketViews.Ticket> search(@RequestParam(defaultValue = "") String q,
                                       @RequestParam(defaultValue = "OPEN") String status,
                                       @RequestParam(required = false) UUID memberId,
                                       @RequestParam(required = false) UUID titleId,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size) {
        TicketViews.Filter filter;
        try {
            filter = TicketViews.Filter.valueOf(status.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "status: OPEN, WAITING, READY, BORROWED, OVERDUE or REPORTED");
        }
        if (page < 0 || size < 1 || q.length() > MAX_QUERY || (long) page * Math.min(size, MAX_SIZE) > Integer.MAX_VALUE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "page, size or q out of range");
        }
        return desk.search(q.strip(), filter, memberId, titleId, page, Math.min(size, MAX_SIZE));
    }

    @GetMapping("/{ticketId}")
    TicketViews.Ticket get(@PathVariable UUID ticketId) {
        return desk.get(ticketId);
    }

    @PostMapping("/check")
    TicketDesk.CheckResult check(@RequestBody CheckRequest r) {
        return desk.check(r.memberId(), r.copyId(), r.ticketId(), r.dueDate());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    TicketViews.Ticket create(@Valid @RequestBody CreateRequest r) {
        return desk.create(r.memberId(), r.copyId(), r.dueDate());
    }

    @PostMapping("/{ticketId}/hand-over")
    TicketViews.Ticket handOver(@PathVariable UUID ticketId, @RequestBody(required = false) HandOverRequest r) {
        return r == null ? desk.handOver(ticketId, null, null) : desk.handOver(ticketId, r.copyId(), r.dueDate());
    }

    @PostMapping("/{ticketId}/return")
    LoanViews.ReturnResultDto checkIn(@PathVariable UUID ticketId) {
        return desk.checkIn(ticketId);
    }

    @PostMapping("/{ticketId}/resolve")
    LossService.ResolveResult resolve(@PathVariable UUID ticketId, @Valid @RequestBody ResolveRequest r) {
        return losses.resolve(ticketId, r.outcome(), r.chargeVnd());
    }

    @PostMapping("/{ticketId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@PathVariable UUID ticketId) {
        desk.cancel(ticketId);
    }
}
