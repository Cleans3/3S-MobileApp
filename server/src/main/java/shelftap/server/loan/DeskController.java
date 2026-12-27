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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.audit.AuditService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.util.List;
import java.util.UUID;

/** Staff circulation and fine-payment endpoints (role check is in SecurityConfig). */
@RestController
@RequestMapping("/api")
class DeskController {
    record DeskCheckoutRequest(@NotNull UUID memberId, @NotBlank @Size(max = 16) String tagId) {
    }

    record ReturnRequest(@Size(max = 16) String tagId, @Size(max = 40) String barcode) {
    }

    record CodeRequest(@NotBlank @Size(max = 40) String code) {
    }

    private final LoanService loans;
    private final LoanViews views;
    private final FineService fines;
    private final AuditService audit;
    private final DeskLookupService lookup;

    DeskController(LoanService loans, LoanViews views, FineService fines, AuditService audit, DeskLookupService lookup) {
        this.loans = loans;
        this.views = views;
        this.fines = fines;
        this.audit = audit;
        this.lookup = lookup;
    }

    @PostMapping("/desk/loans")
    @ResponseStatus(HttpStatus.CREATED)
    LoanViews.LoanDto checkout(@Valid @RequestBody DeskCheckoutRequest request) {
        UUID loanId = loans.checkout(request.memberId(), request.tagId());
        return views.loan(loanId).orElseThrow();
    }

    @PostMapping("/desk/returns")
    LoanViews.ReturnResultDto checkIn(@Valid @RequestBody ReturnRequest request) {
        boolean hasTag = request.tagId() != null && !request.tagId().isBlank();
        boolean hasBarcode = request.barcode() != null && !request.barcode().isBlank();
        if (hasTag == hasBarcode) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "send either tagId or barcode");
        }
        return views.deskReturn(hasTag ? loans.returnByTag(request.tagId(), null) : loans.returnByBarcode(request.barcode()));
    }

    @GetMapping("/desk/holds")
    List<LoanViews.HoldRow> holds() {
        audit.log("HOLDS_VIEW", "holds", "OK");
        return views.holds();
    }

    @GetMapping("/desk/holds/to-clear")
    List<LoanViews.ToClearRow> toClear() {
        audit.log("HOLDS_VIEW", "to-clear", "OK");
        return views.toClear();
    }

    @GetMapping("/desk/lookup")
    DeskLookupService.DeskLookup lookup(@RequestParam String code) {
        return lookup.lookup(code);
    }

    @PostMapping("/desk/exit-check")
    DeskLookupService.ExitCheck exitCheck(@Valid @RequestBody CodeRequest request) {
        return lookup.exitCheck(request.code());
    }

    @PostMapping("/desk/holds-shelf")
    LoanViews.HoldRow stage(@Valid @RequestBody CodeRequest request) {
        return lookup.stageOnHoldsShelf(request.code());
    }

    @PostMapping("/desk/open-shelf")
    DeskLookupService.DeskCopy unshelve(@Valid @RequestBody CodeRequest request) {
        return lookup.returnToOpenShelf(request.code());
    }

    @PostMapping("/fines/{fineId}/pay")
    LoanViews.FineDto payFine(@PathVariable UUID fineId) {
        return LoanViews.FineDto.of(fines.pay(fineId));
    }
}
