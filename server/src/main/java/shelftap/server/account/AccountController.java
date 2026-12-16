package shelftap.server.account;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.auth.TokenPair;

import java.util.UUID;

/** Public routes of self-registration and password recovery (PublicRoutes; per-address buckets "register" and "recovery"). */
@RestController
@RequestMapping("/api")
class AccountController {
    private static final String CODE = "\\d{6}";

    record EmailRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    record VerifyRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Pattern(regexp = CODE) String code) {
    }

    record CompleteRequest(@NotBlank @Size(max = 100) String registrationToken, @NotBlank @Size(max = 100) String fullName,
                           @NotBlank @Size(min = 8, max = 128) String password, @NotNull UUID deviceId, @Size(max = 60) String deviceName) {
    }

    record TokenRequest(@NotBlank @Size(max = 100) String token) {
    }

    record RecoveryCompleteRequest(@NotBlank @Size(max = 100) String token, @NotBlank @Pattern(regexp = CODE) String code,
                                   @NotBlank @Size(min = 8, max = 128) String newPassword) {
    }

    record ForgotRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    record ForgotCompleteRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Pattern(regexp = CODE) String code,
                                 @NotBlank @Size(min = 8, max = 128) String newPassword) {
    }

    private final RegistrationService registration;
    private final RecoveryService recovery;

    AccountController(RegistrationService registration, RecoveryService recovery) {
        this.registration = registration;
        this.recovery = recovery;
    }

    @PostMapping("/register/email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    EmailCodes.CodeSent registerEmail(@Valid @RequestBody EmailRequest r) {
        return registration.requestCode(r.email());
    }

    @PostMapping("/register/verify")
    RegistrationService.Verified registerVerify(@Valid @RequestBody VerifyRequest r) {
        return registration.verify(r.email(), r.code());
    }

    @PostMapping("/register/complete")
    @ResponseStatus(HttpStatus.CREATED)
    TokenPair registerComplete(@Valid @RequestBody CompleteRequest r) {
        return registration.complete(r.registrationToken(), r.fullName(), r.password(), r.deviceId(), r.deviceName());
    }

    @PostMapping("/recovery/code")
    @ResponseStatus(HttpStatus.ACCEPTED)
    RecoveryService.Sent recoveryCode(@Valid @RequestBody TokenRequest r) {
        return recovery.sendCode(r.token());
    }

    @PostMapping("/recovery/forgot")
    @ResponseStatus(HttpStatus.ACCEPTED)
    EmailCodes.CodeSent recoveryForgot(@Valid @RequestBody ForgotRequest r) {
        return recovery.forgot(r.email());
    }

    @PostMapping("/recovery/forgot/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void recoveryForgotComplete(@Valid @RequestBody ForgotCompleteRequest r) {
        recovery.forgotComplete(r.email(), r.code(), r.newPassword());
    }

    @PostMapping("/recovery/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void recoveryComplete(@Valid @RequestBody RecoveryCompleteRequest r) {
        recovery.complete(r.token(), r.code(), r.newPassword());
    }
}
