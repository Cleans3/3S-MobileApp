package shelftap.server.loan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Role ADMIN only (SecurityConfig). */
@RestController
@RequestMapping("/api/admin/policy")
class PolicyController {
    record PolicyRequest(@NotNull @Min(1) @Max(365) Integer days, @NotNull @Min(1) @Max(50) Integer maxLoans,
                         @NotNull @Min(0) @Max(10) Integer maxRenewals,
                         @NotNull @Min(0) @Max(1_000_000) Integer finePerDayVnd) {
    }

    private final PolicyService policy;

    PolicyController(PolicyService policy) {
        this.policy = policy;
    }

    @GetMapping
    PolicyService.Terms get() {
        return policy.current();
    }

    @PutMapping
    PolicyService.Terms put(@Valid @RequestBody PolicyRequest r) {
        return policy.update(new PolicyService.Terms(r.days(), r.maxLoans(), r.maxRenewals(), r.finePerDayVnd()));
    }
}
