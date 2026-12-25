package shelftap.server.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.Paths;
import shelftap.server.web.Problems;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

/**
 * Staff actions that create access, move money or bind a card to a person need a password login no older than
 * {@code shelftap.auth.staff-step-up-age} (5 minutes): staff accounts and passwords, card issue and key registration, cash top-up and cash refund.
 * The token's {@code auth_time} must be that recent, else 403 STEP_UP_REQUIRED and the client calls POST /api/staff/reauth.
 * One filter in front of the routes, not a call in each controller, so a new route cannot forget it by accident (add it here).
 */
public class StaffStepUpFilter extends OncePerRequestFilter {
    private static final Pattern POST_ROUTES = Pattern.compile(
            "/api/staff|/api/staff/(?!me/)[^/]+/password|/api/cards|/api/members/[^/]+/(?:wallet/cash-topup|wallet/refund|password)");
    private static final Pattern PUT_ROUTES = Pattern.compile("/api/staff/[^/]+|/api/cards/[^/]+/public-key");
    private static final Pattern DELETE_ROUTES = Pattern.compile("/api/members/[^/]+");

    private final Clock clock;
    private final Duration maxAge;
    private final JsonMapper mapper;

    public StaffStepUpFilter(Clock clock, Duration maxAge, JsonMapper mapper) {
        this.clock = clock;
        this.maxAge = maxAge;
        this.mapper = mapper;
    }

    static boolean isStaff(Jwt jwt) {
        String role = jwt.getClaimAsString("role");
        return "LIBRARIAN".equals(role) || "ADMIN".equals(role);
    }

    static boolean needsFreshLogin(String method, String path) {
        return ("POST".equals(method) && POST_ROUTES.matcher(path).matches())
                || ("PUT".equals(method) && PUT_ROUTES.matcher(path).matches())
                || ("DELETE".equals(method) && DELETE_ROUTES.matcher(path).matches());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt && isStaff(jwt) && needsFreshLogin(request.getMethod(), Paths.of(request))) {
            Instant authTime = jwt.getClaimAsInstant("auth_time");
            if (authTime == null || clock.instant().isAfter(authTime.plus(maxAge))) {
                Problems.write(response, mapper, ErrorCode.STEP_UP_REQUIRED, ErrorCode.STEP_UP_REQUIRED.status,
                        "enter your password again for this action", null);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
