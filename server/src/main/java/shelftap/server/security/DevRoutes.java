package shelftap.server.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;

/** Profile dev only: the simulated bank callback. Confirming a top-up needs the member's own token (the controller checks the owner and the login strength). */
@Configuration
@Profile("dev")
class DevRoutes {
    @Bean
    RouteRules devTopupConfirm() {
        return routes -> routes.requestMatchers(HttpMethod.POST, "/api/dev/topups/*/confirm").hasRole("MEMBER");
    }
}
