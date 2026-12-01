package shelftap.server.loan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.security.JwtService.Caller;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.util.UUID;

@RestController
@RequestMapping("/api/loans")
class LoanController {
    record CheckoutRequest(@NotBlank @Size(max = 16) String tagId) {
    }

    private static final java.util.regex.Pattern KEY = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final LoanService loans;
    private final LoanViews views;

    LoanController(LoanService loans, LoanViews views) {
        this.loans = loans;
        this.views = views;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    LoanViews.LoanDto checkout(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CheckoutRequest request,
                               @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey) {
        if (idempotencyKey != null && !KEY.matcher(idempotencyKey).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Idempotency-Key must be 1 to 64 of A-Z a-z 0-9 _ -");
        }
        UUID loanId = loans.checkout(Caller.from(jwt).id(), request.tagId(), idempotencyKey);
        return views.loan(loanId).orElseThrow();
    }

    @PostMapping("/{loanId}/renew")
    LoanViews.LoanDto renew(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID loanId) {
        return views.loan(loans.renew(Caller.from(jwt).id(), loanId)).orElseThrow();
    }
}
