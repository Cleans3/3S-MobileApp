package shelftap.server.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

/**
 * A signed-in caller (member or staff, by token subject) may make a fixed number of requests per window, so one stolen or
 * runaway token cannot hammer the loan, renewal and reservation endpoints (API4:2023). Runs after the bearer token is verified.
 * Sessions of one account share the budget; the limit is per node, in memory, like the per-address one.
 */
public class UserRateLimitFilter extends OncePerRequestFilter {
    private final RateLimiter limiter;
    private final int limit;
    private final JsonMapper mapper;

    public UserRateLimitFilter(RateLimiter limiter, int limit, JsonMapper mapper) {
        this.limiter = limiter;
        this.limit = limit;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            int retryAfter = limiter.hit("user:" + jwt.getSubject(), limit);
            if (retryAfter > 0) {
                Problems.write(response, mapper, ErrorCode.RATE_LIMITED, ErrorCode.RATE_LIMITED.status, "too many requests", retryAfter);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
