package shelftap.server.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.security.JwtService.Caller;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.util.UUID;

@RestController
@RequestMapping("/api")
class AuthController {
    record LoginRequest(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 128) String password,
                        @NotNull UUID deviceId, @Size(max = 60) String deviceName) {
    }

    /** `refreshToken` is required in the body, except in the web cookie mode where it comes from the cookie. */
    record RefreshRequest(@Size(max = 100) String refreshToken, @NotNull UUID deviceId) {
    }

    record LogoutRequest(@Size(max = 100) String refreshToken) {
    }

    record StaffLoginRequest(@NotBlank @Size(max = 50) String username, @NotBlank @Size(max = 128) String password,
                             @NotNull UUID deviceId) {
    }

    record ReauthRequest(@NotBlank @Size(max = 128) String password) {
    }

    record StaffPasswordRequest(@NotBlank @Size(max = 128) String currentPassword, @NotBlank @Size(min = 15, max = 128) String newPassword) {
    }

    private final AuthService auth;
    private final WebClientMode web;

    AuthController(AuthService auth, WebClientMode web) {
        this.auth = auth;
        this.web = web;
    }

    @PostMapping("/auth/login")
    TokenPair login(@Valid @RequestBody LoginRequest request) {
        return auth.login(request.email(), request.password(), request.deviceId(), request.deviceName());
    }

    @PostMapping("/auth/refresh")
    ResponseEntity<TokenPair> refresh(@Valid @RequestBody RefreshRequest request, HttpServletRequest http) {
        if (!web.requested(http)) {
            if (request.refreshToken() == null || request.refreshToken().isBlank()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "refreshToken: must not be blank");
            }
            return ResponseEntity.ok(auth.refresh(request.refreshToken(), request.deviceId()));
        }
        web.requireOrigin(http);
        String cookie = web.cookieValue(http);
        if (cookie == null) {
            throw new ApiException(ErrorCode.TOKEN_INVALID, "refresh token invalid");
        }
        return inCookie(auth.refresh(cookie, request.deviceId(), true));
    }

    @PostMapping("/auth/logout")
    ResponseEntity<Void> logout(@Valid @RequestBody LogoutRequest request, HttpServletRequest http) {
        if (!web.requested(http)) {
            if (request.refreshToken() == null || request.refreshToken().isBlank()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "refreshToken: must not be blank");
            }
            auth.logout(request.refreshToken());
            return ResponseEntity.noContent().build();
        }
        web.requireOrigin(http);
        String cookie = web.cookieValue(http);
        if (cookie != null) {
            auth.logout(cookie);
        }
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, web.clear()).build();
    }

    @PostMapping("/staff/login")
    ResponseEntity<TokenPair> staffLogin(@Valid @RequestBody StaffLoginRequest request, HttpServletRequest http) {
        if (!web.requested(http)) {
            return ResponseEntity.ok(auth.staffLogin(request.username(), request.password(), request.deviceId()));
        }
        web.requireOrigin(http);
        return inCookie(auth.staffLogin(request.username(), request.password(), request.deviceId()));
    }

    @PostMapping("/staff/reauth")
    TokenService.Access reauth(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ReauthRequest request) {
        Caller caller = Caller.from(jwt);
        String device = jwt.getClaimAsString("did");
        return auth.reauth(caller.id(), caller.familyId(), device == null ? null : UUID.fromString(device), request.password());
    }

    @PostMapping("/staff/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changeStaffPassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody StaffPasswordRequest request) {
        Caller caller = Caller.from(jwt);
        auth.changeStaffPassword(caller.id(), caller.familyId(), request.currentPassword(), request.newPassword());
    }

    /** The refresh token goes into the cookie and out of the body. */
    private ResponseEntity<TokenPair> inCookie(TokenPair pair) {
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, web.set(pair.refreshToken())).body(pair.withoutRefreshToken());
    }
}
