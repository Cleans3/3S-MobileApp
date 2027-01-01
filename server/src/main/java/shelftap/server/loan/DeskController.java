package shelftap.server.loan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import shelftap.server.audit.AuditService;

/** Staff circulation and fine-payment endpoints (role check is in SecurityConfig). */
@RestController
@RequestMapping("/api")
class DeskController {
    record DeskCheckoutRequest(@NotNull UUID memberId, @NotBlank @Size(max = 16) String tagId) {
    }

    record ReturnRequest(@NotBlank @Size(max = 16) String tagId,
                         @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(2_000_000) Long damageVnd) {
    }

    record TagRequest(@NotBlank @Size(max = 16) String tagId) {
    }

    private final LoanService loans;
    private final LoanViews views;
    private final FineService fines;

    private final AuditService audit;
    private final Clock clock;

    DeskController(LoanService loans, LoanViews views, FineService fines, AuditService audit, Clock clock) {
        this.audit = audit;
        this.clock = clock;
        this.loans = loans;
        this.views = views;
        this.fines = fines;
    }

    @PostMapping("/desk/loans")
    @ResponseStatus(HttpStatus.CREATED)
    LoanViews.LoanDto checkout(@Valid @RequestBody DeskCheckoutRequest request) {
        UUID loanId = loans.checkout(request.memberId(), request.tagId());
        return views.loan(loanId).orElseThrow();
    }

    @PostMapping("/desk/returns")
    LoanViews.ReturnResultDto checkIn(@Valid @RequestBody ReturnRequest request) {
        LoanService.ReturnedLoan returned = loans.returnByTag(request.tagId(),
                request.damageVnd() == null ? 0 : request.damageVnd());
        return new LoanViews.ReturnResultDto(
                views.loan(returned.loanId()).orElseThrow(),
                returned.fine() == null ? null : LoanViews.FineDto.of(returned.fine()));
    }

    @GetMapping("/desk/tickets")
    List<LoanViews.TicketDto> tickets(@RequestParam(defaultValue = "PENDING") String state) {
        List<LoanViews.TicketDto> list = views.tickets(state);
        audit.log("TICKETS_VIEW", state, "OK");
        return list;
    }

    @PostMapping("/desk/tickets/confirm")
    LoanViews.LoanDto confirm(@Valid @RequestBody TagRequest request) {
        return views.loan(loans.confirm(request.tagId())).orElseThrow();
    }

    @PostMapping("/desk/tickets/{loanId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@PathVariable UUID loanId) {
        loans.cancel(loanId);
    }

    @GetMapping("/desk/returns/{tagId}")
    LoanViews.ReturnPreviewDto returnPreview(@PathVariable String tagId) {
        Loan loan = loans.borrowed(tagId);
        audit.log("TICKETS_VIEW", loan.id.toString(), "OK");
        return new LoanViews.ReturnPreviewDto(views.ticket(loan.id).orElseThrow(), loans.overdueFine(loan, clock.instant()));
    }

    @PostMapping("/fines/{fineId}/pay")
    LoanViews.FineDto payFine(@PathVariable UUID fineId) {
        return LoanViews.FineDto.of(fines.pay(fineId));
    }
}
