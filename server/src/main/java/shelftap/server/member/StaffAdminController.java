package shelftap.server.member;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.audit.AuditService;
import shelftap.server.auth.RefreshTokenRepository;
import shelftap.server.security.Passwords;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Role ADMIN only (SecurityConfig): the librarian accounts. An admin account cannot be changed here, so nobody can lock
 * the administrators out, and no answer carries a password hash.
 */
@RestController
@RequestMapping("/api/admin/staff")
class StaffAdminController {
    record StaffRow(UUID staffId, String username, String role, boolean active, Instant createdAt) {
        static StaffRow of(Staff s) {
            return new StaffRow(s.id, s.username, s.role.name(), s.active, s.createdAt);
        }
    }

    record CreateRequest(@NotBlank @Size(min = 3, max = 50) @Pattern(regexp = "[A-Za-z0-9._-]+") String username,
                         @NotBlank @Size(min = 10, max = 128) String password) {
    }

    record UpdateRequest(Boolean active, @Size(min = 10, max = 128) String password) {
    }

    private final StaffRepository staff;
    private final Passwords passwords;
    private final RefreshTokenRepository refreshTokens;
    private final AuditService audit;
    private final Clock clock;

    StaffAdminController(StaffRepository staff, Passwords passwords, RefreshTokenRepository refreshTokens,
                         AuditService audit, Clock clock) {
        this.staff = staff;
        this.passwords = passwords;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
        this.clock = clock;
    }

    @GetMapping
    List<StaffRow> list() {
        return staff.findAll().stream().sorted(Comparator.comparing((Staff s) -> s.username.toLowerCase(Locale.ROOT)))
                .map(StaffRow::of).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    StaffRow create(@Valid @RequestBody CreateRequest request) {
        if (staff.findByUsername(request.username()).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "username: already taken");
        }
        Staff s = new Staff();
        s.username = request.username();
        s.passwordHash = passwords.hash(request.password());
        s.role = Staff.Role.LIBRARIAN;
        s.active = true;
        s.createdAt = clock.instant();
        staff.save(s);
        audit.log("STAFF_CREATE", s.id.toString(), "OK");
        return StaffRow.of(s);
    }

    /** Locking an account or changing its password ends its sessions (the current access token lives out its minutes). */
    @PutMapping("/{staffId}")
    @Transactional
    StaffRow update(@PathVariable UUID staffId, @Valid @RequestBody UpdateRequest request) {
        Staff s = staff.findById(staffId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "staff not found"));
        if (s.role != Staff.Role.LIBRARIAN) {
            throw new ApiException(ErrorCode.FORBIDDEN, "admin accounts are not managed here");
        }
        if (request.active() == null && request.password() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "active or password");
        }
        StringBuilder outcome = new StringBuilder("OK");
        if (request.active() != null) {
            s.active = request.active();
            outcome.append(s.active ? "_UNLOCKED" : "_LOCKED");
        }
        if (request.password() != null) {
            s.passwordHash = passwords.hash(request.password());
            outcome.append("_PASSWORD");
        }
        staff.saveAndFlush(s);
        StaffRow row = StaffRow.of(s);
        if (!s.active || request.password() != null) {
            refreshTokens.revokeAllExcept(s.id, UUID.randomUUID(), clock.instant());
        }
        audit.log("STAFF_UPDATE", row.staffId().toString(), outcome.toString());
        return row;
    }
}
