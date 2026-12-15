package shelftap.server.wallet;

import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.security.JwtService.Caller;

import java.util.UUID;

/**
 * Dev-only simulated bank-transfer callback (the route does not exist outside profile {@code dev}). It is the member's own
 * action: a MEMBER token that owns the top-up, logged in with the password or a card PIN, and a daily cap on the credit. Production
 * deployments must replace this with an HMAC-signed payment-gateway webhook.
 */
@RestController
@Profile("dev")
@RequestMapping("/api/dev/topups")
class DevTopupController {
    private final TopupService topups;

    DevTopupController(TopupService topups) {
        this.topups = topups;
    }

    @PostMapping("/{topupId}/confirm")
    TopupService.TopupDto confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID topupId) {
        return topups.confirm(Caller.from(jwt).requireMoneyAuth().id(), topupId);
    }
}
