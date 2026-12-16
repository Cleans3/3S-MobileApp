package shelftap.server.member;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import shelftap.server.account.AccountMails;

import java.util.List;
import java.util.UUID;

/** `/api/staff/me` is for any staff; the rest is ADMIN-only (SecurityConfig). `POST /api/staff/login` lives in AuthController. */
@RestController
@RequestMapping("/api/staff")
class StaffController {
    record CreateRequest(@NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{3,50}") String username,
                         @NotBlank @Email @Size(max = 254) String email,
                         @NotBlank @Size(min = 8, max = 128) String password,
                         @NotNull Staff.Role role) {
    }

    record EditRequest(@NotNull Staff.Role role, @NotNull Boolean active) {
    }

    record PasswordRequest(@NotBlank @Size(min = 8, max = 128) String password) {
    }

    private final StaffService staff;
    private final AccountMails mails;

    StaffController(StaffService staff, AccountMails mails) {
        this.staff = staff;
        this.mails = mails;
    }

    @GetMapping("/me")
    StaffService.StaffMe me(@AuthenticationPrincipal Jwt jwt) {
        return staff.me(UUID.fromString(jwt.getSubject()));
    }

    @GetMapping
    List<StaffService.StaffItem> list() {
        return staff.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    StaffService.StaffCreated create(@Valid @RequestBody CreateRequest r) {
        StaffService.StaffItem item = staff.create(r.username(), r.email(), r.password(), r.role());
        // After the commit: a mail that fails is reported (emailSent false), it never undoes the account.
        return StaffService.StaffCreated.of(item, mails.staffCreated(item.email(), item.username(), r.password()));
    }

    @PutMapping("/{staffId}")
    StaffService.StaffItem edit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID staffId, @Valid @RequestBody EditRequest r) {
        return staff.edit(UUID.fromString(jwt.getSubject()), staffId, r.role(), r.active());
    }

    @PostMapping("/{staffId}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setPassword(@PathVariable UUID staffId, @Valid @RequestBody PasswordRequest r) {
        staff.setPassword(staffId, r.password());
    }
}
