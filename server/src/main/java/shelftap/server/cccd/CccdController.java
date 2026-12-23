package shelftap.server.cccd;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.auth.TokenPair;

import java.util.UUID;

@RestController
@RequestMapping("/api/auth/cccd")
class CccdController {
    record Nonce(String nonce) {
    }

    /** The binary fields are Base64; their size limits are checked on the decoded bytes (CccdService). */
    record LoginRequest(@NotBlank String nonce, @NotBlank String sod, @NotBlank String dg1, @NotBlank String dg15,
                        @NotBlank String signature, @NotNull UUID deviceId, @Size(max = 60) String deviceName) {
    }

    private final CccdService cccd;

    CccdController(CccdService cccd) {
        this.cccd = cccd;
    }

    @PostMapping("/challenge")
    Nonce challenge() {
        return new Nonce(cccd.challenge());
    }

    @PostMapping
    TokenPair login(@Valid @RequestBody LoginRequest request) {
        return cccd.login(request.nonce(), request.sod(), request.dg1(), request.dg15(), request.signature(),
                request.deviceId(), request.deviceName());
    }
}
