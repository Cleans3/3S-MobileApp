package shelftap.server.wallet;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Dev-only simulated bank-transfer callback (returns 404 outside profile {@code dev}).
 * Production deployments must replace this with an HMAC-signed payment-gateway webhook.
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
    TopupService.TopupDto confirm(@PathVariable UUID topupId) {
        return topups.confirm(topupId);
    }
}
