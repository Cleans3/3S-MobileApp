package shelftap.server.loan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.audit.AuditService;

import java.util.List;
import java.util.UUID;

/** Staff circulation and fine-payment endpoints (role check is in SecurityConfig). */
@RestController
@RequestMapping("/api")
class DeskController {
    record DeskCheckoutRequest(@NotNull UUID memberId, @NotBlank @Size(max = 16) String tagId) {
    }

    record ReturnRequest(@NotBlank @Size(max = 16) String tagId) {
    }

    private final LoanService loans;
    private final LoanViews views;
    private final FineService fines;
    private final AuditService audit;

    DeskController(LoanService loans, LoanViews views, FineService fines, AuditService audit) {
        this.loans = loans;
        this.views = views;
        this.fines = fines;
        this.audit = audit;
    }

    @PostMapping("/desk/loans")
    @ResponseStatus(HttpStatus.CREATED)
    LoanViews.LoanDto checkout(@Valid @RequestBody DeskCheckoutRequest request) {
        UUID loanId = loans.checkout(request.memberId(), request.tagId());
        return views.loan(loanId).orElseThrow();
    }

    @PostMapping("/desk/returns")
    LoanViews.ReturnResultDto checkIn(@Valid @RequestBody ReturnRequest request) {
        return views.deskReturn(loans.returnByTag(request.tagId(), null));
    }

    @GetMapping("/desk/holds")
    List<LoanViews.HoldRow> holds() {
        audit.log("HOLDS_VIEW", "holds", "OK");
        return views.holds();
    }

    @PostMapping("/fines/{fineId}/pay")
    LoanViews.FineDto payFine(@PathVariable UUID fineId) {
        return LoanViews.FineDto.of(fines.pay(fineId));
    }
}
